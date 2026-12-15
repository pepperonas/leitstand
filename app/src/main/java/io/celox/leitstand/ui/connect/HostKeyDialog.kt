package io.celox.leitstand.ui.connect

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.celox.leitstand.R
import io.celox.leitstand.ssh.HostKeyDecision
import kotlinx.coroutines.CompletableDeferred

/** What the connect flow asks the user about a host key. [where] is `hostname:port`. */
sealed interface HostKeyPrompt {
    val where: String

    /** First contact: trust [decision]'s fingerprint or not. */
    class Confirm(override val where: String, val decision: HostKeyDecision.Unknown, val answer: CompletableDeferred<Boolean>) : HostKeyPrompt

    /** Changed key ([HostKeyDecision.Mismatch]) or new key type ([HostKeyDecision.OtherKeyType]): refused, only shown. */
    class Refused(override val where: String, val decision: HostKeyDecision) : HostKeyPrompt
}

@Composable
fun HostKeyDialog(prompt: HostKeyPrompt, onTrust: () -> Unit, onCancel: () -> Unit, onClose: () -> Unit) {
    when (prompt) {
        is HostKeyPrompt.Confirm -> AlertDialog(
            onDismissRequest = onCancel,
            icon = { Icon(Icons.Filled.Key, contentDescription = null) },
            title = { Text(stringResource(R.string.hostkey_unknown_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.hostkey_unknown_body, prompt.where))
                    Spacer(Modifier.height(12.dp))
                    KeyLine(stringResource(R.string.hostkey_type), prompt.decision.keyType)
                    KeyLine(stringResource(R.string.hostkey_fingerprint), prompt.decision.fingerprint)
                }
            },
            confirmButton = { Button(onClick = onTrust) { Text(stringResource(R.string.hostkey_trust)) } },
            dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
        )

        is HostKeyPrompt.Refused -> AlertDialog(
            // Not dismissable by back or outside tap: the user has to read it and press „Schließen“.
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            icon = { Icon(Icons.Filled.GppBad, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.hostkey_changed_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when (val d = prompt.decision) {
                        is HostKeyDecision.Mismatch -> {
                            Text(stringResource(R.string.hostkey_mismatch_body, prompt.where))
                            Spacer(Modifier.height(12.dp))
                            KeyLine(stringResource(R.string.hostkey_type), d.keyType)
                            KeyLine(stringResource(R.string.hostkey_expected), d.expected)
                            KeyLine(stringResource(R.string.hostkey_actual), d.actual)
                        }
                        is HostKeyDecision.OtherKeyType -> {
                            Text(stringResource(R.string.hostkey_othertype_body, prompt.where))
                            Spacer(Modifier.height(12.dp))
                            KeyLine(stringResource(R.string.hostkey_known_types), d.knownTypes.joinToString())
                            KeyLine(stringResource(R.string.hostkey_presented_type), d.keyType)
                            KeyLine(stringResource(R.string.hostkey_actual), d.fingerprint)
                        }
                        else -> Text(stringResource(R.string.error_host_key_rejected))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.hostkey_refused_hint), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(onClick = onClose) { Text(stringResource(R.string.close)) } },
        )
    }
}

@Composable
private fun KeyLine(label: String, value: String) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(bottom = 8.dp))
}
