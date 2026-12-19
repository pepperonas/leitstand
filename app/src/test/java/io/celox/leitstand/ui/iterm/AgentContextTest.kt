package io.celox.leitstand.ui.iterm

import android.view.KeyEvent
import io.celox.leitstand.iterm.*
import org.junit.Assert.*
import org.junit.Test

class AgentContextTest {
    private val rows = listOf("• Working (24s • esc to interrupt)", "• Queued follow-up inputs",
        "? 1 question", "⇧← to answer", "› Ask Codex to do anything", "Plan mode")
    @Test fun queuedInputNeedsLiveFooter() {
        assertEquals(Interaction.Queued, AgentContextEngine.detect(Tool.Codex, rows, false))
        assertEquals(Interaction.Normal, AgentContextEngine.detect(Tool.Codex, rows + listOf("output", "› next"), false))
        assertEquals(Interaction.Normal, AgentContextEngine.detect(Tool.Claude, rows, false))
        assertEquals(Interaction.Normal, AgentContextEngine.detect(Tool.Shell, rows, true))
        assertEquals(Interaction.Approval, AgentContextEngine.detect(Tool.Codex, listOf("Allow access?"), true))
        assertEquals(Interaction.Choice, AgentContextEngine.detect(Tool.Agy, listOf("Which theme?"), true))
        assertEquals("\u001b[1;2D", encoded(KeyEvent.KEYCODE_DPAD_LEFT, shift = true))
        assertEquals("\u001b[Z", encoded(KeyEvent.KEYCODE_TAB, shift = true))
    }

    @Test fun historyProvidesOnlyIndices() {
        val marks = AgentContextEngine.landmarks(listOf("› run tests", "error: failure", "Which file?", "› 1. Yes", "❯ hello"))
        assertEquals(listOf(0,4), marks[Landmark.Prompt])
        assertEquals(listOf(1), marks[Landmark.Error])
        assertEquals(listOf(2), marks[Landmark.Question])
    }

    @Test fun quotaLimitErrorsGetTheirOwnHistoryLandmark() {
        val marks = AgentContextEngine.landmarks(listOf(
            "You've reached your Google AI Ultra quota limit. Resets Dec 20 at 2:59 AM.",
            "https://antigravity.google/upgrade",
            "Error ID: abc",
        ))
        assertEquals(listOf(0), marks[Landmark.Quota])
    }

    @Test fun commandsHaveNoImplicitSubmission() {
        assertTrue(commands(Tool.Shell).isEmpty())
        assertFalse(commands(Tool.Codex).any { it.command == "/btw" })
        for (tool in listOf(Tool.Claude, Tool.Agy)) {
            val btw = commands(tool).single { it.command == "/btw" }
            assertEquals("/btw grüße?", commandInput(btw, "grüße?\r\n\u001b"))
        }
        assertEquals("/status", commandInput(commands(Tool.Codex).single { it.command == "/status" }, "unused"))
    }

    /** A command that takes something after it ends with a space, so typing goes on as an argument (not „/modelOpus“). */
    @Test fun aCommandWaitingForItsArgumentEndsWithASpace() {
        assertEquals("/model ", commandInput(commands(Tool.Claude).single { it.command == "/model" }, ""))
        assertEquals("/model opus", commandInput(commands(Tool.Claude).single { it.command == "/model" }, "opus"))
        assertEquals("/plan ", commandInput(commands(Tool.Claude).single { it.command == "/plan" }, "  "))
        assertEquals("/model", commandInput(commands(Tool.Codex).single { it.command == "/model" }, ""))
    }
}
