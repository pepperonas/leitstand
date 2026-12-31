package io.celox.leitstand.iterm

import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.ImageUploader
import io.celox.leitstand.images.RemoteImage
import io.celox.leitstand.images.RemoteImages
import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.SshError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class ItermBridgeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cmd = FakeCommandChannel()
    private val conn = FakeConnection(FakeShellChannel(), command = cmd)
    @Volatile private var openedCommand: String? = null
    @Volatile private var channelClosedFirst: Boolean? = null
    private val recording = object : Connection by conn {
        override suspend fun openCommand(command: String) = conn.openCommand(command).also { openedCommand = command }
        override fun close() { if (channelClosedFirst == null) channelClosedFirst = cmd.isClosed; conn.close() }
    }

    private fun windows(command: FakeCommandChannel) =
        object : Connection by FakeConnection(FakeShellChannel(), command = command) { override val isWindows = true }

    @After fun tearDown() { runCatching { cmd.remote.close() }; scope.cancel() }

    private fun bridge(connect: suspend () -> Connection = { recording }, readyTimeoutMs: Long = ItermBridge.READY_TIMEOUT_MS) =
        ItermBridge(7L, connect, scope, readyTimeoutMs = readyTimeoutMs)

    private fun remote(line: String) { cmd.remote.write((line + "\n").toByteArray(Charsets.UTF_8)); cmd.remote.flush() }

    /** Requests the bridge has written, as parsed JSON objects. */
    private fun requests(): List<JSONObject> =
        String(cmd.sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }

    private suspend fun awaitRequest(op: String, id: String? = null): JSONObject = withTimeout(5_000) {
        while (true) {
            requests().firstOrNull { it.getString("op") == op && (id == null || it.optString("id") == id) }?.let { return@withTimeout it }
            delay(10)
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private fun tab(id: String, window: Int, tab: Int, status: String) =
        """{"id":"$id","window":$window,"tab":$tab,"title":"t","cwd":null,"tool":"claude","status":"$status","cols":80,"rows":24}"""

    @Test
    fun helloThenListThenReadyInItermsOrder() = runBlocking {
        val b = bridge()
        assertEquals(BridgeState.Connecting, b.state.value)
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        awaitRequest("list")
        assertEquals("\"\$HOME/.local/bin/leitstand-iterm\" serve", openedCommand)
        remote("""{"op":"tabs","tabs":[${tab("A", 1, 1, "done")},${tab("B", 0, 1, "running")},${tab("C", 1, 0, "waiting")},${tab("D", 0, 0, "unknown")},${tab("E", 0, 2, "waiting")}]}""")
        val ready = withTimeout(5_000) { b.state.first { it is BridgeState.Ready } } as BridgeState.Ready
        assertEquals(listOf("D", "B", "E", "C", "A"), ready.tabs.map { it.id })
        // Later updates replace the list.
        remote("""{"op":"tabs","tabs":[${tab("A", 1, 1, "waiting")}]}""")
        withTimeout(5_000) { b.state.first { (it as? BridgeState.Ready)?.tabs?.map { t -> t.id } == listOf("A") } }
        b.close()
    }

    @Test
    fun watchStreamsFramesAndEndsOnTabGone() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        val frames = async { b.watch("S1").toList() }
        awaitRequest("watch", "S1")
        remote("""{"op":"frame","id":"S1","cols":80,"rows":24,"cursor":[1,0],"lines":[[{"t":"Grüße ✓"}]]}""")
        remote("""{"op":"frame","id":"S2","cols":80,"rows":24,"cursor":[0,0],"lines":[]}""") // not ours
        remote("""{"op":"tab_gone","id":"S1"}""")
        val got = withTimeout(5_000) { frames.await() }
        assertEquals(2, got.size)
        assertEquals("Grüße ✓", (got[0] as WatchUpdate.Screen).frame.lines[0][0].text)
        assertEquals(WatchUpdate.Ended(WatchEnd.TabGone), got[1])
        b.close()
    }

    @Test
    fun watchRequestedBeforeHelloIsSentAfterIt() = runBlocking {
        val b = bridge()
        val frames = async { (b.watch("S9").first() as WatchUpdate.Screen).frame }
        delay(100)
        assertTrue(requests().none { it.getString("op") == "watch" })
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        awaitRequest("watch", "S9")
        remote("""{"op":"frame","id":"S9","cols":10,"rows":2,"cursor":[0,0],"lines":[]}""")
        assertEquals("S9", withTimeout(5_000) { frames.await() }.id)
        // Cancelling the last collector unwatches.
        awaitRequest("unwatch", "S9")
        b.close()
    }

    @Test
    fun noSuchTabEndsWatch() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        val frames = async { b.watch("S1").toList() }
        awaitRequest("watch", "S1")
        remote("""{"op":"error","code":"no_such_tab","message":"no such tab","id":"S1"}""")
        assertEquals(listOf(WatchUpdate.Ended(WatchEnd.TabGone)), withTimeout(5_000) { frames.await() })
        b.close()
    }

    @Test
    fun exit127IsNotInstalled() = runBlocking {
        val b = bridge()
        cmd.remoteExit(127) // empty stderr: the exit code alone decides
        assertEquals(BridgeState.Unavailable(UnavailableReason.NotInstalled), withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } })
        withTimeout(5_000) { while (!conn.isClosed) delay(10) }
    }

    @Test
    fun exit126IsNotInstalled() = runBlocking {
        val b = bridge()
        cmd.stderr = "bash: leitstand-iterm: Permission denied"
        cmd.remoteExit(126)
        assertEquals(UnavailableReason.NotInstalled, (withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable).reason)
    }

    /** cmd.exe and PowerShell answer an unknown command with 1, WSL without the helper with 127. */
    @Test
    fun windowsWithoutTheSetupIsSaidSo() = runBlocking {
        for (code in listOf(1, 127)) {
            val answer = FakeCommandChannel()
            val b = bridge({ windows(answer) })
            answer.remoteExit(code)
            assertEquals(UnavailableReason.WindowsNotSetUp, (withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable).reason)
        }
    }

    @Test
    fun aHelperThatFailsOnWindowsIsNotAMissingSetup() = runBlocking {
        val b = bridge({ windows(cmd) })
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        awaitRequest("list")
        cmd.remoteExit(1)
        assertEquals(UnavailableReason.Failed, (withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable).reason)
    }

    @Test
    fun otherExitIsFailed() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        cmd.stderr = "Traceback: FileNotFoundError: not found" // stderr alone never means NotInstalled
        cmd.remoteExit(1)
        assertEquals(UnavailableReason.Failed, (withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable).reason)
    }

    @Test
    fun itermUnavailableErrorIsItermNotRunning() = runBlocking {
        val b = bridge()
        remote("""{"op":"error","code":"iterm_unavailable","message":"connection refused"}""")
        cmd.remoteExit(3)
        val st = withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable
        assertEquals(UnavailableReason.ItermNotRunning, st.reason)
        assertEquals("connection refused", st.message)
    }

    @Test
    fun noTabListInTimeIsItermNotRunningAndCloses() = runBlocking {
        // A daemon that hangs (e.g. authentication waiting for a permission) never sends tabs.
        val b = bridge(readyTimeoutMs = 300)
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        val st = withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable
        assertEquals(UnavailableReason.ItermNotRunning, st.reason)
        assertEquals(ItermBridge.NO_LIST_IN_TIME, st.message)
        withTimeout(5_000) { while (!cmd.isClosed) delay(10) }
    }

    @Test
    fun aTabListInTimeKeepsTheBridge() = runBlocking {
        val b = bridge(readyTimeoutMs = 300)
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        remote("""{"op":"tabs","tabs":[${tab("A", 0, 0, "done")}]}""")
        withTimeout(5_000) { b.state.first { it is BridgeState.Ready } }
        delay(600)
        assertTrue(b.state.value is BridgeState.Ready)
        b.close()
    }

    @Test
    fun unsolicitedRestoredTicksTheCounter() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        assertEquals(0, b.restores.value)
        remote("""{"op":"restored"}""")
        withTimeout(5_000) { b.restores.first { it == 1 } }
        remote("""{"op":"restored"}""")
        withTimeout(5_000) { b.restores.first { it == 2 } }
        b.close()
    }

    @Test
    fun connectionLossIsUnreachableAndEndsWatches() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        val frames = async { b.watch("S1").toList() }
        awaitRequest("watch", "S1")
        cmd.remoteExit(null)
        assertEquals(UnavailableReason.Unreachable, (withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable).reason)
        assertEquals(listOf(WatchUpdate.Ended(WatchEnd.Unavailable)), withTimeout(5_000) { frames.await() })
        // A watch started after the end says so at once.
        assertEquals(listOf(WatchUpdate.Ended(WatchEnd.Unavailable)), withTimeout(5_000) { b.watch("S1").toList() })
    }

    @Test
    fun connectFailureMapsToUnreachableOrFailed() = runBlocking {
        val unreachable = ItermBridge(1L, { throw SshError.Unreachable("mac") }, scope)
        assertEquals(UnavailableReason.Unreachable, (withTimeout(5_000) { unreachable.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable).reason)
        val failed = ItermBridge(1L, { throw SshError.AuthFailed() }, scope)
        assertEquals(UnavailableReason.Failed, (withTimeout(5_000) { failed.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable).reason)
    }

    @Test
    fun wrongProtocolVersionFails() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":2,"iterm":"3.7.4"}""")
        assertEquals(UnavailableReason.Failed, (withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } } as BridgeState.Unavailable).reason)
        withTimeout(5_000) { while (!cmd.isClosed) delay(10) }
    }

    @Test
    fun sendResizeRestoreWriteRequests() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        awaitRequest("list")
        assertTrue(b.send("S1", "Grüße 🙂\r"))
        assertTrue(b.resize("S1", 60, 20))
        assertTrue(b.restore())
        assertEquals("Grüße 🙂\r", awaitRequest("send").getString("text"))
        awaitRequest("resize").let { assertEquals(60 to 20, it.getInt("cols") to it.getInt("rows")) }
        awaitRequest("restore")
        b.close()
        assertFalse(b.send("S1", "late"))
    }

    @Test
    fun closeClosesStdinThenConnectionOffTheCallerThread() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        awaitRequest("list")
        b.close()
        withTimeout(5_000) { while (!conn.isClosed) delay(10) }
        assertEquals(true, channelClosedFirst) // stdin EOF first: the helper restores window sizes
        assertTrue(conn.closedOnThread != Thread.currentThread())
    }

    @Test
    fun closeWhileConnectingCancelsTheConnectAndTheJob() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val b = ItermBridge(1L, { gate.await(); recording }, scope)
        val frames = async { b.watch("S1").toList() }
        delay(50)
        b.close()
        withTimeout(5_000) { while (!b.job.isCancelled) delay(10) }
        assertEquals(listOf(WatchUpdate.Ended(WatchEnd.Closed)), withTimeout(5_000) { frames.await() })
        gate.complete(Unit)
        delay(100)
        assertTrue(openedCommand == null)
    }

    @Test
    fun lateConnectionAfterCloseIsClosedAndJobEnds() = runBlocking {
        // A connect that ignores cancellation and still returns its connection.
        val b = ItermBridge(1L, { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { delay(200) }; recording }, scope)
        delay(50)
        b.close()
        withTimeout(5_000) { while (!conn.isClosed) delay(10) }
        assertTrue(openedCommand == null)
        withTimeout(5_000) { while (!b.job.isCancelled) delay(10) }
    }

    @Test
    fun jobEndsWhenTheBridgeFails() = runBlocking {
        val b = ItermBridge(1L, { throw SshError.AuthFailed() }, scope)
        withTimeout(5_000) { while (!b.job.isCancelled) delay(10) }
        Unit
    }

    @Test
    fun closeEndsWatchesWithClosed() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        val frames = async { b.watch("S1").toList() }
        awaitRequest("watch", "S1")
        b.close()
        assertEquals(listOf(WatchUpdate.Ended(WatchEnd.Closed)), withTimeout(5_000) { frames.await() })
        withTimeout(5_000) { while (!b.job.isCancelled) delay(10) }
    }

    @Test
    fun internalErrorForAWatchedTabRewatches() = runBlocking {
        val b = bridge()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        val frames = async { b.watch("S1").toList() }
        awaitRequest("watch", "S1")
        remote("""{"op":"error","code":"internal","message":"RuntimeError","id":"S1"}""")
        remote("""{"op":"error","code":"internal","message":"RuntimeError","id":"S7"}""") // not watched
        withTimeout(5_000) { while (requests().count { it.getString("op") == "watch" } < 2) delay(10) }
        delay(ItermBridge.REWATCH_DELAY_MS + 200)
        assertEquals(listOf("S1", "S1"), requests().filter { it.getString("op") == "watch" }.map { it.getString("id") })
        remote("""{"op":"tab_gone","id":"S1"}""")
        assertEquals(listOf(WatchUpdate.Ended(WatchEnd.TabGone)), withTimeout(5_000) { frames.await() })
        b.close()
    }

    private val uploadNow = LocalDateTime.of(2026, 12, 14, 18, 5, 9)
    private val uploadName = RemoteImages.fileName(uploadNow, Random(1), UploadName.Jpg)
    private val uploadPath = "/home/u/.leitstand/images/$uploadName"

    /** A connection handing out the helper channel first, then [upload] for every further command. */
    private fun uploadConn(upload: FakeCommandChannel): FakeConnection {
        lateinit var c: FakeConnection
        c = FakeConnection(FakeShellChannel(), commandFactory = { if (c.commands.size == 1) cmd else upload })
        return c
    }

    private fun uploadBridge(c: Connection) =
        ItermBridge(7L, { c }, scope, uploader = ImageUploader({ uploadNow }, Random(1)))

    private fun answeringUpload(gate: CountDownLatch? = null) = FakeCommandChannel().also { ch ->
        ch.onEndInput = {
            gate?.await(5, TimeUnit.SECONDS)
            ch.remote.write("$uploadPath\n4\n".toByteArray()); ch.remoteExit(0)
        }
    }

    private fun imageFile() = File.createTempFile("img", ".jpg").also { it.deleteOnExit(); it.writeBytes(byteArrayOf(1, 2, 3, 4)) }

    @Test
    fun uploadUsesASecondCommandOnTheBridgesConnection() = runBlocking {
        val up = answeringUpload()
        val c = uploadConn(up)
        val b = uploadBridge(c)
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        awaitRequest("list")
        val r = b.uploadImage(imageFile(), UploadName.Jpg)
        assertEquals(RemoteImage(uploadPath, 4), r)
        assertEquals(listOf(ItermBridge.COMMAND, RemoteImages.command(uploadName, 4)), c.commands.toList())
        assertEquals(listOf(1, 2, 3, 4), up.sent.map { it.toInt() })
        b.close()
    }

    @Test
    fun uploadAfterCloseThrowsDisconnected() = runBlocking {
        val c = uploadConn(answeringUpload())
        val b = uploadBridge(c)
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        awaitRequest("list")
        b.close()
        try {
            b.uploadImage(imageFile(), UploadName.Jpg)
            fail("no error")
        } catch (e: SshError.Disconnected) {
            assertEquals(listOf(ItermBridge.COMMAND), c.commands.toList())
        }
    }

    @Test
    fun uploadWithoutConnectionThrowsDisconnected() = runBlocking {
        val b = ItermBridge(7L, { kotlinx.coroutines.awaitCancellation() }, scope)
        try {
            b.uploadImage(imageFile(), UploadName.Jpg)
            fail("no error")
        } catch (e: SshError.Disconnected) {
        }
        b.close()
    }

    @Test
    fun sendReachesTheHelperWhileAnUploadRuns() = runBlocking {
        val gate = CountDownLatch(1)
        val b = uploadBridge(uploadConn(answeringUpload(gate)))
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        awaitRequest("list")
        val upload = async { b.uploadImage(imageFile(), UploadName.Jpg) }
        delay(200)
        assertTrue(upload.isActive)
        assertTrue(withTimeout(5_000) { b.send("A", "hi") })
        assertEquals("hi", awaitRequest("send", "A").getString("text"))
        assertTrue(upload.isActive)
        gate.countDown()
        assertEquals(uploadPath, withTimeout(5_000) { upload.await() }.path)
        b.close()
    }

    // --- history ---------------------------------------------------------------------------------

    private suspend fun readyBridge(): ItermBridge = bridge().also {
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        awaitRequest("list")
    }

    private fun historyRequests() = requests().filter { it.getString("op") == "history" }

    @Test
    fun historyWritesTheRequestAndResolvesWithTheReplyForItsTab() = runBlocking {
        val b = readyBridge()
        val h = async { b.history("S1") }
        val req = awaitRequest("history", "S1")
        assertEquals(ItermBridge.HISTORY_LINES, req.getInt("lines"))
        assertEquals(1000, ItermBridge.HISTORY_LINES)
        remote("""{"op":"history","id":"S2","lines":[[{"t":"other"}]]}""") // not ours
        delay(100)
        assertTrue(h.isActive)
        remote("""{"op":"history","id":"S1","lines":[[{"t":"old"}],[{"t":"new","b":true}]]}""")
        val lines = withTimeout(5_000) { h.await() }!!
        assertEquals(listOf("old", "new"), lines.map { it[0].text })
        assertTrue(lines[1][0].bold)
        b.close()
    }

    @Test
    fun historyTimesOutWithNull() = runBlocking {
        val b = readyBridge()
        assertEquals(5_000L, ItermBridge.HISTORY_TIMEOUT_MS)
        val started = System.nanoTime()
        assertEquals(null, withTimeout(5_000) { b.history("S1", timeoutMs = 200) })
        assertTrue(System.nanoTime() - started >= 200_000_000)
        // The waiter is gone: a late reply is ignored and a new call works.
        remote("""{"op":"history","id":"S1","lines":[]}""")
        val again = async { b.history("S1") }
        withTimeout(5_000) { while (historyRequests().size < 2) delay(10) }
        remote("""{"op":"history","id":"S1","lines":[[{"t":"x"}]]}""")
        assertEquals("x", withTimeout(5_000) { again.await() }!![0][0].text)
        b.close()
    }

    @Test
    fun historyErrorsAndTabGoneForItsTabResolveNull() = runBlocking {
        val b = readyBridge()
        for ((n, line) in listOf(
            """{"op":"error","code":"no_such_tab","message":"no such tab","id":"S1"}""",
            """{"op":"error","code":"internal","message":"RuntimeError","id":"S1"}""",
            """{"op":"tab_gone","id":"S1"}""",
        ).withIndex()) {
            val h = async { b.history("S1") }
            withTimeout(5_000) { while (historyRequests().size < n + 1) delay(10) }
            remote("""{"op":"error","code":"no_such_tab","message":"no such tab","id":"S2"}""") // not ours
            delay(50)
            assertTrue(h.isActive)
            remote(line)
            assertEquals(null, withTimeout(5_000) { h.await() })
        }
        b.close()
    }

    @Test
    fun historyEndsNullWhenTheSessionEndsOrTheBridgeCloses() = runBlocking {
        val b = readyBridge()
        val h = async { b.history("S1") }
        awaitRequest("history", "S1")
        cmd.remoteExit(null)
        assertEquals(null, withTimeout(5_000) { h.await() })
        // After the end nothing is written and the answer is null at once.
        assertEquals(null, withTimeout(1_000) { b.history("S1") })

        val other = FakeCommandChannel()
        val b2 = ItermBridge(8L, { FakeConnection(FakeShellChannel(), command = other) }, scope)
        other.remote.write("{\"op\":\"hello\",\"version\":1,\"iterm\":\"3.7.4\"}\n".toByteArray()); other.remote.flush()
        withTimeout(5_000) { while (!String(other.sent, Charsets.UTF_8).contains("\"list\"")) delay(10) }
        val h2 = async { b2.history("S1") }
        withTimeout(5_000) { while (!String(other.sent, Charsets.UTF_8).contains("\"history\"")) delay(10) }
        b2.close()
        assertEquals(null, withTimeout(5_000) { h2.await() })
        runCatching { other.remote.close() }
        Unit
    }

    @Test
    fun aSecondHistoryCallWhileOneIsPendingReturnsNullWithoutWriting() = runBlocking {
        val b = readyBridge()
        val first = async { b.history("S1") }
        awaitRequest("history", "S1")
        assertEquals(null, withTimeout(1_000) { b.history("S1") })
        delay(100)
        assertEquals(1, historyRequests().size)
        // Another tab is independent.
        val otherTab = async { b.history("S2") }
        awaitRequest("history", "S2")
        remote("""{"op":"history","id":"S1","lines":[[{"t":"a"}]]}""")
        remote("""{"op":"history","id":"S2","lines":[[{"t":"b"}]]}""")
        assertEquals("a", withTimeout(5_000) { first.await() }!![0][0].text)
        assertEquals("b", withTimeout(5_000) { otherTab.await() }!![0][0].text)
        b.close()
    }

    @Test
    fun aCancelledHistoryCallLeavesNoWaiter() = runBlocking {
        val b = readyBridge()
        val h = async { b.history("S1") }
        awaitRequest("history", "S1")
        h.cancel()
        h.join()
        remote("""{"op":"history","id":"S1","lines":[[{"t":"late"}]]}""") // ignored
        val again = async { b.history("S1") }
        withTimeout(5_000) { while (historyRequests().size < 2) delay(10) }
        remote("""{"op":"history","id":"S1","lines":[[{"t":"fresh"}]]}""")
        assertEquals("fresh", withTimeout(5_000) { again.await() }!![0][0].text)
        b.close()
    }

    @Test
    fun historyBeforeTheChannelIsOpenIsNull() = runBlocking {
        val b = ItermBridge(1L, { kotlinx.coroutines.awaitCancellation() }, scope)
        assertEquals(null, withTimeout(1_000) { b.history("S1") })
        b.close()
    }

    @Test
    fun historyWaitingForTheWriteLockStillEndsAtTheDeadline() = runBlocking {
        // A write stuck on a full send buffer holds the write lock; history must not wait for it.
        val latch = CountDownLatch(1)
        val stuck = FakeCommandChannel(stuckWrites = latch)
        val b = ItermBridge(9L, { FakeConnection(FakeShellChannel(), command = stuck) }, scope)
        try {
            stuck.remote.write("{\"op\":\"hello\",\"version\":1,\"iterm\":\"3.7.4\"}\n".toByteArray()); stuck.remote.flush()
            assertTrue(stuck.writeStuck.await(5, TimeUnit.SECONDS)) // the list request holds the lock
            val started = System.nanoTime()
            assertEquals(null, withTimeout(3_000) { b.history("S1", timeoutMs = 300) })
            assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
        } finally {
            latch.countDown()
            b.close()
            runCatching { stuck.remote.close() }
        }
    }
}
