package io.celox.leitstand.iterm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptExcerptTest {
    private val claudeBox = """
        ⏺ Ich prüfe zuerst die Tests.
        
        ╭──────────────────────────────────────────────────────────╮
        │ Bash command                                             │
        │                                                          │
        │   npm test -- checkout                                   │
        │   Run the checkout tests                                 │
        │                                                          │
        │ Do you want to proceed?                                  │
        │ ❯ 1. Yes                                                 │
        │   2. Yes, and don't ask again for npm test commands in this project │
        │   3. No, and tell Claude what to do differently (esc)    │
        ╰──────────────────────────────────────────────────────────╯
    """.trimIndent().lines()

    private val codex = """
        • Running the test suite next.
        
          Would you like to run the following command?
          ${'$'} npm test -- checkout
        
        › 1. Yes, proceed (y)
          2. Yes, and don't ask again for this command (a)
          3. No, and tell Codex what to do differently (esc)
        
          Press enter to confirm or esc to cancel
    """.trimIndent().lines()

    private val claudeFreeQuestion = """
        ⏺ Update(tests/checkout.test.ts)
          ⎿  Updated with 3 additions
        
        ⏺ Der Test ist jetzt stabil. Soll ich die Änderung übernehmen
          und einen Commit machen?
        
        ────────────────────────────────────────────────────────────
        > 
        ────────────────────────────────────────────────────────────
          ? for shortcuts                       ⏵⏵ accept edits on
    """.trimIndent().lines()

    @Test fun claudeCodesPermissionBoxGivesTheCommandAndTheChoices() {
        val e = PromptExcerpt.question(claudeBox)
        assertEquals(listOf("Bash command", "npm test -- checkout", "Run the checkout tests", "Do you want to proceed?"), e.lines)
        assertEquals(listOf("1", "2", "3"), e.options.map { it.key })
        assertEquals("Yes", e.options[0].label)
        assertTrue(e.options[1].label.endsWith("…"))
        assertTrue(e.options[1].label.length <= PromptExcerpt.MAX_LABEL)
        assertEquals("No, and tell Claude what to…", e.options[2].label)
    }

    @Test fun codexsApprovalDropsTheKeyHintsAndTheFooter() {
        val e = PromptExcerpt.question(codex)
        assertEquals(listOf("Would you like to run the following command?", "$ npm test -- checkout"), e.lines.takeLast(2))
        assertEquals(listOf("Yes, proceed", "Yes, and don't ask again fo…", "No, and tell Codex what to…"), e.options.map { it.label })
    }

    @Test fun aQuestionInTheTextSkipsTheInputBoxAndFooter() {
        val e = PromptExcerpt.question(claudeFreeQuestion)
        assertEquals(listOf("Der Test ist jetzt stabil. Soll ich die Änderung übernehmen", "und einen Commit machen?"), e.lines)
        assertTrue(e.options.isEmpty())
    }

    @Test fun numberedTextThatIsNotAChoiceFromOneIsNotAMenu() {
        val e = PromptExcerpt.question(listOf("Steps:", "2. build", "3. test", "", "> "))
        assertTrue(e.options.isEmpty())
        val list = PromptExcerpt.question(listOf("Was ist besser?", "1. a", "3. c"))
        assertTrue(list.options.isEmpty())
    }

    @Test fun aDecomposedUmlautArrivesComposed() {
        val e = PromptExcerpt.question(listOf("Soll ich die Datei Übersicht.md löschen?", "> "))
        assertEquals("Soll ich die Datei Übersicht.md löschen?", e.text)
    }

    @Test fun controlCharactersAndLongLinesAreCleaned() {
        val e = PromptExcerpt.summary(listOf("a\u001b[31mb" + "x".repeat(300)))
        val line = e.lines.single()
        assertTrue(!line.contains('\u001b'))
        assertEquals(PromptExcerpt.MAX_LINE, line.length)
        assertTrue(line.endsWith("…"))
    }

    @Test fun theSummaryIsTheLastOutputAboveTheInputBox() {
        val e = PromptExcerpt.summary(claudeFreeQuestion)
        assertEquals("und einen Commit machen?", e.lines.last())
        assertTrue(e.lines.size <= PromptExcerpt.MAX_SUMMARY_LINES)
    }

    @Test fun theFingerprintFollowsTheQuestionNotTheCursor() {
        val a = PromptExcerpt.question(claudeBox)
        val moved = PromptExcerpt.question(claudeBox.map { it.replace("❯ 1. Yes", "  1. Yes").replace("  2. Yes,", "❯ 2. Yes,") })
        assertEquals(a.fingerprint, moved.fingerprint)
        val other = PromptExcerpt.question(claudeBox.map { it.replace("npm test -- checkout", "rm -rf build") })
        assertNotEquals(a.fingerprint, other.fingerprint)
    }

    @Test fun anEmptyScreenGivesNothing() {
        assertTrue(PromptExcerpt.question(emptyList()).isEmpty)
        assertTrue(PromptExcerpt.question(listOf("", "────", "> ", "? for shortcuts")).isEmpty)
    }

    @Test fun claudeSummaryStripsLabeledSessionRuleNbspPromptUpdateBannerAndCustomQuotaStatusBar() {
        val screen = listOf(
            "❯ erstelle einen plan für die web app",
            "",
            "⏺ Write(docs/web-app-plan.md)",
            "  ⎿  Wrote 148 lines to docs/web-app-plan.md",
            "",
            "⏺ Der Architektur-Plan liegt in docs/web-app-plan.md:",
            "  - Auth & Session-Handling",
            "  - Live-Sync über WebSockets",
            "",
            "✻ Cogitated for 18s",
            "✔ Update installed · Restart to update",
            "────────────────────────────── leitstand-web-app-plan ──",
            "❯\u00a0",
            "────────────────────────────────────────────────────────",
            "5h █░░░░░░░░░░░░░ 7% 🙂 ↻ 4h38m ⚠ empty",
            "~Mon 04:08 7d █░░|░░░░░░ 7% 😎 ↻ 6d 0h",
            "Σ today +2,083 new ~175 edited -84 deleted",
        )
        val e = PromptExcerpt.summary(screen)
        assertEquals(
            listOf(
                "Der Architektur-Plan liegt in docs/web-app-plan.md:",
                "- Auth & Session-Handling",
                "- Live-Sync über WebSockets",
            ),
            e.lines,
        )
    }

    @Test fun antigravitySummarySkipsBoxedPromptWorkspaceFooterAndMultipleBlankLines() {
        val screen = listOf(
            "> fixe die benachrichtigung",
            "",
            "✦ Ich habe die Benachrichtigungs-Vorschau bereinigt.",
            "  Version 0.19.1 ist gebaut und deployed.",
            "",
            "",
            "╭──────────────────────────────────────────────────────────╮",
            "│ >\u00a0                                                       │",
            "╰──────────────────────────────────────────────────────────╯",
            "  leitstand                                      Gemini 2.5",
        )
        val e = PromptExcerpt.summary(screen)
        assertEquals(
            listOf(
                "Ich habe die Benachrichtigungs-Vorschau bereinigt.",
                "Version 0.19.1 ist gebaut und deployed.",
            ),
            e.lines,
        )
    }

    @Test fun codexUnboxedComposerAndPreviousUserPromptDoNotLeakIntoSummary() {
        val screen = listOf(
            "› run tests and commit",
            "",
            "• All 14 tests pass.",
            "  Committed a41c2e9.",
            "",
            "› Summarize recent commits",
            "  gpt-5.4 · 82% context left · ~/claude/leitstand",
            "  ← for agents · ? for shortcuts",
        )
        val e = PromptExcerpt.summary(screen)
        assertEquals(listOf("All 14 tests pass.", "Committed a41c2e9."), e.lines)
    }

    @Test fun permissionDialogAboveCustomQuotaStatusBarStillFindsOptions() {
        val screen = claudeBox + listOf(
            "5h █░░░░░░░░░░░░░ 7% 🙂 ↻ 4h38m ⚠ empty",
            "~Mon 04:08 7d █░░|░░░░░░ 7% 😎 ↻ 6d 0h",
            "Σ today +2,083 new ~175 edited -84 deleted",
        )
        val e = PromptExcerpt.question(screen)
        assertEquals(listOf("1", "2", "3"), e.options.map { it.key })
        assertEquals("Do you want to proceed?", e.lines.last())
    }

    @Test fun numberedProseListAboveTextComposerBoxIsNotTreatedAsSingleKeyMenu() {
        val screen = listOf(
            "⏺ Welchen Ansatz bevorzugst du?",
            "  1. In-Memory LRU Store im AppContainer",
            "  2. Verschlüsselte Persistenz auf Disk",
            "",
            "────────────────────────────────────────────────────────────",
            "❯ ",
            "────────────────────────────────────────────────────────────",
            "  ? for shortcuts",
        )
        val e = PromptExcerpt.question(screen)
        assertTrue("composer box means free-text input, not single-key menu", e.options.isEmpty())
        assertEquals(
            listOf(
                "Welchen Ansatz bevorzugst du?",
                "1. In-Memory LRU Store im AppContainer",
                "2. Verschlüsselte Persistenz auf Disk",
            ),
            e.lines,
        )
    }
}
