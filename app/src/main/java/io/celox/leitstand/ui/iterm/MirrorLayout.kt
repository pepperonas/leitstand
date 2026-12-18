package io.celox.leitstand.ui.iterm

import android.graphics.Typeface
import android.text.TextPaint
import kotlin.math.ceil
import kotlin.math.floor

/** One terminal cell in pixels: the glyph advance and the (whole-pixel) row height. */
data class CellSize(val width: Float, val height: Float)

/**
 * Cell size exactly as termlib measures it for `Typeface.MONOSPACE` at [px]: the advance of "M"
 * and `ceil(descent - ascent)` (termlib snaps rows to whole pixels). The mirror computes its grid
 * and its content box with this, so termlib arrives at the same columns and rows.
 */
fun monospaceCell(px: Float): CellSize {
    val paint = TextPaint().apply {
        typeface = Typeface.MONOSPACE
        textSize = px
        isAntiAlias = true
    }
    val m = paint.fontMetrics
    val h = ceil(m.descent - m.ascent)
    return CellSize(paint.measureText("M"), if (h <= 0f) px else h)
}

/**
 * Sizing of the mirrored terminal. Font sizes are in density units (px = size × density): the
 * terminal ignores the system font scale, so a phone with large text still gets ~60 columns —
 * the grid is what matters here, not the size of UI labels.
 *
 * - Phone mode fits the local view to the width, with independent pinch zoom.
 * - Mac size: all rows fill the height at a readable size; the width overflows and is panned.
 */
object MirrorLayout {
    const val MIN_FONT = 5f
    const val MAX_FONT = 28f
    /** Below this a mirrored Mac screen is not readable; it pans in both directions instead. */
    const val MIN_READABLE_FONT = 8f
    private const val EPSILON = 0.02f

    /** Whole cells that fit [areaW]×[areaH] (at least 1×1). */
    fun grid(areaW: Int, areaH: Int, cell: CellSize): Pair<Int, Int> =
        floor(areaW / cell.width).toInt().coerceAtLeast(1) to floor(areaH / cell.height).toInt().coerceAtLeast(1)

    /**
     * The box termlib gets for [cols]×[rows]: termlib takes `floor(width / cellWidth)` columns, so
     * the width is rounded up (plus half a pixel against float error, far less than one cell).
     */
    fun contentPx(cols: Int, rows: Int, cell: CellSize): Pair<Int, Int> =
        ceil(cols * cell.width + 0.5f).toInt() to (rows * cell.height).toInt()

    /** Largest size in [min]..[max] for which [fits] holds; [min] if none does. */
    fun largestFitting(min: Float, max: Float, fits: (Float) -> Boolean): Float {
        if (fits(max)) return max
        var lo = min
        var hi = max
        while (hi - lo > EPSILON) {
            val mid = (lo + hi) / 2f
            if (fits(mid)) lo = mid else hi = mid
        }
        return lo
    }

    /** „Handy-Format“: the preferred size, or smaller until [cols] fit the width. */
    fun phoneFont(cols: Int, areaW: Int, preferred: Float, density: Float, measure: (Float) -> CellSize): Float =
        largestFitting(MIN_FONT, preferred.coerceIn(MIN_FONT, MAX_FONT)) { cols * measure(it * density).width <= areaW }

    /** Fit once at default zoom. Extra zoom pans locally instead of changing the remote grid. */
    fun localPhoneFont(cols: Int, areaW: Int, preferred: Float, density: Float, measure: (Float) -> CellSize): Float {
        val base = MirrorDisplayPrefs.DEFAULT_PHONE_FONT
        val fit = phoneFont(cols, areaW, base, density, measure).coerceAtLeast(MIN_READABLE_FONT)
        return (fit * preferred / base).coerceIn(MIN_FONT, MAX_FONT)
    }

    /** Mac size: all [rows] in the height, times the user's [zoom]; never below readable. */
    fun desktopFont(rows: Int, areaH: Int, zoom: Float, density: Float, measure: (Float) -> CellSize): Float {
        val fit = largestFitting(MIN_READABLE_FONT, MAX_FONT) { rows * measure(it * density).height <= areaH }
        return (fit * zoom).coerceIn(MIN_READABLE_FONT, MAX_FONT)
    }

    /** Pan offset (≤ 0) along one axis: content starts at the left/top edge and never leaves a gap. */
    fun clampPan(pan: Float, content: Int, view: Int): Float =
        if (content <= view) 0f else pan.coerceIn(-(content - view).toFloat(), 0f)

    /** Pans so the cell [cellStart]..[cellEnd] is visible, with a quarter of the view as margin. */
    fun follow(pan: Float, cellStart: Float, cellEnd: Float, view: Int, content: Int): Float {
        val visibleStart = -pan
        val visibleEnd = visibleStart + view
        if (cellStart >= visibleStart && cellEnd <= visibleEnd) return pan
        val margin = view / 4f
        val next = if (cellEnd > visibleEnd) -(cellEnd - view + margin) else -(cellStart - margin)
        return clampPan(next, content, view)
    }
}
