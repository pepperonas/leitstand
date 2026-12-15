package io.celox.leitstand.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import io.celox.leitstand.session.TermlibBackendFactory
import io.celox.leitstand.session.TerminalSession
import io.celox.leitstand.ui.iterm.MirrorDisplayPrefs
import io.celox.leitstand.ui.iterm.MirrorLayout
import org.connectbot.terminal.Terminal
import kotlin.math.abs

/**
 * termlib's native Compose terminal for [session]. termlib owns the soft keyboard (its IME view
 * encodes keys and text, see KeyEncoder) and reports its size after layout; both reach the
 * session through the callbacks given to the emulator (`onKeyboardInput` → `write`,
 * `onResize` → SSH window-change). Pinch zoom is remembered in [MirrorDisplayPrefs.terminalFont].
 * With a test backend there is no emulator: an empty box.
 *
 * While composed it holds the session's emulator, so closing the session („Trennen“) frees the
 * native emulator only after this composable is gone — not while the screen still renders it.
 */
@Composable
fun TerminalHost(session: TerminalSession, modifier: Modifier = Modifier) {
    DisposableEffect(session) {
        session.holdTerminal()
        onDispose { session.dropTerminal() }
    }
    val context = LocalContext.current
    val prefs = remember(context) { MirrorDisplayPrefs(context) }
    var font by remember { mutableFloatStateOf(prefs.terminalFont) }
    val emulator = session.emulator
    Box(
        modifier
            .background(TermlibBackendFactory.Background)
            .pointerInput(prefs) {
                // Observes two-finger zoom without consuming events, so termlib handles the pinch
                // itself while we persist the resulting size once the fingers lift.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var factor = 1f
                    var pinched = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            pinched = true
                            factor = (factor * event.calculateZoom()).coerceIn(0.3f, 4f)
                        }
                    } while (event.changes.any { it.pressed })
                    if (pinched && abs(factor - 1f) > 0.02f) {
                        font = (font * factor).coerceIn(MirrorLayout.MIN_FONT, MirrorLayout.MAX_FONT)
                        prefs.terminalFont = font
                    }
                }
            },
    ) {
        if (emulator != null) {
            Terminal(
                emulator,
                Modifier.fillMaxSize(),
                initialFontSize = font.sp,
                minFontSize = MirrorLayout.MIN_FONT.sp,
                maxFontSize = MirrorLayout.MAX_FONT.sp,
                backgroundColor = TermlibBackendFactory.Background,
                foregroundColor = TermlibBackendFactory.Foreground,
            )
        }
    }
}
