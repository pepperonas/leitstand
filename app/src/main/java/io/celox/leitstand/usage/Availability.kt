package io.celox.leitstand.usage

import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.UsageState
import io.celox.leitstand.iterm.UsageWindow

/** A model must fit every shared window as well as its own. Never combine unrelated models. */
data class QuotaGroup(val scope: String?, val limits: List<UsageBucket>) {
    val narrowest = limits.maxBy { it.used }
    fun window(w: UsageWindow) = limits.filter { it.window == w }.maxByOrNull { it.used }

    // All exhausted windows must reset. A missing time makes the return time unknown.
    val readyAt: Long? = limits.filter { it.used >= UsageMath.FULL }.let { blocked ->
        if (blocked.any { it.resetsAt == null }) null else blocked.maxOfOrNull { it.resetsAt!! }
    }
}

data class Availability(val provider: ProviderUsage, val now: Long) {
    val cached = provider.message == "HTTP 429 · Cache"
    val stale = cached || provider.measuredAt?.let { now - it in -60_000L..FRESH_MS } != true
    private val regular = UsageMath.active(provider).filter { it.scope != "extra" }
    private val shared = regular.filter { it.scope == null }
    val groups = regular.groupBy { it.scope }.map { (scope, own) ->
        QuotaGroup(scope, if (scope == null) own else shared + own)
    }.sortedBy { it.narrowest.used }

    // The shared allowance alone cannot establish that a specific model is usable.
    val best = groups.firstOrNull { groups.size == 1 || it.scope != null }
    val comparable = provider.state == UsageState.Ok && !stale && best != null &&
        regular.none { it.note == "reset" || (it.resetsAt ?: Long.MAX_VALUE) <= now }
    val rank = when {
        !comparable -> 2f
        else -> best!!.narrowest.used
    }

    companion object {
        const val FRESH_MS = 15 * 60_000L
        fun sorted(providers: List<ProviderUsage>, now: Long) =
            providers.map { Availability(it, now) }.sortedBy { it.rank }
    }
}
