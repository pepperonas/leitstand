package io.celox.leitstand.netlog

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What happened to a connection. */
enum class LogKind {
    /** No SSH connection came about. */
    Failed,

    /** A running connection ended by itself. */
    Lost,

    /** SSH works, but the helper on the computer did not start or gave up. */
    Helper,

    /** It worked, but took long. */
    Slow,

    /** The first connection to a host after a problem. */
    Back,

    /** The phone has another network, VPN or DNS server than before. */
    Network,
}

/** [ms]: how long the server took to answer; null: it did not. [error]: why, or a refusal it answered with. */
data class DnsAnswer(val server: String, val ms: Long?, val error: String? = null)

/** One network of the phone as Android describes it. */
data class NetInfo(
    val transports: List<String>,
    val iface: String?,
    val dns: List<String>,
    /** Android uses encrypted DNS here ("private DNS"); [privateDnsHost]: the server set by hand. */
    val privateDns: Boolean = false,
    val privateDnsHost: String? = null,
    val domains: String? = null,
    /** Android reached the internet over it. */
    val validated: Boolean = true,
)

/** The phone's networks: [active] is the one apps use, [below] what a VPN runs over. */
data class NetState(val active: NetInfo?, val below: List<NetInfo> = emptyList()) {
    /** Every DNS server in use, without repeats. */
    val dnsServers: List<String> get() = (listOfNotNull(active) + below).flatMap { it.dns }.distinct()
    val vpn: Boolean get() = active != null && "vpn" in active.transports
}

/** [lookup]: the phone's own way of resolving [name], as every app uses it. */
data class DnsCheck(val name: String, val lookup: DnsAnswer, val servers: List<DnsAnswer>)

/**
 * [at] / [until]: first and last time of [count] equal events in a row. [code] is one of [LogCode],
 * [detail] the error text; neither ever holds screen contents or keys.
 */
data class LogEvent(
    val at: Long,
    val kind: LogKind,
    val host: String? = null,
    val code: String? = null,
    val detail: String? = null,
    val ms: Long? = null,
    val net: NetState? = null,
    val dns: DnsCheck? = null,
    val until: Long = at,
    val count: Int = 1,
) {
    internal fun sameAs(o: LogEvent) =
        kind == o.kind && host == o.host && code == o.code && net == o.net && kind != LogKind.Back && kind != LogKind.Network
}

/**
 * The last [MAX] connection problems, each with the phone's networks and DNS servers at that moment and
 * whether those servers answered. Stays on the phone: [file] lies outside the backup.
 */
class ConnectionLog(
    private val file: File,
    private val scope: CoroutineScope,
    /** The phone's networks right now. */
    private val network: () -> NetState?,
    /** Asks the DNS servers; takes seconds when they are silent. */
    private val checkDns: suspend (NetState, String?) -> DnsCheck?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _events = MutableStateFlow<List<LogEvent>>(emptyList())

    /** Oldest first. */
    val events: StateFlow<List<LogEvent>> = _events.asStateFlow()
    private val mutex = Mutex()
    private var loaded = false

    fun load() {
        scope.launch { mutex.withLock { loadLocked() } }
    }

    /** Notes a problem. Returns at once; the DNS servers are asked in the background. */
    fun problem(kind: LogKind, host: String?, code: String?, detail: String? = null, ms: Long? = null) {
        val e = LogEvent(now(), kind, host, code, detail?.replace('\n', ' ')?.take(MAX_DETAIL), ms, runCatching(network).getOrNull())
        scope.launch {
            val fresh = mutex.withLock {
                loadLocked()
                val last = _events.value.lastOrNull()
                val again = last != null && last.sameAs(e)
                set(if (again) _events.value.dropLast(1) + last!!.copy(until = e.at, count = last.count + 1, detail = e.detail, ms = e.ms)
                    else _events.value + e)
                !again || last!!.dns == null || e.at - last.until > RECHECK_MS
            }
            if (fresh) attachDns(e)
        }
    }

    /** A connection to [host] stands. Noted only if the last thing noted about it was a problem. */
    fun connected(host: String, ms: Long) {
        val at = now()
        scope.launch {
            mutex.withLock {
                loadLocked()
                val last = _events.value.lastOrNull { it.host == host }?.kind ?: return@withLock
                if (last == LogKind.Back) return@withLock
                set(_events.value + LogEvent(at, LogKind.Back, host, ms = ms, net = runCatching(network).getOrNull()))
            }
        }
    }

    /** The phone's networks may have changed; noted if they did. */
    fun networkChanged() {
        val e = LogEvent(now(), LogKind.Network, net = runCatching(network).getOrNull())
        scope.launch {
            val noted = mutex.withLock {
                loadLocked()
                if (_events.value.lastOrNull { it.net != null }?.net == e.net) return@withLock false
                set(_events.value + e)
                true
            }
            if (noted) attachDns(e)
        }
    }

    fun clear() {
        scope.launch { mutex.withLock { loadLocked(); set(emptyList()) } }
    }

    private suspend fun attachDns(e: LogEvent) {
        val net = e.net?.takeIf { it.active != null } ?: return
        val dns = runCatching { checkDns(net, e.host) }.getOrNull() ?: return
        mutex.withLock {
            val i = _events.value.indexOfLast { it.kind == e.kind && it.host == e.host && it.net == e.net && it.at <= e.at }
            if (i >= 0) set(_events.value.toMutableList().also { it[i] = it[i].copy(dns = dns) })
        }
    }

    private fun loadLocked() {
        if (loaded) return
        loaded = true
        _events.value = runCatching { LogJson.read(file.readText()) }.getOrDefault(emptyList())
    }

    private fun set(list: List<LogEvent>) {
        _events.value = list.takeLast(MAX)
        runCatching {
            val tmp = File(file.path + ".new")
            tmp.writeText(LogJson.write(_events.value))
            tmp.renameTo(file)
        }
    }

    companion object {
        const val FILE = "connection-log.json"
        const val MAX = 300
        private const val MAX_DETAIL = 300
        private const val RECHECK_MS = 60_000L
    }
}

