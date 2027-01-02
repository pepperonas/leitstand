package io.celox.leitstand

import io.celox.leitstand.files.FileCache
import io.celox.leitstand.files.FilesOpener
import io.celox.leitstand.files.SshFilesOpener
import android.content.Context
import androidx.annotation.VisibleForTesting
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.Shortcuts
import io.celox.leitstand.status.AgentStatus
import io.celox.leitstand.status.AgentTileService
import io.celox.leitstand.status.AgentWidget
import io.celox.leitstand.iterm.AgentExcerpt
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.PromptDrafts
import io.celox.leitstand.iterm.PromptExcerpt
import io.celox.leitstand.notify.AgentNotifications
import io.celox.leitstand.notify.UsageNotifications
import io.celox.leitstand.notify.AgentReplier
import io.celox.leitstand.notify.BridgeReplyChannel
import io.celox.leitstand.notify.ReplyAction
import io.celox.leitstand.notify.ReplyOutcome
import io.celox.leitstand.notify.ReplyTarget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import io.celox.leitstand.security.AppLock
import io.celox.leitstand.agents.LaunchPrefs
import io.celox.leitstand.data.HostPrefs
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.images.ImagePreparer
import io.celox.leitstand.images.ImageUploader
import io.celox.leitstand.images.PendingShare
import io.celox.leitstand.iterm.BackgroundCloser
import io.celox.leitstand.iterm.BridgeHosts
import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.ItermBridges
import io.celox.leitstand.iterm.NetworkReconnect
import io.celox.leitstand.iterm.UsageCache
import io.celox.leitstand.keys.AndroidKeyVault
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.keys.KeyVault
import io.celox.leitstand.session.BackgroundSupervisor
import io.celox.leitstand.session.NotificationPrefs
import io.celox.leitstand.ui.usage.BackdropPrefs
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.session.SessionService
import io.celox.leitstand.session.TerminalBackendFactory
import io.celox.leitstand.session.TermlibBackendFactory
import io.celox.leitstand.ssh.HostKeyPolicy
import io.celox.leitstand.netlog.ConnectionLog
import io.celox.leitstand.netlog.DnsProbe
import io.celox.leitstand.netlog.LoggingSshClient
import io.celox.leitstand.netlog.PhoneNetwork
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.SshjClient
import io.celox.leitstand.update.AndroidInstallGateway
import io.celox.leitstand.update.ReleaseSource
import io.celox.leitstand.update.UpdateCheckStore
import io.celox.leitstand.update.UpdateControls
import io.celox.leitstand.update.WorkManagerUpdateControls
import io.celox.leitstand.update.UpdateInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import java.io.File

