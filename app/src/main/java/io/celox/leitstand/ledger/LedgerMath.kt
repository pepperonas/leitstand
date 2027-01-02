package io.celox.leitstand.ledger

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class Period(val days: Long?) { Day(1), Week(7), Month(30), Quarter(90), HalfYear(180), Year(365), All(null) }

/** Sums of some rows. [cost] covers the priced ones; [unpriced] are the tokens of models without a price. */
data class Totals(
    val input: Long = 0, val cacheRead: Long = 0, val cacheWrite: Long = 0, val output: Long = 0, val requests: Long = 0,
    val added: Long = 0, val changed: Long = 0, val removed: Long = 0, val cost: Double = 0.0, val unpriced: Long = 0,
) {
    val tokens get() = input + cacheRead + cacheWrite + output
    val hasLines get() = added + changed + removed > 0
}

/** One bar: [start] to [end] (inclusive), per tool. */
data class Bucket(val start: LocalDate, val end: LocalDate, val tools: Map<String, Totals>) {
    val total by lazy { tools.values.reduceOrNull(Totals::plus) ?: Totals() }
}

data class Named(val name: String, val totals: Totals, val tool: String? = null)

/** What the screen shows for one choice of period, tool and computer. */
data class LedgerReport(
    val from: LocalDate,
    val to: LocalDate,
    val total: Totals,
    /** The same number of days before; null if the records do not go back that far. */
    val before: Totals?,
    val buckets: List<Bucket>,
    /** Every tool of the period, also while one is chosen: they are the switch. */
    val tools: List<Named>,
    val models: List<Named>,
    val projects: List<Named>,
    val unpricedModels: List<String>,
)

operator fun Totals.plus(o: Totals) = Totals(input + o.input, cacheRead + o.cacheRead, cacheWrite + o.cacheWrite, output + o.output,
    requests + o.requests, added + o.added, changed + o.changed, removed + o.removed, cost + o.cost, unpriced + o.unpriced)

object LedgerMath {
    /** Tools in the order they are always drawn in; others follow by name. */
    val ORDER = listOf("claude", "codex", "agy")

    fun totals(d: DayUse): Totals {
        val cost = Prices.cost(d)
        val tokens = d.input + d.cacheRead + d.cache5m + d.cache1h + d.output
        return Totals(d.input, d.cacheRead, d.cache5m + d.cache1h, d.output, d.requests, d.added, d.changed, d.removed, cost ?: 0.0, if (cost == null) tokens else 0)
    }

    fun order(tools: Collection<String>) = tools.sortedWith(compareBy({ ORDER.indexOf(it).let { i -> if (i < 0) ORDER.size else i } }, { it }))

    /** Null if there is nothing at all for [machine]. */
    fun report(all: List<DayUse>, today: LocalDate, period: Period, tool: String? = null, machine: String? = null): LedgerReport? {
        val rows = all.filter { machine == null || it.machine == machine }.mapNotNull { r -> runCatching { LocalDate.parse(r.day) }.getOrNull()?.let { it to r } }
        val first = rows.minOfOrNull { it.first } ?: return null
        // A computer's clock may be ahead of the phone's.
        val to = maxOf(today, rows.maxOf { it.first }.coerceAtMost(today.plusDays(1)))
        val from = period.days?.let { to.minusDays(it - 1) } ?: first
        val inside = rows.filter { it.first in from..to }
        val chosen = inside.filter { tool == null || it.second.tool == tool }
        val before = period.days?.let { n ->
            val start = from.minusDays(n)
            if (first > start) null else sum(rows.filter { it.first >= start && it.first < from && (tool == null || it.second.tool == tool) })
        }
        fun by(rows: List<Pair<LocalDate, DayUse>>, key: (DayUse) -> String) = rows.groupBy { key(it.second) }.map { (k, r) -> Named(k, sum(r), r.first().second.tool) }
        val tools = by(inside) { it.tool }.associateBy { it.name }
        return LedgerReport(
            from, to, sum(chosen), before, buckets(chosen, from, to), order(tools.keys).map { tools.getValue(it) },
            by(chosen) { Prices.base(it.model) }.filter { it.totals.tokens > 0 }.sortedWith(compareByDescending<Named> { it.totals.cost }.thenByDescending { it.totals.tokens }),
            by(chosen) { it.project }.map { it.copy(tool = null) }.sortedWith(compareByDescending<Named> { it.totals.cost }.thenByDescending { it.totals.tokens }),
            chosen.filter { Prices.cost(it.second) == null && it.second.requests > 0 }.map { Prices.base(it.second.model) }.distinct().sorted(),
        )
    }

    private fun sum(rows: List<Pair<LocalDate, DayUse>>) = rows.fold(Totals()) { t, r -> t + totals(r.second) }

    /** Days up to a month, then weeks (from Monday), then months: never more bars than a phone can show. Empty ones stay. */
    private fun buckets(rows: List<Pair<LocalDate, DayUse>>, from: LocalDate, to: LocalDate): List<Bucket> {
        val days = ChronoUnit.DAYS.between(from, to) + 1
        fun start(d: LocalDate) = when {
            days <= 31 -> d
            days <= 217 -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            else -> d.withDayOfMonth(1)
        }
        fun next(d: LocalDate) = when { days <= 31 -> d.plusDays(1); days <= 217 -> d.plusWeeks(1); else -> d.plusMonths(1) }
        val by = rows.groupBy { start(it.first) }
        return generateSequence(start(from)) { next(it).takeIf { n -> n <= to } }.map { s ->
            Bucket(maxOf(s, from), minOf(next(s).minusDays(1), to), by[s].orEmpty().groupBy { it.second.tool }.mapValues { sum(it.value) })
        }.toList()
    }
}
