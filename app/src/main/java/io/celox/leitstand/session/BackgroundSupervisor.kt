package io.celox.leitstand.session

import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.status.AgentSummary
import io.celox.leitstand.iterm.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** What the foreground service displays while keeping connections alive. */
data class ServiceBanner(
    val openSshCount: Int,
    /** Non-null when exactly one SSH session is open (tapping the notification opens it directly). */
    val singleSessionId: String?,
    val watchingAgents: Boolean,
) {
    val needed: Boolean get() = openSshCount > 0 || watchingAgents
}

/**
 * Coordinates background lifetime without extra servers:
 * - While at least one SSH shell is open or coming back after a break, keeps [SessionService] up.
 * - When the app goes to the background (`onStop`):
 *   - After [closeDelayMs] (30 s), always restores resized iTerm2 windows so the Mac is never left
 *     in phone format, and closes the bridges unless an agent is currently [Status.Running].
 *   - While an agent is [Status.Running] in the background (up to [maxAgentWatchMs], 30 min), keeps
 *     the bridge open via [SessionService], fires [onAgentWaiting] if any tab transitions into
 *     [Status.Waiting], and closes the bridges + stops the service as soon as no agent runs any more.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundSupervisor(
    private val scope: CoroutineScope,
    private val sessions: SessionManager,
    private val registryProvider: () -> BridgeRegistry?,
    private val closeDelayMs: Long = CLOSE_DELAY_MS,
    private val maxAgentWatchMs: Long = MAX_AGENT_WATCH_MS,
    private val onServiceState: (ServiceBanner) -> Unit,
    private val onAgentWaiting: (hostId: Long, tab: ItermTab) -> Unit,
    private val onAgentDone: (hostId: Long, tab: ItermTab) -> Unit = { _, _ -> },
    /** A tab that was waiting goes on (answered at the Mac or from a notification). */
    private val onAgentLeftWaiting: (hostId: Long, tab: ItermTab) -> Unit = { _, _ -> },
    /** Counts for the widget and the tile, on every change of an open bridge's tabs. */
    private val onSummary: (AgentSummary) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val inBackground = MutableStateFlow(false)
    /** Work that needs the bridges open in the background (an answer from a notification). */
    private val holds = MutableStateFlow(0)
    private val backgroundCapReached = MutableStateFlow(false)
    private var gracePassed = false
    private var stopTimerJob: Job? = null
    private var maxWatchJob: Job? = null
    private var lastServiceBanner: ServiceBanner? = null
    /** `(hostId to tabId) -> last seen tab`; transitions into [Status.Waiting] while backgrounded notify once. */
    private val seenTabs = HashMap<Pair<Long, String>, ItermTab>()

    /**
     * Set once a [BridgeRegistry] exists so its flows join supervision. Declared BEFORE `init`:
     * on `Dispatchers.Main.immediate` the collector below starts inside the constructor and reads
     * this field at once — declared after `init` it was still null and the app crashed on start.
     */
    private val registryReady = MutableStateFlow<BridgeRegistry?>(null)

    init {
        val openSessions: Flow<List<TerminalSession>> = sessions.sessions.flatMapLatest { list ->
            if (list.isEmpty()) flowOf(emptyList())
            else combine(list.map { s -> s.state.map { st -> s to st } }) { pairs ->
                pairs.filter { it.second !is TerminalSession.State.Closed }.map { it.first }
            }
        }

        val bridgeTabs: Flow<Map<Long, List<ItermTab>>> = MutableStateFlow(Unit).flatMapLatest {
            // Re-evaluated lazily once a registry exists; before that, empty.
            registryFlow()
        }

        scope.launch {
            combine(openSessions, bridgeTabs, inBackground, backgroundCapReached, holds) { ssh, tabsByHost, bg, capped, _ ->
                updateTabTransitions(tabsByHost, notify = bg)
                onSummary(AgentSummary.of(tabsByHost, clock()))
                val anyRunning = tabsByHost.values.any { tabs -> tabs.any { it.status == Status.Running || it.hint == "queued" } }
                val heldNow = holds.value
                if (bg && (gracePassed || capped) && (!anyRunning || capped) && heldNow == 0) {
                    registryProvider()?.closeAll()
                }
                val watching = bg && ((anyRunning && !capped) || heldNow > 0)
                ServiceBanner(
                    openSshCount = ssh.size,
                    singleSessionId = ssh.singleOrNull()?.id,
                    watchingAgents = watching,
                )
            }.distinctUntilChanged().collect { banner ->
                if (banner != lastServiceBanner) {
                    lastServiceBanner = banner
                    onServiceState(banner)
                }
            }
        }
    }

    /**
     * Keeps the bridges open until the returned function is called, also in the background after
     * the grace period. Calling it twice releases once.
     */
    fun hold(): () -> Unit {
        holds.update { it + 1 }
        val released = AtomicBoolean(false)
        return {
            if (released.compareAndSet(false, true)) {
                holds.update { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    fun attachRegistry(registry: BridgeRegistry) {
        if (registryReady.value === registry) return
        registryReady.value = registry
    }

    private fun registryFlow(): Flow<Map<Long, List<ItermTab>>> = registryReady.flatMapLatest { reg ->
        reg?.bridges?.flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptyMap())
            // Only bridges that are Ready: a host still connecting is not "connected, all quiet".
            else combine(map.map { (hostId, b) ->
                b.state.map { st -> hostId to (st as? BridgeState.Ready)?.tabs }
            }) { pairs -> pairs.mapNotNull { (h, tabs) -> tabs?.let { h to it } }.toMap() }
        } ?: flowOf(emptyMap())
    }

    private fun updateTabTransitions(tabsByHost: Map<Long, List<ItermTab>>, notify: Boolean) {
        val activeKeys = HashSet<Pair<Long, String>>()
        for ((hostId, tabs) in tabsByHost) {
            for (tab in tabs) {
                val key = hostId to tab.id
                activeKeys += key
                val old = seenTabs.put(key, tab)
                val prev = old?.status
                val changed = prev == Status.Waiting && old.hint != tab.hint
                if (prev == Status.Waiting && (changed || tab.status != Status.Waiting)) onAgentLeftWaiting(hostId, tab)
                // Notify only on real transitions while backgrounded: into Waiting (needs input),
                // or from Running into Done (a running task completed its turn).
                if (notify && prev != null) {
                    if ((prev != Status.Waiting || changed) && tab.status == Status.Waiting) {
                        onAgentWaiting(hostId, tab)
                    } else if (prev == Status.Running && tab.status == Status.Done) {
                        onAgentDone(hostId, tab)
                    }
                }
            }
        }
        val iter = seenTabs.entries.iterator()
        while (iter.hasNext()) {
            val (key, prevTab) = iter.next()
            if (key in activeKeys) continue
            val hostConnected = key.first in tabsByHost
            if (hostConnected) {
                // Tab vanished from an active bridge (closed on the Mac): dismiss any waiting notification.
                iter.remove()
                if (prevTab.status == Status.Waiting) onAgentLeftWaiting(key.first, prevTab)
            } else if (prevTab.status != Status.Waiting) {
                // Bridge temporarily closed: drop non-waiting entries, keep Waiting ones so a later
                // reconnect dismisses stale notifications if the agent moved on or closed meanwhile.
                iter.remove()
            }
        }
    }

    fun onStart() {
        stopTimerJob?.cancel()
        stopTimerJob = null
        maxWatchJob?.cancel()
        maxWatchJob = null
        gracePassed = false
        backgroundCapReached.value = false
        inBackground.value = false
    }

    fun onStop() {
        registryProvider()?.let(::attachRegistry)
        gracePassed = false
        backgroundCapReached.value = false
        inBackground.value = true

        stopTimerJob?.cancel()
        stopTimerJob = scope.launch {
            delay(closeDelayMs)
            gracePassed = true
            val reg = registryProvider() ?: return@launch
            val bridges = reg.bridges.value.values.toList()
            val anyRunning = bridges.any { b ->
                (b.state.value as? BridgeState.Ready)?.tabs?.any { it.status == Status.Running || it.hint == "queued" } == true
            }
            if ((!anyRunning || backgroundCapReached.value) && holds.value == 0) {
                reg.closeAll()
            } else {
                // Keep watching the tab list, but give resized Mac windows their desktop size back.
                bridges.forEach { b -> scope.launch { b.restore() } }
            }
        }

        maxWatchJob?.cancel()
        maxWatchJob = scope.launch {
            delay(maxAgentWatchMs)
            backgroundCapReached.value = true
            if (holds.value == 0) {
                registryProvider()?.closeAll()
            }
        }
    }

    companion object {
        const val CLOSE_DELAY_MS = 30_000L
        const val MAX_AGENT_WATCH_MS = 30 * 60_000L
    }
}
