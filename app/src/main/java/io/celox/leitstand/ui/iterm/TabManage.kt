package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.celox.leitstand.iterm.TabColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.celox.leitstand.R
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.TabManageResult
import io.celox.leitstand.iterm.TabName
import io.celox.leitstand.ui.UiText

const val TAB_MENU_RENAME_TAG = "tab-menu-rename"
const val TAB_MENU_CLOSE_TAG = "tab-menu-close"
const val TAB_RENAME_FIELD_TAG = "tab-rename-field"
const val TAB_RENAME_CONFIRM_TAG = "tab-rename-confirm"
const val TAB_CLOSE_CONFIRM_TAG = "tab-close-confirm"

const val TAB_MENU_COLOR_TAG = "tab-menu-color"
const val TAB_COLOR_NONE_TAG = "tab-color-none"
fun tabColorSwatchTag(rgb: Int) = "tab-color-%06x".format(rgb)

/** What a long press on a tab row may offer; a null action is absent (old helper: no dead items). */
class TabActions(
    val onRename: ((String) -> Unit)?,
    val onClose: (() -> Unit)?,
    /** Sets the tab colour (0xRRGGBB) or removes it (null). */
    val onColor: ((Int?) -> Unit)? = null,
) {
    val any: Boolean get() = onRename != null || onClose != null || onColor != null
}

/** Which of the tab's dialogs is open. */
enum class TabDialog { None, Menu, Rename, Close, Color }

/** The colours offered for a tab: clear, distinct hues that read on a dark and a light screen. */
val TAB_COLORS = listOf(0xE5484D, 0xF5A524, 0xF2D649, 0x46A758, 0x12A594, 0x3E8FDA, 0x8E4EC6, 0xD6409F, 0x8B8D98)

/** The long-press menu and its two dialogs for one tab row titled [title]. */
@Composable
internal fun TabActionsUi(
    title: String,
    actions: TabActions,
    open: TabDialog,
    onOpen: (TabDialog) -> Unit,
    /** The tab's colour now, marked in the colour dialog. */
    color: Int? = null,
) {
    DropdownMenu(expanded = open == TabDialog.Menu, onDismissRequest = { onOpen(TabDialog.None) }) {
        if (actions.onRename != null) DropdownMenuItem(
            text = { Text(stringResource(R.string.tab_rename)) },
            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
            onClick = { onOpen(TabDialog.Rename) },
            modifier = Modifier.testTag(TAB_MENU_RENAME_TAG),
        )
        if (actions.onColor != null) DropdownMenuItem(
            text = { Text(stringResource(R.string.tab_color)) },
            leadingIcon = { Icon(Icons.Filled.Palette, contentDescription = null) },
            onClick = { onOpen(TabDialog.Color) },
            modifier = Modifier.testTag(TAB_MENU_COLOR_TAG),
        )
        if (actions.onClose != null) DropdownMenuItem(
            text = { Text(stringResource(R.string.tab_close)) },
            leadingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
            onClick = { onOpen(TabDialog.Close) },
            modifier = Modifier.testTag(TAB_MENU_CLOSE_TAG),
        )
    }
    val setColor = actions.onColor
    if (open == TabDialog.Color && setColor != null) {
        TabColorDialog(color, onPick = { onOpen(TabDialog.None); setColor(it) }, onDismiss = { onOpen(TabDialog.None) })
    }
    val rename = actions.onRename
    if (open == TabDialog.Rename && rename != null) {
        RenameTabDialog(title, onConfirm = { onOpen(TabDialog.None); rename(it) }, onDismiss = { onOpen(TabDialog.None) })
    }
    val close = actions.onClose
    if (open == TabDialog.Close && close != null) {
        AlertDialog(
            onDismissRequest = { onOpen(TabDialog.None) },
            title = { Text(stringResource(R.string.tab_close_title)) },
            text = { Text(stringResource(R.string.tab_close_confirm, title)) },
            confirmButton = {
                TextButton(
                    onClick = { onOpen(TabDialog.None); close() },
                    modifier = Modifier.testTag(TAB_CLOSE_CONFIRM_TAG),
                ) { Text(stringResource(R.string.tab_close)) }
            },
            dismissButton = { TextButton(onClick = { onOpen(TabDialog.None) }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun RenameTabDialog(current: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val start = TabName.clean(TabMove.withoutJob(current))
        mutableStateOf(TextFieldValue(start, TextRange(start.length)))
    }
    val clean = TabName.clean(value.text)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tab_rename_title)) },
        text = {
            OutlinedTextField(
                value = value,
                // Typed or pasted text is cut at the helper's limit; control characters never get in.
                onValueChange = { v -> value = if (v.text.codePointCount(0, v.text.length) > TabName.MAX) value else v },
                label = { Text(stringResource(R.string.tab_rename_label)) },
                singleLine = true,
                supportingText = { Text("${clean.codePointCount(0, clean.length)} / ${TabName.MAX}") },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(TAB_RENAME_FIELD_TAG),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(clean) },
                enabled = clean.isNotEmpty(),
                modifier = Modifier.testTag(TAB_RENAME_CONFIRM_TAG),
            ) { Text(stringResource(R.string.tab_rename)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Snackbar text for a rename / close that did not work; null when it did. */
fun tabManageFailure(result: TabManageResult, rename: Boolean): UiText? =
    tabManageFailure(result, if (rename) R.string.tab_rename_failed else R.string.tab_close_failed)

/** Snackbar text for a tab change that did not work, [failed] for the plain failure; null when it did. */
fun tabManageFailure(result: TabManageResult, failed: Int): UiText? = when (result) {
    TabManageResult.Ok -> null
    TabManageResult.HelperTooOld -> UiText(R.string.tab_manage_too_old, INSTALL_COMMAND)
    is TabManageResult.Failed -> when (result.code) {
        "no_such_tab" -> UiText(R.string.tab_manage_gone)
        ItermBridge.CODE_UNAVAILABLE -> UiText(R.string.tab_manage_unavailable)
        else -> UiText(failed)
    }
    TabManageResult.Timeout -> UiText(failed)
}


/** Colour swatches for the tab (as in iTerm2's tab menu), plus „Keine Farbe“. [current] is ticked. */
@Composable
private fun TabColorDialog(current: Int?, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    val colors = if (current != null && current !in TAB_COLORS) TAB_COLORS + current else TAB_COLORS
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tab_color_title)) },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                colors.forEach { rgb ->
                    val chosen = rgb == current
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(Color(0xFF000000.toInt() or rgb))
                            .border(if (chosen) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .selectable(selected = chosen, role = Role.RadioButton, onClick = { onPick(rgb) })
                            .semantics { contentDescription = TabColor.format(rgb) }
                            .testTag(tabColorSwatchTag(rgb)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (chosen) Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(null) }, modifier = Modifier.testTag(TAB_COLOR_NONE_TAG)) {
                Text(stringResource(R.string.tab_color_none))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
