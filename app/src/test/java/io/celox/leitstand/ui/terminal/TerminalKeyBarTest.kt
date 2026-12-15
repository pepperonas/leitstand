package io.celox.leitstand.ui.terminal

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeShellChannel
import io.celox.leitstand.session.TerminalSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalKeyBarTest {
    @get:Rule val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val shell = FakeShellChannel()
    private val backends = FakeBackendFactory()

    @After fun tearDown() {
        shell.close()
        scope.cancel()
    }

    private fun awaitSent(expected: ByteArray) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!shell.sent.contentEquals(expected) && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertArrayEquals("got ${shell.sent.toList()}", expected, shell.sent)
    }

    @Test fun ctrlLatchTransformsSoftKeyboardLetterAndUnlatches() {
        val session = TerminalSession("s1", 1L, "vps", shell, scope = scope, backendFactory = backends)
        compose.setContent {
            val ctrl by session.ctrlLatched.collectAsState()
            TerminalKeyBar(
                ctrlLatched = ctrl,
                onToggleCtrl = session::toggleCtrl,
                onKey = session::sendKey,
                onRawBytes = session::write,
            )
        }
        assertFalse(session.ctrlLatched.value)
        // Latch Ctrl, then type 'b' on the soft keyboard (tmux prefix = 0x02).
        compose.onNodeWithTag(TERMINAL_CTRL_TAG).performClick()
        assertTrue(session.ctrlLatched.value)
        backends.created.single().type("b".toByteArray())
        assertFalse("one-shot latch cleared after one key", session.ctrlLatched.value)
        // Subsequent 'd' goes out unmodified.
        backends.created.single().type("d".toByteArray())
        awaitSent(byteArrayOf(0x02, 'd'.code.toByte()))
    }

    @Test fun extraKeysAndModifiedArrowSendExpectedSequences() {
        val session = TerminalSession("s1", 1L, "vps", shell, scope = scope, backendFactory = backends)
        compose.setContent {
            val ctrl by session.ctrlLatched.collectAsState()
            TerminalKeyBar(
                ctrlLatched = ctrl,
                onToggleCtrl = session::toggleCtrl,
                onKey = session::sendKey,
                onRawBytes = session::write,
            )
        }
        compose.onNodeWithTag(terminalKeyTag(TerminalExtraKey.Esc)).performScrollTo().performClick()
        compose.onNodeWithTag(terminalKeyTag(TerminalExtraKey.Tab)).performScrollTo().performClick()
        compose.onNodeWithTag(TERMINAL_CTRL_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(terminalKeyTag(TerminalExtraKey.Right)).performScrollTo().performClick()
        awaitSent(("\u001b\t\u001b[1;5C").toByteArray(Charsets.US_ASCII))
        assertFalse(session.ctrlLatched.value)
    }
}
