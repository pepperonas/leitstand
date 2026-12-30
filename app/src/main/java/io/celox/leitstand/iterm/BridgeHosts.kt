package io.celox.leitstand.iterm

import io.celox.leitstand.images.ImageUploader
import android.content.Context
import androidx.core.content.edit
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.netlog.ConnectionLog
import io.celox.leitstand.netlog.LogCode
import io.celox.leitstand.netlog.LogKind
import io.celox.leitstand.netlog.LoggingSshClient
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.Target
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Host ids on which `leitstand-iterm` has answered, so the start screen opens a bridge for them.
 * Not secret (plain ids), hence not in StorageNames / not excluded from backups.
 */
class BridgeHosts(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _ids = MutableStateFlow(load())
    val ids: StateFlow<Set<Long>> = _ids.asStateFlow()

    fun has(hostId: Long): Boolean = hostId in _ids.value

    fun remember(hostId: Long) = update { it + hostId }
    fun forget(hostId: Long) = update { it - hostId }

    @Synchronized
    private fun update(f: (Set<Long>) -> Set<Long>) {
        val next = f(_ids.value)
        if (next == _ids.value) return
        _ids.value = next
        prefs.edit { putStringSet(KEY, next.map(Long::toString).toSet()) }
    }

    private fun load(): Set<Long> = prefs.getStringSet(KEY, emptySet()).orEmpty().mapNotNull(String::toLongOrNull).toSet()

    companion object {
        const val PREFS = "leitstand_bridge"
        private const val KEY = "hosts"
    }
}

/** Thrown into [BridgeState.Unavailable.cause] when the host has no usable key configured. */
class NoKeyException : Exception("host has no SSH key")

/**
 * Opens [ItermBridge]s with the same connect path as terminal sessions (host's key from the vault,
 * host key policy of [client]) and keeps [BridgeHosts] up to date: a bridge that got its tab list
 * marks the host, `NotInstalled` unmarks it.
 */
class ItermBridges(
    private val client: SshClient,
    private val repo: HostRepository,
    private val keys: KeyFactory,
    private val bridgeHosts: BridgeHosts,
    private val scope: CoroutineScope,
    private val uploader: ImageUploader = ImageUploader(),
    /** Every new reading of a host's AI tool limits (for the warnings). */
    private val onUsage: (Long, List<ProviderUsage>) -> Unit = { _, _ -> },
    /** Whether the app is in front (every bridge runs fast then, slowly otherwise). */
    private val live: kotlinx.coroutines.flow.StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(true),
    private val log: ConnectionLog? = null,
) {
    /**
     * [onHostKey] as in [SshClient.connect]; the default refuses unknown keys, so a background
     * bridge never trusts a key without asking (pass the dialog's callback to ask).
     */
    fun open(host: HostEntity, onHostKey: suspend (HostKeyDecision) -> Boolean = { false }): ItermBridge {
        val trace = BridgeTrace(host.hostname, log)
        return ItermBridge(host.id, {
            val keyEntity = host.keyId?.let { id -> repo.keys.first().firstOrNull { it.id == id } }
                ?: throw NoKeyException()
            val pair = withContext(Dispatchers.Default) { keys.loadKeyPair(keyEntity) }
            client.connect(Target(host.hostname, host.port, host.username, pair), onHostKey).also { trace.connected() }
        }, scope, onState = { track(host.id, it); trace.on(it) }, onUsage = { onUsage(host.id, it) }, uploader = uploader, live = live)
    }

    private fun track(hostId: Long, s: BridgeState) {
        when (s) {
            is BridgeState.Ready -> bridgeHosts.remember(hostId)
            is BridgeState.Unavailable -> if (s.reason == UnavailableReason.NotInstalled || s.reason == UnavailableReason.WindowsNotSetUp) bridgeHosts.forget(hostId)
            BridgeState.Connecting -> Unit
        }
    }
}

/** Notes what goes wrong with a bridge once its SSH connection stands (before that the SSH client does). */
internal class BridgeTrace(
    private val host: String,
    private val log: ConnectionLog?,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private var since: Long? = null
    private var ready = false

    @Synchronized fun connected() { since = nowMs() }

    @Synchronized
    fun on(s: BridgeState) {
        val ms = nowMs() - (since ?: return)
        when (s) {
            is BridgeState.Ready -> if (!ready) {
                ready = true
                if (ms > LoggingSshClient.SLOW_MS) log?.problem(LogKind.Slow, host, null, ms = ms)
            }
            is BridgeState.Unavailable -> log?.problem(
                if (ready) LogKind.Lost else LogKind.Helper, host,
                s.cause?.let(LogCode::of) ?: s.reason.name, s.message ?: s.cause?.let(LogCode::detail),
                ms.takeUnless { ready },
            )
            BridgeState.Connecting -> Unit
        }
    }
}
