package io.celox.leitstand.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import io.celox.leitstand.R
import io.celox.leitstand.security.AppLock
import io.celox.leitstand.ui.security.AuthResult
import io.celox.leitstand.ui.security.Authenticator
import io.celox.leitstand.ui.security.findFragmentActivity

const val APP_LOCK_SWITCH_TAG = "app-lock-switch"

/** What turning the switch needs; replaceable in tests (no prompt under Robolectric). */
fun interface LockConfirm {
    fun confirm(onResult: (AuthResult) -> Unit)
}

/**
 * „App sperren“: optional, off by default. Turning it on and off both need the fingerprint (or
 * the screen lock), so someone holding the unlocked app cannot quietly switch it off.
 */
@Composable
fun SecuritySection(lock: AppLock, confirm: LockConfirm? = null, available: Boolean? = null) {
    val context = LocalContext.current
    val enabled by lock.enabled.collectAsState()
    var liveAvailable by remember { mutableStateOf(available ?: Authenticator.available(context)) }
    if (available == null) {
        androidx.lifecycle.compose.LifecycleResumeEffect(context) {
            liveAvailable = Authenticator.available(context)
            onPauseOrDispose { }
        }
    }
    val canLock = available ?: liveAvailable
    var message by remember { mutableStateOf<Int?>(null) }
    val title = stringResource(R.string.lock_prompt_title)
    val ask = confirm ?: LockConfirm { onResult ->
        val activity = context.findFragmentActivity()
        if (activity == null) onResult(AuthResult.Failed) else Authenticator.prompt(activity, title, null, onResult)
    }

    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(APP_LOCK_SWITCH_TAG)
            .toggleable(value = enabled, enabled = canLock || enabled, role = Role.Switch) { on ->
                message = null
                if (!canLock && confirm == null) {
                    message = R.string.lock_settings_unavailable
                } else {
                    ask.confirm { r ->
                        when (r) {
                            AuthResult.Success -> lock.setEnabled(on)
                            AuthResult.Failed -> message = R.string.lock_settings_failed
                            AuthResult.Cancelled -> Unit
                        }
                    }
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.lock_settings_title), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (canLock || enabled) R.string.lock_settings_hint else R.string.lock_settings_unavailable),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = enabled, onCheckedChange = null, enabled = canLock || enabled)
    }
    message?.let {
        Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}
