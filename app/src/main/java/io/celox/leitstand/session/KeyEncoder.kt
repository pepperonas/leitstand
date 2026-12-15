package io.celox.leitstand.session

import android.view.KeyEvent

/**
 * Bytes an xterm-256color terminal expects for a key. Used by our own key buttons (the extra-keys
 * row in Phase 2) and as the written-down byte contract.
 *
 * Not used for the soft keyboard: keys and text typed into termlib's `Terminal` view are encoded
 * by termlib itself (its IME view → libvterm → `onKeyboardInput`). Encoding them here as well would
 * send every character twice.
 */
object KeyEncoder {
    private const val ESC = 0x1b

    /** Null for keys that have no terminal meaning (volume, back, …). */
    fun forKey(keyCode: Int, ctrl: Boolean, alt: Boolean, shift: Boolean): ByteArray? {
        val mod = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
        special(keyCode, mod, shift)?.let { return it }

        val base: Int = when (keyCode) {
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> {
                val lower = 'a'.code + (keyCode - KeyEvent.KEYCODE_A)
                when {
                    ctrl -> lower and 0x1f
                    shift -> lower - 0x20
                    else -> lower
                }
            }
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0'.code + (keyCode - KeyEvent.KEYCODE_0)
            KeyEvent.KEYCODE_SPACE -> if (ctrl) 0x00 else ' '.code
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 0x0d
            KeyEvent.KEYCODE_DEL -> 0x7f
            KeyEvent.KEYCODE_ESCAPE -> ESC
            KeyEvent.KEYCODE_TAB -> 0x09
            else -> return null
        }
        return if (alt) byteArrayOf(ESC.toByte(), base.toByte()) else byteArrayOf(base.toByte())
    }

    fun forText(text: CharSequence): ByteArray = text.toString().toByteArray(Charsets.UTF_8)

    /** Cursor, editing and function keys: CSI/SS3 sequences, with xterm's `;mod` when modified. */
    private fun special(keyCode: Int, mod: Int, shift: Boolean): ByteArray? {
        fun csi(final: Char) = if (mod == 1) "\u001b[$final" else "\u001b[1;$mod$final"
        fun tilde(n: Int) = if (mod == 1) "\u001b[$n~" else "\u001b[$n;$mod~"
        fun ss3(final: Char) = if (mod == 1) "\u001bO$final" else "\u001b[1;$mod$final"
        val s = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> csi('A')
            KeyEvent.KEYCODE_DPAD_DOWN -> csi('B')
            KeyEvent.KEYCODE_DPAD_RIGHT -> csi('C')
            KeyEvent.KEYCODE_DPAD_LEFT -> csi('D')
            KeyEvent.KEYCODE_MOVE_HOME -> csi('H')
            KeyEvent.KEYCODE_MOVE_END -> csi('F')
            KeyEvent.KEYCODE_INSERT -> tilde(2)
            KeyEvent.KEYCODE_FORWARD_DEL -> tilde(3)
            KeyEvent.KEYCODE_PAGE_UP -> tilde(5)
            KeyEvent.KEYCODE_PAGE_DOWN -> tilde(6)
            KeyEvent.KEYCODE_F1 -> ss3('P')
            KeyEvent.KEYCODE_F2 -> ss3('Q')
            KeyEvent.KEYCODE_F3 -> ss3('R')
            KeyEvent.KEYCODE_F4 -> ss3('S')
            KeyEvent.KEYCODE_F5 -> tilde(15)
            KeyEvent.KEYCODE_F6 -> tilde(17)
            KeyEvent.KEYCODE_F7 -> tilde(18)
            KeyEvent.KEYCODE_F8 -> tilde(19)
            KeyEvent.KEYCODE_F9 -> tilde(20)
            KeyEvent.KEYCODE_F10 -> tilde(21)
            KeyEvent.KEYCODE_F11 -> tilde(23)
            KeyEvent.KEYCODE_F12 -> tilde(24)
            KeyEvent.KEYCODE_TAB -> if (shift) "\u001b[Z" else return null
            else -> return null
        }
        return s.toByteArray(Charsets.US_ASCII)
    }
}
