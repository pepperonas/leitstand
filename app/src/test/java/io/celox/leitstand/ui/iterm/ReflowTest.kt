package io.celox.leitstand.ui.iterm

import io.celox.leitstand.iterm.Color
import io.celox.leitstand.iterm.Run
import org.junit.Assert.assertEquals
import org.junit.Test

class ReflowTest {
    private fun row(vararg text: String) = text.map { Run(it) }
    private fun texts(r: Reflowed) = r.lines.map { line -> line.joinToString("") { it.text } }

    @Test fun aLongRowWrapsAtSpacesAndKeepsItsIndent() {
        val r = reflow(listOf(row("  Ich habe neu gezählt und den Bau neu gestartet.")), width = 20)
        assertEquals(listOf("  Ich habe neu", "  gezählt und den", "  Bau neu gestartet."), texts(r))
    }

    @Test fun aWordLongerThanTheLineIsCut() {
        val r = reflow(listOf(row("https://antigravity.google/g1-upgrade?utm_campaign=argon")), width = 20)
        assertEquals(listOf("https://antigravity.", "google/g1-upgrade?ut", "m_campaign=argon"), texts(r))
    }

    @Test fun trailingSpacesAndEmptyRowsBelowAreDropped() {
        val r = reflow(listOf(row("> fix it" + " ".repeat(200)), row(" ".repeat(209)), row(" ".repeat(209))), width = 40)
        assertEquals(listOf("> fix it"), texts(r))
    }

    @Test fun severalEmptyRowsBecomeOne() {
        val r = reflow(listOf(row("a"), row(""), row("   "), row(""), row("b")), width = 40)
        assertEquals(listOf("a", "", "b"), texts(r))
    }

    @Test fun aRuleIsShortenedToTheWidth() {
        val r = reflow(listOf(row("─".repeat(209)), row("─".repeat(5))), width = 30)
        assertEquals(listOf("─".repeat(30), "─".repeat(5)), texts(r))
    }

    @Test fun wideCharactersTakeTwoCells() {
        val r = reflow(listOf(row("日本語")), width = 4)
        assertEquals(listOf("日本", "語"), texts(r))
    }

    @Test fun styleSurvivesTheSplit() {
        val red = Color.Rgb(0xFF0000)
        val r = reflow(listOf(listOf(Run("abcdef", fg = red, bold = true))), width = 4)
        assertEquals(listOf("abcd", "ef"), texts(r))
        r.lines.forEach { line -> line.forEach { assertEquals(red, it.fg); assertEquals(true, it.bold) } }
    }

    @Test fun theCursorRowMapsToItsVisualLine() {
        val r = reflow(listOf(row("x".repeat(50)), row(""), row(""), row("> ")), width = 20, cursorRow = 3, cursorCol = 2)
        // Row 0 takes three lines, the two empty rows one, then the prompt row.
        assertEquals(4, r.cursorLine)
        assertEquals(listOf("x".repeat(20), "x".repeat(20), "x".repeat(10), "", ">"), texts(r))
    }

    @Test fun theCursorRowIsKeptEvenWhenEmpty() {
        val r = reflow(listOf(row("done"), row(""), row("")), width = 20, cursorRow = 2, cursorCol = 0)
        assertEquals(listOf("done", "", ""), texts(r))
        assertEquals(2, r.cursorLine)
    }

    @Test fun nothingAtAllIsOneEmptyLine() {
        assertEquals(listOf(""), texts(reflow(emptyList(), width = 10)))
    }
}
