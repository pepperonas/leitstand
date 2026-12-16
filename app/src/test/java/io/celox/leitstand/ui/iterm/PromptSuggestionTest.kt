package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.Color
import io.celox.leitstand.iterm.Frame
import io.celox.leitstand.iterm.Run
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PromptSuggestionTest {
    @get:Rule val compose = createComposeRule()

    private val rule = "─".repeat(60)
    private val dim = Color.Palette(8)

    @Test
    fun extractsClaudeGhostSuggestionAndStripsSendHint() {
        val frame = Frame(
            id = "t1", cols = 80, rows = 10,
            cursorX = 2, cursorY = 2,
            lines = listOf(
                listOf(Run("⏺ Done.")),
                listOf(Run(rule)),
                listOf(Run("❯ "), Run("Commit and push the changes          ↵ send", fg = dim)),
                listOf(Run(rule)),
                listOf(Run("  ⏵⏵ bypass permissions on")),
            ),
        )
        assertEquals("Commit and push the changes", PromptSuggestion.extract(frame, Tool.Claude))
    }

    @Test
    fun unwrapsClaudeTryQuotesAndIgnoresUserTypedTextAtCursorEnd() {
        val tryFrame = Frame(
            id = "t1", cols = 80, rows = 8,
            cursorX = 2, cursorY = 1,
            lines = listOf(
                listOf(Run(rule)),
                listOf(Run("❯\u00a0Try \"how do I log an error?\"", fg = dim)),
                listOf(Run(rule)),
            ),
        )
        assertEquals("how do I log an error?", PromptSuggestion.extract(tryFrame, Tool.Claude))

        val userTyped = Frame(
            id = "t1", cols = 80, rows = 8,
            cursorX = 16, cursorY = 1,
            lines = listOf(
                listOf(Run(rule)),
                listOf(Run("❯ fix the layout")),
                listOf(Run(rule)),
            ),
        )
        assertNull(PromptSuggestion.extract(userTyped, Tool.Claude))
    }

    @Test
    fun ignoresCodexGenericPlaceholderButExtractsRealCodexSuggestion() {
        val placeholder = Frame(
            id = "t1", cols = 80, rows = 6,
            cursorX = 2, cursorY = 0,
            lines = listOf(
                listOf(Run("› "), Run("Ask Codex to do anything", fg = dim)),
                listOf(Run("  ← for agents · ? for shortcuts")),
            ),
        )
        assertNull(PromptSuggestion.extract(placeholder, Tool.Codex))

        val suggested = Frame(
            id = "t1", cols = 80, rows = 6,
            cursorX = 2, cursorY = 0,
            lines = listOf(
                listOf(Run("› "), Run("Add regression tests for status detection", fg = dim)),
                listOf(Run("  ← for agents · ? for shortcuts")),
            ),
        )
        assertEquals("Add regression tests for status detection", PromptSuggestion.extract(suggested, Tool.Codex))
    }

    @Test
    fun extractsZshAndFishShellAutosuggestionsWithTypedPrefix() {
        // Prompt: "dev@mac ~/proj % git " (21 cols), cursor at col 21, ghost "push origin main" in grey.
        val shellFrame = Frame(
            id = "t1", cols = 80, rows = 5,
            cursorX = 21, cursorY = 0,
            lines = listOf(
                listOf(Run("dev@mac ~/proj % git "), Run("push origin main", fg = Color.Rgb(0x7A7F87))),
            ),
        )
        assertEquals("git push origin main", PromptSuggestion.extract(shellFrame, Tool.Shell))
    }

    @Test
    fun tabCopiesSuggestionIntoPromptEditorAllowsAppendingAndSecondTabSendsRawTab() {
        val rawKeys = mutableListOf<String>()
        val submitted = mutableListOf<String>()
        val suggestion = "Run unit tests"

        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                var draft by remember { mutableStateOf("") }
                var token by remember { mutableIntStateOf(0) }
                var injected by remember { mutableStateOf("") }
                val canAdopt = draft.trim() != suggestion && !draft.trimEnd().endsWith(suggestion)
                Column {
                    AgentBar(
                        onSend = { rawKeys += it },
                        hasSuggestion = canAdopt,
                        onTabClick = {
                            if (canAdopt) {
                                injected = if (draft.isBlank()) suggestion else "${draft.trimEnd()} $suggestion"
                                token++
                            } else {
                                rawKeys += AgentKey.Tab.text
                            }
                        },
                    )
                    PromptEditor(
                        onSend = { submitted += it },
                        sentCount = 0,
                        onImages = {}, onFiles = {},
                        hasAttachments = false,
                        busy = false,
                        injectedPrompt = if (token > 0) (token to injected) else null,
                        onTextChange = { draft = it },
                    )
                }
            }
        }

        // First Tab press copies the suggested prompt into PromptEditor without sending '\t'.
        compose.onNodeWithTag(agentKeyTag(AgentKey.Tab)).performClick()
        assertEquals(emptyList<String>(), rawKeys)

        // Second Tab press right away (field already holds the exact suggestion) falls back to raw '\t'.
        compose.onNodeWithTag(agentKeyTag(AgentKey.Tab)).performClick()
        assertEquals(listOf("\t"), rawKeys)

        // User appends extra text at the cursor and taps Send.
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput(" and check lint")
        compose.onNodeWithTag(PROMPT_SEND_TAG).performClick()
        assertEquals(listOf("Run unit tests and check lint"), submitted)
    }
}
