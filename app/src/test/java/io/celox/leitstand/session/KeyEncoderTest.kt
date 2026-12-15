package io.celox.leitstand.session

import android.view.KeyEvent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The byte contract for keys we encode ourselves (the extra-keys row). Soft-keyboard text and
 * keys typed into the terminal view go through termlib's own IME path (libvterm), not this.
 */
class KeyEncoderTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun key(code: Int, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false) =
        KeyEncoder.forKey(code, ctrl, alt, shift)

    @Test fun enterIsCarriageReturn() = assertArrayEquals(bytes(0x0d), key(KeyEvent.KEYCODE_ENTER))
    @Test fun backspaceIsDel() = assertArrayEquals(bytes(0x7f), key(KeyEvent.KEYCODE_DEL))
    @Test fun ctrlCIsEtx() = assertArrayEquals(bytes(0x03), key(KeyEvent.KEYCODE_C, ctrl = true))
    @Test fun escIsEsc() = assertArrayEquals(bytes(0x1b), key(KeyEvent.KEYCODE_ESCAPE))
    @Test fun arrowUpIsCsiA() = assertArrayEquals(bytes(0x1b, '['.code, 'A'.code), key(KeyEvent.KEYCODE_DPAD_UP))
    @Test fun altBIsEscB() = assertArrayEquals(bytes(0x1b, 'b'.code), key(KeyEvent.KEYCODE_B, alt = true))

    @Test fun textIsUtf8() =
        assertArrayEquals(bytes(0xc3, 0xa4, 0xc3, 0x9f), KeyEncoder.forText("äß"))

    @Test fun moreKeys() {
        assertArrayEquals(bytes(0x09), key(KeyEvent.KEYCODE_TAB))
        assertArrayEquals(bytes(0x1b, '['.code, 'Z'.code), key(KeyEvent.KEYCODE_TAB, shift = true))
        assertArrayEquals(bytes(0x1b, '['.code, 'D'.code), key(KeyEvent.KEYCODE_DPAD_LEFT))
        assertArrayEquals("\u001b[1;5C".toByteArray(), key(KeyEvent.KEYCODE_DPAD_RIGHT, ctrl = true))
        assertArrayEquals("\u001b[3~".toByteArray(), key(KeyEvent.KEYCODE_FORWARD_DEL))
        assertArrayEquals("\u001b[5~".toByteArray(), key(KeyEvent.KEYCODE_PAGE_UP))
        assertArrayEquals("\u001bOP".toByteArray(), key(KeyEvent.KEYCODE_F1))
        assertArrayEquals("\u001b[24~".toByteArray(), key(KeyEvent.KEYCODE_F12))
        assertArrayEquals(bytes('A'.code), key(KeyEvent.KEYCODE_A, shift = true))
        assertArrayEquals(bytes(0x00), key(KeyEvent.KEYCODE_SPACE, ctrl = true))
        assertArrayEquals(bytes(0x1b, 0x03), key(KeyEvent.KEYCODE_C, ctrl = true, alt = true))
        assertNull(key(KeyEvent.KEYCODE_VOLUME_UP))
    }
}
