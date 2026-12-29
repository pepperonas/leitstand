package io.celox.leitstand.ui.hosts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.celox.leitstand.BuildConfig
import io.celox.leitstand.R
import io.celox.leitstand.iterm.HelperState
import io.celox.leitstand.ui.iterm.INSTALL_COMMAND

/** What the app knows about a host's helper: its [state], its [version], whether it can update itself. */
data class HelperInfo(val state: HelperState, val version: String?, val canUpdate: Boolean)

/** An update started from the app. */
sealed interface HelperUpdate {
    data object Idle : HelperUpdate
    data object Running : HelperUpdate
    data class Failed(val message: String?) : HelperUpdate
}

fun helperBannerTag(hostId: Long) = "helper-banner-$hostId"
const val HELPER_UPDATE_TAG = "helper-update"
const val HELPER_COMMAND_TAG = "helper-command"
const val HELPER_STATUS_TAG = "helper-status"

/** The command for a helper that cannot update itself yet (≤ 0.7.0). */
const val HELPER_MANUAL_COMMAND = INSTALL_COMMAND

/**
 * On the host card: only while the helper is outdated (or an update runs or failed). A helper that
 * can update itself gets a button; an older one the command to run once by hand.
 */
@Composable
fun HelperBanner(hostId: Long, info: HelperInfo?, given: HelperUpdate, onUpdate: () -> Unit) {
    val update = effective(info, given)
    val show = info?.state == HelperState.Outdated || update !is HelperUpdate.Idle
    if (!show || info == null) return
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(helperBannerTag(hostId)),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.SystemUpdateAlt, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                Spacer(Modifier.width(12.dp))
                Text(
                    outdatedText(info.version),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.weight(1f),
                )
                if (info.canUpdate) UpdateButton(update, onUpdate)
            }
            UpdateNote(update)
            if (!info.canUpdate) ManualCommand()
        }
    }
}

/** In the host's edit sheet: always one line about the helper, with the button when it helps. */
@Composable
fun HelperStatusRow(info: HelperInfo?, given: HelperUpdate, onUpdate: () -> Unit) {
    val update = effective(info, given)
    Column(Modifier.fillMaxWidth().testTag(HELPER_STATUS_TAG), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val text = when {
                info == null || info.state == HelperState.Unknown -> stringResource(R.string.helper_not_connected)
                info.state == HelperState.Current -> stringResource(R.string.helper_current, info.version ?: BuildConfig.EXPECTED_HELPER)
                else -> outdatedText(info.version)
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (info != null && info.canUpdate && (info.state == HelperState.Outdated || update !is HelperUpdate.Idle)) {
                UpdateButton(update, onUpdate)
            }
        }
        UpdateNote(update)
        if (info != null && info.state == HelperState.Outdated && !info.canUpdate) ManualCommand()
    }
}

/** A failure from before means nothing once the helper is current (e.g. installed by hand). */
private fun effective(info: HelperInfo?, update: HelperUpdate): HelperUpdate =
    if (update is HelperUpdate.Failed && info?.state == HelperState.Current) HelperUpdate.Idle else update

@Composable
private fun outdatedText(version: String?): String =
    if (version != null) stringResource(R.string.helper_outdated, version, BuildConfig.EXPECTED_HELPER)
    else stringResource(R.string.helper_outdated_unknown, BuildConfig.EXPECTED_HELPER)

@Composable
private fun UpdateButton(update: HelperUpdate, onUpdate: () -> Unit) {
    val running = update is HelperUpdate.Running
    FilledTonalButton(onClick = onUpdate, enabled = !running, modifier = Modifier.testTag(HELPER_UPDATE_TAG)) {
        if (running) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(stringResource(if (running) R.string.helper_updating else R.string.helper_update))
    }
}

@Composable
private fun UpdateNote(update: HelperUpdate) {
    if (update is HelperUpdate.Failed) Text(
        if (update.message != null) stringResource(R.string.helper_update_failed, update.message)
        else stringResource(R.string.helper_update_failed_plain),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun ManualCommand() {
    val clipboard = LocalClipboardManager.current
    Column(Modifier.testTag(HELPER_COMMAND_TAG)) {
        Text(stringResource(R.string.helper_manual_hint), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(HELPER_MANUAL_COMMAND, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.weight(1f))
            IconButton(onClick = { clipboard.setText(AnnotatedString(HELPER_MANUAL_COMMAND)) }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.helper_copy_command))
            }
        }
    }
}
