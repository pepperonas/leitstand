package io.celox.leitstand.session

/**
 * The 16 ANSI colours (ARGB) for every emulator. libvterm's defaults are pure primaries — its blue
 * (0,0,224) and bright blue (64,64,255) are hard to read on the dark terminal background, and
 * agents print links and code in exactly those. Every colour except black reaches at least 4.5:1
 * against [TermlibBackendFactory.Background] (pinned in TerminalPaletteTest). 256-colour and
 * truecolor values are drawn as sent ([argb] gives the full table for views outside the emulator).
 */
object TerminalPalette {
    val ANSI: IntArray = intArrayOf(
        0xFF000000.toInt(), // black
        0xFFF0645F.toInt(), // red
        0xFF5CCB5F.toInt(), // green
        0xFFE0C252.toInt(), // yellow
        0xFF6E9EFF.toInt(), // blue
        0xFFD682D6.toInt(), // magenta
        0xFF4CC8CF.toInt(), // cyan
        0xFFD0D3DA.toInt(), // white (light grey)
        0xFF8A8E99.toInt(), // bright black (grey)
        0xFFFF8A80.toInt(), // bright red
        0xFF8AE68C.toInt(), // bright green
        0xFFFFE57A.toInt(), // bright yellow
        0xFF9DBEFF.toInt(), // bright blue
        0xFFF2A2F2.toInt(), // bright magenta
        0xFF7FE6EC.toInt(), // bright cyan
        0xFFFFFFFF.toInt(), // bright white
    )

    private val CUBE = intArrayOf(0x00, 0x5F, 0x87, 0xAF, 0xD7, 0xFF)

    /**
     * ARGB of xterm-256 palette [index] as the emulator draws it: [ANSI] for 0–15, then libvterm's
     * defaults (the xterm 6×6×6 cube and the 24 greys). Out-of-range indexes are clamped.
     */
    fun argb(index: Int): Int {
        val i = index.coerceIn(0, 255)
        if (i < 16) return ANSI[i]
        val rgb = if (i < 232) {
            val c = i - 16
            (CUBE[c / 36] shl 16) or (CUBE[(c / 6) % 6] shl 8) or CUBE[c % 6]
        } else {
            val g = 8 + 10 * (i - 232)
            (g shl 16) or (g shl 8) or g
        }
        return (0xFF shl 24) or rgb
    }
}
