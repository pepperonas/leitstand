package io.celox.leitstand.session

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class TerminalPaletteTest {

    private fun channel(c: Int): Double {
        val s = c / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(argb: Int) =
        0.2126 * channel((argb shr 16) and 0xff) + 0.7152 * channel((argb shr 8) and 0xff) + 0.0722 * channel(argb and 0xff)

    private fun contrast(a: Int, b: Int): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private val background = TermlibBackendFactory.Background.toArgb()

    @Test fun sixteenOpaqueColors() {
        assertEquals(16, TerminalPalette.ANSI.size)
        TerminalPalette.ANSI.forEach { assertEquals(0xff, (it ushr 24) and 0xff) }
    }

    @Test fun everyColourButBlackIsReadableOnTheTerminalBackground() {
        for (i in 1 until 16) {
            val c = contrast(TerminalPalette.ANSI[i], background)
            assertTrue("colour $i: contrast $c", c >= 4.5)
        }
    }

    @Test fun blueLinksAreClearlyReadable() {
        // libvterm's default blue (0,0,224) is 2.2:1 on this background — links were hard to read.
        assertTrue(contrast(0xFF0000E0.toInt(), background) < 3.0)
        assertTrue(contrast(TerminalPalette.ANSI[4], background) >= 5.5)
        assertTrue(contrast(TerminalPalette.ANSI[12], background) >= 7.0)
    }

    @Test fun the256ColourTableIsTheAppsAnsiColoursThenTheXtermCubeAndGreys() {
        assertEquals(TerminalPalette.ANSI[0], TerminalPalette.argb(0))
        assertEquals(TerminalPalette.ANSI[15], TerminalPalette.argb(15))
        assertEquals(0xFF000000.toInt(), TerminalPalette.argb(16)) // cube 0,0,0
        assertEquals(0xFF00005F.toInt(), TerminalPalette.argb(17))
        assertEquals(0xFF5F87AF.toInt(), TerminalPalette.argb(16 + 36 * 1 + 6 * 2 + 3))
        assertEquals(0xFFFFFFFF.toInt(), TerminalPalette.argb(231)) // cube 5,5,5
        assertEquals(0xFF080808.toInt(), TerminalPalette.argb(232))
        assertEquals(0xFFEEEEEE.toInt(), TerminalPalette.argb(255))
    }

    @Test fun outOfRangeIndexesAreClamped() {
        assertEquals(TerminalPalette.argb(0), TerminalPalette.argb(-1))
        assertEquals(TerminalPalette.argb(255), TerminalPalette.argb(256))
    }
}
