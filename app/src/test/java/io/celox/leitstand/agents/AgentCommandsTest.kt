package io.celox.leitstand.agents

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgentCommandsTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun byDefaultAgentsAskBeforeTheyAct() {
        val c = AgentCommands(ctx)
        assertFalse(c.unattended.value)
        assertEquals("claude", c.commandFor(Tool.Claude))
        assertEquals("codex", c.commandFor(Tool.Codex))
        assertEquals("agy", c.commandFor(Tool.Agy))
        assertEquals("", c.commandFor(Tool.Shell))
        Tool.entries.forEach { assertFalse(AgentCommands.skipsConfirmations(c.commandFor(it))) }
    }

    @Test fun withoutConfirmationsSwitchesTheDefaultsToTheVerifiedFullCommands() {
        AgentCommands(ctx).setUnattended(true)
        val c = AgentCommands(ctx) // the switch survives a new instance
        assertTrue(c.unattended.value)
        assertEquals("claude --dangerously-skip-permissions", c.commandFor(Tool.Claude))
        assertEquals("codex --dangerously-bypass-approvals-and-sandbox", c.commandFor(Tool.Codex))
        assertEquals("agy --mode=accept-edits --dangerously-skip-permissions", c.commandFor(Tool.Agy))
        c.setUnattended(false)
        assertEquals("claude", c.commands.value[Tool.Claude])
    }

    @Test fun aTypedCommandIsKeptWhateverTheSwitch() {
        val c = AgentCommands(ctx)
        c.set(Tool.Claude, "claude --model opus")
        c.setUnattended(true)
        assertEquals("claude --model opus", c.commandFor(Tool.Claude))
    }

    @Test fun theDefaultTypedOutStillFollowsTheSwitch() {
        val c = AgentCommands(ctx)
        c.set(Tool.Codex, "codex")
        c.setUnattended(true)
        assertEquals("codex --dangerously-bypass-approvals-and-sandbox", c.commandFor(Tool.Codex))
    }

    @Test fun commandsThatSkipConfirmationsAreRecognised() {
        AgentCommands.UNATTENDED.filterKeys { it != Tool.Shell }.values
            .forEach { assertTrue(it, AgentCommands.skipsConfirmations(it)) }
        assertTrue(AgentCommands.skipsConfirmations("codex --yolo"))
        assertTrue(AgentCommands.skipsConfirmations("codex  --full-auto"))
        assertTrue(AgentCommands.skipsConfirmations("claude --permission-mode bypassPermissions"))
        assertFalse(AgentCommands.skipsConfirmations("claude --model opus"))
        assertFalse(AgentCommands.skipsConfirmations("claude --append-system-prompt 'no yolo here'"))
    }

    @Test fun anEditedCommandIsKeptAndSurvivesANewInstance() {
        AgentCommands(ctx).set(Tool.Claude, "  claude --dangerously-skip-permissions --no-daemon ")
        val again = AgentCommands(ctx)
        assertEquals("claude --dangerously-skip-permissions --no-daemon", again.commandFor(Tool.Claude))
        assertEquals("claude --dangerously-skip-permissions --no-daemon", again.commands.value[Tool.Claude])
    }

    @Test fun blankFallsBackToTheDefaultAndResetRestoresIt() {
        val c = AgentCommands(ctx)
        c.set(Tool.Codex, "codex")
        c.set(Tool.Codex, "   ")
        assertEquals(AgentCommands.DEFAULTS[Tool.Codex], c.commandFor(Tool.Codex))
        c.set(Tool.Agy, "agy")
        c.reset(Tool.Agy)
        assertEquals(AgentCommands.DEFAULTS[Tool.Agy], AgentCommands(ctx).commandFor(Tool.Agy))
        assertEquals(AgentCommands.DEFAULTS[Tool.Agy], c.commands.value[Tool.Agy])
    }

    @Test fun controlCharactersAndOverlongCommandsAreNotStored() {
        val c = AgentCommands(ctx)
        c.set(Tool.Claude, "claude\n--x\trm\u202e")
        assertEquals("claude --x rm", c.commandFor(Tool.Claude))
        // Inner spacing is the user's (a quoted argument may need it).
        c.set(Tool.Claude, "  claude --append-system-prompt 'a  b'  ")
        assertEquals("claude --append-system-prompt 'a  b'", c.commandFor(Tool.Claude))
        c.set(Tool.Claude, "x".repeat(600))
        assertEquals(AgentCommands.MAX_LENGTH, c.commandFor(Tool.Claude).length)
    }
}
