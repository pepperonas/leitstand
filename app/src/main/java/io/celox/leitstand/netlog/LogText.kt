package io.celox.leitstand.netlog

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The log as text to send to somebody (or to an agent). English on purpose, like every log. */
fun logText(events: List<LogEvent>, about: String): String = buildString {
    appendLine("Leitstand connection log, $about")
    val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
    events.asReversed().take(MAX_SHARED).forEach { e ->
        appendLine()
        append(f.format(Date(e.at)))
        if (e.count > 1) append(" to ${f.format(Date(e.until))}, ${e.count} times")
        appendLine()
        appendLine(listOfNotNull("  ${e.kind.name.lowercase()}", e.host, e.code, e.ms?.let { "after $it ms" }).joinToString(" · "))
        e.detail?.let { appendLine("  $it") }
        hints(e).takeIf { it.isNotEmpty() }?.let { appendLine("  points to: ${it.joinToString { h -> h.name }}") }
        e.net?.let { n ->
            appendLine("  network: ${n.active?.let(::netText) ?: "none"}")
            n.below.forEach { appendLine("  below: ${netText(it)}") }
        }
        e.dns?.let { d ->
            appendLine("  resolving ${d.name}: ${answerText(d.lookup)}")
            d.servers.forEach { appendLine("  DNS server ${it.server}: ${answerText(it)}") }
        }
    }
}

private fun netText(n: NetInfo) = listOfNotNull(
    n.transports.joinToString("+").ifEmpty { "other" }, n.iface, "DNS ${n.dns.joinToString().ifEmpty { "none" }}",
    if (n.privateDns) "private DNS ${n.privateDnsHost ?: "automatic"}" else "private DNS not in use",
    n.domains?.let { "domains $it" }, if (n.validated) null else "no internet",
).joinToString(" · ")

private fun answerText(a: DnsAnswer) = listOfNotNull(a.ms?.let { "$it ms" } ?: "no answer", a.error).joinToString(", ")

private const val MAX_SHARED = 100
