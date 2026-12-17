package io.celox.leitstand.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.session.NotificationPrefs

internal const val NOTIFICATION_WAITING_SWITCH_TAG = "notification-waiting-switch"
internal const val NOTIFICATION_DONE_SWITCH_TAG = "notification-done-switch"
internal const val NOTIFICATION_USAGE_SWITCH_TAG = "notification-usage-switch"
internal const val NOTIFICATION_ALLOW_TAG = "notification-allow-button"

@Composable
fun NotificationsSection(prefs: NotificationPrefs, onOpenFailed: () -> Unit) {
    val context = LocalContext.current
    val waiting by prefs.agentWaiting.collectAsStateWithLifecycle()
    val done by prefs.agentDone.collectAsStateWithLifecycle()
    var permitted by remember { mutableStateOf(notificationsPermitted(context)) }
    var appEnabled by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }

    LifecycleResumeEffect(context) {
        permitted = notificationsPermitted(context)
        appEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose { }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permitted = notificationsPermitted(context)
        appEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (!granted && !permitted) openNotificationSettings(context, onOpenFailed)
    }

    fun askIfNeeded() {
        if (needsRuntimePermission(context)) {
            prefs.markAgentPermissionAsked()
            runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    NotificationToggleRow(
        title = stringResource(R.string.notifications_waiting_title),
        hint = stringResource(R.string.notifications_waiting_hint),
        checked = waiting,
        tag = NOTIFICATION_WAITING_SWITCH_TAG,
        onToggle = { enable ->
            prefs.setAgentWaiting(enable)
            if (enable) askIfNeeded()
        },
    )

    NotificationToggleRow(
        title = stringResource(R.string.notifications_done_title),
        hint = stringResource(R.string.notifications_done_hint),
        checked = done,
        tag = NOTIFICATION_DONE_SWITCH_TAG,
        onToggle = { enable ->
            prefs.setAgentDone(enable)
            if (enable) askIfNeeded()
        },
    )

    val usage by prefs.usageAlerts.collectAsStateWithLifecycle()
    NotificationToggleRow(
        title = stringResource(R.string.settings_notify_usage),
        hint = stringResource(R.string.settings_notify_usage_summary),
        checked = usage,
        tag = NOTIFICATION_USAGE_SWITCH_TAG,
        onToggle = { enable ->
            prefs.setUsageAlerts(enable)
            if (enable) askIfNeeded()
        },
    )

    // Show the warning/action only when Android actually blocks notifications (disabled in system
    // settings, or the runtime permission was already asked and denied).
    val blocked = !appEnabled || (prefs.agentPermissionAsked && !permitted)
    if ((waiting || done || usage) && blocked) {
        Text(
            stringResource(R.string.notifications_blocked_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        OutlinedButton(
            onClick = {
                if (needsRuntimePermission(context)) {
                    prefs.markAgentPermissionAsked()
                    if (runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }.isFailure) {
                        openNotificationSettings(context, onOpenFailed)
                    }
                } else {
                    openNotificationSettings(context, onOpenFailed)
                }
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag(NOTIFICATION_ALLOW_TAG),
        ) {
            Text(stringResource(R.string.notifications_allow))
        }
    }
}

@Composable
private fun NotificationToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    tag: String,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

private fun needsRuntimePermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

internal fun notificationsPermitted(context: Context): Boolean =
    !needsRuntimePermission(context) && NotificationManagerCompat.from(context).areNotificationsEnabled()

private fun openNotificationSettings(context: Context, onOpenFailed: () -> Unit) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(intent) }.isFailure) onOpenFailed()
}
