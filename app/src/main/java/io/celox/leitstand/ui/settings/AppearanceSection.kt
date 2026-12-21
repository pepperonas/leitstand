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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.ui.usage.BackdropPrefs

internal const val BACKDROP_ANIMATION_SWITCH_TAG = "backdrop-animation-switch"

@Composable
fun AppearanceSection(prefs: BackdropPrefs) {
    val enabled by prefs.enabled.collectAsStateWithLifecycle()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(BACKDROP_ANIMATION_SWITCH_TAG)
            .toggleable(value = enabled, role = Role.Switch, onValueChange = prefs::setEnabled),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_backdrop_title), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.settings_backdrop_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = enabled, onCheckedChange = null)
    }
}
