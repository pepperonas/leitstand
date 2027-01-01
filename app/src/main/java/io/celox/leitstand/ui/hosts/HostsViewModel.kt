package io.celox.leitstand.ui.hosts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.celox.leitstand.AppContainer
import io.celox.leitstand.R
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostPrefs
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.SshKeyEntity
import io.celox.leitstand.images.PendingShare
import io.celox.leitstand.images.ShareReport
import io.celox.leitstand.ui.images.imageErrorText
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.LaunchPrefs
import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.ComputerControl
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.UnavailableReason
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.session.TerminalSession
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.HostResourceSnapshot
import io.celox.leitstand.ssh.DriveKind
import io.celox.leitstand.ssh.HostResources
import io.celox.leitstand.ssh.HostTelemetryState
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ssh.Target
import io.celox.leitstand.ui.UiText
import io.celox.leitstand.ui.connect.HostKeyPrompt
import io.celox.leitstand.ui.connect.connectErrorText
import io.celox.leitstand.iterm.RecallResult
import io.celox.leitstand.iterm.TabManageResult
import io.celox.leitstand.ui.iterm.tabManageFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** [sessionId]/[sessionState]: the host's newest listed session (open or ended), if any. */
data class HostRow(
    val host: HostEntity,
    val sessionId: String?,
    val sessionState: TerminalSession.State?,
    val connecting: Boolean,
)

data class SessionInfo(val id: String, val hostId: Long, val state: TerminalSession.State)

/** Pure: joins hosts with their newest session (the manager lists sessions in open order). */
fun hostRows(hosts: List<HostEntity>, sessions: List<SessionInfo>, connecting: Long?): List<HostRow> {
    val newest = sessions.associateBy { it.hostId } // later entries win
    return hosts.map { h -> newest[h.id].let { HostRow(h, it?.id, it?.state, h.id == connecting) } }
}

