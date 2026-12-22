package io.celox.leitstand.usage

import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.UsagePoint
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

/** True when [scope] names Google's native model group in Antigravity (e.g. "Gemini Models"). */
internal fun isGoogleQuotaScope(scope: String?): Boolean =
    scope != null && (scope.contains("gemini", ignoreCase = true) || scope.contains("google", ignoreCase = true))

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

    /**
     * Primary model group shown in the overview strip on the host card: for Antigravity, Google's
     * own Gemini/Google quotas are shown instead of third-party fallback buckets ("Claude and GPT models").
     */
    val overviewGroup: QuotaGroup? = when (provider.tool) {
        Tool.Agy -> groups.filter { isGoogleQuotaScope(it.scope) }.minByOrNull { it.narrowest.used } ?: best
        else -> best
    }

    val comparable = provider.state == UsageState.Ok && !stale && best != null &&
        regular.none { it.note == "reset" || (it.resetsAt ?: Long.MAX_VALUE) <= now }
    val rank = when {
        !comparable -> 2f
        else -> best!!.narrowest.used
    }
    val overviewRank = when {
        !comparable -> 2f
        else -> (overviewGroup ?: best)!!.narrowest.used
    }

    companion object {
        const val FRESH_MS = 15 * 60_000L
        fun sorted(providers: List<ProviderUsage>, now: Long) =
            providers.map { Availability(it, now) }.sortedBy { it.rank }
    }
}

/** A session identifies the tool, but cannot tell us which model it uses. */
sealed interface SessionQuota {
    data object Old : SessionQuota
    data class Partial(val models: String) : SessionQuota
    data object LastEmpty : SessionQuota
    data class Meter(val used: Float, val history: List<UsagePoint> = emptyList()) : SessionQuota {
        val remaining = (1f - used).coerceIn(0f, 1f)
    }
    data class Empty(val readyAt: Long?) : SessionQuota
}

fun Availability.sessionQuota(): SessionQuota? {
    if (provider.state != UsageState.Ok || groups.isEmpty()) return null
    if (groups.any { group -> group.limits.any { it.note == "reset" || (it.resetsAt ?: Long.MAX_VALUE) <= now } }) return null
    val models = groups.filter { it.scope != null }.ifEmpty { groups }
    val blocked = models.filter { it.narrowest.used >= UsageMath.FULL }
    // An exhausted quota cannot recover before its reset time: while every blocked group has a
    // known future reset (and is not an HTTP 429 cache fallback), keep showing its live reset time
    // instead of degrading after 15 minutes of idle waiting into "Last seen at 0 % · Outdated".
    val hasValidMeasurement = provider.measuredAt != null && provider.measuredAt <= now + 60_000L
    if (!cached && hasValidMeasurement && blocked.size == models.size && blocked.all { (it.readyAt ?: 0L) > now }) {
        return SessionQuota.Empty(blocked.maxOf { it.readyAt!! })
    }
    if (!comparable) return if (blocked.size == models.size) SessionQuota.LastEmpty else SessionQuota.Old
    if (blocked.size == models.size) {
        // With no session model, only promise a time when every group has recovered.
        return SessionQuota.Empty(if (blocked.any { it.readyAt == null }) null else blocked.maxOf { it.readyAt!! })
    }
    if (blocked.isNotEmpty()) return SessionQuota.Partial(blocked.mapNotNull { it.scope }.joinToString(", "))
    val used = models.maxOf { it.narrowest.used }
    // A percentage for a particular model would be misleading on a provider-wide row.
    if (!used.isFinite() || models.any { it.narrowest.used != used }) return null
    // Only draw the trend if the same bucket limits every possible model.
    val bucket = models.map { it.narrowest }.distinct().singleOrNull()
    val points = bucket?.history.orEmpty().filter {
        it.time in (now - 86_400_000L)..now && it.used in 0f..1f
    }.sortedBy { it.time }.distinctBy { it.time }
    return SessionQuota.Meter(used, points)
}
