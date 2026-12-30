package io.celox.leitstand.ui.netlog

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.BuildConfig
import io.celox.leitstand.R
import io.celox.leitstand.netlog.ConnectionLog
import io.celox.leitstand.netlog.DnsAnswer
import io.celox.leitstand.netlog.LogEvent
import io.celox.leitstand.netlog.LogHint
import io.celox.leitstand.netlog.LogKind
import io.celox.leitstand.netlog.NetInfo
import io.celox.leitstand.netlog.hints
import io.celox.leitstand.netlog.logText
import java.text.DateFormat
import java.util.Date

/** Failed and lost connections, newest first, each with what the phone's network looked like. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionLogScreen(log: ConnectionLog, onBack: () -> Unit) {
    LaunchedEffect(log) { log.load() }
    val events by log.events.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var asking by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.netlog_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
                actions = {
                    if (events.isNotEmpty()) {
                        IconButton(onClick = { share(context, events) }) { Icon(Icons.Filled.Share, stringResource(R.string.netlog_share)) }
                        IconButton(onClick = { asking = true }) { Icon(Icons.Filled.Delete, stringResource(R.string.netlog_clear)) }
                    }
                },
            )
        },
    ) { padding ->
        if (events.isEmpty()) {
            Text(
                stringResource(R.string.netlog_empty),
                Modifier.padding(padding).padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(events.asReversed()) { EventCard(it) }
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            text = { Text(stringResource(R.string.netlog_clear_q)) },
            confirmButton = { TextButton(onClick = { asking = false; log.clear() }) { Text(stringResource(R.string.netlog_clear)) } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

@Composable
private fun EventCard(e: LogEvent) {
    val bad = e.kind != LogKind.Back && e.kind != LogKind.Network
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        SelectionContainer {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Small(time(e.at), quiet)
                Text(
                    stringResource(title(e.kind)),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                if (e.count > 1) Small(stringResource(R.string.netlog_times, e.count, time(e.until)), quiet)
                hints(e).forEach { Text(stringResource(hintText(it, e)), style = MaterialTheme.typography.bodyMedium) }
                listOfNotNull(
                    e.host, e.code?.takeIf { bad },
                    e.ms?.takeIf { bad }?.let { stringResource(R.string.netlog_took, "%.1f".format(it / 1000.0)) },
                ).takeIf { it.isNotEmpty() }?.let { Small(it.joinToString(" · "), quiet) }
                e.detail?.let { Small(it, quiet) }
                e.net?.let { n ->
                    Small("${stringResource(R.string.netlog_net)}: ${n.active?.let { netText(it) } ?: stringResource(R.string.netlog_none)}", quiet)
                    n.below.forEach { Small("${stringResource(R.string.netlog_below)}: ${netText(it)}", quiet) }
                }
                e.dns?.let { d ->
                    d.servers.forEach { Answer("${stringResource(R.string.netlog_dns)} ${it.server}", it) }
                    Answer(stringResource(R.string.netlog_lookup, d.name), d.lookup)
                } ?: e.net?.dnsServers?.takeIf { it.isNotEmpty() }?.let {
                    Small("${stringResource(R.string.netlog_dns)}: ${it.joinToString()}", quiet)
                }
            }
        }
    }
}

@Composable
private fun Answer(what: String, a: DnsAnswer) {
    val ok = a.ms != null && a.error == null
    val text = if (a.ms == null) stringResource(R.string.netlog_no_answer) else listOfNotNull(stringResource(R.string.netlog_ms, a.ms), a.error).joinToString(", ")
    Small("$what: $text", if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
}

@Composable
private fun Small(text: String, color: Color) = Text(text, style = MaterialTheme.typography.bodySmall, color = color)

@Composable
private fun netText(n: NetInfo): String {
    val names = mapOf("vpn" to "VPN", "wifi" to "WLAN".takeIf { java.util.Locale.getDefault().language == "de" }.orEmpty().ifEmpty { "Wi-Fi" }, "mobile" to "4G/5G", "ethernet" to "Ethernet")
    return listOfNotNull(
        n.transports.joinToString(" + ") { names[it] ?: it }.ifEmpty { n.iface },
        if (n.privateDns) stringResource(R.string.netlog_private, n.privateDnsHost ?: stringResource(R.string.netlog_private_auto)) else null,
        if (n.validated) null else stringResource(R.string.netlog_no_internet),
    ).joinToString(" · ")
}

private fun title(k: LogKind) = when (k) {
    LogKind.Failed -> R.string.netlog_failed
    LogKind.Lost -> R.string.netlog_lost
    LogKind.Helper -> R.string.netlog_helper
    LogKind.Slow -> R.string.netlog_slow
    LogKind.Back -> R.string.netlog_back
    LogKind.Network -> R.string.netlog_network
}

private fun hintText(h: LogHint, e: LogEvent) = when (h) {
    LogHint.NoNetwork -> R.string.netlog_hint_nonetwork
    LogHint.DnsIsTheCause -> R.string.netlog_hint_dnsisthecause
    LogHint.DnsOtherApps -> if (e.host == null) R.string.netlog_hint_dnsonly else R.string.netlog_hint_dnsotherapps
    LogHint.DnsPartly -> R.string.netlog_hint_dnspartly
    LogHint.VpnOff -> R.string.netlog_hint_vpnoff
    LogHint.Busy -> R.string.netlog_hint_busy
    LogHint.Refused -> R.string.netlog_hint_refused
    LogHint.Away -> R.string.netlog_hint_away
    LogHint.Key -> R.string.netlog_hint_key
}

private fun time(at: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(at))

private fun share(context: Context, events: List<LogEvent>) {
    val about = "app ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}"
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, logText(events, about))
    context.startActivity(Intent.createChooser(send, context.getString(R.string.netlog_share)))
}
