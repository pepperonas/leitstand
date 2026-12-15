package io.celox.leitstand.session

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ui.terminal.TerminalHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * Threading of closing a session, with the real main looper (Robolectric: the test thread is the
 * main thread, as for a tap on „Trennen“) and the manager's default main-thread release.
 */
@RunWith(AndroidJUnit4::class)
class SessionReleaseTest {
    @get:Rule val compose = createComposeRule()

    // Like AppContainer.processScope.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = FakeSshClient()
    private val backends = FakeBackendFactory()
    private val manager = SessionManager(client, scope, backends)
    private val host = HostEntity(id = 1, label = "h", hostname = "h", username = "u", keyId = 1)
    private val main: Thread = Looper.getMainLooper().thread

    @After fun tearDown() = scope.cancel()

    private fun open() = runBlocking { manager.open(host, testKeyPair()) { true } }

    /** Polls without idling the main looper: the closes must happen on another thread. */
    private fun waitFor(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!cond()) {
            if (System.currentTimeMillis() > until) fail("timed out waiting for $what")
            Thread.sleep(10)
        }
    }

    @Test fun closeNeverRunsOnMainLooper() {
        assertSame("test runs on the main thread", main, Thread.currentThread())
        val s = open()
        val conn = client.connections.last()

        manager.close(s.id)
        // The UI changes at once …
        assertTrue(manager.sessions.value.isEmpty())
        assertEquals(TerminalSession.State.Closed(null), s.state.value)
        // … the network part (CHANNEL_CLOSE / DISCONNECT) runs on an IO thread.
        waitFor("channel and connection closed") { conn.shell.isClosed && conn.isClosed }
        assertNotSame(main, conn.shell.closedOnThread)
        assertNotSame(main, conn.closedOnThread)
    }

    @Test fun remoteCloseClosesConnectionOffMain() {
        val s = open()
        val conn = client.connections.last()
        conn.shell.remoteFail("Broken pipe")
        waitFor("connection closed") { conn.isClosed }
        assertTrue(s.state.value is TerminalSession.State.Closed)
        assertNotSame(main, conn.closedOnThread)
    }

    @Test fun openFailureClosesConnectionOffMain() {
        client.failOpenShell = true
        try {
            open()
            fail("open must fail")
        } catch (e: SshError) {
            // expected
        }
        val conn = client.connections.last()
        assertTrue("closed before open() returns", conn.isClosed)
        assertNotNull(conn.closedOnThread)
        assertNotSame(main, conn.closedOnThread)
        assertTrue(manager.sessions.value.isEmpty())
    }

    @Test fun emulatorReleasedImmediatelyWhenNoScreenHolds() {
        val s = open()
        val backend = backends.created.last()
        manager.close(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(backend.isClosed)
        assertSame(main, backend.closedOnThread)
    }

    @Test fun emulatorReleasedOnlyAfterScreenDisposed() {
        val s = open()
        val backend = backends.created.last()
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) TerminalHost(s) }
        compose.waitForIdle()

        manager.close(s.id)
        compose.waitForIdle()
        assertFalse("the screen still renders the emulator", backend.isClosed)

        shown = false
        compose.waitForIdle()
        assertTrue(backend.isClosed)
        assertSame(main, backend.closedOnThread)
    }

    @Test fun screenLeavingWithoutCloseKeepsEmulator() {
        val s = open()
        val backend = backends.created.last()
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) TerminalHost(s) }
        compose.waitForIdle()
        shown = false
        compose.waitForIdle()
        assertFalse("back to the host list: the session lives on", backend.isClosed)
        manager.close(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(backend.isClosed)
    }
}
