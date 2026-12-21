package io.celox.leitstand.usage

import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.UsageWindow

/** How full a limit is, for its colour: green, amber, red, used up. */
enum class UsageLevel { Ok, Warn, Critical, Exhausted }

/** Where a limit is heading at the pace of the last hour. */
sealed interface UsageForecast {
    /** Used up at [at] (ms since 1970), before it resets. */
    data class FullAt(val at: Long) : UsageForecast
    /** At this pace it lasts until the reset. */
    data object LastsUntilReset : UsageForecast
}

object UsageMath {
    const val WARN = 0.80f
    const val CRITICAL = 0.95f
    const val FULL = 1f

    /**
     * The window the pace is measured over: the last hour for a 5-hour limit, the last day for
     * longer ones (one busy hour says little about a week with nights in it); and the least span of
     * readings it needs.
     */
    const val PACE_WINDOW_MS = 60 * 60_000L
    const val PACE_WINDOW_LONG_MS = 24 * 3600_000L
    const val PACE_MIN_SPAN_MS = 10 * 60_000L

    fun level(used: Float): UsageLevel = when {
        used >= FULL -> UsageLevel.Exhausted
        used >= CRITICAL -> UsageLevel.Critical
        used >= WARN -> UsageLevel.Warn
        else -> UsageLevel.Ok
    }

    /** The limits that apply now (a disabled one counts for nothing). */
    fun active(p: ProviderUsage): List<UsageBucket> = p.buckets.filter { !it.disabled }

    /** The fullest limit of a tool, or null when it has none. */
    fun critical(p: ProviderUsage): UsageBucket? = active(p).maxByOrNull { it.used }

    /** The fullest active limit of one window (for the two bars of the host card). */
    fun worst(p: ProviderUsage, window: UsageWindow): UsageBucket? =
        active(p).filter { it.window == window }.maxByOrNull { it.used }

    /**
     * Pace of the last hour (5-hour limits) or day after the last reset (a drop in the readings), extrapolated: null when
     * the limit is not filling (or there are too few readings), [UsageForecast.FullAt] when it would
     * be used up before [UsageBucket.resetsAt], else [UsageForecast.LastsUntilReset].
     */
    fun forecast(b: UsageBucket, now: Long): UsageForecast? {
        val reset = b.resetsAt ?: return null
        if (b.used >= FULL || b.disabled || b.note == "reset" || reset <= now) return null
        val window = if (b.window == UsageWindow.FiveHours) PACE_WINDOW_MS else PACE_WINDOW_LONG_MS
        val weekly = b.window == UsageWindow.Week
        val start = if (weekly) maxOf(now - window, reset - 7 * PACE_WINDOW_LONG_MS) else now - window
        var pts = b.history.filter { it.time in start..now && it.used in 0f..1f }
            .associateBy { it.time }.values.sortedBy { it.time }
        val drop = pts.indices.drop(1).lastOrNull { pts[it].used < pts[it - 1].used }
        if (drop != null) pts = pts.drop(drop)
        if (pts.size < 2) return null
        val first = pts.first()
        val last = pts.last()
        val span = last.time - first.time
        if (span < PACE_MIN_SPAN_MS || now - last.time > Availability.FRESH_MS) return null
        if (last.used != b.used || (b.window != UsageWindow.FiveHours && span < PACE_WINDOW_MS)) return null
        // Avoid projecting a single short burst across an entire week.
        if (weekly && pts.size < 3 && span < 6 * PACE_WINDOW_MS) return null
        val perMs = (last.used - first.used).toDouble() / span
        if (perMs <= 0.0) return null
        if ((reset - last.time) * perMs < 1.0 - b.used) return UsageForecast.LastsUntilReset
        // To the second: float shares give ±1 ms noise that would only show as a flicker.
        val at = last.time + Math.round((1.0 - b.used) / perMs / 1000.0) * 1000
        if (at <= now) return null
        return if (at >= reset) UsageForecast.LastsUntilReset else UsageForecast.FullAt(at)
    }
}

/** A limit that crossed a warning step; [key] is unique per tool, limit, reset period and step. */
data class UsageAlert(val key: String, val tool: io.celox.leitstand.iterm.Tool, val bucket: UsageBucket, val full: Boolean)

object UsageAlerts {
    /**
     * The limits that newly crossed 80 % or ran out, given the keys already warned about. One
     * warning per step and reset period: the same reading again, or a lower one, warns no more.
     */
    fun crossed(providers: List<ProviderUsage>, seen: Set<String>): List<UsageAlert> =
        providers.filter { it.state == io.celox.leitstand.iterm.UsageState.Ok && it.message != "HTTP 429 · Cache" }.flatMap { p ->
            UsageMath.active(p).mapNotNull { b ->
                val full = b.used >= UsageMath.FULL
                if (!full && b.used < UsageMath.WARN) return@mapNotNull null
                val key = "${p.tool.wire}/${b.id}/${b.resetsAt ?: 0}/${if (full) "full" else "warn"}"
                if (key in seen) null else UsageAlert(key, p.tool, b, full)
            }
        }
}
