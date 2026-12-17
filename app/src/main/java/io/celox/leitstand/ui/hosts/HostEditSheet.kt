package io.celox.leitstand.ui.hosts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.data.SshKeyEntity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostEditSheet(
    form: HostForm,
    keys: List<SshKeyEntity>,
    onChange: (HostForm) -> Unit,
    onSave: () -> HostForm.Validation?,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
    onManageKeys: () -> Unit,
    /** The helper's status (existing hosts only). */
    helper: (@Composable () -> Unit)? = null,
) {
    var errors by remember { mutableStateOf(emptySet<HostForm.Error>()) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp).navigationBarsPadding().imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (form.id == 0L) R.string.host_add else R.string.host_edit),
                style = MaterialTheme.typography.headlineSmall,
            )
            OutlinedTextField(
                value = form.hostname,
                // A pasted „user@host:port“ (several characters at once) is split at once, so the
                // user sees where it went; typed text is split when the field loses focus.
                onValueChange = { v ->
                    val pasted = v.length - form.hostname.length > 1
                    onChange(form.copy(hostname = v).let { if (pasted && '@' in v) it.splitHostField() else it })
                },
                label = { Text(stringResource(R.string.host_hostname)) },
                supportingText = {
                    Text(stringResource(when {
                        HostForm.Error.HOSTNAME_EMPTY in errors -> R.string.host_error_hostname_empty
                        HostForm.Error.HOSTNAME_INVALID in errors -> R.string.host_error_hostname_invalid
                        else -> R.string.host_hostname_hint
                    }))
                },
                isError = HostForm.Error.HOSTNAME_EMPTY in errors || HostForm.Error.HOSTNAME_INVALID in errors,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().onFocusChanged { f ->
                    if (!f.isFocused && ('@' in form.hostname || ':' in form.hostname)) {
                        val split = form.splitHostField()
                        if (split != form) onChange(split)
                    }
                },
            )
            Row {
                OutlinedTextField(
                    value = form.username,
                    onValueChange = { onChange(form.copy(username = it)) },
                    label = { Text(stringResource(R.string.host_username)) },
                    isError = HostForm.Error.USERNAME_EMPTY in errors,
                    supportingText = if (HostForm.Error.USERNAME_EMPTY in errors) {
                        { Text(stringResource(R.string.host_error_username_empty)) }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                OutlinedTextField(
                    value = form.port,
                    onValueChange = { onChange(form.copy(port = it)) },
                    label = { Text(stringResource(R.string.host_port)) },
                    isError = HostForm.Error.PORT_INVALID in errors,
                    supportingText = if (HostForm.Error.PORT_INVALID in errors) {
                        { Text(stringResource(R.string.host_error_port)) }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                    modifier = Modifier.width(112.dp),
                )
            }
            OutlinedTextField(
                value = form.label,
                onValueChange = { onChange(form.copy(label = it)) },
                label = { Text(stringResource(R.string.host_label)) },
                placeholder = { Text(form.hostname) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = form.tmux,
                    role = Role.Switch,
                    onValueChange = { onChange(form.copy(tmux = it)) },
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.host_tmux_title), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.host_tmux_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = form.tmux, onCheckedChange = null)
            }
            KeyPicker(form, keys, onChange, onManageKeys)
            helper?.invoke()

            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End) {
                if (onDelete != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.weight(1f))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { errors = onSave()?.errors ?: emptySet() }) { Text(stringResource(R.string.save)) }
            }
        }
    }
    if (confirmDelete && onDelete != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.host_delete_title)) },
            text = { Text(stringResource(R.string.host_delete_body, form.label.ifBlank { form.hostname })) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyPicker(form: HostForm, keys: List<SshKeyEntity>, onChange: (HostForm) -> Unit, onManageKeys: () -> Unit) {
    if (keys.isEmpty()) {
        Text(stringResource(R.string.host_no_keys), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onManageKeys) { Text(stringResource(R.string.keys_manage)) }
        return
    }
    Text(stringResource(R.string.host_key), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.selectableGroup()) {
        keys.forEach { k ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(selected = k.id == form.keyId, role = Role.RadioButton, onClick = { onChange(form.copy(keyId = k.id)) }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = k.id == form.keyId, onClick = null)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(k.name, style = MaterialTheme.typography.bodyLarge)
                    Text(k.type, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
