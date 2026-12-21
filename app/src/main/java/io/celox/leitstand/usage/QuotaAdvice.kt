package io.celox.leitstand.usage

import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.iterm.UsageWindow

internal data class QuotaOption(val tool: Tool, val group: QuotaGroup, val now: Long) {
    val free = 1f - group.narrowest.used
    private val forecasts = group.limits.associateWith { UsageMath.forecast(it, now) }
    val firstShortfall = forecasts.values.filterIsInstance<UsageForecast.FullAt>().minOfOrNull { it.at }
    val weekly = group.limits.filter { it.window == UsageWindow.Week }
    val weekCovered = weekly.isNotEmpty() && weekly.all { forecasts[it] == UsageForecast.LastsUntilReset }
    // A window expected to run out halfway to reset contributes half its present reserve.
    // Unknown rates cannot earn a positive forecast. Never compare absolute token counts.
    val score = group.limits.minOf { b ->
        val end = (forecasts[b] as? UsageForecast.FullAt)?.at
        val coverage = if (end == null) 1.0 else (end - now).toDouble() / (b.resetsAt!! - now)
        (1.0 - b.used) * coverage
    }
}

internal data class QuotaAdvice(val pick: QuotaOption, val alternative: QuotaOption?)

internal fun recommend(entries: List<Availability>): QuotaAdvice? {
    val order = compareByDescending<QuotaOption> { it.score }
        .thenByDescending { it.weekCovered }
        .thenBy { it.group.narrowest.resetsAt ?: Long.MAX_VALUE }
        .thenBy { it.tool.wire }
    val options = entries.filter { it.comparable && !it.provider.subscriptionWarning && it.provider.tool != Tool.Shell }
        .mapNotNull { a ->
            a.groups.filter { it.scope != null || a.groups.size == 1 }
                .map { QuotaOption(a.provider.tool, it, a.now) }.minWithOrNull(order)
        }.sortedWith(order)
    val pick = options.firstOrNull()?.takeIf { it.free > 0f } ?: return null
    val other = options.firstOrNull { it.tool != pick.tool }
    if (other != null && pick.score == other.score && pick.weekCovered == other.weekCovered &&
        pick.group.narrowest.resetsAt == other.group.narrowest.resetsAt) return null
    return QuotaAdvice(pick, other)
}
