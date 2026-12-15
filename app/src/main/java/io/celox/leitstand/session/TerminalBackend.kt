package io.celox.leitstand.session

import android.os.Looper
import androidx.compose.ui.graphics.Color
import org.connectbot.terminal.TerminalEmulator
import org.connectbot.terminal.TerminalEmulatorFactory

/**
 * The terminal buffer a [TerminalSession] feeds. In the app it is termlib's native emulator
 * (libvterm over JNI); JVM tests use a recorder because the native library cannot load there.
 */
interface TerminalBackend : AutoCloseable {
    /** What the `Terminal` composable renders; null for test fakes (the screen shows a placeholder). */
    val emulator: TerminalEmulator?

    /** Remote output → terminal. Called from the session's reader thread. */
    fun feed(bytes: ByteArray, len: Int)

    override fun close()
}

fun interface TerminalBackendFactory {
    /**
     * [onKeyboardInput]: bytes the user typed into the terminal view, already encoded.
     * [onResize]: the view's new size in cells after layout.
     */
    fun create(cols: Int, rows: Int, onKeyboardInput: (ByteArray) -> Unit, onResize: (Int, Int) -> Unit): TerminalBackend
}

/**
 * termlib 0.4.0. Threading: the emulator is bound to the main looper; it posts screen updates and
 * calls `onKeyboardInput`/`onResize` there. `writeInput` takes the emulator's own lock and may be
 * called from any thread, so the session's reader feeds it directly from its IO thread.
 */
object TermlibBackendFactory : TerminalBackendFactory {
    val Foreground = Color(0xFFE3E2E6)
    val Background = Color(0xFF111318)

    override fun create(cols: Int, rows: Int, onKeyboardInput: (ByteArray) -> Unit, onResize: (Int, Int) -> Unit): TerminalBackend {
        val emu = TerminalEmulatorFactory.create(
            looper = Looper.getMainLooper(),
            initialRows = rows,
            initialCols = cols,
            defaultForeground = Foreground,
            defaultBackground = Background,
            onKeyboardInput = onKeyboardInput,
            onResize = { d -> onResize(d.columns, d.rows) },
        )
        emu.setAnsiPalette(TerminalPalette.ANSI)
        return object : TerminalBackend {
            // feed (IO reader) and close (main thread) share this lock, so writeInput never runs on,
            // or concurrently with closing, a closed native emulator.
            private val lock = Any()
            private var closed = false
            override val emulator: TerminalEmulator = emu
            override fun feed(bytes: ByteArray, len: Int) = synchronized(lock) {
                if (!closed) emu.writeInput(bytes, 0, len)
            }
            override fun close() = synchronized(lock) {
                if (!closed) {
                    closed = true
                    emu.close()
                }
            }
        }
    }
}
