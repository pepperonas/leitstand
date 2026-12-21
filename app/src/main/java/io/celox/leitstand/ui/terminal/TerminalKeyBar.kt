package io.celox.leitstand.ui.terminal

import android.view.KeyEvent
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R

enum class TerminalExtraKey(
    val keyCode: Int,
    @param:StringRes val labelRes: Int,
    val shift: Boolean = false,
    val ctrlOnly: Boolean = false,
    val icon: ImageVector? = null,
) {
    Esc(KeyEvent.KEYCODE_ESCAPE, R.string.agent_key_esc),
    Tab(KeyEvent.KEYCODE_TAB, R.string.agent_key_tab),
    ShiftTab(KeyEvent.KEYCODE_TAB, R.string.agent_key_shift_tab, shift = true),
    CtrlC(KeyEvent.KEYCODE_C, R.string.agent_key_ctrl_c, ctrlOnly = true),
    Up(KeyEvent.KEYCODE_DPAD_UP, R.string.agent_key_up, icon = Icons.Filled.KeyboardArrowUp),
    Down(KeyEvent.KEYCODE_DPAD_DOWN, R.string.agent_key_down, icon = Icons.Filled.KeyboardArrowDown),
    Left(KeyEvent.KEYCODE_DPAD_LEFT, R.string.agent_key_left, icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft),
    Right(KeyEvent.KEYCODE_DPAD_RIGHT, R.string.agent_key_right, icon = Icons.AutoMirrored.Filled.KeyboardArrowRight),
}

const val TERMINAL_CTRL_TAG = "terminal-key-Ctrl"
fun terminalKeyTag(key: TerminalExtraKey) = "terminal-key-${key.name}"

/**
 * Compact extra-keys row for [TerminalScreen]: a one-shot `Ctrl` latch (transforms the next soft
 * keyboard letter or arrow key, e.g. `Ctrl` + `b` for `tmux`) plus `Esc`, `Tab`, `⇧Tab`, `Ctrl+C`
 * and the four cursor arrows.
 */
@Composable
fun TerminalKeyBar(
    ctrlLatched: Boolean,
    onToggleCtrl: () -> Unit,
    onKey: (keyCode: Int, shift: Boolean) -> Unit,
    onRawBytes: (ByteArray) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scroll = rememberScrollState()
    val haptic = LocalHapticFeedback.current
    Box(modifier) {
        Row(
            Modifier.horizontalScroll(scroll).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = ctrlLatched,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleCtrl()
                },
                enabled = enabled,
                label = { Text(stringResource(R.string.terminal_key_ctrl)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag(TERMINAL_CTRL_TAG),
            )
            for (key in TerminalExtraKey.entries) {
                val tag = Modifier.testTag(terminalKeyTag(key))
                val fire = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (key.ctrlOnly) {
                        if (ctrlLatched) onToggleCtrl()
                        onRawBytes(byteArrayOf(0x03))
                    } else {
                        onKey(key.keyCode, key.shift)
                    }
                }
                val icon = key.icon
                if (icon != null) {
                    FilledTonalIconButton(onClick = fire, enabled = enabled, modifier = tag.size(48.dp)) {
                        Icon(icon, contentDescription = stringResource(key.labelRes))
                    }
                } else {
                    FilledTonalButton(
                        onClick = fire,
                        enabled = enabled,
                        modifier = tag.heightIn(min = 48.dp).widthIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text(stringResource(key.labelRes), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        val edge = MaterialTheme.colorScheme.background
        if (scroll.canScrollBackward) KeyEdgeFade(edge, start = true, Modifier.align(Alignment.CenterStart))
        if (scroll.canScrollForward) KeyEdgeFade(edge, start = false, Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun KeyEdgeFade(color: Color, start: Boolean, modifier: Modifier) {
    val stops = if (start) listOf(color, color.copy(alpha = 0f)) else listOf(color.copy(alpha = 0f), color)
    Box(
        modifier.width(32.dp).height(48.dp).background(Brush.horizontalGradient(stops)),
        contentAlignment = if (start) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        Icon(
            if (start) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}