class HostsViewModel(
    private val repo: HostRepository,
    private val keys: KeyFactory,
    private val sessions: SessionManager,
    /** Drops the host's "iTerm2 bridge answered here" mark ([io.celox.leitstand.iterm.BridgeHosts.forget]). */
    private val forgetBridgeHost: (Long) -> Unit = {},
    /** Opens/keeps the iTerm2 bridges; null = no iTerm2 groups (tests that do not need them). */
    private val bridgeRegistry: BridgeRegistry? = null,
    /** Hosts on which the helper answered before ([io.celox.leitstand.iterm.BridgeHosts.ids]). */
    private val bridgeHostIds: StateFlow<Set<Long>> = MutableStateFlow(emptySet()),
    /** Images shared from other apps, waiting for the session the user opens next. */
    private val pendingShare: PendingShare? = null,
    /** Per host: base folder, recent folders and read warning of the agent sheet; null = no agent button. */
    val launchPrefs: LaunchPrefs? = null,
    /** The command each agent is started with. */
    val agentCommands: AgentCommands? = null,
    /** Per host: non-secret options such as resuming tmux on connect. */
    private val hostPrefs: HostPrefs? = null,
    /** Optional SSH client for on-demand live resource telemetry when no bridge or shell is open. */
    private val sshClient: SshClient? = null,
    /** Locally persisted usage readings per host so the backdrop renders on frame 0 before SSH connects. */
    private val cachedUsage: StateFlow<Map<Long, List<io.celox.leitstand.iterm.ProviderUsage>>> = MutableStateFlow(emptyMap()),
    /** Clears unsent prompt drafts when a tab is closed from the host list. */
    private val clearTabDraft: (Long, String) -> Unit = { _, _ -> },
    /** Passwords kept for unlocking a Mac, if the user chose that. */
    val macPasswords: io.celox.leitstand.keys.MacPasswords? = null,
    /** A computer answered: a backup that is due can go there. */
    private val onReachable: (Long) -> Unit = {},
) : ViewModel() {

    private val connectingHostId = MutableStateFlow<Long?>(null)
    private val hostKeyMutex = kotlinx.coroutines.sync.Mutex()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val sessionInfos: Flow<List<SessionInfo>> = sessions.sessions.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptyList())
        else combine(list.map { s -> s.state.map { st -> SessionInfo(s.id, s.hostId, st) } }) { it.toList() }
    }

    val rows: StateFlow<List<HostRow>?> = combine(repo.hosts, sessionInfos, connectingHostId, ::hostRows)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val keyList: StateFlow<List<SshKeyEntity>> =
        repo.keys.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The iTerm2 group per host: hosts the helper answered on before and hosts with a bridge
     * (also a failed probe, so its message shows). A null state = not opened yet.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val bridgeGroups: StateFlow<Map<Long, BridgeState?>> = combine(
        (bridgeRegistry?.bridges ?: flowOf(emptyMap())).flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptyMap())
            else combine(map.map { (id, b) -> b.state.map { id to it } }) { it.toMap() }
        },
        bridgeHostIds,
    ) { states, remembered -> (remembered + states.keys).associateWith { states[it] } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Requests each host's helper offers beyond v1 (`rename`, `close` …); missing: none. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val bridgeCaps: StateFlow<Map<Long, Set<String>>> =
        (bridgeRegistry?.bridges ?: flowOf(emptyMap())).flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptyMap())
            else combine(map.map { (id, b) -> b.caps.map { id to it } }) { it.toMap() }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** The AI tools' usage limits per host: instant from local cache, replaced live once the helper answers. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val bridgeUsage: StateFlow<Map<Long, List<io.celox.leitstand.iterm.ProviderUsage>>> = combine(
        (bridgeRegistry?.bridges ?: flowOf(emptyMap())).flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptyMap())
            else combine(map.map { (id, b) -> b.displayUsage.map { id to it } }) { pairs ->
                pairs.mapNotNull { (id, u) -> u?.let { id to it } }.toMap()
            }
        },
        cachedUsage,
        bridgeHostIds,
    ) { live, cached, remembered ->
        cached.filterKeys { it in remembered || it in live } + live
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        cachedUsage.value.filterKeys { it in bridgeHostIds.value },
    )

    /** Per host: the helper's version against the one this app expects, and whether it can update itself. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val bridgeHelpers: StateFlow<Map<Long, HelperInfo>> =
        (bridgeRegistry?.bridges ?: flowOf(emptyMap())).flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptyMap())
            else combine(map.map { (id, b) ->
                combine(b.state, b.helper, b.caps) { st, v, caps ->
                    id to HelperInfo(
                        io.celox.leitstand.iterm.helperState(v, connected = st is io.celox.leitstand.iterm.BridgeState.Ready),
                        v, ItermBridge.CAP_UPDATE in caps,
                    )
                }
            }) { it.toMap() }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _helperUpdates = MutableStateFlow<Map<Long, HelperUpdate>>(emptyMap())

    /** Updates started from the app, per host (absent = idle). */
    val helperUpdates: StateFlow<Map<Long, HelperUpdate>> = _helperUpdates.asStateFlow()

    /**
     * Installs the helper of this app's release on [host]. The daemon restarts afterwards, so the
     * bridge is opened again until the new helper answers (a few tries, the restart takes a moment).
     */
    fun updateHelper(host: HostEntity) {
        val reg = bridgeRegistry ?: return
        val b = reg.bridge(host.id) ?: return
        if (_helperUpdates.value[host.id] is HelperUpdate.Running) return
        _helperUpdates.update { it + (host.id to HelperUpdate.Running) }
        helperJobs[host.id] = viewModelScope.launch {
            val next = when (val r = b.update()) {
                is io.celox.leitstand.iterm.UpdateResult.Done, io.celox.leitstand.iterm.UpdateResult.Dropped ->
                    if (reconnectAfterUpdate(reg, host)) HelperUpdate.Idle else HelperUpdate.Failed(null)
                is io.celox.leitstand.iterm.UpdateResult.Failed -> HelperUpdate.Failed(r.message)
                io.celox.leitstand.iterm.UpdateResult.TooOld -> HelperUpdate.Idle
            }
            _helperUpdates.update { if (next is HelperUpdate.Idle) it - host.id else it + (host.id to next) }
            helperJobs.remove(host.id)
        }
    }

    /** Running helper updates per host, ended when the host is deleted. */
    private val helperJobs = HashMap<Long, kotlinx.coroutines.Job>()

    private suspend fun reconnectAfterUpdate(reg: io.celox.leitstand.iterm.BridgeRegistry, host: HostEntity): Boolean {
        repeat(HELPER_RECONNECT_TRIES) {
            delay(HELPER_RESTART_WAIT_MS)
            reg.close(host.id)
            val nb = reg.ensure(host, force = true) ?: return@repeat
            val st = withTimeoutOrNull(HELPER_READY_TIMEOUT_MS) {
                nb.state.first { it !is io.celox.leitstand.iterm.BridgeState.Connecting }
            }
            // Only the new helper ends the wait: the old daemon may answer once more before it exits.
            if (st is io.celox.leitstand.iterm.BridgeState.Ready &&
                io.celox.leitstand.iterm.helperState(nb.helper.value, connected = true) == io.celox.leitstand.iterm.HelperState.Current
            ) return true
        }
        return false
    }

    /** iTerm2 or tmux per host, from its helper's hello. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val bridgeBackends: StateFlow<Map<Long, io.celox.leitstand.iterm.Backend>> =
        (bridgeRegistry?.bridges ?: flowOf(emptyMap())).flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptyMap())
            else combine(map.map { (id, b) -> b.backend.map { id to it } }) { it.toMap() }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Tabs per host that were open before iTerm2 ended (the computer restarted). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val lostTabs: StateFlow<Map<Long, io.celox.leitstand.iterm.LostTabs>> =
        (bridgeRegistry?.bridges ?: flowOf(emptyMap())).flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptyMap())
            else combine(map.map { (id, b) -> b.lost.map { id to it } }) { it.toMap().filterValues { l -> l.tabs.isNotEmpty() } }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _prompt = MutableStateFlow<HostKeyPrompt?>(null)
    val prompt: StateFlow<HostKeyPrompt?> = _prompt.asStateFlow()

    private val _editing = MutableStateFlow<HostForm?>(null)
    val editing: StateFlow<HostForm?> = _editing.asStateFlow()

    private val _messages = Channel<UiText>(Channel.BUFFERED)
    val messages: Flow<UiText> = _messages.receiveAsFlow()

    /** Session ids to navigate to after a successful connect. */
    private val _openTerminal = Channel<String>(Channel.BUFFERED)
    val openTerminal: Flow<String> = _openTerminal.receiveAsFlow()

    private var connectJob: Job? = null

    private val _telemetry = MutableStateFlow<Map<Long, HostTelemetryState>>(emptyMap())
    val telemetry: StateFlow<Map<Long, HostTelemetryState>> = _telemetry.asStateFlow()

    private val _hiddenDetails = MutableStateFlow(hostPrefs?.hiddenDetails() ?: emptySet())

    /** Hosts whose card shows only its header; their resources are not probed meanwhile. */
    val hiddenDetails: StateFlow<Set<Long>> = _hiddenDetails.asStateFlow()

    /** Folds or unfolds a host card's details (usage limits, resources) and remembers it. */
    fun toggleDetails(host: HostEntity) {
        val hide = host.id !in _hiddenDetails.value
        _hiddenDetails.update { if (hide) it + host.id else it - host.id }
        hostPrefs?.setDetailsHidden(host.id, hide)
    }

    private val _expandedTelemetry = MutableStateFlow<Set<Long>>(emptySet())
    val expandedTelemetry: StateFlow<Set<Long>> = _expandedTelemetry.asStateFlow()

    private val telemetryJobs = HashMap<Long, Job>()
    private val dedicatedTelemetryConnections = HashMap<Long, Connection>()
    private var screenActive = false

    /** How many shared images wait for a session (0: no banner). */
    val shareCount: StateFlow<Int> = (pendingShare?.images?.map { it.size } ?: flowOf(0))
        .stateIn(viewModelScope, SharingStarted.Eagerly, pendingShare?.images?.value?.size ?: 0)

    /** True while a share's images are being prepared. */
    val sharePreparing: StateFlow<Boolean> = pendingShare?.preparing ?: MutableStateFlow(false)

    /** The banner's „Verwerfen“: drops the shared images and deletes their files. */
    fun discardShare() { pendingShare?.discard() }

    /** What came of the last share; held until a visible screen called [consumeReport]. */
    val shareReport: StateFlow<ShareReport?> = pendingShare?.report ?: MutableStateFlow(null)

    /**
     * The host list in front shows the report: one message per cause for refused images, one more if
     * the list was cut. Marks it shown first, so a second (hidden) activity instance does not repeat it.
     */
    fun consumeReport() {
        val share = pendingShare ?: return
        val report = share.report.value ?: return
        share.reportShown()
        report.rejected.map(::imageErrorText).distinctBy { it.id }.forEach { _messages.trySend(it) }
        if (report.truncated) _messages.trySend(UiText(R.string.image_limit_reached))
    }

    fun startEdit(host: HostEntity?) {
        _editing.value = host?.let { HostForm.from(it, tmux = hostPrefs?.tmux(it.id) == true) }
            ?: HostForm(keyId = keyList.value.singleOrNull()?.id)
    }

    fun updateEdit(form: HostForm) { _editing.value = form }
    fun cancelEdit() { _editing.value = null }

    /** Returns the validation; saves and closes the editor only when it is ok. */
    fun saveEdit(): HostForm.Validation? {
        val form = _editing.value ?: return null
        val v = form.validate()
        _editing.value = v.form
        if (!v.ok) return v
        viewModelScope.launch {
            try {
                val previous = if (v.form.id != 0L) rows.value?.firstOrNull { it.host.id == v.form.id }?.host else null
                val entity = v.form.toEntity()
                val hadBridge = previous != null && bridgeRegistry?.bridge(previous.id) != null
                if (previous != null && io.celox.leitstand.keys.MacTarget(previous) != io.celox.leitstand.keys.MacTarget(entity)) {
                    // Before the new address shows anywhere: nothing meant for it (a password least of all) may go to the old one.
                    helperJobs.remove(previous.id)?.cancel()      // it would reopen the bridge, to the old one
                    _helperUpdates.update { it - previous.id }
                    stopTelemetry(previous.id)
                    bridgeRegistry?.close(previous.id)
                }
                val savedId = repo.save(entity)
                val id = if (v.form.id != 0L) v.form.id else savedId
                val savedEntity = entity.copy(id = id)
                hostPrefs?.setTmux(id, v.form.tmux)
                _editing.value = null
                if (previous != null &&
                    (previous.hostname != savedEntity.hostname ||
                        previous.port != savedEntity.port ||
                        previous.username != savedEntity.username ||
                        previous.keyId != savedEntity.keyId)
                ) {
                    stopTelemetry(id)
                    _telemetry.update { it - id }
                    driveKinds.remove(id)
                    val reg = bridgeRegistry
                    if (reg != null && (hadBridge || id in bridgeHostIds.value)) {
                        reg.close(id)
                        reg.ensure(savedEntity, force = true)
                    }
                }
            } catch (e: IllegalArgumentException) {
                _messages.send(UiText(R.string.host_save_failed))
            }
        }
        return v
    }

    /** Ends the host's sessions (and a connect in flight) first, so none outlives its host. */
    fun delete(host: HostEntity) {
        _editing.value = null
        helperJobs.remove(host.id)?.cancel()
        _helperUpdates.update { it - host.id }
        if (connectingHostId.value == host.id) connectJob?.cancel()
        sessions.closeHost(host.id)
        forgetBridgeHost(host.id)
        launchPrefs?.forget(host.id)
        hostPrefs?.forget(host.id)
        macPasswords?.forget(host.id)
        stopTelemetry(host.id)
        _telemetry.update { it - host.id }
        _expandedTelemetry.update { it - host.id }
        _hiddenDetails.update { it - host.id }
        _controllable.update { it - host.id }
        bridgeRegistry?.close(host.id)
        viewModelScope.launch { repo.delete(host.id) }
    }

    /** Opens the host's session (running, or ended with its last screen), or connects. */
    fun onHostClick(row: HostRow) {
        row.sessionId?.let { _openTerminal.trySend(it); return }
        connect(row.host)
    }

    fun connect(host: HostEntity) {
        if (connectJob?.isActive == true) return
        connectJob = viewModelScope.launch {
            connectingHostId.value = host.id
            sessions.closeEnded(host.id)
            val where = "${host.hostname}:${host.port}"
            try {
                val keyEntity = host.keyId?.let { id -> repo.keys.first().firstOrNull { it.id == id } }
                if (keyEntity == null) {
                    _messages.send(UiText(R.string.error_no_key))
                    return@launch
                }
                // BiometricPrompt for keys that need user auth is a follow-up; for now a locked key
                // is reported (connectErrorText recognises UserNotAuthenticatedException).
                val pair = withContext(Dispatchers.Default) { keys.loadKeyPair(keyEntity) }
                val useTmux = hostPrefs?.tmux(host.id) == true
                val session = sessions.open(host, pair, tmux = useTmux) { decision -> askHostKey(where, decision) }
                _openTerminal.send(session.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SshError.HostKeyRejected) {
                // The dialog already tells the user (Refused) or the user said no (Confirm).
            } catch (e: Exception) {
                _messages.send(connectErrorText(e, where))
            } finally {
                connectingHostId.value = null
                // A Refused dialog stays until the user closes it.
                if (_prompt.value is HostKeyPrompt.Confirm) _prompt.value = null
            }
        }
    }

    private suspend fun askHostKey(where: String, decision: HostKeyDecision): Boolean = when (decision) {
        is HostKeyDecision.Unknown -> hostKeyMutex.withLock {
            val answer = CompletableDeferred<Boolean>()
            val confirm = HostKeyPrompt.Confirm(where, decision, answer)
            _prompt.value = confirm
            try { answer.await() } finally {
                if (_prompt.value === confirm) _prompt.value = null
            }
        }
        // Shown until the user closes it; the connection is refused regardless.
        is HostKeyDecision.Mismatch, is HostKeyDecision.OtherKeyType -> {
            (_prompt.value as? HostKeyPrompt.Confirm)?.answer?.complete(false)
            _prompt.value = HostKeyPrompt.Refused(where, decision)
            false
        }
        HostKeyDecision.Trusted -> true
    }

    /**
     * Start screen visible (again): opens the bridges of remembered hosts. A bridge that failed is
     * retried only after its backoff ([BridgeRegistry]), so coming back often never hammers a Mac.
     */
    fun onScreenVisible() {
        setScreenActive(true)
        val reg = bridgeRegistry ?: return
        viewModelScope.launch {
            val ids = bridgeHostIds.value
            repo.hosts.first().filter { it.id in ids }.forEach { reg.ensure(it) }
        }
    }

    fun onScreenHidden() {
        setScreenActive(false)
    }

    private val _controllable = MutableStateFlow(hostPrefs?.controllable() ?: emptySet())
    /** Computers with a "Control" button: screen, lock and sound. */
    val controllable: StateFlow<Set<Long>> = _controllable.asStateFlow()

    /** What the helpers say they can; before the first word of a helper what it said last time counts. */
    private suspend fun rememberControllable() {
        bridgeCaps.collect { all ->
            for ((id, caps) in all) {
                val can = ItermBridge.CAP_CONTROL in caps
                if (caps.isEmpty() || can == (id in _controllable.value)) continue
                hostPrefs?.setControllable(id, can)
                _controllable.update { if (can) it + id else it - id }
            }
        }
    }

    init { viewModelScope.launch { rememberControllable() } }

    /**
     * For the sheet of [host]: over the connection that is there, or one of its own while iTerm2 is silent. Not over a
     * terminal's: that one outlives a change of the address and may still lead to the old computer.
     */
    fun control(host: HostEntity) = ComputerControl({
        withContext(Dispatchers.Main) {
            bridge(host.id)?.activeConnection() ?: getOrOpenTelemetryConnection(host)
        }
    })

    fun controlClosed(host: HostEntity) {
        if (host.id !in _expandedTelemetry.value) closeDedicatedConnection(host.id)
    }

    private var telemetryWatchJob: Job? = null
    private var retryJob: Job? = null

    /**
     * While the list is open, a computer whose terminal did not answer is tried again by itself; how often is up to
     * the backoff of [BridgeRegistry]. An unreachable computer is not: that comes back with the network.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun retrySilentTerminals(reg: BridgeRegistry) {
        fun silent(b: ItermBridge) = (b.state.value as? BridgeState.Unavailable)?.reason == UnavailableReason.ItermNotRunning
        reg.bridges.flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptySet()) else combine(map.values.map { it.state }) { map.filterValues(::silent).keys }
        }.distinctUntilChanged().collectLatest { ids ->
            while (ids.isNotEmpty()) {
                delay(RETRY_LOOK_MS)
                repo.hosts.first().filter { it.id in ids }.forEach { reg.ensure(it) }
            }
        }
    }

    private fun setScreenActive(active: Boolean) {
        if (screenActive == active) return
        screenActive = active
        if (!active) {
            telemetryWatchJob?.cancel()
            telemetryWatchJob = null
            retryJob?.cancel()
            retryJob = null
            telemetryJobs.keys.toList().forEach(::stopTelemetry)
            return
        }
        bridgeRegistry?.let { reg -> retryJob = viewModelScope.launch { retrySilentTerminals(reg) } }
        telemetryWatchJob = viewModelScope.launch {
            combine(repo.hosts, bridgeGroups, sessionInfos, _expandedTelemetry, _hiddenDetails) { hosts, groups, sess, expanded, hidden ->
                hosts.filter { h -> h.id !in hidden }.filter { h ->
                    h.id in expanded ||
                        groups[h.id] is BridgeState.Ready ||
                        sess.any { it.hostId == h.id && it.state is TerminalSession.State.Open }
                }
            }.collect { activeHosts ->
                val wanted = activeHosts.associateBy { it.id }
                (telemetryJobs.keys - wanted.keys).toList().forEach(::stopTelemetry)
                wanted.values.forEach(::ensureTelemetryLoop)
            }
        }
    }

    fun toggleTelemetry(host: HostEntity) {
        val nowExpanded = host.id !in _expandedTelemetry.value
        _expandedTelemetry.update { if (nowExpanded) it + host.id else it - host.id }
        if (nowExpanded && _telemetry.value[host.id] !is HostTelemetryState.Live) {
            _telemetry.update { it + (host.id to HostTelemetryState.Loading) }
        }
        if (screenActive) {
            // Restart loop so expanded polling interval (or closing dedicated connection) applies immediately.
            stopTelemetry(host.id)
            val keepCompact = bridge(host.id)?.activeConnection() != null || sessions.activeConnection(host.id) != null
            if (nowExpanded || keepCompact) ensureTelemetryLoop(host)
        }
    }

    /** Seeds static telemetry for deterministic Compose previews / screenshot tests. */
    internal fun seedTelemetry(hostId: Long, snapshot: HostResourceSnapshot, cpuHistory: List<Float> = listOf(snapshot.cpuPercent)) {
        _telemetry.update {
            it + (hostId to HostTelemetryState.Live(snapshot, cpuHistory, cpuHistory.map { _ -> snapshot.ramPercent }))
        }
    }

    private fun ensureTelemetryLoop(host: HostEntity) {
        if (telemetryJobs[host.id]?.isActive == true) return
        telemetryJobs[host.id] = viewModelScope.launch {
            while (isActive && screenActive) {
                val expanded = host.id in _expandedTelemetry.value
                val sharedConn = bridge(host.id)?.activeConnection() ?: sessions.activeConnection(host.id)
                val conn = sharedConn ?: if (expanded) getOrOpenTelemetryConnection(host) else null
                if (sharedConn != null) closeDedicatedConnection(host.id)
                if (conn != null) {
                    probeOnce(host.id, conn, expanded)
                }
                val interval = if (host.id in _expandedTelemetry.value) {
                    HostResources.EXPANDED_POLL_MS
                } else {
                    HostResources.COLLAPSED_POLL_MS
                }
                delay(interval)
            }
        }
    }

    private suspend fun getOrOpenTelemetryConnection(host: HostEntity): Connection? {
        dedicatedTelemetryConnections[host.id]?.takeIf { it.isConnected }?.let { return it }
        val client = sshClient ?: return null
        val where = "${host.hostname}:${host.port}"
        return try {
            val keyEntity = host.keyId?.let { id -> repo.keys.first().firstOrNull { it.id == id } }
            if (keyEntity == null) {
                _telemetry.update { it + (host.id to HostTelemetryState.Error( io.celox.leitstand.iterm.NoKeyException() )) }
                return null
            }
            val pair = withContext(Dispatchers.Default) { keys.loadKeyPair(keyEntity) }
            client.connect(Target(host.hostname, host.port, host.username, pair)) { decision -> askHostKey(where, decision) }
                .also { dedicatedTelemetryConnections[host.id] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _telemetry.update { prev ->
                if (prev[host.id] is HostTelemetryState.Live) prev else prev + (host.id to HostTelemetryState.Error(e))
            }
            null
        }
    }

    /** The drive kind per host, read once (it does not change while the app runs). */
    private val driveKinds = java.util.concurrent.ConcurrentHashMap<Long, DriveKind>()

    private suspend fun probeOnce(hostId: Long, conn: Connection, expanded: Boolean) {
        try {
            val prevLive = _telemetry.value[hostId] as? HostTelemetryState.Live
            val res = conn.exec(HostResources.PROBE_COMMAND, HostResources.TIMEOUT_MS)
            val drive = driveKinds[hostId] ?: runCatching {
                HostResources.parseDrive(conn.exec(HostResources.DRIVE_COMMAND, HostResources.TIMEOUT_MS).stdout)
            }.getOrNull()?.also { driveKinds[hostId] = it }
            val snap = HostResources.parse(res.stdout, prevLive?.latest?.linuxTicks)?.copy(drive = drive ?: DriveKind.Unknown)
            if (snap != null) {
                _telemetry.update { it + (hostId to HostResources.advance(prevLive, snap)) }
                if (prevLive == null) onReachable(hostId)
            } else if (expanded && prevLive == null && res.stdout.isNotBlank()) {
                _telemetry.update { it + (hostId to HostTelemetryState.Error(null)) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (expanded && _telemetry.value[hostId] !is HostTelemetryState.Live) {
                _telemetry.update { it + (hostId to HostTelemetryState.Error(e)) }
            }
        }
    }

    private fun stopTelemetry(hostId: Long) {
        telemetryJobs.remove(hostId)?.cancel()
        closeDedicatedConnection(hostId)
    }

    private fun closeDedicatedConnection(hostId: Long) {
        val dedicated = dedicatedTelemetryConnections.remove(hostId) ?: return
        // ATOMIC so a close triggered inside onCleared() (after viewModelScope is already cancelled) still runs.
        viewModelScope.launch(NonCancellable + Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            runCatching { dedicated.close() }
        }
    }

    /** Pull-to-refresh: retries every shown bridge that ended (at most every few seconds). */
    fun refreshBridges() {
        val reg = bridgeRegistry ?: return
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            try {
                val ids = bridgeHostIds.value + reg.bridges.value.keys
                repo.hosts.first().filter { it.id in ids }.forEach { reg.ensure(it, force = true) }
                withTimeoutOrNull(REFRESH_SPINNER_MS) {
                    bridgeGroups.first { g -> g.filterKeys { it in ids }.values.none { it == null || it == BridgeState.Connecting } }
                }
            } finally {
                _refreshing.value = false
            }
        }
    }

    /** The host's current bridge (looked up at each call: a retry replaces it). */
    fun bridge(hostId: Long): ItermBridge? = bridgeRegistry?.bridge(hostId)

    /** Renames iTerm2 session [tabId] on [hostId]; the new title comes back through the tab list. */
    fun renameTab(hostId: Long, tabId: String, name: String) {
        viewModelScope.launch {
            val r = bridge(hostId)?.rename(tabId, name) ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            tabManageFailure(r, rename = true)?.let { _messages.send(it) }
        }
    }

    /** Sets a tab's colour in iTerm2 itself (null removes it); it arrives with the next tab list. */
    fun colorTab(hostId: Long, tabId: String, color: Int?) {
        viewModelScope.launch {
            val r = bridge(hostId)?.setTabColor(tabId, color) ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            tabManageFailure(r, R.string.tab_color_failed)?.let { _messages.send(it) }
        }
    }

    /** Fire (the hourly question) on or off; the mark arrives with the next tab list. */
    fun keepTab(hostId: Long, tabId: String, on: Boolean) {
        viewModelScope.launch {
            val r = bridge(hostId)?.setKeep(tabId, on) ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            tabManageFailure(r, R.string.tab_keep_failed)?.let { _messages.send(it) }
        }
    }

    /** Opens tabs from before the restart again; they arrive with the next tab lists. */
    fun recall(hostId: Long, ids: List<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val r = bridge(hostId)?.recall(ids) ?: RecallResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            _messages.send(when {
                r is RecallResult.Ok && r.failed == 0 -> UiText(R.string.recall_done, r.opened)
                r is RecallResult.Ok -> UiText(R.string.recall_some_failed, r.opened, r.failed)
                (r as RecallResult.Failed).code == "recall_busy" -> UiText(R.string.recall_busy)
                else -> UiText(R.string.recall_failed)
            })
        }
    }

    /** Stops offering the tabs from before the restart. */
    fun forgetLost(hostId: Long) {
        viewModelScope.launch {
            val r = bridge(hostId)?.forgetLost() ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            tabManageFailure(r, R.string.recall_forget_failed)?.let { _messages.send(it) }
        }
    }

    /** Moves a tab in iTerm2 itself; the new order arrives with the next tab list. */
    fun moveTab(hostId: Long, step: io.celox.leitstand.ui.iterm.TabMoveStep) {
        viewModelScope.launch {
            val r = bridge(hostId)?.moveTab(step.id, step.to, step.before) ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            tabManageFailure(r, R.string.tab_move_failed)?.let { _messages.send(it) }
        }
    }

    /** Closes iTerm2 session [tabId] on [hostId]; it then leaves the tab list. */
    fun closeTab(hostId: Long, tabId: String) {
        viewModelScope.launch {
            val r = bridge(hostId)?.closeTab(tabId) ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            if (r == TabManageResult.Ok) clearTabDraft(hostId, tabId)
            tabManageFailure(r, rename = false)?.let { _messages.send(it) }
        }
    }

    /** „iTerm2-Tabs suchen“ / retry: probes the helper, asking about an unknown host key. */
    fun findItermTabs(host: HostEntity) {
        val reg = bridgeRegistry ?: return
        val where = "${host.hostname}:${host.port}"
        reg.ensure(host, force = true) { decision -> askHostKey(where, decision) }
    }

    fun answerPrompt(trust: Boolean) {
        (_prompt.value as? HostKeyPrompt.Confirm)?.answer?.complete(trust)
    }

    fun closeRefused() {
        if (_prompt.value is HostKeyPrompt.Refused) _prompt.value = null
    }

    override fun onCleared() {
        setScreenActive(false)
        (_prompt.value as? HostKeyPrompt.Confirm)?.answer?.complete(false)
    }

    companion object {
        const val REFRESH_SPINNER_MS = 10_000L
        /** How often a terminal that did not answer is looked at again while the list is open. */
        const val RETRY_LOOK_MS = 3_000L

        fun factory(c: AppContainer) = viewModelFactory {
            initializer {
                HostsViewModel(
                    c.hosts,
                    c.keys,
                    c.sessions,
                    { id ->
                        c.bridgeHosts.forget(id)
                        c.usageCache.forget(id)
                        c.promptDrafts.clearHost(id)
                        c.processScope.launch { c.ledger.unlink(id) }     // what was counted stays
                        c.backups.prefs.forget(id)
                    },
                    c.bridgeRegistry,
                    c.bridgeHosts.ids,
                    c.pendingShare,
                    c.launchPrefs,
                    c.agentCommands,
                    c.hostPrefs,
                    c.sshClient,
                    c.usageCache.byHost,
                    c.promptDrafts::clear,
                    c.macPasswords,
                    c.backups::onReachable,
                )
            }
        }
    }
}

/** The daemon restarts after an update; the bridge is reopened this often, this far apart. */
private const val HELPER_RECONNECT_TRIES = 6
private const val HELPER_RESTART_WAIT_MS = 1_500L
private const val HELPER_READY_TIMEOUT_MS = 45_000L
