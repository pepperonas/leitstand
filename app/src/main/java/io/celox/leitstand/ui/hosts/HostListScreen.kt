package io.celox.leitstand.ui.hosts

import android.Manifest
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.celox.leitstand.ui.usage.BackdropBlob
import io.celox.leitstand.ui.usage.UsageBackdrop
import io.celox.leitstand.ui.usage.quotaClock
import io.celox.leitstand.ui.usage.rememberBackdropEnabled
import io.celox.leitstand.ui.usage.rememberBackdropMotion
import io.celox.leitstand.ui.usage.usageBackdrop
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.celox.leitstand.R
import io.celox.leitstand.ui.usage.UsageSheet
import io.celox.leitstand.ui.usage.UsageStrip
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.DirsResult
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.LaunchResult
import io.celox.leitstand.iterm.MkdirResult
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.session.TerminalSession
import io.celox.leitstand.ssh.HostTelemetryState
import io.celox.leitstand.ui.connect.HostKeyDialog
import io.celox.leitstand.ui.connect.closedReasonText
import io.celox.leitstand.ui.iterm.AgentLaunchSheet
import io.celox.leitstand.ui.iterm.AgentLaunchViewModel
import io.celox.leitstand.ui.iterm.ItermTabsSection
import io.celox.leitstand.ui.update.UpdateBanner
import io.celox.leitstand.ui.update.shouldAskNotifications
import kotlinx.coroutines.launch

