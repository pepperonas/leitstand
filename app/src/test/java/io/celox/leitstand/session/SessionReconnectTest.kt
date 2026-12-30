package io.celox.leitstand.session

import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.SshError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A shell whose connection broke comes back by itself, in the same session and terminal. */
class SessionReconnectTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = FakeSshClient()
    private val backends = FakeBackendFactory()
    private val host = HostEntity(id = 7, label = "mac", hostname = "mac.local", username = "alex", keyId = 1)

    private fun manager(retry: RetryPlan = RetryPlan(listOf(1L), giveUpMs = 60_000)) =
        SessionManager(client, scope, backends, releaseOnMain = { it.run() }, keyOf = { testKeyPair() }, retry = retry)

    @After fun tearDown() = scope.cancel()

    private fun SessionManager.start(tmux: Boolean = false) = runBlocking { open(host, testKeyPair(), tmux) { true } }

    private fun waitFor(cond: () -> Boolean) = runBlocking { withTimeout(5_000) { while (!cond()) delay(5) } }

    private fun waitOpen(s: TerminalSession, connections: Int) =
        waitFor { client.connections.size == connections && s.state.value == TerminalSession.State.Open }

    private fun waitClosed(s: TerminalSession): TerminalSession.State.Closed {
        waitFor { s.state.value is TerminalSession.State.Closed }
        return s.state.value as TerminalSession.State.Closed
    }

    @Test fun brokenConnectionReturnsInTheSameSessionAndTerminal() {
        val m = manager()
        val s = m.start(tmux = true)
        client.lastShell.remoteFail("Software caused connection abort")
        waitOpen(s, 2)
        assertSame(s, m.sessions.value.single())
        assertEquals("one terminal for both connections", 1, backends.created.size)
        assertEquals(SessionManager.TMUX_COMMAND, client.connections.last().shellCommand)
        waitFor { client.connections.first().isClosed }

        client.lastShell.remote.write("back".toByteArray()); client.lastShell.remote.flush()
        waitFor { String(backends.created.single().fed).endsWith("back") }
        s.write("ls\r".toByteArray())
        waitFor { String(client.lastShell.sent) == "ls\r" }
    }

    @Test fun theOldProgramsScreenModesAreSwitchedOffForTheNewShell() {
        val s = manager().start()
        client.lastShell.remote.write("\u001b[?2004h".toByteArray()); client.lastShell.remote.flush()
        waitFor { s.bracketedPaste }
        client.lastShell.remoteFail("reset")
        waitOpen(s, 2)
        waitFor { !s.bracketedPaste }
    }

    @Test fun keepsTryingWhileTheComputerCannotBeReached() {
        val s = manager().start()
        client.failures += listOf(SshError.Unreachable("mac"), SshError.Timeout(), SshError.Disconnected("again"))
        client.lastShell.remoteFail("abort")
        waitOpen(s, 2)
        assertEquals(5, client.attempts.get())
    }

    @Test fun whatIsTypedWhileAwayIsNotSentLater() {
        val s = manager().start()
        val gate = CompletableDeferred<Unit>()
        client.gate = gate
        client.lastShell.remoteFail("abort")
        waitFor { s.state.value == TerminalSession.State.Connecting }
        s.write("rm -rf x\r".toByteArray())
        assertNull(s.activeConnection())
        gate.complete(Unit)
        waitOpen(s, 2)
        s.write("a".toByteArray())
        waitFor { client.lastShell.sent.isNotEmpty() }
        assertEquals("a", String(client.lastShell.sent))
    }

    @Test fun theNewShellHasTheSizeOfTheScreenNow() {
        val s = manager().start()
        val gate = CompletableDeferred<Unit>()
        client.gate = gate
        client.lastShell.remoteFail("abort")
        waitFor { client.attempts.get() == 2 }
        s.resize(50, 70)
        gate.complete(Unit)
        waitOpen(s, 2)
        waitFor { client.lastShell.resizes.lastOrNull() == 50 to 70 }
        client.gate = null
        client.lastShell.remoteFail("abort")
        waitOpen(s, 3)
        assertEquals(50 to 70, client.connections.last().shellSize)
    }

    @Test fun anEndedShellStaysEnded() {
        val s = manager().start()
        client.lastShell.remoteClose()
        assertNull(waitClosed(s).error)
        Thread.sleep(100)
        assertEquals(1, client.attempts.get())
    }

    @Test fun refusedKeyEndsTheAttempts() {
        val s = manager().start()
        client.failures += SshError.AuthFailed()
        client.lastShell.remoteFail("abort")
        assertTrue(waitClosed(s).error is SshError.AuthFailed)
        assertEquals(2, client.attempts.get())
    }

    @Test fun anotherHostKeyIsNeverAcceptedByItself() {
        val s = manager().start()
        client.decision = HostKeyDecision.Unknown("ssh-ed25519", "SHA256:other")
        client.lastShell.remoteFail("abort")
        assertTrue(waitClosed(s).error is SshError.HostKeyRejected)
        assertEquals(1, client.connections.size)
    }

    @Test fun givesUpAfterAWhileAndCanBeAskedAgain() {
        val s = manager(RetryPlan(listOf(5L), giveUpMs = 0)).start()
        client.failures += SshError.Unreachable("mac")
        client.lastShell.remoteFail("abort")
        assertTrue(waitClosed(s).error is SshError.Unreachable)
        assertTrue(s.canReconnect)
        s.reconnect()
        waitOpen(s, 2)
    }

    @Test fun aChangedNetworkRevivesASessionThatGaveUpButNotARefusedOne() {
        val m = manager(RetryPlan(listOf(1L), giveUpMs = 0))
        val s = m.start()
        client.failures += SshError.Unreachable("mac")
        client.lastShell.remoteFail("abort")
        waitClosed(s)
        m.retryNow()
        waitOpen(s, 2)
        client.failures += SshError.AuthFailed()
        client.lastShell.remoteFail("abort")
        waitClosed(s)
        val before = client.attempts.get()
        m.retryNow()
        Thread.sleep(100)
        assertEquals(before, client.attempts.get())
    }

    @Test fun aChangedNetworkEndsTheWait() {
        val m = manager(RetryPlan(listOf(1L, 60_000L), giveUpMs = 600_000))
        val s = m.start()
        client.failures += SshError.Unreachable("mac")
        client.lastShell.remoteFail("abort")
        waitFor { client.attempts.get() == 2 }
        m.retryNow()
        waitOpen(s, 2)
    }

    @Test fun closingWhileAwayEndsItAndLeavesNoConnection() {
        val m = manager()
        val s = m.start()
        val gate = CompletableDeferred<Unit>()
        client.gate = gate
        client.lastShell.remoteFail("abort")
        waitFor { client.attempts.get() == 2 }
        m.close(s.id)
        assertTrue(backends.created.single().isClosed)
        gate.complete(Unit)
        waitFor { client.connections.size == 2 && client.connections.last().isClosed && client.lastShell.isClosed }
        assertEquals(TerminalSession.State.Closed(null), s.state.value)
        assertFalse(s.canReconnect)
    }

    @Test fun aConnectionThatKeepsBreakingAtOnceIsRetriedMoreSlowly() {
        val s = manager(RetryPlan(listOf(1L, 60_000L), giveUpMs = 600_000)).start()
        client.lastShell.remoteFail("abort")
        waitOpen(s, 2)
        client.lastShell.remoteFail("abort")
        waitFor { s.state.value == TerminalSession.State.Connecting }
        Thread.sleep(150)
        assertEquals("the second wait is the long one", 2, client.attempts.get())
    }
}
