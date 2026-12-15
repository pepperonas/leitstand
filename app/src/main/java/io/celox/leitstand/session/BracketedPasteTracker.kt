package io.celox.leitstand.session

/**
 * Follows DEC private mode 2004 (bracketed paste) in the bytes a program prints: `ESC [ ? 2004 h`
 * switches it on, `ESC [ ? 2004 l` off. Several modes in one sequence (`ESC [ ? 1 ; 2004 h`) count
 * too, and a full reset (`ESC c`) switches it off; any other sequence and any text in between is ignored. A sequence may be split across any
 * number of [feed] calls. [feed] is called from one thread (the read loop); [enabled] may be read
 * from any.
 */
class BracketedPasteTracker {
    @Volatile var enabled: Boolean = false
        private set

    private var state = Ground
    private var param = 0
    private var sawMode = false

    fun feed(bytes: ByteArray, len: Int = bytes.size) {
        for (i in 0 until len) step(bytes[i].toInt() and 0xFF)
    }

    private fun step(b: Int) {
        if (b == ESC) { state = AfterEsc; return }
        when (state) {
            AfterEsc -> {
                // ESC c is a full reset (RIS): every private mode goes back to its default, off.
                if (b == 'c'.code) enabled = false
                state = if (b == '['.code) AfterCsi else Ground
            }
            AfterCsi -> if (b == '?'.code) {
                state = Params
                param = 0
                sawMode = false
            } else state = Ground
            Params -> when (b) {
                in '0'.code..'9'.code -> param = (param * 10 + (b - '0'.code)).coerceAtMost(MAX_PARAM)
                ';'.code -> { if (param == MODE) sawMode = true; param = 0 }
                'h'.code, 'l'.code -> {
                    if (sawMode || param == MODE) enabled = b == 'h'.code
                    state = Ground
                }
                else -> state = Ground
            }
        }
    }

    private companion object {
        const val ESC = 0x1B
        const val MODE = 2004
        const val MAX_PARAM = 99_999
        const val Ground = 0
        const val AfterEsc = 1
        const val AfterCsi = 2
        const val Params = 3
    }
}
