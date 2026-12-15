package io.celox.leitstand.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.BuildConfig
import io.celox.leitstand.R
import io.celox.leitstand.container
import io.celox.leitstand.ui.update.UpdateBanner
import io.celox.leitstand.update.CheckState
import io.celox.leitstand.update.SemVer
import io.celox.leitstand.update.UpdateControls
import io.celox.leitstand.update.UpdatePolicy

/** What the status line under the switch says. */
sealed interface UpdateStatus {
    data object Off : UpdateStatus
    data object NeverChecked : UpdateStatus
    data class Available(val version: String, val checkedAt: Long) : UpdateStatus
    data class Current(val checkedAt: Long) : UpdateStatus
}

/** Pure: the status from the store's values. A pre-release out there is not "available". */
fun updateStatus(enabled: Boolean, latestSeen: String?, checkedAt: Long, installed: String): UpdateStatus = when {
    !enabled -> UpdateStatus.Off
    latestSeen == null || checkedAt <= 0L -> UpdateStatus.NeverChecked
    UpdatePolicy.offerable(latestSeen, installed) -> UpdateStatus.Available(SemVer.parse(latestSeen)!!.display(), checkedAt)
    else -> UpdateStatus.Current(checkedAt)
}

internal const val UPDATE_SWITCH_TAG = "update-switch"

/**
 * The Updates card: the switch (on unless switched off), where things stand, "Check now", and the
 * install card when a newer version is known. Switched off, Leitstand never asks for updates.
 */
@Composable
fun UpdateSection(controls: UpdateControls, onOpenFailed: () -> Unit) {
    val context = LocalContext.current
    val store = remember { context.container.updateStore }
    val tick by remember(store) { store.changes() }.collectAsStateWithLifecycle(initialValue = -1)
    val status = remember(tick) { updateStatus(store.enabled, store.latestSeen, store.checkedAt, BuildConfig.VERSION_NAME) }
    val checking by controls.checking.collectAsStateWithLifecycle(initialValue = CheckState.IDLE)
    val on = status != UpdateStatus.Off
    // Asked only when the check is switched on by hand; the card in the app works without it.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(UPDATE_SWITCH_TAG)
            .toggleable(value = on, role = Role.Switch) { enable ->
                controls.setEnabled(enable)
                if (enable && needsNotificationPermission(context)) {
                    store.markNotificationAsked()
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.update_check_title), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.update_check_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = on, onCheckedChange = null)
    }

    if (on) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                when (status) {
                    is UpdateStatus.Available -> stringResource(R.string.update_status_available, status.version)
                    is UpdateStatus.Current -> stringResource(R.string.update_status_current, BuildConfig.VERSION_NAME)
                    else -> stringResource(R.string.update_status_none)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            val checkedAt = (status as? UpdateStatus.Available)?.checkedAt ?: (status as? UpdateStatus.Current)?.checkedAt
            if (checkedAt != null) {
                Text(
                    stringResource(R.string.update_status_checked, formatTime(context, checkedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = controls::checkNow,
                enabled = checking == CheckState.IDLE,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.update_check_now)) }
            if (checking != CheckState.IDLE) {
                Spacer(Modifier.width(16.dp))
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(if (checking == CheckState.RUNNING) R.string.update_checking else R.string.update_waiting_for_network),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    // The offer itself, with the install button — also shows a running or failed installation.
    UpdateBanner(onOpenFailed = onOpenFailed)
}

private fun formatTime(context: Context, ms: Long): String =
    DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