/** Hand-wired dependencies (no DI framework), reached via `context.container`. */
/** How long a notification waits for the agent's screen before it goes out without it. */
private const val EXCERPT_TIMEOUT_MS = 4_000L

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val database: LeitstandDatabase by lazy { LeitstandDatabase.open(appContext) }
    val hosts: HostRepository by lazy { HostRepository(database) }
    val keyVault: KeyVault by lazy { AndroidKeyVault() }
    val keys: KeyFactory by lazy { KeyFactory(keyVault) }

    /** Lives as long as the process: open shells must survive activities and ViewModels. */
    val processScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The phone's networks and their DNS servers. */
    val phoneNetwork: PhoneNetwork by lazy { PhoneNetwork(appContext) }

    /** Connection problems with the network of that moment; outside the backup, never sent anywhere. */
    val connectionLog: ConnectionLog by lazy {
        ConnectionLog(
            File(appContext.noBackupFilesDir, ConnectionLog.FILE),
            CoroutineScope(SupervisorJob() + Dispatchers.IO),
            phoneNetwork::state,
            DnsProbe::check,
        )
    }

    /** Set before the first use of [sshClient] / [sessions] to run the UI against fakes. */
    @VisibleForTesting internal var sshClientOverride: SshClient? = null
    @VisibleForTesting internal var terminalBackendOverride: TerminalBackendFactory? = null

    val sshClient: SshClient by lazy {
        LoggingSshClient(sshClientOverride ?: SshjClient(HostKeyPolicy(hosts, System::currentTimeMillis)), connectionLog)
    }
    val terminalBackends: TerminalBackendFactory get() = terminalBackendOverride ?: TermlibBackendFactory

    val sessions: SessionManager by lazy {
        SessionManager(sshClient, processScope, terminalBackends, uploader = imageUploader, log = connectionLog, keyOf = { host ->
            val key = this.hosts.keys.first().firstOrNull { it.id == host.keyId } ?: error("host ${host.id} has no key")
            withContext(Dispatchers.Default) { keys.loadKeyPair(key) }
        })
    }

    /** Prepares picked images in the app cache; the cache is cleared on every app start. */
    val imagePreparer: ImagePreparer by lazy { ImagePreparer(appContext) }

    val imageUploader: ImageUploader by lazy { ImageUploader() }

    /** Read-only SFTP browsing: its own connection per screen. */
    val filesOpener: FilesOpener by lazy { SshFilesOpener(hosts, keys, sshClient) }

    /** Fetched remote files; the FileProvider exposes only this folder (res/xml/file_paths.xml). */
    val fileCache: FileCache by lazy { FileCache(java.io.File(appContext.cacheDir, FileCache.DIR)) }

    @VisibleForTesting internal var pendingShareOverride: PendingShare? = null

    /** Images shared from other apps, waiting for the session the user opens next. */
    val pendingShare: PendingShare by lazy {
        pendingShareOverride ?: PendingShare(imagePreparer::prepare, imagePreparer::discard, processScope)
    }

    /** Hosts on which the iTerm2 helper answered (plain ids, not secret). */
    val bridgeHosts: BridgeHosts by lazy { BridgeHosts(appContext) }

    /** Last known AI tool quota snapshot per host for instant 0 ms backdrop & strip rendering. */
    val usageCache: UsageCache by lazy { UsageCache(appContext) }

    /** Unsent prompt drafts per `(hostId, tabId)` kept in memory across screen navigation. */
    val promptDrafts: PromptDrafts = PromptDrafts()

    /**
     * Whether the app is in front (set by the process lifecycle). In front everything updates
     * quickly; behind it the helper polls slowly and the limits are read seldom.
     */
    val appInFront = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Opens iTerm2 bridges with the same connect path (keys, host key policy) as sessions. */
    val bridges: ItermBridges by lazy {
        ItermBridges(sshClient, hosts, keys, bridgeHosts, processScope, imageUploader, onUsage = { hostId, providers ->
            usageCache.put(hostId, providers)
            UsageNotifications.check(appContext, notificationPrefs, providers)
        }, live = appInFront, log = connectionLog)
    }

    private val registryLazy: Lazy<BridgeRegistry> = lazy {
        BridgeRegistry({ host, onHostKey -> bridges.open(host, onHostKey) }).also {
            if (supervisorLazy.isInitialized()) backgroundSupervisor.attachRegistry(it)
            processScope.launch { ledgerSync.watch(it.bridges) }
        }
    }

    /** What the agents used day by day, from every computer. */
    val ledger: io.celox.leitstand.ledger.LedgerStore by lazy { io.celox.leitstand.ledger.LedgerStore(io.celox.leitstand.ledger.LedgerDatabase.open(appContext)) }
    val priceSync: io.celox.leitstand.ledger.PriceSync by lazy {
        io.celox.leitstand.ledger.PriceSync(java.io.File(appContext.filesDir, "prices.json"), processScope, { updateStore.enabled })
    }
    val ledgerSync: io.celox.leitstand.ledger.LedgerSync by lazy {
        io.celox.leitstand.ledger.LedgerSync(ledger, processScope, { if (registryLazy.isInitialized()) bridgeRegistry.bridges.value else emptyMap() },
            { id -> hosts.hosts.first().firstOrNull { it.id == id }?.let { h -> h.label.ifBlank { h.hostname } } ?: "" },
            onReady = { backups.onReachable(it) })
    }

    val backups: io.celox.leitstand.backup.Backups by lazy {
        io.celox.leitstand.backup.Backups(hosts, keys, sshClient, imageUploader, ledger, agentCommands, shortcuts, io.celox.leitstand.backup.BackupPrefs(appContext),
            File(appContext.cacheDir, "backup"), BuildConfig.VERSION_NAME, processScope)
    }

    /** The one bridge per host shared by the start screen and the mirror view. */
    val bridgeRegistry: BridgeRegistry by registryLazy

    /** App in the background: end all bridges (resized windows get their size back on EOF). */
    fun closeBridges() {
        if (registryLazy.isInitialized()) bridgeRegistry.closeAll()
    }

    /** Closes the bridges once the app stayed in the background for 30 s. */
    val backgroundCloser: BackgroundCloser by lazy {
        BackgroundCloser(processScope, BackgroundCloser.DELAY_MS) { closeBridges() }
    }

    /** Preferences for background agent notifications (waiting / finished). */
    val notificationPrefs: NotificationPrefs by lazy { NotificationPrefs(appContext) }

    /** Preference for enabling/disabling the animated usage background. */
    val backdropPrefs: BackdropPrefs by lazy { BackdropPrefs(appContext) }

    private val waitingExcerptJobs = java.util.concurrent.ConcurrentHashMap<Pair<Long, String>, kotlinx.coroutines.Job>()

    private val supervisorLazy: Lazy<BackgroundSupervisor> = lazy {
        BackgroundSupervisor(
            scope = processScope,
            sessions = sessions,
            registryProvider = { if (registryLazy.isInitialized()) bridgeRegistry else null },
            onServiceState = { banner -> SessionService.sync(appContext, banner) },
            onAgentWaiting = { hostId, tab ->
                if (notificationPrefs.agentWaiting.value) {
                    notifyWaitingWithExcerpt(hostId, tab)
                }
            },
            onAgentDone = { hostId, tab ->
                val prevWaiting = waitingExcerptJobs.remove(hostId to tab.id)
                prevWaiting?.cancel()
                if (notificationPrefs.agentDone.value) {
                    notifyDoneWithExcerpt(hostId, tab, prevWaiting)
                }
            },
            onAgentLeftWaiting = { hostId, tab ->
                waitingExcerptJobs.remove(hostId to tab.id)?.cancel()
                AgentNotifications.cancelWaiting(appContext, hostId, tab.id)
            },
            onSummary = agentStatus::update,
        ).also { sup ->
            if (registryLazy.isInitialized()) sup.attachRegistry(bridgeRegistry)
        }
    }

    /**
     * Holds the background bridge open while fetching the waiting tab's screen, cancelling any
     * superseded waiting fetch for the same tab and skipping the notification if the agent moved on
     * or the app returned to the foreground before `history` completed.
     */
    private fun notifyWaitingWithExcerpt(hostId: Long, tab: ItermTab) {
        val key = hostId to tab.id
        val prev = waitingExcerptJobs.remove(key)
        prev?.cancel()
        val release = if (supervisorLazy.isInitialized()) backgroundSupervisor.hold() else ({})
        val job = processScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var stillWaiting = true
            val excerpt = try {
                prev?.join()
                excerptOf(hostId, tab.id, PromptExcerpt::question).also {
                    val st = if (registryLazy.isInitialized()) bridgeRegistry.bridge(hostId)?.state?.value else null
                    if (st is io.celox.leitstand.iterm.BridgeState.Ready) {
                        val liveTab = st.tabs.firstOrNull { it.id == tab.id }
                        stillWaiting = liveTab?.status == io.celox.leitstand.iterm.Status.Waiting
                    }
                }
            } finally {
                release()
            }
            if (stillWaiting && !appInFront.value) {
                AgentNotifications.waiting(appContext, hostId, tab, excerpt)
            }
        }
        waitingExcerptJobs[key] = job
        job.invokeOnCompletion { waitingExcerptJobs.remove(key, job) }
        job.start()
    }

    /**
     * Holds the background bridge open while fetching a finished agent's screen, awaiting any
     * cancelled waiting-excerpt `history` request first so the bridge slot for `tab.id` is free.
     */
    private fun notifyDoneWithExcerpt(hostId: Long, tab: ItermTab, prevWaiting: kotlinx.coroutines.Job?) {
        val release = if (supervisorLazy.isInitialized()) backgroundSupervisor.hold() else ({})
        processScope.launch {
            val excerpt = try {
                prevWaiting?.join()
                excerptOf(hostId, tab.id, PromptExcerpt::summary)
            } finally {
                release()
            }
            if (!appInFront.value) {
                AgentNotifications.done(appContext, hostId, tab, excerpt)
            }
        }
    }

    /** The end of a tab's screen read as a question or summary; empty if the helper does not answer in time. */
    private suspend fun excerptOf(hostId: Long, tabId: String, read: (List<String>) -> AgentExcerpt): AgentExcerpt {
        val bridge = if (registryLazy.isInitialized()) bridgeRegistry.bridge(hostId) else null
        val lines = bridge?.history(tabId, PromptExcerpt.SCREEN_LINES, EXCERPT_TIMEOUT_MS) ?: return AgentExcerpt.EMPTY
        return read(PromptExcerpt.plain(lines))
    }

    /** Answers from agent notifications; reconnects to the host's helper when the app is in the background. */
    val agentReplier: AgentReplier by lazy {
        AgentReplier { hostId ->
            val host = hosts.hosts.first().firstOrNull { it.id == hostId } ?: return@AgentReplier null
            val bridge = bridgeRegistry.ensure(host, force = true) ?: bridgeRegistry.bridge(hostId) ?: return@AgentReplier null
            BridgeReplyChannel(bridge)
        }
    }

    /** [agentReplier] with the bridges held open for the duration (the app may be in the background). */
    suspend fun replyToAgent(target: ReplyTarget, action: ReplyAction): ReplyOutcome {
        val release = backgroundSupervisor.hold()
        return try {
            agentReplier.reply(target.hostId, target.tabId, target.fingerprint, action)
        } finally {
            release()
        }
    }

    /** Keeps open SSH sessions and background running-agent checks alive via [SessionService]. */
    val backgroundSupervisor: BackgroundSupervisor by supervisorLazy

    /** Reconnects unreachable bridges and broken terminals automatically when Wi-Fi / cellular / VPN changes in foreground. */
    val networkReconnect: NetworkReconnect by lazy {
        NetworkReconnect(appContext) {
            if (registryLazy.isInitialized()) bridgeRegistry.onNetworkChanged()
            sessions.retryNow()
        }
    }

    /** The optional fingerprint lock of the app's screens (Settings → Sicherheit). */
    val appLock: AppLock by lazy { AppLock(appContext) }

    /** The command each agent is started with (Settings → „Agenten-Befehle“). */
    val agentCommands: AgentCommands by lazy { AgentCommands(appContext) }

    /** Counts for the home-screen widget and the Quick Settings tile. */
    val agentStatus = AgentStatus { s ->
        AgentWidget.push(appContext, s)
        AgentTileService.push(appContext)
    }

    /** The user's prompt shortcuts for the mirror (Settings → Agenten). */
    val shortcuts: Shortcuts by lazy { Shortcuts(appContext) }

    /** Per host: base folder, recent folders and the read warning of the agent sheet. */
    val launchPrefs: LaunchPrefs by lazy { LaunchPrefs(appContext) }

    /** Per host: non-secret terminal preferences such as resuming tmux on connect. */
    val hostPrefs: HostPrefs by lazy { HostPrefs(appContext) }
    val macPasswords: io.celox.leitstand.keys.MacPasswords by lazy { io.celox.leitstand.keys.AndroidMacPasswords(appContext) }

    /** The update switch and what the last check found. */
    val updateStore: UpdateCheckStore by lazy { UpdateCheckStore(appContext) }

    /** In-app update: download into the cache ("update/", apart from the attachments), verify, install. */
    val updateInstaller: UpdateInstaller by lazy {
        UpdateInstaller(ReleaseSource(), installGateway, File(appContext.cacheDir, "update"), processScope, Dispatchers.IO)
    }

    /** Android's installer; holds the session and its confirmation screen until the result. */
    val installGateway: AndroidInstallGateway by lazy { AndroidInstallGateway(appContext) }

    @VisibleForTesting internal var updateControlsOverride: UpdateControls? = null

    /** Switch and "Check now" of the settings screen (WorkManager behind it). */
    val updateControls: UpdateControls by lazy { updateControlsOverride ?: WorkManagerUpdateControls(appContext) }
}
