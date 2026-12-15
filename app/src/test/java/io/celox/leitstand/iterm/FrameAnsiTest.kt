package io.celox.leitstand.iterm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameAnsiTest {
    private val e = "\u001b["
    private val start = e + "?7l"

    @Test
    fun rendersRunsLinesAndCursor() {
        val frame = Frame(
            id = "S1", cols = 20, rows = 3, cursorX = 4, cursorY = 1,
            lines = listOf(
                listOf(Run("a", Color.Rgb(0xff0800), Color.Rgb(0x000102)), Run("b", Color.Palette(1), Color.Palette(236), bold = true)),
                listOf(Run("Grüße 🙂", italic = true, underline = true, inverse = true)),
            ),
        )
        val expected = start +
            e + "1;1H" + e + "0m" + e + "2K" + e + "0;38;2;255;8;0;48;2;0;1;2m" + "a" + e + "0;1;38;5;1;48;5;236m" + "b" +
            e + "2;1H" + e + "0m" + e + "2K" + e + "0;3;4;7m" + "Grüße 🙂" +
            e + "3;1H" + e + "0m" + e + "2K" +
            e + "0m" + e + "2;5H"
        assertArrayEquals(expected.toByteArray(Charsets.UTF_8), FrameAnsi.render(frame))
    }

    @Test
    fun plainRunGetsPlainReset() {
        val s = String(FrameAnsi.render(Frame("S", 10, 1, 0, 0, listOf(listOf(Run("x"))))), Charsets.UTF_8)
        assertEquals(start + e + "1;1H" + e + "0m" + e + "2K" + e + "0m" + "x" + e + "0m" + e + "1;1H", s)
    }

    @Test
    fun controlCharactersFromTheScreenAreNeutralised() {
        val s = String(FrameAnsi.render(Frame("S", 10, 1, 0, 0, listOf(listOf(Run("a\u001b[2Jb\u0007c\u009bd"))))), Charsets.UTF_8)
        assertEquals(start + e + "1;1H" + e + "0m" + e + "2K" + e + "0m" + "a [2Jb c d" + e + "0m" + e + "1;1H", s)
    }

    @Test
    fun cursorIsClampedIntoTheGrid() {
        val s = String(FrameAnsi.render(Frame("S", 10, 2, 50, -3, emptyList())), Charsets.UTF_8)
        assertEquals(true, s.endsWith(e + "1;10H"))
    }

    @Test
    fun fullWidthLineKeepsItsLastCell() {
        val vt = VtModel(5, 2)
        vt.feed(FrameAnsi.render(Frame("S", 5, 2, 0, 1, listOf(listOf(Run("abcde")), listOf(Run("vwxyz"))))))
        assertEquals("abcde", vt.row(0))
        assertEquals("vwxyz", vt.row(1))
    }

    @Test
    fun overflowingBottomLineDoesNotScroll() {
        val vt = VtModel(5, 2)
        vt.feed(FrameAnsi.render(Frame("S", 5, 2, 0, 0, listOf(listOf(Run("top")), listOf(Run("too long line"))))))
        assertEquals(0, vt.scrolled)
        assertEquals("top  ", vt.row(0))
        assertEquals("too e", vt.row(1)) // excess overwrites the last column instead of wrapping
    }

    @Test
    fun redrawClearsTheOldScreen() {
        val vt = VtModel(5, 2)
        vt.feed(FrameAnsi.render(Frame("S", 5, 2, 0, 0, listOf(listOf(Run("abcde")), listOf(Run("vwxyz"))))))
        vt.feed(FrameAnsi.render(Frame("S", 5, 2, 0, 0, listOf(listOf(Run("ab"))))))
        assertEquals("ab   ", vt.row(0))
        assertEquals("     ", vt.row(1))
    }

    @Test
    fun incrementalRenderSkipsUnchangedRowsAndMatchesFullRedraw() {
        val prev = Frame("S", 6, 3, 0, 0, listOf(listOf(Run("header")), listOf(Run("body 1")), listOf(Run("⠋ work"))))
        val next = Frame("S", 6, 3, 2, 2, listOf(listOf(Run("header")), listOf(Run("body 1")), listOf(Run("⠙ work"))))
        val diffBytes = FrameAnsi.render(next, prev)
        val diffText = String(diffBytes, Charsets.UTF_8)
        // Only row 3 changed: rows 1 and 2 must not be erased or redrawn.
        assertEquals(false, diffText.contains("1;1H"))
        assertEquals(false, diffText.contains("2;1H"))
        assertEquals(true, diffText.contains("3;1H"))

        val incremental = VtModel(6, 3).apply {
            feed(FrameAnsi.render(prev))
            feed(diffBytes)
        }
        val full = VtModel(6, 3).apply { feed(FrameAnsi.render(next)) }
        for (r in 0 until 3) assertEquals(full.row(r), incremental.row(r))
        assertEquals(0, incremental.scrolled)

        // Different grid size falls back to a full redraw.
        val resized = Frame("S", 8, 3, 0, 0, next.lines)
        assertArrayEquals(FrameAnsi.render(resized), FrameAnsi.render(resized, prev))
    }
}
