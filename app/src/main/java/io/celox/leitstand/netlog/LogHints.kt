package io.celox.leitstand.netlog

import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ssh.toSshError
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/** [LogEvent.code] of a connection error. */
object LogCode {
    const val TIMEOUT = "timeout"
    const val SLOW = "slow"
    const val REFUSED = "refused"
    const val NO_ROUTE = "no_route"
    const val UNKNOWN_HOST = "unknown_host"
    const val AUTH = "auth"
    const val HOST_KEY = "host_key"
    const val DISCONNECTED = "disconnected"

    fun of(t: Throwable): String {
        val chain = generateSequence(t) { it.cause.takeIf { c -> c !== it } }.take(16).toList()
        return when (t.toSshError()) {
            is SshError.Slow -> SLOW
            is SshError.Timeout -> TIMEOUT
            is SshError.AuthFailed -> AUTH
            is SshError.HostKeyRejected -> HOST_KEY
            is SshError.Unreachable -> when {
                chain.any { it is UnknownHostException } -> UNKNOWN_HOST
                chain.any { it is NoRouteToHostException } -> NO_ROUTE
                chain.any { it is ConnectException && "refused" in it.message.orEmpty() } -> REFUSED
                else -> NO_ROUTE
            }
            is SshError.Disconnected -> DISCONNECTED
        }
    }

    /** The error's own words, from the innermost cause that has some. */
    fun detail(t: Throwable): String? =
        generateSequence(t) { it.cause.takeIf { c -> c !== it } }.take(16).lastOrNull { !it.message.isNullOrBlank() }
            ?.let { "${it.javaClass.simpleName}: ${it.message}" }
}

/** What an event points to. */
enum class LogHint {
    NoNetwork,

    /** The host's name could not be resolved: DNS is the cause. */
    DnsIsTheCause,

    /** DNS does not work, but the host is an IP address: other apps suffer, this connection does not. */
    DnsOtherApps,

    /** Some DNS servers are silent, another one answers. */
    DnsPartly,

    /** A Tailscale address, and no VPN is on. */
    VpnOff,
    Busy, Refused, Away, Key,
}

fun isIpAddress(host: String): Boolean = ':' in host || host.split('.').let { p -> p.size == 4 && p.all { it.toIntOrNull() in 0..255 } }

private fun isTailscale(host: String): Boolean =
    host.endsWith(".ts.net") || host.startsWith("fd7a:115c:a1e0:") ||
        (isIpAddress(host) && host.split('.').let { it.size == 4 && it[0] == "100" && it[1].toInt() in 64..127 })

/** The likely causes of [e], the most telling first; empty when nothing stands out. */
fun hints(e: LogEvent): List<LogHint> = buildList {
    val net = e.net
    if (e.kind == LogKind.Back) return@buildList
    if (net != null && net.active == null) { add(LogHint.NoNetwork); return@buildList }
    val problem = e.kind != LogKind.Network
    val silent = e.dns?.servers.orEmpty().filter { it.ms == null || it.error != null }
    val lookupFails = e.dns?.lookup?.ms == null && e.dns != null
    val byName = e.host != null && !isIpAddress(e.host)
    val vpnOff = problem && e.host != null && net != null && !net.vpn && isTailscale(e.host)
    if (vpnOff) add(LogHint.VpnOff)
    if (problem && byName && !vpnOff && (e.code == LogCode.UNKNOWN_HOST || lookupFails)) add(LogHint.DnsIsTheCause)
    when (e.code) {
        LogCode.SLOW -> add(LogHint.Busy)
        LogCode.REFUSED -> add(LogHint.Refused)
        LogCode.TIMEOUT, LogCode.NO_ROUTE -> if (isEmpty()) add(LogHint.Away)
        LogCode.AUTH, LogCode.HOST_KEY -> add(LogHint.Key)
    }
    if (e.kind == LogKind.Slow && LogHint.Busy !in this) add(LogHint.Busy)
    if (LogHint.DnsIsTheCause !in this) {
        if (lookupFails) add(LogHint.DnsOtherApps) else if (silent.isNotEmpty()) add(LogHint.DnsPartly)
    }
}
