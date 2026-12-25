package io.celox.leitstand.status

import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Status
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the widget and the Quick Settings tile show: counts only, no host, folder or prompt text
 * (the home screen is seen by anyone holding the phone). [onlyWaiting] is the one waiting tab when
 * exactly one waits, so a tap can open it directly.
 */
data class AgentSummary(
    val connected: Boolean,
    val waiting: Int,
    val running: Int,
    val onlyWaiting: Pair<Long, String>? = null,
    /** When this summary was made, for „Stand 14:03“ — a widget can outlive the process that wrote it. */
    val at: Long = 0,
) {
    enum class Kind { Offline, Waiting, Running, Quiet }

    val kind: Kind get() = when {
        !connected -> Kind.Offline
        waiting > 0 -> Kind.Waiting
        running > 0 -> Kind.Running
        else -> Kind.Quiet
    }

    /** Same content, time ignored: whether a widget update is worth it. */
    fun sameAs(other: AgentSummary) = copy(at = 0) == other.copy(at = 0)

    companion object {
        val OFFLINE = AgentSummary(connected = false, waiting = 0, running = 0)

        /** From the tabs of every bridge that is open right now (Ready). */
        fun of(tabsByHost: Map<Long, List<ItermTab>>, now: Long): AgentSummary {
            if (tabsByHost.isEmpty()) return OFFLINE.copy(at = now)
            val waiting = tabsByHost.flatMap { (h, tabs) -> tabs.filter { it.status == Status.Waiting }.map { h to it.id } }
            val running = tabsByHost.values.sumOf { tabs -> tabs.count { it.status == Status.Running || it.inBackground } }
            return AgentSummary(true, waiting.size, running, waiting.singleOrNull(), now)
        }
    }
}

/** The latest [AgentSummary], for the widget and the tile; [onChange] pushes it to them. */
class AgentStatus(private val onChange: (AgentSummary) -> Unit = {}) {
    private val _summary = MutableStateFlow(AgentSummary.OFFLINE)
    val summary: StateFlow<AgentSummary> = _summary.asStateFlow()

    fun update(next: AgentSummary) {
        val prev = _summary.value
        _summary.value = next
        if (!next.sameAs(prev)) onChange(next)
    }
}
