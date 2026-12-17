package io.celox.leitstand.ui.iterm

import android.view.KeyEvent
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import io.celox.leitstand.agents.Shortcut
import io.celox.leitstand.agents.Shortcuts
import io.celox.leitstand.R
import io.celox.leitstand.session.KeyEncoder

/**
 * Keys a coding agent asks for: Enter, Esc, Tab (amend/complete), ⇧Tab (Claude's mode switch),
 * Ctrl+C and the arrows for its menus. [text] is exactly what is typed into the tab.
 */
/** The order is the order in the bar: the arrows sit left of Enter, where a menu choice is made. */
enum class AgentKey(val text: String, @param:StringRes val labelRes: Int, val icon: ImageVector? = null) {
    Up(keyText(KeyEvent.KEYCODE_DPAD_UP), labelRes = R.string.agent_key_up, icon = Icons.Filled.KeyboardArrowUp),
    Down(keyText(KeyEvent.KEYCODE_DPAD_DOWN), labelRes = R.string.agent_key_down, icon = Icons.Filled.KeyboardArrowDown),
    Enter("\r", labelRes = R.string.agent_key_enter),
    Esc("\u001b", labelRes = R.string.agent_key_esc),
    Tab("\t", labelRes = R.string.agent_key_tab),
    ShiftTab("\u001b[Z", labelRes = R.string.agent_key_shift_tab),
    CtrlC("\u0003", labelRes = R.string.agent_key_ctrl_c),
}

private fun keyText(keyCode: Int): String =
    String(requireNotNull(KeyEncoder.forKey(keyCode, ctrl = false, alt = false, shift = false)), Charsets.US_ASCII)

fun agentKeyTag(key: AgentKey) = "agent-key-${key.name}"

fun shortcutTag(id: String) = "shortcut-$id"
const val SHORTCUT_ADD_TAG = "shortcut-add"
const val AGENT_BAR_FADE_START_TAG = "agent-bar-fade-start"
const val AGENT_BAR_FADE_END_TAG = "agent-bar-fade-end"

/**
 * One scrollable row of [AgentKey]s; every press calls [onSend] with the key's text. When keys lie
 * beyond an edge, that edge fades out with a chevron, so a cut-off key reads as „scroll for more“.
 */
@Composable
fun AgentBar(
    onSend: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** True when `Tab` will copy a live suggested prompt from the terminal into [PromptEditor]. */
    hasSuggestion: Boolean = false,
    onTabClick: (() -> Unit)? = null,
    /** The user's shortcuts, first in the row; tap runs, long press edits. */
    shortcuts: List<Shortcut> = emptyList(),
    onShortcut: (Shortcut) -> Unit = {},
    /** Edit (a shortcut) or add (null); null hides the „+“ at the end and editing. */
    onEditShortcut: ((Shortcut?) -> Unit)? = null,
) {
    val scroll = rememberScrollState()
    val haptic = LocalHapticFeedback.current
    Box(modifier) {
        Row(
            Modifier.horizontalScroll(scroll).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (sc in shortcuts) {
                ShortcutChip(sc, enabled, onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onShortcut(sc)
                }, onLongClick = onEditShortcut?.let { edit -> { edit(sc) } })
            }
            for (key in AgentKey.entries) {
                val tag = Modifier.testTag(agentKeyTag(key))
                val icon = key.icon
                val isHighlightedTab = key == AgentKey.Tab && hasSuggestion
                val fire = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (key == AgentKey.Tab && onTabClick != null) onTabClick() else onSend(key.text)
                }
                if (icon != null) {
                    FilledTonalIconButton(onClick = fire, enabled = enabled, modifier = tag.size(48.dp)) {
                        Icon(icon, contentDescription = stringResource(key.labelRes))
                    }
                } else {
                    FilledTonalButton(
                        onClick = fire,
                        enabled = enabled,
                        colors = if (isHighlightedTab) {
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        } else {
                            ButtonDefaults.filledTonalButtonColors()
                        },
                        border = if (isHighlightedTab) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = tag.heightIn(min = 48.dp).widthIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text(stringResource(key.labelRes), maxLines = 1, softWrap = false)
                    }
                }
            }
            if (onEditShortcut != null && shortcuts.size < Shortcuts.MAX) {
                IconButton(onClick = { onEditShortcut(null) }, modifier = Modifier.size(48.dp).testTag(SHORTCUT_ADD_TAG)) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.shortcut_add), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val edge = MaterialTheme.colorScheme.background
        if (scroll.canScrollBackward) EdgeFade(edge, start = true, Modifier.align(Alignment.CenterStart).testTag(AGENT_BAR_FADE_START_TAG))
        if (scroll.canScrollForward) EdgeFade(edge, start = false, Modifier.align(Alignment.CenterEnd).testTag(AGENT_BAR_FADE_END_TAG))
    }
}

/** A shortcut: its own colour and a bolt, so it never reads as one of the fixed keys. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortcutChip(sc: Shortcut, enabled: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val editLabel = stringResource(R.string.shortcut_edit)
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (enabled) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.38f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.heightIn(min = 48.dp).testTag(shortcutTag(sc.id))
            .clip(RoundedCornerShape(24.dp))
            .combinedClickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = if (onLongClick != null) editLabel else null,
            ),
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (sc.send) Icons.Filled.Bolt else Icons.Filled.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(sc.label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun EdgeFade(color: Color, start: Boolean, modifier: Modifier) {
    val stops = if (start) listOf(color, color.copy(alpha = 0f)) else listOf(color.copy(alpha = 0f), color)
    Box(
        modifier.width(36.dp).height(48.dp).background(Brush.horizontalGradient(stops)),
        contentAlignment = if (start) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        Icon(
            if (start) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