const val START_AGENT_FAB_TAG = "start-agent-fab"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostListScreen(
    vm: HostsViewModel,
    onOpenKeys: () -> Unit,
    onOpenTerminal: (String) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenMirror: (hostId: Long, tabId: String) -> Unit = { _, _ -> },
    onOpenFiles: (hostId: Long) -> Unit = {},
    onOpenLedger: () -> Unit = {},
    addHostSignal: Int = 0,
) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val keys by vm.keyList.collectAsStateWithLifecycle()
    val prompt by vm.prompt.collectAsStateWithLifecycle()
    val editing by vm.editing.collectAsStateWithLifecycle()
    val groups by vm.bridgeGroups.collectAsStateWithLifecycle()
    val caps by vm.bridgeCaps.collectAsStateWithLifecycle()
    val controllable by vm.controllable.collectAsStateWithLifecycle()
    var controlHost by rememberSaveable { mutableStateOf<Long?>(null) }
    val usage by vm.bridgeUsage.collectAsStateWithLifecycle()
    val helperInfos by vm.bridgeHelpers.collectAsStateWithLifecycle()
    val hiddenDetails by vm.hiddenDetails.collectAsStateWithLifecycle()
    val helperUpdates by vm.helperUpdates.collectAsStateWithLifecycle()
    val lostTabs by vm.lostTabs.collectAsStateWithLifecycle()
    var recallHost by rememberSaveable { mutableStateOf<Long?>(null) }
    var usageSheetHost by rememberSaveable { mutableStateOf<Long?>(null) }
    val backends by vm.bridgeBackends.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val expandedTelemetry by vm.expandedTelemetry.collectAsStateWithLifecycle()
    val shareCount by vm.shareCount.collectAsStateWithLifecycle()
    val sharePreparing by vm.sharePreparing.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val openFailedText = stringResource(R.string.open_link_failed)
    val noHostYetText = stringResource(R.string.agent_no_host_yet)
    val addHostActionText = stringResource(R.string.host_add)
    val context = LocalContext.current
    val tabListPrefs = remember(context) { io.celox.leitstand.ui.iterm.TabListPrefs(context) }
    // Open by default; each host's last fold state is restored at start.
    var collapsedLists by remember { mutableStateOf(tabListPrefs.collapsed()) }
    val resources = LocalResources.current
    val listState = rememberLazyListState()
    var pickingMacForAgent by rememberSaveable { mutableStateOf(false) }
    var waitingForBridgeHost by rememberSaveable { mutableStateOf<Long?>(null) }
    var seenAddHostSignal by rememberSaveable { mutableIntStateOf(0) }
    // The FAB shrinks to its icon once the list is scrolled, so it hides less of the tab rows.
    var agentHost by rememberSaveable { mutableStateOf<Long?>(null) }
    var agentOpens by rememberSaveable { mutableIntStateOf(0) }
    val fabExpanded by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 } }

    LaunchedEffect(addHostSignal) {
        if (addHostSignal > seenAddHostSignal) {
            seenAddHostSignal = addHostSignal
            vm.startEdit(null)
        }
    }

    // If the user tapped "Start agent" before the bridge connected, open the sheet once Ready arrives.
    LaunchedEffect(groups, waitingForBridgeHost) {
        val target = waitingForBridgeHost ?: return@LaunchedEffect
        when (groups[target]) {
            is BridgeState.Ready -> {
                waitingForBridgeHost = null
                agentOpens++
                agentHost = target
            }
            is BridgeState.Unavailable -> waitingForBridgeHost = null
            else -> Unit
        }
    }

    // Collected only while this screen is started: of two activity instances the one in front shows it.
    val shareReport by vm.shareReport.collectAsStateWithLifecycle()
    LaunchedEffect(shareReport) { if (shareReport != null) vm.consumeReport() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it.resolve(context)) } }
    LaunchedEffect(vm) { vm.openTerminal.collect(onOpenTerminal) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val hasLiveAgentTab = remember(groups) {
        groups.values.any { st -> (st as? BridgeState.Ready)?.tabs?.any { it.tool != Tool.Shell } == true }
    }
    LaunchedEffect(hasLiveAgentTab) {
        if (!hasLiveAgentTab) return@LaunchedEffect
        val prefs = (context.applicationContext as? io.celox.leitstand.LeitstandApp)?.container?.notificationPrefs ?: return@LaunchedEffect
        if (!prefs.agentWaiting.value && !prefs.agentDone.value) return@LaunchedEffect
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (shouldAskNotifications(Build.VERSION.SDK_INT, granted, prefs.agentPermissionAsked, offerShown = true)) {
            prefs.markAgentPermissionAsked()
            runCatching { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
    // Back in the foreground: reopen the iTerm2 bridges and start live telemetry polling.
    LifecycleResumeEffect(vm) {
        vm.onScreenVisible()
        onPauseOrDispose { vm.onScreenHidden() }
    }

    fun requestStartAgentOnHost(host: HostEntity) {
        if (groups[host.id] is BridgeState.Ready) {
            agentOpens++
            agentHost = host.id
        } else {
            waitingForBridgeHost = host.id
            vm.findItermTabs(host)
            scope.launch {
                snackbar.showSnackbar(resources.getString(R.string.agent_connecting_iterm, host.label.ifBlank { host.hostname }))
            }
        }
    }

    val onStartAgentFab: () -> Unit = {
        val currentRows = rows.orEmpty()
        if (currentRows.isEmpty()) {
            scope.launch {
                val res = snackbar.showSnackbar(message = noHostYetText, actionLabel = addHostActionText)
                if (res == SnackbarResult.ActionPerformed) vm.startEdit(null)
            }
        } else {
            val readyHosts = currentRows.map { it.host }.filter { groups[it.id] is BridgeState.Ready }
            when {
                readyHosts.size == 1 -> {
                    agentOpens++
                    agentHost = readyHosts.single().id
                }
                readyHosts.size > 1 -> pickingMacForAgent = true
                currentRows.size == 1 -> requestStartAgentOnHost(currentRows.single().host)
                else -> pickingMacForAgent = true
            }
        }
    }

    val quotaNow = quotaClock()
    val backdropEnabled = rememberBackdropEnabled()
    val backdropBlobs = remember(usage, quotaNow, backdropEnabled) {
        if (backdropEnabled) UsageBackdrop.blobs(usage, quotaNow) else emptyList()
    }
    val backdropBase = MaterialTheme.colorScheme.background
    val backdropDark = backdropBase.luminance() < 0.5f
    val backdropMotion = rememberBackdropMotion()
    Scaffold(
        modifier = Modifier.testTag(HOSTS_BACKDROP_TAG).usageBackdrop(
            blobs = backdropBlobs,
            base = backdropBase,
            dark = backdropDark,
            animate = backdropMotion,
        ),
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = onOpenLedger) {
                        Icon(Icons.Filled.BarChart, contentDescription = stringResource(R.string.ledger_title))
                    }
                    // Keys and "add host" live in the settings; the bar only leads there.
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title))
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onStartAgentFab,
                icon = {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = if (fabExpanded) null else stringResource(R.string.iterm_start_agent),
                    )
                },
                text = { Text(stringResource(R.string.iterm_start_agent)) },
                expanded = fabExpanded,
                modifier = Modifier.testTag(START_AGENT_FAB_TAG),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val list = rows
        // Below the top bar, so neither the banner nor the refresh indicator hides behind it.
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            UpdateBanner(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                onOpenFailed = { scope.launch { snackbar.showSnackbar(openFailedText) } },
                askNotifications = true,
            )
            if (shareCount > 0 || sharePreparing) {
                ShareBanner(shareCount, sharePreparing, onDiscard = vm::discardShare)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    list == null -> Unit
                    list.isEmpty() -> EmptyHosts(
                        modifier = Modifier.padding(bottom = padding.calculateBottomPadding()),
                        hasKeys = keys.isNotEmpty(),
                        onAddHost = { vm.startEdit(null) },
                    )
                    else -> PullToRefreshBox(
                        isRefreshing = refreshing,
                        onRefresh = vm::refreshBridges,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(
                                start = 16.dp, end = 16.dp,
                                top = 8.dp,
                                bottom = padding.calculateBottomPadding() + FAB_ROOM,
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(list, key = { it.host.id }) { row ->
                                val hasGroup = row.host.id in groups
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    HostCard(
                                        row = row,
                                        telemetryState = telemetry[row.host.id],
                                        telemetryExpanded = row.host.id in expandedTelemetry,
                                        onClick = { vm.onHostClick(row) },
                                        detailsHidden = row.host.id in hiddenDetails,
                                        onToggleDetails = { vm.toggleDetails(row.host) },
                                        onEdit = { vm.startEdit(row.host) },
                                        onControl = if (row.host.id in controllable) ({ controlHost = row.host.id }) else null,
                                        onFindTabs = if (hasGroup) null else ({ vm.findItermTabs(row.host) }),
                                        onToggleTelemetry = { vm.toggleTelemetry(row.host) },
                                        onOpenFiles = { onOpenFiles(row.host.id) },
                                        usage = usage[row.host.id],
                                        backdropBlobs = backdropBlobs,
                                        quotaNow = quotaNow,
                                        dark = backdropDark,
                                        onOpenUsage = { usageSheetHost = row.host.id },
                                        helper = {
                                            HelperBanner(row.host.id, helperInfos[row.host.id],
                                                helperUpdates[row.host.id] ?: HelperUpdate.Idle) { vm.updateHelper(row.host) }
                                        },
                                    )
                                    lostTabs[row.host.id]?.let { lost ->
                                        RecallRow(lost, Modifier.testTag(recallRowTag(row.host.id))) { recallHost = row.host.id }
                                    }
                                    if (hasGroup) {
                                        ItermTabsSection(
                                            usage = usage[row.host.id],
                                            state = groups[row.host.id],
                                            host = row.host.hostname,
                                            onOpenTab = { onOpenMirror(row.host.id, it.id) },
                                            onRetry = { vm.findItermTabs(row.host) },
                                            onStartAgent = null,
                                            onRenameTab = if (ItermBridge.CAP_RENAME in caps[row.host.id].orEmpty()) ({ t, name -> vm.renameTab(row.host.id, t.id, name) }) else null,
                                            onCloseTab = if (ItermBridge.CAP_CLOSE in caps[row.host.id].orEmpty()) ({ t -> vm.closeTab(row.host.id, t.id) }) else null,
                                            onColorTab = if (ItermBridge.CAP_COLOR in caps[row.host.id].orEmpty()) ({ t, c -> vm.colorTab(row.host.id, t.id, c) }) else null,
                                            onKeepTab = if (ItermBridge.CAP_KEEP in caps[row.host.id].orEmpty()) ({ t, on -> vm.keepTab(row.host.id, t.id, on) }) else null,
                                            backend = backends[row.host.id] ?: io.celox.leitstand.iterm.Backend.Iterm2,
                                            collapsed = row.host.id in collapsedLists,
                                            onToggleCollapsed = {
                                                val now = row.host.id !in collapsedLists
                                                collapsedLists = if (now) collapsedLists + row.host.id else collapsedLists - row.host.id
                                                tabListPrefs.setCollapsed(row.host.id, now)
                                            },
                                            onMoveTab = if (ItermBridge.CAP_MOVE in caps[row.host.id].orEmpty()) ({ step -> vm.moveTab(row.host.id, step) }) else null,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    controlHost?.let { id ->
        val host = rows?.firstOrNull { it.host.id == id }?.host
        if (host != null) {
            val target = io.celox.leitstand.keys.MacTarget(host)
            val control = remember(target) { vm.control(host) }
            DisposableEffect(target) { onDispose { vm.controlClosed(host) } }
            ControlSheet(host.label.ifBlank { host.hostname }, control, target, vm.macPasswords,
                onEdit = { controlHost = null; vm.startEdit(host) }, onDismiss = { controlHost = null })
        } else if (rows != null) LaunchedEffect(id) { controlHost = null }
    }

    recallHost?.let { id ->
        val lost = lostTabs[id]
        // Restored, dismissed or taken back by hand meanwhile: nothing left to choose from.
        if (lost == null) LaunchedEffect(id) { recallHost = null }
        else RecallSheet(
            lost,
            onRestore = { ids -> recallHost = null; vm.recall(id, ids) },
            onForget = { recallHost = null; vm.forgetLost(id) },
            onDismiss = { recallHost = null },
        )
    }

    if (pickingMacForAgent) {
        val candidates = rows.orEmpty().map { it.host }
        AlertDialog(
            onDismissRequest = { pickingMacForAgent = false },
            title = { Text(stringResource(R.string.agent_pick_mac_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    candidates.forEach { host ->
                        val ready = groups[host.id] is BridgeState.Ready
                        Surface(
                            onClick = {
                                pickingMacForAgent = false
                                requestStartAgentOnHost(host)
                            },
                            color = if (ready) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Computer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(host.label.ifBlank { host.hostname }, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "${host.username}@${host.hostname}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingMacForAgent = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    usageSheetHost?.let { id ->
        val providers = usage[id]
        val host = rows?.firstOrNull { it.host.id == id }?.host
        if (providers != null && host != null) UsageSheet(providers, host.label.ifBlank { host.hostname }) { usageSheetHost = null }
    }

    editing?.let { form ->
        HostEditSheet(
            form = form,
            keys = keys,
            onChange = vm::updateEdit,
            onSave = { vm.saveEdit() },
            onDelete = if (form.id != 0L) ({ rows?.firstOrNull { it.host.id == form.id }?.let { vm.delete(it.host) } }) else null,
            onDismiss = vm::cancelEdit,
            onManageKeys = { vm.cancelEdit(); onOpenKeys() },
            helper = if (form.id != 0L) ({
                HelperStatusRow(helperInfos[form.id], helperUpdates[form.id] ?: HelperUpdate.Idle) {
                    rows?.firstOrNull { it.host.id == form.id }?.let { vm.updateHelper(it.host) }
                }
            }) else null,
        )
    }

    val launchPrefs = vm.launchPrefs
    val agentCommands = vm.agentCommands
    val sheetHost = agentHost
    if (sheetHost != null && launchPrefs != null && agentCommands != null) {
        val agentVm: AgentLaunchViewModel = viewModel(
            key = "agent-launch-$sheetHost",
            factory = viewModelFactory {
                initializer {
                    AgentLaunchViewModel(
                        sheetHost, launchPrefs, agentCommands,
                        loadDirs = { base -> vm.bridge(sheetHost)?.dirs(base) ?: DirsResult.Failed(ItermBridge.CODE_UNAVAILABLE) },
                        launch = { cwd, command -> vm.bridge(sheetHost)?.launch(cwd, command) ?: LaunchResult.Failed(ItermBridge.CODE_UNAVAILABLE) },
                        createDir = { parent, name -> vm.bridge(sheetHost)?.mkdir(parent, name) ?: MkdirResult.Failed(ItermBridge.CODE_UNAVAILABLE) },
                    )
                }
            },
        )
        val model = agentVm.model
        LaunchedEffect(model, agentOpens) { model.open(agentOpens) }
        val launchedTab by model.launched.collectAsStateWithLifecycle()
        LaunchedEffect(launchedTab) {
            if (launchedTab != null) {
                model.consumeLaunched()?.let { tabId ->
                    model.closed()
                    agentHost = null
                    onOpenMirror(sheetHost, tabId)
                }
            }
        }
        AgentLaunchSheet(model, onDismiss = { model.closed(); agentHost = null })
    }

    prompt?.let { p ->
        HostKeyDialog(
            prompt = p,
            onTrust = { vm.answerPrompt(true) },
            onCancel = { vm.answerPrompt(false) },
            onClose = vm::closeRefused,
        )
    }
}

/** Shared images wait for a session: says so, and lets the user drop them. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ShareBanner(count: Int, preparing: Boolean, onDiscard: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
    ) {
        Row(
            Modifier.heightIn(min = 64.dp).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (preparing) LoadingIndicator(Modifier.size(32.dp))
            else Icon(Icons.Filled.Image, contentDescription = null)
            Spacer(Modifier.width(16.dp))
            Text(
                if (preparing) stringResource(R.string.attachment_preparing)
                else pluralStringResource(R.plurals.share_banner, count, count),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            TextButton(onClick = onDiscard, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.share_discard))
            }
        }
    }
}

fun hostFilesTag(hostId: Long) = "host-files:$hostId"
fun hostShellTag(hostId: Long) = "host-shell:$hostId"

@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HostCard(
    row: HostRow,
    telemetryState: HostTelemetryState?,
    telemetryExpanded: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onControl: (() -> Unit)?,
    onFindTabs: (() -> Unit)?,
    onToggleTelemetry: () -> Unit,
    onOpenFiles: () -> Unit = {},
    usage: List<io.celox.leitstand.iterm.ProviderUsage>? = null,
    backdropBlobs: List<BackdropBlob> = emptyList(),
    quotaNow: Long = 0L,
    dark: Boolean = true,
    onOpenUsage: () -> Unit = {},
    helper: @Composable () -> Unit = {},
    detailsHidden: Boolean = false,
    onToggleDetails: () -> Unit = {},
) {
    val foldState = stringResource(if (detailsHidden) R.string.host_details_folded else R.string.host_details_unfolded)
    val connected = row.sessionState is TerminalSession.State.Open
    val ended = row.sessionState as? TerminalSession.State.Closed
    val hostBlobs = remember(usage, quotaNow) {
        usage?.let { UsageBackdrop.fromProviders(it, quotaNow) }.orEmpty()
    }
    val hasAtmosphere = backdropBlobs.isNotEmpty() || hostBlobs.isNotEmpty()
    val baseCardColor = when {
        connected -> MaterialTheme.colorScheme.secondaryContainer
        hasAtmosphere -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (hasAtmosphere) baseCardColor.copy(alpha = 0.80f) else baseCardColor,
            contentColor = contentColorFor(baseCardColor),
        ),
        border = UsageBackdrop.cardBorder(hostBlobs.ifEmpty { backdropBlobs }, dark),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    // Like a section header: the card folds its details; the shell has its own button.
                    .clickable(
                        onClickLabel = stringResource(if (detailsHidden) R.string.host_details_show else R.string.host_details_hide),
                        onClick = onToggleDetails,
                    )
                    .semantics { stateDescription = foldState }
                    .heightIn(min = 72.dp)
                    .padding(start = 20.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Computer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(row.host.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${row.host.username}@${row.host.hostname}" + if (row.host.port != 22) ":${row.host.port}" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    when {
                        row.connecting -> Text(
                            stringResource(R.string.host_connecting),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        row.sessionState is TerminalSession.State.Connecting -> Text(
                            stringResource(R.string.mirror_reconnecting),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        connected -> Badge(
                            stringResource(R.string.host_connected),
                            MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        ended != null -> {
                            Badge(
                                stringResource(R.string.host_disconnected),
                                MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                closedReasonText(ended.error, row.host.hostname).resolve(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (row.connecting) {
                    LoadingIndicator(Modifier.size(48.dp))
                } else {
                    IconButton(onClick = onClick, modifier = Modifier.testTag(hostShellTag(row.host.id))) {
                        Icon(
                            Icons.Filled.Terminal,
                            contentDescription = stringResource(R.string.host_shell_cd, row.host.label.ifBlank { row.host.hostname }),
                        )
                    }
                    IconButton(onClick = onOpenFiles, modifier = Modifier.testTag(hostFilesTag(row.host.id))) {
                        Icon(
                            Icons.Filled.Folder,
                            contentDescription = stringResource(R.string.files_open_cd, row.host.label.ifBlank { row.host.hostname }),
                        )
                    }
                    if (onFindTabs != null) IconButton(onClick = onFindTabs) {
                        Icon(Icons.Filled.Tab, contentDescription = stringResource(R.string.iterm_find))
                    }
                    // Editing is rare: where the computer can be controlled, it moves into that sheet.
                    if (onControl != null) IconButton(onClick = onControl, modifier = Modifier.testTag(hostControlTag(row.host.id))) {
                        Icon(Icons.Filled.SettingsRemote, contentDescription = stringResource(R.string.control_cd, row.host.label.ifBlank { row.host.hostname }))
                    } else IconButton(onClick = onEdit) {
                        Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.host_edit_cd, row.host.label))
                    }
                }
            }
            helper()
            androidx.compose.animation.AnimatedVisibility(visible = !detailsHidden) {
                Column {
                    usage?.let { UsageStrip(it, onOpen = onOpenUsage) }
                    HostResourcesSection(
                        hostId = row.host.id,
                        hostname = row.host.hostname,
                        state = telemetryState,
                        expanded = telemetryExpanded,
                        onToggleExpanded = onToggleTelemetry,
                    )
                }
            }
        }
    }
}

@Composable
private fun Badge(text: String, container: androidx.compose.ui.graphics.Color, content: androidx.compose.ui.graphics.Color) {
    Surface(color = container, shape = MaterialTheme.shapes.small, modifier = Modifier.padding(top = 4.dp)) {
        Text(
            text, style = MaterialTheme.typography.labelMedium, color = content,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun EmptyHosts(modifier: Modifier, hasKeys: Boolean, onAddHost: () -> Unit) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.Computer, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.empty_state), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(if (hasKeys) R.string.empty_state_hint_with_key else R.string.empty_state_hint),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            FilledTonalButton(onClick = onAddHost, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.host_add))
            }
        }
    }
}

/** Bottom padding of the host list: FAB (56 dp) + its margin (16 dp) + a gap, so the last row can scroll clear of it. */
internal val FAB_ROOM = 104.dp

const val HOSTS_BACKDROP_TAG = "hosts-backdrop"
