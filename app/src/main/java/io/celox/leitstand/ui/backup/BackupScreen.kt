package io.celox.leitstand.ui.backup

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.backup.BackupFile
import io.celox.leitstand.backup.BackupHost
import io.celox.leitstand.backup.Backups
import io.celox.leitstand.backup.BadBackup
import io.celox.leitstand.backup.Choice
import io.celox.leitstand.backup.Draft
import io.celox.leitstand.backup.Encoded
import io.celox.leitstand.backup.NoBackupThere
import io.celox.leitstand.backup.SaveState
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.images.ImageUploadError
import io.celox.leitstand.iterm.NoKeyException
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ssh.RemoteFileError
import io.celox.leitstand.ui.UiText
import io.celox.leitstand.ui.connect.connectErrorText
import io.celox.leitstand.ui.iterm.toolName
import io.celox.leitstand.ui.usage.UsageFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

const val BACKUP_NAMED_TAG = "backup-named"
const val BACKUP_TAKE_TAG = "backup-take"
fun backupAutoTag(hostId: Long) = "backup-auto-$hostId"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(backups: Backups, hosts: List<HostEntity>, onBack: () -> Unit) {
    val draft by backups.draft.collectAsState()
    var said by remember { mutableStateOf<UiText?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val d = draft
            if (d != null) DraftCard(d, backups) { said = it }
            else {
                ExportCard(backups, onSaid = { said = it })
                AutoCard(backups, hosts)
                ImportCard(backups, hosts, onSaid = { said = it })
                Panel(stringResource(R.string.backup_other)) {
                    Quiet(stringResource(R.string.backup_other_hint))
                    val prompt = stringResource(R.string.backup_prompt, EXAMPLE)
                    OutlinedButton(onClick = {
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Leitstand", prompt))
                        said = UiText(R.string.backup_copied)
                    }) { Text(stringResource(R.string.backup_copy_prompt)) }
                }
            }
            said?.let { Text(it.resolve(), Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** The shape another program's data has to take; the same as in docs/backup-format.md. */
internal val EXAMPLE = """{"format":"${BackupFile.FORMAT}","version":${BackupFile.VERSION},
 "computers":[{"name":"MacBook"}],
 "usage":{"columns":[${BackupFile.COLUMNS.joinToString(",") { "\"$it\"" }}],
  "rows":[[0,"2026-12-30","claude","claude-opus-5-6","my-project",1200,350000,0,48000,9100,14,220,35,60]]}}"""

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) = Card(
    Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    shape = MaterialTheme.shapes.extraLarge,
) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SwitchRow(title: String, hint: String?, on: Boolean, tag: String, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag).toggleable(on, role = Role.Switch, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked = on, onCheckedChange = null)
}

@Composable
private fun ExportCard(backups: Backups, onSaid: (UiText) -> Unit) {
    val named by backups.prefs.named.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val holds by produceState<Pair<io.celox.leitstand.backup.BackupData, Encoded>?>(null, named) { value = backups.collect(named) to backups.encoded(named) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            onSaid(try {
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream") }.use { backups.export(it) }
                UiText(R.string.backup_saved_file)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UiText(R.string.backup_write_failed)
            })
        }
    }
    Panel(stringResource(R.string.backup_export)) {
        holds?.let { (d, e) ->
            val days = d.days.distinctBy { it.day }.size
            Quiet(stringResource(R.string.backup_holds, pluralStringResource(R.plurals.backup_days, days, days), pluralStringResource(R.plurals.backup_hosts_n, e.hosts, e.hosts),
                pluralStringResource(R.plurals.backup_commands_n, e.commands, e.commands), pluralStringResource(R.plurals.backup_shortcuts_n, e.shortcuts, e.shortcuts)))
            // The very texts, because no filter knows every secret.
            (d.commands.filterKeys { it.wire !in e.omitted }.map { stringResource(toolName(it.key)) to it.value } + d.shortcuts.filter { it.label !in e.omitted }.map { it.label to it.text }).forEach { (name, text) ->
                Column {
                    Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
            val names = e.omitted.map { o -> Tool.entries.firstOrNull { it.wire == o }?.let { stringResource(toolName(it)) } ?: o }
            if (names.isNotEmpty()) Text(stringResource(R.string.backup_omitted, names.joinToString(", ")), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
        }
        Quiet(stringResource(R.string.backup_holds_not))
        SwitchRow(stringResource(R.string.backup_named), stringResource(R.string.backup_named_hint), named, BACKUP_NAMED_TAG, backups.prefs::setNamed)
        FilledTonalButton(onClick = { save.launch("leitstand-${LocalDate.now()}.json") }) { Text(stringResource(R.string.backup_save_file)) }
    }
}

@Composable
private fun AutoCard(backups: Backups, hosts: List<HostEntity>) = Panel(stringResource(R.string.backup_auto)) {
    val auto by backups.prefs.auto.collectAsState()
    val saved by backups.prefs.saved.collectAsState()
    val states by backups.states.collectAsState()
    if (hosts.isEmpty()) { Quiet(stringResource(R.string.backup_auto_none)); return@Panel }
    Quiet(stringResource(R.string.backup_auto_hint))
    hosts.forEach { h ->
        val on = auto[h.id] == backups.target(h)
        val state = states[h.id]
        val last = saved[h.id]
        val hint = when {
            h.keyId == null -> stringResource(R.string.backup_no_key)
            state == SaveState.Running -> stringResource(R.string.backup_running)
            state is SaveState.Failed -> stringResource(R.string.backup_save_failed, failure(state.cause, h.hostname).resolve())
            last != null -> stringResource(R.string.backup_last, UsageFormat.ago(last, System.currentTimeMillis()) ?: stringResource(R.string.backup_just_now))
            on -> stringResource(R.string.backup_never)
            else -> null
        }
        SwitchRow(h.label.ifBlank { h.hostname }, hint, on, backupAutoTag(h.id)) { backups.setAuto(h, it) }
        if (on && state != SaveState.Running) TextButton(onClick = { backups.saveNow(h.id) }) { Text(stringResource(R.string.backup_now)) }
    }
}

internal fun failure(e: Throwable, host: String): UiText = when (e) {
    is BadBackup -> UiText(when (e.reason) {
        BadBackup.Reason.NotOurs -> R.string.backup_not_ours
        BadBackup.Reason.TooNew -> R.string.backup_too_new
        BadBackup.Reason.Damaged -> R.string.backup_damaged
        BadBackup.Reason.TooBig -> R.string.backup_too_big
    })
    is NoBackupThere -> UiText(R.string.backup_none_there)
    is NoKeyException -> UiText(R.string.backup_no_key)
    is ImageUploadError, is RemoteFileError -> UiText(R.string.backup_remote_failed)
    else -> connectErrorText(e, host)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImportCard(backups: Backups, hosts: List<HostEntity>, onSaid: (UiText) -> Unit) = Panel(stringResource(R.string.backup_import)) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.orEmpty().take(80).ifEmpty { "…" }
                withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri) ?: throw IOException("no stream") }.use { backups.open(it, name) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onSaid(if (e is BadBackup) failure(e, "") else UiText(R.string.backup_read_failed))
            }
        }
    }
    Quiet(stringResource(R.string.backup_import_hint))
    Quiet(stringResource(R.string.backup_new_phone))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, enabled = !busy) { Text(stringResource(R.string.backup_from_file)) }
        hosts.filter { it.keyId != null }.forEach { h ->
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try { backups.fetch(h.id) } catch (e: CancellationException) { throw e } catch (e: Exception) { onSaid(failure(e, h.hostname)) } finally { busy = false }
                }
            }) { Text(stringResource(R.string.backup_from_host, h.label.ifBlank { h.hostname })) }
        }
    }
}

