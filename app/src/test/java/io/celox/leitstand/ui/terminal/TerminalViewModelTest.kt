package io.celox.leitstand.ui.terminal

import android.net.Uri
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.celox.leitstand.R
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.ImagePrepareError
import io.celox.leitstand.images.PendingShare
import io.celox.leitstand.images.PreparedAttachment
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.session.TerminalSession
import io.celox.leitstand.session.testKeyPair
import io.celox.leitstand.ssh.CommandChannel
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.Target
import io.celox.leitstand.ui.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class TerminalViewModelTest {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val host = HostEntity(id = 3, label = "mac", hostname = "mac", username = "m", keyId = 1)
    private val shell = FakeShellChannel()
    private val uploadQueue = ConcurrentLinkedQueue<() -> FakeCommandChannel>()
    private val inner = FakeConnection(shell, commandFactory = { (uploadQueue.poll() ?: { FakeCommandChannel() })() })
    /** When set, replaces [Connection.openCommand]: lets a test turn a cancellation into another exception. */
    @Volatile private var openHook: (suspend () -> Unit)? = null
    private val conn = object : Connection by inner {
        override suspend fun openCommand(command: String): CommandChannel {
            openHook?.invoke()
            return inner.openCommand(command)
        }
    }
    private val channels = CopyOnWriteArrayList<FakeCommandChannel>()
    private var prepareGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    private val manager = SessionManager(
        object : SshClient {
            override suspend fun connect(target: Target, onHostKey: suspend (HostKeyDecision) -> Boolean): Connection = conn
        },
        io, FakeBackendFactory(), releaseOnMain = { it.run() },
    )
    private val store = ViewModelStore()
    private val discarded = CopyOnWriteArrayList<String>()
    private val prepared = CopyOnWriteArrayList<String>()
    private val messages = CopyOnWriteArrayList<UiText>()
    private var uploadNo = 0

    @After fun tearDown() {
        store.clear()
        manager.sessions.value.forEach { manager.close(it.id) }
        main.cancel()
        io.cancel()
    }

    private fun pathOf(n: Int) = "/home/u/.leitstand/images/leitstand-20261214-180509-a${"%03d".format(n)}.jpg"

    private fun image(name: String) = PreparedAttachment(
        name, File.createTempFile("att", ".jpg").also { it.deleteOnExit(); it.writeBytes(byteArrayOf(1, 2, 3, 4)) }, UploadName.Jpg, 4, null,
    )

    private fun uris(vararg names: String) = names.map { Uri.parse("content://t/$it") }

    private fun answering(gate: CountDownLatch? = null): () -> FakeCommandChannel = {
        val path = pathOf(++uploadNo)
        FakeCommandChannel().also { ch ->
            channels += ch
            ch.onEndInput = { gate?.await(5, TimeUnit.SECONDS); ch.remote.write("$path\n4\n".toByteArray()); ch.remoteExit(0) }
        }
    }

    private fun failing(): () -> FakeCommandChannel = {
        FakeCommandChannel().also { ch -> ch.onEndInput = { ch.remoteExit(1) } }
    }

    private fun session(): TerminalSession = runBlocking { manager.open(host, testKeyPair()) { true } }

    private var share: PendingShare? = null

    private fun vm(s: TerminalSession): TerminalViewModel {
        val v = ViewModelProvider.create(store, viewModelFactory {
            initializer {
                TerminalViewModel(
                    SavedStateHandle(mapOf("sessionId" to s.id)), manager,
                    prepare = { u ->
                        val name = u.lastPathSegment!!
                        if (name.startsWith("bad")) throw ImagePrepareError.NotAnImage()
                        prepared += name
                        if (name == "b") prepareGate?.await()
                        image(name)
                    },
                    discard = { discarded += it.id; it.file.delete() },
                    pendingShare = share,
                )
            }
        })[TerminalViewModel::class.java]
        main.launch { v.messages.collect { messages += it } }
        return v
    }

    private fun idleUntil(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!cond()) {
            if (System.currentTimeMillis() > until) fail("timed out waiting for $what")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            Thread.sleep(2)
        }
    }

    /** The send is over: nothing uploading and every prepared file discarded. */
    private fun settled(v: TerminalViewModel, files: Int) =
        idleUntil("settled") { v.upload.value == null && discarded.size == files }

    private fun typed() = String(shell.sent)

    @Test fun twoImagesTypeTheirPathsWithoutEnter() {
        val v = vm(session())
        uploadQueue += answering(); uploadQueue += answering()
        v.attachImages(uris("a", "b"))
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 2)
        assertEquals("${pathOf(1)} ${pathOf(2)} ", typed())
        assertTrue(messages.isEmpty())
    }

    @Test fun bracketedWhenTheProgramEnabledMode2004() {
        val s = session()
        val v = vm(s)
        shell.remote.write("\u001B[?20".toByteArray()); shell.remote.flush()
        shell.remote.write("04h".toByteArray()); shell.remote.flush()
        idleUntil("mode on") { s.bracketedPaste }
        uploadQueue += answering(); uploadQueue += answering()
        v.attachImages(uris("a", "b"))
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 2)
        assertEquals("\u001B[200~${pathOf(1)}\u001B[201~\u001B[200~${pathOf(2)}\u001B[201~ ", typed())
    }

    @Test fun typedAgainOnceTheProgramSwitchedItOff() {
        val s = session()
        val v = vm(s)
        shell.remote.write("\u001B[?2004h".toByteArray()); shell.remote.flush()
        idleUntil("mode on") { s.bracketedPaste }
        shell.remote.write("\u001B[?2004l".toByteArray()); shell.remote.flush()
        idleUntil("mode off") { !s.bracketedPaste }
        uploadQueue += answering()
        v.attachImages(uris("a"))
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 1)
        assertEquals("${pathOf(1)} ", typed())
    }

    @Test fun aFailedUploadTypesNothingAndSaysSoOnce() {
        val v = vm(session())
        uploadQueue += answering(); uploadQueue += failing()
        v.attachImages(uris("a", "b"))
        settled(v, 2)
        assertEquals("", typed())
        assertEquals(listOf(R.string.image_upload_failed_remote), messages.map { it.id })
    }

    @Test fun cancelTypesNothingAndStaysSilent() {
        val v = vm(session())
        val gate = CountDownLatch(1)
        uploadQueue += answering(gate)
        v.attachImages(uris("a"))
        idleUntil("uploading") { v.upload.value != null }
        v.cancelUpload()
        settled(v, 1)
        gate.countDown()
        assertEquals("", typed())
        assertTrue(messages.isEmpty())
    }

    @Test fun aClosedSessionGivesAMessageAndUploadsNothing() {
        val s = session()
        val v = vm(s)
        shell.remoteClose()
        idleUntil("closed") { s.state.value is TerminalSession.State.Closed }
        v.attachImages(uris("a"))
        idleUntil("message") { messages.isNotEmpty() }
        assertEquals(listOf(R.string.image_upload_failed_connection), messages.map { it.id })
        assertTrue(prepared.isEmpty())
        assertTrue(inner.commands.isEmpty())
        assertEquals("", typed())
    }

    @Test fun morePickedThanTheLimitKeepTheFirstTen() {
        val v = vm(session())
        repeat(10) { uploadQueue += answering() }
        v.attachImages(uris(*Array(12) { "i$it" }))
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 10)
        assertEquals((0 until 10).map { "i$it" }, prepared.toList())
        assertEquals(10, typed().trim().split(" ").size)
        assertEquals(listOf(R.string.image_limit_reached), messages.map { it.id })
    }

    @Test fun anUnreadableImageIsReportedAndTheRestStillGoes() {
        val v = vm(session())
        uploadQueue += answering()
        v.attachImages(uris("bad1", "b"))
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 1)
        assertEquals("${pathOf(1)} ", typed())
        assertEquals(listOf(R.string.image_rejected_not_image), messages.map { it.id })
    }

    @Test fun clearingTheViewModelMidUploadTypesNothingAndDiscards() {
        val v = vm(session())
        val gate = CountDownLatch(1)
        uploadQueue += answering(gate)
        v.attachImages(uris("a"))
        idleUntil("uploading") { v.upload.value != null }
        store.clear()
        idleUntil("discarded") { discarded.size == 1 }
        gate.countDown()
        // The upload channel is closed by the cancelled uploader once the remote side moved on.
        idleUntil("upload channel finished") { channels.single().isClosed }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("", typed())
    }

    @Test fun sharedImagesAreUploadedTypedAndDiscarded() {
        val v = vm(session())
        uploadQueue += answering()
        v.attachPrepared(listOf(image("s1")))
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 1)
        assertEquals("${pathOf(1)} ", typed())
    }

    @Test fun sharedImagesIntoAClosedSessionAreDiscarded() {
        val s = session()
        val v = vm(s)
        shell.remoteClose()
        idleUntil("closed") { s.state.value is TerminalSession.State.Closed }
        v.attachPrepared(listOf(image("s1")))
        settled(v, 1)
        assertEquals(1, messages.size)
        assertEquals("", typed())
    }

    private fun pendingShare(vararg names: String) = PendingShare(
        prepare = { image(it.lastPathSegment!!) },
        discardImage = { discarded += it.id; it.file.delete() },
        scope = main,
    ).also { it.offer(uris(*names)); share = it }

    @Test fun aPendingShareIsUploadedByTheSessionOpenedNextAndOnlyOnce() {
        val sh = pendingShare("s1")
        uploadQueue += answering()
        val v = vm(session())
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 1)
        assertEquals("${pathOf(1)} ", typed())
        assertTrue(sh.images.value.isEmpty())
        // A second screen finds nothing left.
        store.clear()
        val again = vm(session())
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(null, again.upload.value)
        assertEquals(1, inner.commands.size)
    }

    @Test fun aPendingShareStaysPendingForAClosedSession() {
        val sh = pendingShare("s1")
        val s = session()
        shell.remoteClose()
        idleUntil("closed") { s.state.value is TerminalSession.State.Closed }
        vm(s)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("s1"), sh.images.value.map { it.id })
        assertTrue(discarded.isEmpty())
        assertEquals("", typed())
    }

    @Test fun takeShareAttachesAShareThatArrivedWhileTheScreenWasOpen() {
        val sh = pendingShare()
        val v = vm(session())
        sh.offer(uris("s1"))
        uploadQueue += answering()
        v.takeShare()
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 1)
        assertEquals("${pathOf(1)} ", typed())
        assertTrue(sh.images.value.isEmpty())
    }

    @Test fun takeShareLeavesTheShareWhenTheSessionIsClosedAndSaysWhy() {
        val sh = pendingShare()
        val s = session()
        val v = vm(s)
        shell.remoteClose()
        idleUntil("closed") { s.state.value is TerminalSession.State.Closed }
        sh.offer(uris("s1"))
        v.takeShare()
        idleUntil("message") { messages.isNotEmpty() }
        assertEquals(listOf(R.string.image_upload_failed_connection), messages.map { it.id })
        assertEquals(listOf("s1"), sh.images.value.map { it.id })
        assertTrue(discarded.isEmpty())
    }

    @Test fun takeShareLeavesTheShareWhileABatchIsInFlight() {
        val sh = pendingShare()
        val v = vm(session())
        val gate = gateOnB()
        v.attachImages(uris("a", "b"))
        idleUntil("preparing b") { prepared.contains("b") }
        sh.offer(uris("s1"))
        v.takeShare()
        assertEquals(listOf(R.string.attachment_preparing), messages.map { it.id })
        assertEquals(listOf("s1"), sh.images.value.map { it.id })
        v.cancelUpload()
        gate.complete(Unit)
    }

    @Test fun shareArrivedReportsASharePostedWhileOpen() {
        val sh = pendingShare()
        val v = vm(session())
        val got = mutableListOf<Int>()
        main.launch { v.shareArrived.collect { got += it } }
        sh.offer(uris("s1", "s2"))
        idleUntil("arrived") { got.isNotEmpty() }
        assertEquals(listOf(2), got)
    }

    @Test fun progressIsReportedWhileUploading() {
        val v = vm(session())
        val gate = CountDownLatch(1)
        uploadQueue += answering(gate)
        v.attachImages(uris("a"))
        idleUntil("progress") { v.upload.value != null }
        val p = v.upload.value!!
        assertEquals(1, p.index); assertEquals(1, p.count)
        gate.countDown()
        settled(v, 1)
        assertNull(v.upload.value)
        assertNotNull(typed().takeIf { it.isNotEmpty() })
        assertFalse(typed().contains('\r'))
    }

    private fun gateOnB() = kotlinx.coroutines.CompletableDeferred<Unit>().also { prepareGate = it }

    @Test fun cancelWhilePreparingUploadsNothingAndDiscards() {
        val v = vm(session())
        gateOnB()
        v.attachImages(uris("a", "b"))
        idleUntil("preparing b") { prepared.size == 2 }
        assertTrue(v.preparing.value)
        v.cancelUpload()
        idleUntil("batch over") { !v.preparing.value && discarded.size == 1 }
        assertTrue(inner.commands.isEmpty())
        assertEquals("", typed())
        assertTrue(messages.isEmpty())
    }

    @Test fun aSecondPickWhilePreparingIsRefused() {
        val v = vm(session())
        val gate = gateOnB()
        uploadQueue += answering(); uploadQueue += answering()
        v.attachImages(uris("a", "b"))
        idleUntil("preparing b") { prepared.size == 2 }
        v.attachImages(uris("c"))
        gate.complete(Unit)
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 2)
        assertEquals(listOf("a", "b"), prepared.toList())
        assertEquals("${pathOf(1)} ${pathOf(2)} ", typed())
    }

    @Test fun aSecondPickWhileUploadingIsRefusedAndItsImagesDiscarded() {
        val v = vm(session())
        val gate = CountDownLatch(1)
        uploadQueue += answering(gate)
        v.attachImages(uris("a"))
        idleUntil("uploading") { v.upload.value != null }
        v.attachPrepared(listOf(image("s1")))
        assertEquals(1, discarded.count { it == "s1" })
        v.attachImages(uris("c"))
        assertEquals(listOf("a"), prepared.toList())
        gate.countDown()
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 2)
        assertEquals("${pathOf(1)} ", typed())
    }

    @Test fun preparingIsTrueOnlyUntilTheUploadStarts() {
        val v = vm(session())
        assertFalse(v.preparing.value)
        val gate = gateOnB()
        val up = CountDownLatch(1)
        uploadQueue += answering(up); uploadQueue += answering()
        v.attachImages(uris("a", "b"))
        idleUntil("preparing") { v.preparing.value }
        gate.complete(Unit)
        idleUntil("uploading") { v.upload.value != null }
        assertFalse(v.preparing.value)
        up.countDown()
        settled(v, 2)
        assertFalse(v.preparing.value)
    }

    @Test fun preparingEndsWhenEveryImageIsRejected() {
        val v = vm(session())
        v.attachImages(uris("bad1"))
        idleUntil("message") { messages.isNotEmpty() }
        assertFalse(v.preparing.value)
    }

    @Test fun preparingEndsOnAClosedSession() {
        val s = session()
        val v = vm(s)
        shell.remoteClose()
        idleUntil("closed") { s.state.value is TerminalSession.State.Closed }
        v.attachImages(uris("a"))
        idleUntil("message") { messages.isNotEmpty() }
        assertFalse(v.preparing.value)
    }

    @Test fun aFailureReplacesTheLimitNoteOfItsBatch() {
        val v = vm(session())
        uploadQueue += failing()
        v.attachImages(uris(*Array(12) { "i$it" }))
        settled(v, 10)
        assertEquals(listOf(R.string.image_upload_failed_remote), messages.map { it.id })
    }

    @Test fun aSuccessfulBatchStillReportsTheLimit() {
        val v = vm(session())
        repeat(10) { uploadQueue += answering() }
        v.attachImages(uris(*Array(11) { "i$it" }))
        idleUntil("typed") { shell.sent.isNotEmpty() }
        settled(v, 10)
        assertEquals(listOf(R.string.image_limit_reached), messages.map { it.id })
    }

    @Test fun aFailureReplacesARejectionNote() {
        val v = vm(session())
        uploadQueue += failing()
        v.attachImages(uris("bad1", "b"))
        settled(v, 1)
        assertEquals(listOf(R.string.image_upload_failed_remote), messages.map { it.id })
    }

    @Test fun aCancelThatSurfacesAsAnotherExceptionStaysSilent() {
        val v = vm(session())
        openHook = {
            try { kotlinx.coroutines.awaitCancellation() } catch (e: kotlinx.coroutines.CancellationException) {
                throw java.io.IOException("channel torn down")
            }
        }
        v.attachImages(uris("a"))
        idleUntil("uploading") { v.upload.value != null }
        v.cancelUpload()
        settled(v, 1)
        Thread.sleep(50)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(messages.isEmpty())
        assertEquals("", typed())
    }

    @Test fun aSessionClosedAfterTheLastUploadTypesNothingAndSaysSo() {
        val s = session()
        val v = vm(s)
        uploadQueue += {
            FakeCommandChannel().also { ch ->
                channels += ch
                ch.onEndInput = {
                    shell.remoteClose()
                    val until = System.currentTimeMillis() + 5_000
                    while (s.state.value !is TerminalSession.State.Closed && System.currentTimeMillis() < until) Thread.sleep(2)
                    ch.remote.write("${pathOf(1)}\n4\n".toByteArray()); ch.remoteExit(0)
                }
            }
        }
        v.attachImages(uris("a"))
        settled(v, 1)
        assertEquals("", typed())
        assertEquals(listOf(R.string.image_upload_failed_connection), messages.map { it.id })
    }
}
