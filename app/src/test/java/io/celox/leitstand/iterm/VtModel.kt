package io.celox.leitstand.iterm

/**
 * Tiny VT model for the sequences [FrameAnsi] emits, with xterm/libvterm cursor semantics:
 * printing into the last column sets a pending wrap (the cursor stays there), the next printable
 * wraps (DECAWM on) or overwrites the last column (DECAWM off); CUP and erase clear the pending
 * wrap; EL 0 erases from the cursor (so after a full line it erases the last cell). Wrapping past
 * the bottom row scrolls. termlib's native libvterm cannot load in JVM tests, hence this model.
 */
class VtModel(val cols: Int, val rows: Int) {
    val cells = Array(rows) { CharArray(cols) { ' ' } }
    var x = 0; var y = 0
    var scrolled = 0
    private var pendingWrap = false
    private var autowrap = true

    fun row(r: Int) = String(cells[r])

    fun feed(bytes: ByteArray) {
        val s = String(bytes, Charsets.UTF_8)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\u001b' && s.getOrNull(i + 1) == '[') {
                var j = i + 2
                while (s[j] !in '@'..'~') j++
                csi(s.substring(i + 2, j), s[j])
                i = j + 1
                continue
            }
            val cp = s.codePointAt(i)
            put(cp)
            i += Character.charCount(cp)
        }
    }

    private fun put(cp: Int) {
        if (pendingWrap) {
            if (autowrap) { x = 0; lineFeed() } else x = cols - 1
            pendingWrap = false
        }
        cells[y][x] = if (Character.isBmpCodePoint(cp)) cp.toChar() else '?'
        if (x == cols - 1) pendingWrap = true else x++
    }

    private fun lineFeed() {
        if (y < rows - 1) { y++; return }
        for (r in 0 until rows - 1) cells[r] = cells[r + 1]
        cells[rows - 1] = CharArray(cols) { ' ' }
        scrolled++
    }

    private fun csi(params: String, f: Char) {
        when {
            params == "?7" && f == 'l' -> autowrap = false
            params == "?7" && f == 'h' -> autowrap = true
            f == 'H' -> {
                val p = params.split(';').map { it.toIntOrNull() ?: 1 }
                y = (p.getOrElse(0) { 1 } - 1).coerceIn(0, rows - 1)
                x = (p.getOrElse(1) { 1 } - 1).coerceIn(0, cols - 1)
                pendingWrap = false
            }
            f == 'K' -> {
                val from = if (params == "2") 0 else x
                for (c in from until cols) cells[y][c] = ' '
                pendingWrap = false
            }
            f == 'm' -> Unit
            else -> error("unexpected CSI $params$f")
        }
    }
}
