package io.celox.leitstand.iterm

import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** `dirs` / `launch`: request and reply matched by `req`, caps from `hello`. */
@RunWith(RobolectricTestRunner::class)
class ItermBridgeLaunchTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cmd = FakeCommandChannel()
    private val conn = FakeConnection(FakeShellChannel(), command = cmd)

    @After fun tearDown() { runCatching { cmd.remote.close() }; scope.cancel() }

    private fun bridge() = ItermBridge(7L, { conn }, scope)

    private fun remote(line: String) { cmd.remote.write((line + "\n").toByteArray(Charsets.UTF_8)); cmd.remote.flush() }

    private fun requests(): List<JSONObject> =
        String(cmd.sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }

    private suspend fun awaitRequests(op: String, n: Int = 1): List<JSONObject> = withTimeout(5_000) {
        while (true) {
            val got = requests().filter { it.getString("op") == op }
            if (got.size >= n) return@withTimeout got
            delay(10)
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private suspend fun ready(b: ItermBridge, caps: String = ""","caps":["dirs","launch"]""") {
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"$caps}""")
        awaitRequests("list")
        remote("""{"op":"tabs","tabs":[]}""")
        withTimeout(5_000) { b.state.first { it is BridgeState.Ready } }
    }

    @Test fun capsComeFromHello() = runBlocking {
        val b = bridge()
        assertEquals(emptySet<String>(), b.caps.value)
        ready(b)
        assertEquals(setOf("dirs", "launch"), b.caps.value)
        b.close()
    }

    @Test fun overlappingRequestsGetTheirOwnReplies() = runBlocking {
        val b = bridge()
        ready(b)
        val l1 = async { b.launch("/Users/m/a", "claude") }
        val d = async { b.dirs("~") }
        val l2 = async { b.launch("/Users/m/b", "codex") }
        val launches = awaitRequests("launch", 2)
        val dirsReq = awaitRequests("dirs").single()
        val r1 = launches.single { it.getString("cwd") == "/Users/m/a" }.getString("req")
        val r2 = launches.single { it.getString("cwd") == "/Users/m/b" }.getString("req")
        assertEquals(3, setOf(r1, r2, dirsReq.getString("req")).size)
        // Answered out of order.
        remote("""{"op":"launched","req":"$r2","id":"T2"}""")
        remote("""{"op":"dirs","req":"${dirsReq.getString("req")}","base":"/Users/m","dirs":[{"name":"a","path":"/Users/m/a"}]}""")
        remote("""{"op":"error","code":"no_such_dir","message":"no such folder","req":"$r1"}""")
        assertEquals(LaunchResult.Ok("T2"), withTimeout(5_000) { l2.await() })
        assertEquals(DirsResult.Ok("/Users/m", listOf(DirEntry("a", "/Users/m/a"))), withTimeout(5_000) { d.await() })
        assertEquals(LaunchResult.Failed("no_such_dir"), withTimeout(5_000) { l1.await() })
        b.close()
    }

    @Test fun aReplyWithAnUnknownReqIsIgnoredAndTheCallTimesOut() = runBlocking {
        val b = bridge()
        ready(b)
        val l = async { b.launch("/Users/m/a", "claude", timeoutMs = 300, graceMs = 300) }
        awaitRequests("launch")
        remote("""{"op":"launched","req":"nope","id":"T9"}""")
        val r = withTimeout(5_000) { l.await() }
        assertTrue(r is LaunchResult.Timeout)
        // Nothing within the grace period either: the late id resolves to null.
        assertEquals(null, withTimeout(5_000) { (r as LaunchResult.Timeout).lateTabId.await() })
        // A reply after the grace period changes nothing and does not crash.
        val req = requests().single { it.getString("op") == "launch" }.getString("req")
        remote("""{"op":"launched","req":"$req","id":"T1"}""")
        val d = async { b.dirs("~", timeoutMs = 400) }
        awaitRequests("dirs")
        assertEquals(DirsResult.Timeout, withTimeout(5_000) { d.await() })
        b.close()
    }

    @Test fun aLateLaunchedReplyWithinTheGracePeriodStillGivesTheTab() = runBlocking {
        val b = bridge()
        ready(b)
        val l = async { b.launch("/Users/m/a", "claude", timeoutMs = 200, graceMs = 10_000) }
        val req = awaitRequests("launch").single().getString("req")
        val r = withTimeout(5_000) { l.await() } as LaunchResult.Timeout
        remote("""{"op":"launched","req":"$req","id":"T5"}""")
        assertEquals("T5", withTimeout(5_000) { r.lateTabId.await() })
        b.close()
    }

    @Test fun aLateErrorOrTheBridgeEndingResolvesTheLateIdToNull() = runBlocking {
        val b = bridge()
        ready(b)
        val l1 = async { b.launch("/Users/m/a", "claude", timeoutMs = 200, graceMs = 10_000) }
        val req1 = awaitRequests("launch").single().getString("req")
        val r1 = withTimeout(5_000) { l1.await() } as LaunchResult.Timeout
        remote("""{"op":"error","code":"internal","message":"RuntimeError","req":"$req1"}""")
        assertEquals(null, withTimeout(5_000) { r1.lateTabId.await() })
        val l2 = async { b.launch("/Users/m/b", "claude", timeoutMs = 200, graceMs = 10_000) }
        awaitRequests("launch", 2)
        val r2 = withTimeout(5_000) { l2.await() } as LaunchResult.Timeout
        b.close()
        assertEquals(null, withTimeout(5_000) { r2.lateTabId.await() })
    }

    @Test fun dirsSaysWhenTheListWasCut() = runBlocking {
        val b = bridge()
        ready(b)
        val d = async { b.dirs("~") }
        val req = awaitRequests("dirs").single().getString("req")
        remote("""{"op":"dirs","req":"$req","base":"/Users/m","dirs":[],"truncated":true}""")
        assertEquals(DirsResult.Ok("/Users/m", emptyList(), truncated = true), withTimeout(5_000) { d.await() })
        b.close()
    }

    @Test fun anOldHelperWithoutCapsIsNeverAsked() = runBlocking {
        val b = bridge()
        ready(b, caps = "")
        assertEquals(LaunchResult.HelperTooOld, b.launch("/Users/m/a", "claude"))
        assertEquals(DirsResult.HelperTooOld, b.dirs("~"))
        delay(100)
        assertTrue(requests().none { it.getString("op") in setOf("launch", "dirs") })
        b.close()
    }

    @Test fun beforeHelloNothingIsSent() = runBlocking {
        val b = bridge()
        assertEquals(LaunchResult.Failed(ItermBridge.CODE_UNAVAILABLE), b.launch("/x", "claude"))
        assertTrue(requests().none { it.getString("op") == "launch" })
        b.close()
    }

    @Test fun aBridgeThatEndsMidRequestAnswersUnavailable() = runBlocking {
        val b = bridge()
        ready(b)
        val l = async { b.launch("/Users/m/a", "claude") }
        awaitRequests("launch")
        cmd.remoteExit(null) // connection lost
        assertEquals(LaunchResult.Failed(ItermBridge.CODE_UNAVAILABLE), withTimeout(5_000) { l.await() })
        // A new bridge (the UI's reconnect) starts clean.
        assertEquals(LaunchResult.Failed(ItermBridge.CODE_UNAVAILABLE), b.launch("/Users/m/a", "claude"))
        Unit
    }

    @Test fun closeAnswersPendingRequests() = runBlocking {
        val b = bridge()
        ready(b)
        val d = async { b.dirs("~") }
        awaitRequests("dirs")
        b.close()
        assertEquals(DirsResult.Failed(ItermBridge.CODE_UNAVAILABLE), withTimeout(5_000) { d.await() })
    }

    @Test fun anInternalErrorWithReqFailsOnlyThatRequest() = runBlocking {
        val b = bridge()
        ready(b)
        val l = async { b.launch("/Users/m/a", "claude") }
        val req = awaitRequests("launch").single().getString("req")
        remote("""{"op":"error","code":"internal","message":"RuntimeError","req":"$req"}""")
        assertEquals(LaunchResult.Failed("internal"), withTimeout(5_000) { l.await() })
        assertNotEquals(BridgeState.Connecting, b.state.value)
        assertTrue(b.state.value is BridgeState.Ready)
        b.close()
    }
}
