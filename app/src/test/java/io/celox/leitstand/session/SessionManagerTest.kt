package io.celox.leitstand.session

import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.ImageUploader
import io.celox.leitstand.images.RemoteImages
import io.celox.leitstand.ssh.SshError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.time.LocalDateTime
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SessionManagerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = FakeSshClient()
    private val backends = FakeBackendFactory()
    private val uploadNow = LocalDateTime.of(2026, 12, 14, 18, 5, 9)
    private val manager = SessionManager(client, scope, backends, releaseOnMain = { it.run() },
        uploader = ImageUploader({ uploadNow }, Random(1)))
    private val host = HostEntity(id = 7, label = "mac", hostname = "mac.local", username = "alex", keyId = 1)

    @After fun tearDown() = scope.cancel()

    private fun open() = runBlocking { manager.open(host, testKeyPair()) { true } }

    private fun waitFor(timeoutMs: Long = 5_000, cond: () -> Boolean) = runBlocking {
        withTimeout(timeoutMs) { while (!cond()) kotlinx.coroutines.delay(10) }
    }

    @Test fun openAddsSession() {
        val s = open()
        assertEquals(listOf(s), manager.sessions.value)
        assertEquals(7L, s.hostId)
        assertEquals("mac", s.title)
        assertEquals(TerminalSession.State.Open, s.state.value)
        assertEquals(s, manager.get(s.id))
        assertEquals(null, client.connections.last().shellCommand)
    }

    @Test fun openWithTmuxRequestsTmuxAttachCommandWithFallback() {
        val s = runBlocking { manager.open(host, testKeyPair(), tmux = true) { true } }
        assertEquals(SessionManager.TMUX_COMMAND, client.connections.last().shellCommand)
        manager.close(s.id)
    }

    private fun awaitClosed(s: TerminalSession) =
        runBlocking { withTimeout(5_000) { s.state.first { it is TerminalSession.State.Closed } } } as TerminalSession.State.Closed

    @Test fun remoteCloseMarksClosedWithReason() {
        val s = open()
        client.lastShell.remoteFail("Broken pipe")
        val closed = awaitClosed(s)
        assertTrue(closed.error.toString(), closed.error is SshError.Disconnected)
        assertTrue((closed.error as SshError.Disconnected).reason.contains("Broken pipe"))
    }

    @Test fun cleanRemoteExitIsClosedWithoutError() {
        val s = open()
        client.lastShell.remoteClose()
        assertEquals(TerminalSession.State.Closed(null), awaitClosed(s))
    }

    @Test fun remoteCloseKeepsEmulatorUntilUserCloses() {
        val s = open()
        val backend = backends.created.last()
        client.lastShell.remoteClose()
        awaitClosed(s)
        Thread.sleep(100)
        assertFalse("emulator must keep the last screen", backend.isClosed)
        assertTrue(client.lastShell.isClosed || client.connections.last().isClosed)
        manager.close(s.id)
        assertTrue(backend.isClosed)
    }

    @Test fun closedSessionStaysListedUntilDismissed() {
        val s = open()
        client.lastShell.remoteClose()
        awaitClosed(s)
        assertEquals(listOf(s), manager.sessions.value)
        manager.close(s.id)
        assertTrue(manager.sessions.value.isEmpty())
    }

    @Test fun newConnectDismissesEndedSessionsOfThatHost() {
        val old = open()
        client.lastShell.remoteClose()
        awaitClosed(old)
        val other = runBlocking { manager.open(host.copy(id = 8), testKeyPair()) { true } }
        manager.closeEnded(host.id)
        assertEquals(listOf(other), manager.sessions.value)
    }

    @Test fun closeRemovesSession() {
        val s = open()
        val conn = client.connections.last()
        manager.close(s.id)
        assertTrue(manager.sessions.value.isEmpty())
        assertTrue(backends.created.last().isClosed)
        assertEquals(TerminalSession.State.Closed(null), s.state.value)
        // Channel and connection close on an IO thread (network writes), shortly after.
        waitFor { conn.shell.isClosed && conn.isClosed }
    }

    @Test fun closeHostClosesAllItsSessions() {
        val a = open()
        val b = open()
        val other = runBlocking { manager.open(host.copy(id = 8), testKeyPair()) { true } }
        manager.closeHost(host.id)
        assertEquals(listOf(other), manager.sessions.value)
        assertEquals(TerminalSession.State.Closed(null), a.state.value)
        assertEquals(TerminalSession.State.Closed(null), b.state.value)
        assertEquals(TerminalSession.State.Open, other.state.value)
    }

    @Test fun outputReachesTerminalAndKeyboardReachesShell() {
        val s = open()
        val shell = client.lastShell
        shell.remote.write("╭─ äß\r\n".toByteArray()); shell.remote.flush()
        waitFor { backends.created.last().fed.contentEquals("╭─ äß\r\n".toByteArray()) }

        backends.created.last().type("ls".toByteArray())
        s.write(byteArrayOf(0x0d))
        waitFor { shell.sent.size == 3 }
        assertArrayEquals("ls\r".toByteArray(), shell.sent)
    }

    @Test fun resizeSendsWindowChangeOnce() {
        val s = open()
        s.resize(100, 40)
        s.resize(100, 40)
        waitFor { client.lastShell.resizes.isNotEmpty() }
        Thread.sleep(100)
        assertEquals(listOf(100 to 40), client.lastShell.resizes.toList())
    }

    private fun imageFile() = File.createTempFile("img", ".jpg").also { it.deleteOnExit(); it.writeBytes(byteArrayOf(1, 2, 3, 4)) }

    @Test fun uploadOpensASecondCommandAndLeavesTheShellAlone() = runBlocking {
        val s = open()
        val c = client.connections.last()
        val name = RemoteImages.fileName(uploadNow, Random(1), UploadName.Jpg)
        val path = "/home/u/.leitstand/images/$name"
        c.command.onEndInput = { c.command.remote.write("$path\n4\n".toByteArray()); c.command.remoteExit(0) }
        val r = s.uploadImage(imageFile(), UploadName.Jpg)
        assertEquals(path, r.path)
        assertEquals(listOf(RemoteImages.command(name, 4)), c.commands.toList())
        assertEquals(0, c.shell.sent.size)
        assertEquals(TerminalSession.State.Open, s.state.value)
    }

    @Test fun uploadAfterCloseThrowsDisconnected() = runBlocking {
        val s = open()
        s.close()
        try {
            s.uploadImage(imageFile(), UploadName.Jpg)
            fail("no error")
        } catch (e: SshError.Disconnected) {
            assertTrue(client.connections.last().commands.isEmpty())
        }
    }
}
