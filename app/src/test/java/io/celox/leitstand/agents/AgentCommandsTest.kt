package io.celox.leitstand.agents

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.Tool
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgentCommandsTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun defaultsAreTheVerifiedFullCommands() {
        val c = AgentCommands(ctx)
        assertEquals("claude --dangerously-skip-permissions", c.commandFor(Tool.Claude))
        assertEquals("codex --dangerously-bypass-approvals-and-sandbox", c.commandFor(Tool.Codex))
        assertEquals("agy --mode=accept-edits --dangerously-skip-permissions", c.commandFor(Tool.Agy))
        assertEquals("", c.commandFor(Tool.Shell))
        assertEquals(c.commandFor(Tool.Claude), AgentCommands.DEFAULTS[Tool.Claude])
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
