package io.celox.leitstand.ui.iterm

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShimmerTest {

    private val word = "läuft"

    private fun brightest(position: Float): Int =
        word.indices.maxBy { shimmerWeight(it, position) }

    @Test
    fun theBandRunsFromTheFrontThroughTheMiddleToTheEnd() {
        assertEquals(0, brightest(0.5f))
        assertEquals(2, brightest(2.5f))
        assertEquals(4, brightest(4.5f))
    }

    @Test
    fun charactersBehindTheBandAreBackToNormal() {
        // Band at the end: the front is at normal brightness again.
        assertEquals(0f, shimmerWeight(0, 4.5f))
        assertEquals(0f, shimmerWeight(1, 4.5f))
    }

    @Test
    fun everyPassStartsAndEndsWithTheWholeWordAtNormalBrightness() {
        val range = shimmerRange(word.length)
        word.indices.forEach { i ->
            assertEquals(0f, shimmerWeight(i, range.start))
            assertEquals(0f, shimmerWeight(i, range.endInclusive))
        }
    }

    @Test
    fun theCentreCharacterGetsThePeakColourAndTheRestStayAtBase() {
        val base = Color(0xFF808080)
        val peak = Color.White
        val spans = shimmered(word, position = 2.5f, base = base, peak = peak).spanStyles
        assertEquals(word.length, spans.size)
        assertEquals(peak, spans[2].item.color)
        assertEquals(base, spans[0].item.color)
        assertEquals(base, spans[4].item.color)
        assertTrue(spans[1].item.color != base && spans[1].item.color != peak)
    }

    @Test
    fun badgeWordsWithoutDescendersAreShiftedDown() {
        assertTrue(hasDescender("fertig"))
        assertTrue(!hasDescender("läuft…"))
        assertTrue(!hasDescender("wartet"))
        assertTrue(!hasDescender("done"))
    }
}
