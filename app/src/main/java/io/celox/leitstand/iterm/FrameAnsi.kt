package io.celox.leitstand.iterm

/** Turns a [Frame] into one ANSI byte sequence that redraws a [Frame.cols]×[Frame.rows] emulator. */
object FrameAnsi {
    private const val CSI = "\u001b["

    /**
     * Autowrap is switched off first (and left off: the emulator only ever shows frames), so text
     * wider than the emulator overwrites the last column instead of wrapping or scrolling. Each row
     * is erased BEFORE it is drawn: erasing after a full-width line would hit the last cell, because
     * the cursor still sits there with a pending wrap.
     *
     * When [previous] has the same grid size, unchanged rows are skipped so a spinning status glyph
     * redraws one line instead of the whole screen.
     */
    fun render(frame: Frame, previous: Frame? = null): ByteArray {
        val diff = previous != null && previous.cols == frame.cols && previous.rows == frame.rows
        val sb = StringBuilder(if (diff) frame.cols + 32 else frame.rows * (frame.cols + 16))
        sb.append(CSI).append("?7l")
        for (r in 0 until frame.rows) {
            val line = frame.lines.getOrNull(r).orEmpty()
            if (diff && line == previous.lines.getOrNull(r).orEmpty()) continue
            sb.append(CSI).append(r + 1).append(";1H")
            // Reset before erasing, otherwise the erased row takes the previous run's background.
            sb.append(CSI).append("0m").append(CSI).append("2K")
            for (run in line) {
                sgr(sb, run)
                appendSafe(sb, run.text)
            }
        }
        sb.append(CSI).append("0m")
        val y = frame.cursorY.coerceIn(0, maxOf(frame.rows - 1, 0)) + 1
        val x = frame.cursorX.coerceIn(0, maxOf(frame.cols - 1, 0)) + 1
        sb.append(CSI).append(y).append(';').append(x).append('H')
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun sgr(sb: StringBuilder, run: Run) {
        sb.append(CSI).append('0')
        if (run.bold) sb.append(";1")
        if (run.italic) sb.append(";3")
        if (run.underline) sb.append(";4")
        if (run.inverse) sb.append(";7")
        color(sb, run.fg, 38)
        color(sb, run.bg, 48)
        sb.append('m')
    }

    private fun color(sb: StringBuilder, c: Color?, base: Int) {
        when (c) {
            is Color.Rgb -> sb.append(';').append(base).append(";2;")
                .append((c.rgb shr 16) and 0xff).append(';').append((c.rgb shr 8) and 0xff).append(';').append(c.rgb and 0xff)
            is Color.Palette -> sb.append(';').append(base).append(";5;").append(c.index)
            null -> Unit
        }
    }

    /** Screen cells never hold control characters; a stray one must not drive our emulator. */
    private fun appendSafe(sb: StringBuilder, text: String) {
        for (ch in text) sb.append(if (ch < ' ' || ch == '\u007f' || ch in '\u0080'..'\u009f') ' ' else ch)
    }
}
