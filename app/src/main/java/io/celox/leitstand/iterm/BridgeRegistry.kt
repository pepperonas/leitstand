package io.celox.leitstand.iterm

import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.SshError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One [ItermBridge] per host, shared by the start screen and the mirror view.
 *
 * [BridgeState.Unavailable] is final for a bridge, so retrying means opening a new one. Retries are
 * driven by the UI (screen back in the foreground, pull-to-refresh, a retry button) and throttled
 * here: after a failure the next automatic attempt waits [backoffMs] (doubling up to
 * [MAX_BACKOFF_MS]); an explicit retry ([ensure] with `force`) only waits [MIN_GAP_MS] since the
 * last attempt. Nothing here loops on its own.
 *
 * Main-thread use only (the UI calls it); [close]/[closeAll] are cheap there because
 * [ItermBridge.close] moves its network work off the caller's thread.
 */
class BridgeRegistry(
    private val open: (HostEntity, suspend (HostKeyDecision) -> Boolean) -> ItermBridge,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _bridges = MutableStateFlow<Map<Long, ItermBridge>>(emptyMap())
    val bridges: StateFlow<Map<Long, ItermBridge>> = _bridges.asStateFlow()

    /** [counted]: the failed bridge already added to [failures] (each failure counts once). */
    private class Attempts(var last: Long, var failures: Int, var counted: ItermBridge? = null)
    private val attempts = HashMap<Long, Attempts>()
    private val knownHosts = HashMap<Long, HostEntity>()

    fun bridge(hostId: Long): ItermBridge? = _bridges.value[hostId]

    /**
     * Makes sure [host] has a live bridge (connecting or ready) and returns it; null when a retry
     * is not due yet. [onHostKey] as in [ItermBridges.open] (the default refuses unknown keys).
     */
    @Synchronized
    fun ensure(
        host: HostEntity,
        force: Boolean = false,
        onHostKey: suspend (HostKeyDecision) -> Boolean = { false },
    ): ItermBridge? {
        knownHosts[host.id] = host
        val current = _bridges.value[host.id]
        val now = clock()
        if (current != null) {
            val st = current.state.value
            if (st !is BridgeState.Unavailable) {
                attempts[host.id]?.let { if (st is BridgeState.Ready) it.failures = 0 }
                return current
            }
            val a = countFailure(host.id, current, now)
            val due = if (force) now - a.last >= MIN_GAP_MS else now - a.last >= backoffMs(a.failures)
            if (!due) return null
            current.close()
        }
        val bridge = open(host, onHostKey)
        attempts.getOrPut(host.id) { Attempts(now, 0) }.last = now
        _bridges.value = _bridges.value + (host.id to bridge)
        return bridge
    }

    private fun countFailure(hostId: Long, failed: ItermBridge, now: Long): Attempts {
        val a = attempts.getOrPut(hostId) { Attempts(now, 0) }
        if (a.counted !== failed) { a.failures++; a.counted = failed }
        return a
    }

    /** Ends [hostId]'s bridge (host deleted). The next [ensure] opens a fresh one at once. */
    @Synchronized
    fun close(hostId: Long) {
        attempts.remove(hostId)
        knownHosts.remove(hostId)
        val b = _bridges.value[hostId] ?: return
        _bridges.value = _bridges.value - hostId
        b.close()
    }

    /**
     * Connectivity switched or came back (e.g. Wi-Fi → mobile / Tailscale): clears backoff and
     * immediately reopens bridges that dropped because the host or network was unreachable. Bridges
     * that failed for non-network reasons (missing helper, auth, host key) are left alone.
     */
    @Synchronized
    fun onNetworkChanged() {
        val now = clock()
        attempts.values.forEach { it.failures = 0; it.counted = null; it.last = now - MAX_BACKOFF_MS }
        for ((id, current) in _bridges.value) {
            val st = current.state.value as? BridgeState.Unavailable ?: continue
            if (!isNetworkDrop(st)) continue
            val host = knownHosts[id] ?: continue
            current.close()
            val fresh = open(host) { false }
            attempts.getOrPut(id) { Attempts(now, 0) }.last = now
            _bridges.value = _bridges.value + (id to fresh)
        }
    }

    private fun isNetworkDrop(st: BridgeState.Unavailable): Boolean =
        st.reason == UnavailableReason.Unreachable ||
            st.cause is SshError.Unreachable ||
            st.cause is SshError.Timeout ||
            st.cause is SshError.Disconnected

    /**
     * Ends every bridge (app in the background): the helper restores resized windows on EOF. The
     * next [ensure] opens at once, but the failure count stays, so a Mac that keeps failing is not
     * hammered after every return to the app.
     */
    @Synchronized
    fun closeAll() {
        val all = _bridges.value
        _bridges.value = emptyMap()
        val now = clock()
        all.forEach { (id, b) ->
            if (b.state.value is BridgeState.Unavailable) countFailure(id, b, now)
            b.close()
        }
    }

    companion object {
        const val MIN_GAP_MS = 2_000L
        const val BASE_BACKOFF_MS = 5_000L
        const val MAX_BACKOFF_MS = 60_000L

        /** Wait before the next automatic attempt after [failures] failed ones. */
        fun backoffMs(failures: Int): Long {
            if (failures <= 0) return 0
            val shift = (failures - 1).coerceAtMost(4)
            return (BASE_BACKOFF_MS shl shift).coerceAtMost(MAX_BACKOFF_MS)
        }
    }
}
