package io.celox.leitstand.ledger

import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** How reading the counts of one host stands. */
sealed interface LedgerState {
    /** [progress] in percent while the computer goes through its logs, null while rows are read. */
    data class Reading(val progress: Int?) : LedgerState
    data class Done(val at: Long) : LedgerState
    data object HelperTooOld : LedgerState
    data object Failed : LedgerState
}

sealed interface LedgerAnswer {
    data class Page(val page: LedgerPage) : LedgerAnswer
    data object TooOld : LedgerAnswer
    data object None : LedgerAnswer
}

/** Fetches what is new from every connected computer: when it connects, and when the screen is opened. */
class LedgerSync(
    private val store: LedgerStore,
    private val scope: CoroutineScope,
    private val bridges: () -> Map<Long, ItermBridge>,
    private val label: suspend (Long) -> String,
    /** A computer's helper is ready (again). */
    private val onReady: (Long) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val pollMs: Long = 2_000,
) {
    private val _states = MutableStateFlow<Map<Long, LedgerState>>(emptyMap())
    val states: StateFlow<Map<Long, LedgerState>> = _states.asStateFlow()
    private val running: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Runs for the life of the process: reads from each helper that becomes ready. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun watch(all: Flow<Map<Long, ItermBridge>>) {
        all.flatMapLatest { map ->
            if (map.isEmpty()) flowOf(emptySet())
            else combine(map.map { (id, b) -> combine(b.state, b.caps) { s, _ -> if (s is BridgeState.Ready) id else null } }) { it.filterNotNull().toSet() }
        }.distinctUntilChanged().collect { ready -> ready.forEach { refresh(it, FRESH_MS); onReady(it) } }
    }

    /** All connected computers, unless they were read within [freshMs]. */
    fun refreshAll(freshMs: Long = 0) = bridges().keys.forEach { refresh(it, freshMs) }

    fun refresh(hostId: Long, freshMs: Long = 0) {
        val last = _states.value[hostId]
        if (last is LedgerState.Done && clock() - last.at < freshMs) return
        if (!running.add(hostId)) return
        scope.launch {
            try {
                val bridge = bridges()[hostId] ?: return@launch
                put(hostId, LedgerState.Reading(null))
                put(hostId, read(hostId, label(hostId)) { bridge.ledger(it) })
            } finally {
                running.remove(hostId)
                if (_states.value[hostId] is LedgerState.Reading) put(hostId, LedgerState.Failed)
            }
        }
    }

    private fun put(hostId: Long, s: LedgerState) { _states.value = _states.value + (hostId to s) }

    internal suspend fun read(hostId: Long, name: String, ask: suspend (Long) -> LedgerAnswer): LedgerState {
        var link = store.link(hostId)
        var whole = link == null
        val until = clock() + MAX_MS
        while (true) {
            // One round: every page from where we stand (or from the start), taken in together.
            val rows = ArrayList<DayUse>()
            var since = if (whole) 0L else link!!.rev
            var page: LedgerPage
            while (true) {
                page = when (val a = ask(since)) {
                    is LedgerAnswer.Page -> a.page
                    LedgerAnswer.TooOld -> return LedgerState.HelperTooOld
                    LedgerAnswer.None -> return LedgerState.Failed
                }
                if (!whole && (page.store != link!!.store || page.machine != link.machine)) { whole = true; rows.clear(); since = 0; continue }
                rows += page.rows
                // A computer that never comes to an end, or back to where it was, must not fill the phone.
                val next = page.rev
                if (page.more && (next == null || next <= since || rows.size > MAX_ROWS || clock() > until)) return LedgerState.Failed
                since = next ?: since
                if (!page.more) break
            }
            if (page.machine.isNotEmpty()) {
                if (!store.take(page.machine, page.store, rows, whole)) { whole = true; continue }
                link = HostLink(hostId, page.machine, page.store, since).also { store.link(it, name) }
                whole = false
            }
            if (!page.scanning) return LedgerState.Done(clock())
            if (clock() > until) return LedgerState.Failed
            put(hostId, LedgerState.Reading(page.progress))
            delay(pollMs)
        }
    }

    companion object {
        const val FRESH_MS = 30 * 60 * 1000L
        private const val MAX_ROWS = 300_000
        private const val MAX_MS = 15 * 60 * 1000L
    }
}
