package io.celox.leitstand.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.agents.Shortcuts
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.security.AppLock
import io.celox.leitstand.container
import io.celox.leitstand.session.NotificationPrefs
import io.celox.leitstand.ui.usage.BackdropPrefs
import io.celox.leitstand.update.UpdateControls
import kotlinx.coroutines.launch

const val SETTINGS_ADD_HOST_TAG = "settings-add-host"

/** Settings: hosts, updates, notifications, agent commands and About. Opened from the host list's top bar. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onAddHost: (() -> Unit)? = null,
    onOpenKeys: (() -> Unit)? = null,
    onOpenLog: (() -> Unit)? = null,
    onOpenBackup: (() -> Unit)? = null,
    controls: UpdateControls = LocalContext.current.container.updateControls,
    agentCommands: AgentCommands = LocalContext.current.container.agentCommands,
    notificationPrefs: NotificationPrefs = LocalContext.current.container.notificationPrefs,
    backdropPrefs: BackdropPrefs = LocalContext.current.container.backdropPrefs,
    appLock: AppLock = LocalContext.current.container.appLock,
    shortcuts: Shortcuts = LocalContext.current.container.shortcuts,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val openFailedText = stringResource(R.string.open_link_failed)
    val onOpenFailed: () -> Unit = { scope.launch { snackbar.showSnackbar(openFailedText) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (onAddHost != null) {
                SettingsCard(stringResource(R.string.settings_hosts)) {
                    Text(
                        stringResource(R.string.settings_hosts_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onAddHost,
                            modifier = Modifier.heightIn(min = 48.dp).testTag(SETTINGS_ADD_HOST_TAG),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.host_add))
                        }
                        if (onOpenKeys != null) {
                            OutlinedButton(
                                onClick = onOpenKeys,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Filled.Key, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.keys_manage))
                            }
                        }
                    }
                }
            }
            // Order: what you work with (computers, agents, shortcuts), what reaches you
            // (notifications), what protects it (lock), then app maintenance and about.
            SettingsCard(stringResource(R.string.settings_agents)) { AgentCommandsSection(agentCommands) }
            SettingsCard(stringResource(R.string.settings_shortcuts)) { ShortcutsSection(shortcuts) }
            SettingsCard(stringResource(R.string.settings_appearance)) { AppearanceSection(backdropPrefs) }
            SettingsCard(stringResource(R.string.settings_notifications)) { NotificationsSection(notificationPrefs, onOpenFailed) }
            if (onOpenBackup != null) SettingsCard(stringResource(R.string.backup_title)) {
                Text(
                    stringResource(R.string.backup_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(onClick = onOpenBackup, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.backup_open))
                }
            }
            if (onOpenLog != null) SettingsCard(stringResource(R.string.netlog_title)) {
                Text(
                    stringResource(R.string.netlog_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(onClick = onOpenLog, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.netlog_open))
                }
            }
            SettingsCard(stringResource(R.string.settings_security)) { SecuritySection(appLock) }
            SettingsCard(stringResource(R.string.settings_updates)) { UpdateSection(controls, onOpenFailed) }
            SettingsCard(stringResource(R.string.settings_about)) { AboutSection(onOpenFailed) }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}
