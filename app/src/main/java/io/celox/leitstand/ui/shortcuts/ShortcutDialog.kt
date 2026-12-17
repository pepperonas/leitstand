package io.celox.leitstand.ui.shortcuts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.agents.Shortcut
import io.celox.leitstand.agents.Shortcuts

const val SHORTCUT_LABEL_TAG = "shortcut-label"
const val SHORTCUT_TEXT_TAG = "shortcut-text"
const val SHORTCUT_SEND_TAG = "shortcut-send"
const val SHORTCUT_SAVE_TAG = "shortcut-save"
const val SHORTCUT_DELETE_TAG = "shortcut-delete"

/** Add ([editing] null) or change a shortcut; „Löschen“ only for an existing one. */
@Composable
fun ShortcutDialog(
    editing: Shortcut?,
    onSave: (Shortcut) -> Unit,
    onDelete: (Shortcut) -> Unit,
    onDismiss: () -> Unit,
) {
    var label by rememberSaveable { mutableStateOf(editing?.label.orEmpty()) }
    var text by rememberSaveable { mutableStateOf(editing?.text.orEmpty()) }
    var send by rememberSaveable { mutableStateOf(editing?.send ?: true) }
    val valid = Shortcuts.clean(Shortcut("x", label, text, send)) != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (editing == null) R.string.shortcut_add else R.string.shortcut_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.replace('\n', ' ').take(Shortcuts.MAX_LABEL) },
                    label = { Text(stringResource(R.string.shortcut_label)) },
                    placeholder = { Text(stringResource(R.string.shortcut_label_hint)) },
                    singleLine = true,
                    supportingText = { Text("${label.length} / ${Shortcuts.MAX_LABEL}") },
                    modifier = Modifier.fillMaxWidth().testTag(SHORTCUT_LABEL_TAG),
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(Shortcuts.MAX_TEXT) },
                    label = { Text(stringResource(R.string.shortcut_text)) },
                    placeholder = { Text(stringResource(R.string.shortcut_text_hint)) },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().testTag(SHORTCUT_TEXT_TAG),
                )
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(SHORTCUT_SEND_TAG)
                        .toggleable(value = send, role = Role.Switch) { send = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.shortcut_send), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(if (send) R.string.shortcut_send_on else R.string.shortcut_send_off),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Switch(checked = send, onCheckedChange = null)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(Shortcut(editing?.id ?: Shortcuts.newId(), label, text, send)) },
                enabled = valid,
                modifier = Modifier.testTag(SHORTCUT_SAVE_TAG),
            ) { Text(stringResource(R.string.shortcut_save)) }
        },
        dismissButton = {
            Row {
                if (editing != null) TextButton(onClick = { onDelete(editing) }, modifier = Modifier.testTag(SHORTCUT_DELETE_TAG)) {
                    Text(stringResource(R.string.shortcut_delete), color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