@Composable
private fun Tick(title: String, detail: String?, on: Boolean, mono: Boolean = false, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Checkbox(on, onCheckedChange = null)
    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = if (mono) FontFamily.Monospace else null)
    }
}

@Composable
private fun Head(text: String) = Text(text, Modifier.padding(top = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)

/** What is in a read backup, for the user to choose from. Commands and shortcuts start unticked: they act on the computers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DraftCard(d: Draft, backups: Backups, onSaid: (UiText) -> Unit) {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val known by produceState(emptyList<io.celox.leitstand.ledger.Machine>()) { value = backups.knownMachines() }
    val news = d.news.values.sum()
    var usage by remember(d) { mutableStateOf(news > 0) }
    var hosts by remember(d) { mutableStateOf(d.newHosts.toSet()) }
    var commands by remember(d) { mutableStateOf(emptySet<Tool>()) }
    var unattended by remember(d) { mutableStateOf(false) }
    var shortcuts by remember(d) { mutableStateOf(emptySet<String>()) }
    var belongs by remember(d) { mutableStateOf(emptyMap<String, String?>()) }
    var busy by remember(d) { mutableStateOf(false) }
    val strangers = d.data.machines.filter { it.machine.startsWith(BackupFile.NO_ID) && it.machine in d.news }
    val asksUnattended = d.data.unattended && !backups.unattended
    val empty = news == 0 && d.newHosts.isEmpty() && d.newCommands.isEmpty() && d.newShortcuts.isEmpty() && !asksUnattended
    Panel(stringResource(R.string.backup_import)) {
        val at = d.data.created.takeIf { it.isNotEmpty() }?.let { UsageFormat.ago(Instant.parse(it).toEpochMilli(), System.currentTimeMillis()) ?: stringResource(R.string.backup_just_now) }
        Quiet(if (at == null) stringResource(R.string.backup_found, d.source) else stringResource(R.string.backup_found_at, d.source, at))
        if (empty) Text(stringResource(R.string.backup_nothing))
        if (d.data.days.isNotEmpty() && !empty) {
            if (news == 0) Quiet(stringResource(R.string.backup_usage) + ": " + stringResource(R.string.backup_usage_old))
            else Tick(stringResource(R.string.backup_usage), stringResource(R.string.backup_usage_new, pluralStringResource(R.plurals.backup_days_n, news, news)), usage) { usage = it }
            if (usage && known.isNotEmpty()) strangers.forEach { m ->
                Text(stringResource(R.string.backup_belongs, m.label.ifBlank { stringResource(R.string.ledger_machine) }), style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    known.forEach { k -> FilterChip(m.machine in belongs && belongs[m.machine] == k.machine, { belongs = belongs + (m.machine to k.machine) }, { Text(k.label.ifBlank { stringResource(R.string.ledger_machine) }) }) }
                    FilterChip(m.machine in belongs && belongs[m.machine] == null, { belongs = belongs + (m.machine to null) }, { Text(stringResource(R.string.backup_belongs_new)) })
                }
                Quiet(stringResource(R.string.backup_belongs_hint))
            }
        }
        if (d.newHosts.isNotEmpty()) {
            Head(stringResource(R.string.backup_hosts))
            d.newHosts.forEach { h -> Tick(h.name.ifBlank { h.address }, "${h.user}@${h.address}:${h.port}", h in hosts) { hosts = hosts.with(h, it) } }
        }
        if (d.knownHosts > 0 && !empty) Quiet(stringResource(R.string.backup_known_hosts, d.knownHosts))
        if (d.newShortcuts.isNotEmpty()) {
            Head(stringResource(R.string.backup_shortcuts))
            Quiet(stringResource(R.string.backup_shortcuts_hint))
            d.newShortcuts.forEach { s -> Tick(if (s.send) stringResource(R.string.backup_shortcut_sends, s.label) else s.label, s.text, s.id in shortcuts) { shortcuts = shortcuts.with(s.id, it) } }
        }
        if (d.newCommands.isNotEmpty() || asksUnattended) {
            Head(stringResource(R.string.backup_commands))
            Quiet(stringResource(R.string.backup_commands_hint))
            d.newCommands.forEach { (t, c) -> Tick(stringResource(toolName(t)), c, t in commands, mono = true) { commands = commands.with(t, it) } }
            if (asksUnattended) Tick(stringResource(R.string.backup_unattended), null, unattended) { unattended = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!empty) Button(
                enabled = !busy && (!usage || known.isEmpty() || strangers.all { it.machine in belongs }),
                modifier = Modifier.testTag(BACKUP_TAKE_TAG),
                onClick = {
                    busy = true
                    scope.launch {
                        val r = backups.take(d, Choice(usage, belongs, hosts, commands, unattended, shortcuts))
                        fun n(id: Int, k: Int) = resources.getQuantityString(id, k, k)
                        val text = resources.getString(R.string.backup_taken, n(R.plurals.backup_days_n, r.days), n(R.plurals.backup_hosts_n, r.hosts), n(R.plurals.backup_commands_n, r.commands), n(R.plurals.backup_shortcuts_n, r.shortcuts))
                        onSaid(UiText(R.string.backup_plain, text + if (r.hosts > 0) " " + resources.getString(R.string.backup_taken_keys) else ""))
                    }
                },
            ) { Text(stringResource(R.string.backup_take)) }
            TextButton(onClick = backups::discard) { Text(stringResource(R.string.backup_discard)) }
        }
    }
}

private fun <T> Set<T>.with(x: T, on: Boolean) = if (on) this + x else this - x