/** The file format; unknown or broken entries are skipped. */
internal object LogJson {
    fun write(events: List<LogEvent>): String = JSONArray(events.map(::event)).toString()

    fun read(text: String): List<LogEvent> {
        val a = JSONArray(text)
        return (0 until a.length()).mapNotNull { i -> runCatching { event(a.getJSONObject(i)) }.getOrNull() }
    }

    private fun event(e: LogEvent) = JSONObject()
        .put("at", e.at).put("until", e.until).put("count", e.count).put("kind", e.kind.name)
        .putOpt("host", e.host).putOpt("code", e.code).putOpt("detail", e.detail).putOpt("ms", e.ms)
        .putOpt("net", e.net?.let { n ->
            JSONObject().putOpt("active", n.active?.let(::info)).put("below", JSONArray(n.below.map(::info)))
        })
        .putOpt("dns", e.dns?.let { d ->
            JSONObject().put("name", d.name).put("lookup", answer(d.lookup)).put("servers", JSONArray(d.servers.map(::answer)))
        })

    private fun event(o: JSONObject) = LogEvent(
        at = o.getLong("at"), until = o.getLong("until"), count = o.getInt("count"), kind = LogKind.valueOf(o.getString("kind")),
        host = o.str("host"), code = o.str("code"), detail = o.str("detail"), ms = o.num("ms"),
        net = o.optJSONObject("net")?.let { NetState(it.optJSONObject("active")?.let(::info), it.getJSONArray("below").objects().map(::info)) },
        dns = o.optJSONObject("dns")?.let { DnsCheck(it.getString("name"), answer(it.getJSONObject("lookup")), it.getJSONArray("servers").objects().map(::answer)) },
    )

    private fun info(n: NetInfo) = JSONObject()
        .put("transports", JSONArray(n.transports)).putOpt("iface", n.iface).put("dns", JSONArray(n.dns))
        .put("privateDns", n.privateDns).putOpt("privateDnsHost", n.privateDnsHost).putOpt("domains", n.domains).put("validated", n.validated)

    private fun info(o: JSONObject) = NetInfo(
        o.getJSONArray("transports").strings(), o.str("iface"), o.getJSONArray("dns").strings(),
        o.getBoolean("privateDns"), o.str("privateDnsHost"), o.str("domains"), o.getBoolean("validated"),
    )

    private fun answer(a: DnsAnswer) = JSONObject().put("server", a.server).putOpt("ms", a.ms).putOpt("error", a.error)
    private fun answer(o: JSONObject) = DnsAnswer(o.getString("server"), o.num("ms"), o.str("error"))

    private fun JSONObject.str(k: String): String? = if (has(k)) getString(k) else null
    private fun JSONObject.num(k: String): Long? = if (has(k)) getLong(k) else null
    private fun JSONArray.strings() = (0 until length()).map(::getString)
    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
}
