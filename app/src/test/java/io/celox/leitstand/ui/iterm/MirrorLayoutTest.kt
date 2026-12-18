package io.celox.leitstand.ui.iterm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class MirrorLayoutTest {

    /** A monospace font: advance 0.6 em, cell height ceil(1.17 em) — like Android's Droid Sans Mono. */
    private val measure: (Float) -> CellSize = { px -> CellSize(px * 0.6f, ceil(px * 1.17f)) }
    private val density = 2.8125f // S24 Ultra, 450 dpi

    @Test fun localZoomCanEnlargeAWideTerminalWithoutChangingItsColumns() {
        val base = MirrorLayout.localPhoneFont(180, 1080, 11f, density, measure)
        assertTrue(MirrorLayout.contentPx(180, 1, measure(base * density)).first <= 1080)
        assertEquals(base * 2, MirrorLayout.localPhoneFont(180, 1080, 22f, density, measure), 0.01f)
    }

    @Test fun gridFillsTheAreaWithWholeCellsOnly() {
        val cell = CellSize(18.5f, 36f)
        val (cols, rows) = MirrorLayout.grid(1080, 1495, cell)
        assertEquals(58, cols) // 58 * 18.5 = 1073 ≤ 1080 < 59 * 18.5
        assertEquals(41, rows) // 41 * 36 = 1476 ≤ 1495 < 42 * 36
        assertTrue(cols * cell.width <= 1080 && (cols + 1) * cell.width > 1080)
        assertTrue(rows * cell.height <= 1495 && (rows + 1) * cell.height > 1495)
    }

    @Test fun phoneDefaultGivesAboutSixtyColumnsOnTheS24() {
        val cell = measure(MirrorDisplayPrefs.DEFAULT_PHONE_FONT * density)
        val (cols, _) = MirrorLayout.grid(1080, 1495, cell)
        assertTrue("cols=$cols", cols in 55..65)
    }

    @Test fun contentSizeHoldsExactlyTheGridForTermlib() {
        // termlib derives cols as floor(width / cellWidth): the content box must give back the grid.
        for (px in listOf(20f, 27.3f, 30.9375f, 33.75f, 41.1f)) {
            val cell = measure(px)
            for (cols in listOf(20, 58, 80, 209)) for (rows in listOf(8, 41, 45)) {
                val size = MirrorLayout.contentPx(cols, rows, cell)
                assertEquals("cols at $px", cols, (size.first / cell.width).toInt())
                assertEquals("rows at $px", rows, (size.second / cell.height).toInt())
            }
        }
    }

    @Test fun phoneFontIsThePreferenceWhenTheGridFits() {
        val pref = 11f
        val (cols, _) = MirrorLayout.grid(1080, 1495, measure(pref * density))
        assertEquals(pref, MirrorLayout.phoneFont(cols, 1080, pref, density, measure), 0f)
    }

    @Test fun phoneFontShrinksUntilAWiderFrameFitsTheWidth() {
        // The Mac has not applied the phone size yet: a 100-column frame.
        val f = MirrorLayout.phoneFont(100, 1080, 11f, density, measure)
        assertTrue("$f", f < 11f)
        assertTrue(100 * measure(f * density).width <= 1080)
        assertTrue(100 * measure((f + 0.1f) * density).width > 1080)
        // Never below the smallest size, even for a 209-column frame.
        assertEquals(MirrorLayout.MIN_FONT, MirrorLayout.phoneFont(209, 1080, 11f, density, measure), 0f)
    }

    @Test fun desktopFontFillsTheHeightWithAllRows() {
        val f = MirrorLayout.desktopFont(rows = 45, areaH = 1495, zoom = 1f, density = density, measure = measure)
        val cell = measure(f * density)
        assertTrue(45 * cell.height <= 1495)
        assertTrue(45 * measure((f + 0.1f) * density).height > 1495)
        // Readable, not squeezed to the width (209 columns would need ~5 units).
        assertTrue("$f", f >= 9f)
    }

    @Test fun desktopFontNeverGoesBelowReadable() {
        val f = MirrorLayout.desktopFont(rows = 200, areaH = 800, zoom = 1f, density = density, measure = measure)
        assertEquals(MirrorLayout.MIN_READABLE_FONT, f, 0f)
    }

    @Test fun desktopZoomScalesTheFittedFont() {
        val base = MirrorLayout.desktopFont(45, 1495, 1f, density, measure)
        val zoomed = MirrorLayout.desktopFont(45, 1495, 1.5f, density, measure)
        assertEquals(base * 1.5f, zoomed, 0.01f)
    }

    @Test fun panStaysInsideTheContent() {
        // Content 3500 wide in a 1080 view: from 0 (left edge) to -(3500-1080).
        assertEquals(0f, MirrorLayout.clampPan(50f, 3500, 1080), 0f)
        assertEquals(-2420f, MirrorLayout.clampPan(-9000f, 3500, 1080), 0f)
        assertEquals(-100f, MirrorLayout.clampPan(-100f, 3500, 1080), 0f)
        // Content smaller than the view: no panning.
        assertEquals(0f, MirrorLayout.clampPan(-100f, 900, 1080), 0f)
    }

    @Test fun followKeepsTheCursorCellVisible() {
        // View 1080 wide, cell 17 px, cursor in column 150 (2550..2567): pans so it shows.
        val pan = MirrorLayout.follow(pan = 0f, cellStart = 2550f, cellEnd = 2567f, view = 1080, content = 3553)
        assertTrue(-pan <= 2550f && -pan + 1080 >= 2567f)
        // Already visible: unchanged.
        assertEquals(-2000f, MirrorLayout.follow(-2000f, 2550f, 2567f, 1080, 3553), 0f)
        // Back at the start of the line: back to the left edge.
        assertEquals(0f, MirrorLayout.follow(-2000f, 0f, 17f, 1080, 3553), 0f)
    }
}
