package io.celox.leitstand.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LedgerMathTest {
    private val today = LocalDate.parse("2026-12-30")
    private fun use(day: String, tool: String = "claude", model: String = "claude-opus-5-6", project: String = "shop", machine: String = "m", out: Long = 1_000_000, added: Long = 0) =
        DayUse(machine, day, tool, model, project, output = out, requests = 1, added = added)

    /** Against the cost Claude Code itself wrote down for two sessions. */
    @Test fun pricesAgreeWithClaudeCodesOwnAccount() {
        assertEquals(6.734, Prices.cost(DayUse("", "2026-12-01", "claude", "claude-opus-5-5", "", 74, 9619899, 283328, 350776, 29368))!!, 0.001)
        assertEquals(9.169, Prices.cost(DayUse("", "2026-12-01", "claude", "claude-sonnet-5-5", "", 172, 25123291, 2044570, 0, 154516))!!, 0.001)
    }

    @Test fun dearerRequestsAndDatesCount() {
        fun out(model: String, day: String = "2026-12-30") = Prices.of(model, day)?.output
        assertEquals(40.0, out("gpt-6.3-astra"))
        assertEquals(60.0, out("gpt-6.3-astra@long"))
        assertEquals(2.5, out("claude-haiku-5-5@long"))
        assertEquals(40.0, out("claude-opus-5-6@fast"))
        assertEquals(3.75, out("gemini-3.8-flash", "2026-12-31"))
        assertEquals(7.5, out("gemini-3.8-flash", "2027-01-01"))
        // What it cost then, not what it costs now.
        assertEquals(30.0, out("gpt-5.6-sol", "2026-08-23"))
        assertEquals(20.0, out("gpt-5.6-sol", "2026-09-15"))
        assertEquals(30.0, out("gpt-5.6-sol@long", "2026-09-15"))
        assertEquals(30.0, out("gpt-5.6-sol", "2026-12-01"))
        assertEquals(listOf(10.0, 20.0), listOf(out("gemini-4-carbon", "2026-11-30"), out("gemini-4-carbon", "2026-12-01")))
        assertEquals(listOf(0.2, 0.1), listOf("2026-10-06", "2026-10-07").map { Prices.of("claude-sonnet-5-5", it)!!.cacheRead })
        assertEquals(120.0, out("gpt-6.3-astra@long@fast"))
        assertEquals("a surcharge that is no longer charged", 20.0, out("claude-opus-5-6@long"))
        assertEquals(15.0, out("claude-3-7-sonnet-20250219"))
        // Never guessed: unknown, a variant of a known one, a mark the model is not sold with.
        for (m in listOf("gpt-reserve", "gemini-3.8-flash-n", "claude-opus-9", "claude-sonnet-5-5@fast", "gemini-4-argon-trial")) assertNull(m, out(m))
        assertNull(Prices.cost(use("2026-12-30", model = "gpt-reserve")))
    }

    @Test fun aPeriodEndsTodayAndIsComparedWithTheOneBefore() {
        val rows = listOf(use("2026-12-30"), use("2026-12-24"), use("2026-12-23", out = 500_000), use("2026-12-17"), use("2026-12-16"))
        val r = LedgerMath.report(rows, today, Period.Week)!!
        assertEquals(LocalDate.parse("2026-12-24") to today, r.from to r.to)
        assertEquals(40.0, r.total.cost, 1e-9)
        assertEquals(30.0, r.before!!.cost, 1e-9)
        assertEquals(7, r.buckets.size)
        assertEquals(listOf(20.0, 0.0), listOf(r.buckets[0], r.buckets[1]).map { it.total.cost })
        // What goes back only a part of the time before would make every comparison a rise.
        assertNull(LedgerMath.report(rows.dropLast(1).filter { it.day > "2026-12-17" }, today, Period.Week)!!.before)
        assertNull(LedgerMath.report(rows, today, Period.All)!!.before)
        assertNull(LedgerMath.report(emptyList(), today, Period.Week))
    }

    @Test fun aChosenToolFiltersEverythingButTheSwitch() {
        val rows = listOf(use("2026-12-30"), use("2026-12-30", "codex", "gpt-6.3-astra", "app"), use("2026-12-29", "agy", "gemini-4-neon", "app"), use("2026-12-29", "zed", "x", "app"))
        val r = LedgerMath.report(rows, today, Period.Month, tool = "codex")!!
        assertEquals(listOf("claude", "codex", "agy", "zed"), r.tools.map { it.name })
        assertEquals(40.0, r.total.cost, 1e-9)
        assertEquals(listOf("gpt-6.3-astra"), r.models.map { it.name })
        assertEquals(listOf("app"), r.projects.map { it.name })
        assertTrue(r.buckets.all { b -> b.tools.keys.all { it == "codex" } })
        assertTrue(r.unpricedModels.isEmpty())
        val all = LedgerMath.report(rows, today, Period.Month)!!
        assertEquals(listOf("x"), all.unpricedModels)
        assertEquals(1_000_000L, all.total.unpriced)
        assertEquals(1, LedgerMath.report(rows + use("2026-12-30", machine = "n", out = 5), today, Period.Month, machine = "n")!!.total.requests.toInt())
    }

    @Test fun theSameModelAtAnotherPriceIsOneModel() {
        val r = LedgerMath.report(listOf(use("2026-12-30", "codex", "gpt-6.3-astra"), use("2026-12-30", "codex", "gpt-6.3-astra@long")), today, Period.Week)!!
        assertEquals(100.0, r.models.single().totals.cost, 1e-9)
    }

    @Test fun singleDayComparesWithYesterday() {
        val rows = listOf(use("2026-12-30", out = 2_000_000), use("2026-12-29", out = 1_000_000), use("2026-12-28", out = 500_000))
        val r = LedgerMath.report(rows, today, Period.Day)!!
        assertEquals(today to today, r.from to r.to)
        assertEquals(40.0, r.total.cost, 1e-9)
        assertEquals(20.0, r.before!!.cost, 1e-9)
        assertEquals(1, r.buckets.size)
        assertEquals(today to today, r.buckets.single().start to r.buckets.single().end)
        assertNull(LedgerMath.report(listOf(use("2026-12-30")), today, Period.Day)!!.before)
    }

    @Test fun barsGetWiderAndLoseNothing() {
        val rows = (0L..500L).map { use(today.minusDays(it).toString()) }
        for ((p, n) in listOf(Period.Day to 1, Period.Week to 7, Period.Month to 30, Period.Quarter to 14, Period.HalfYear to 27, Period.Year to 13, Period.All to 17)) {
            val r = LedgerMath.report(rows, today, p)!!
            assertEquals(p.name, n, r.buckets.size)
            assertEquals(p.name, r.total.requests, r.buckets.sumOf { it.total.requests })
            assertEquals(r.from to r.to, r.buckets.first().start to r.buckets.last().end)
            r.buckets.zipWithNext { a, b -> assertEquals(a.end.plusDays(1), b.start) }
        }
    }

    @Test fun linesAloneAreNoModelAndAClockAheadIsNotLost() {
        val rows = listOf(use("2026-12-31"), DayUse("m", "2026-12-30", "claude", "?", "shop", added = 5, changed = 2, removed = 1), use("2031-01-01"))
        val r = LedgerMath.report(rows, today, Period.Week)!!
        assertEquals(LocalDate.parse("2026-12-31"), r.to)
        assertEquals(listOf("claude-opus-5-6"), r.models.map { it.name })
        assertTrue(r.unpricedModels.isEmpty())
        assertEquals(listOf(5L, 2L, 1L), listOf(r.total.added, r.total.changed, r.total.removed))
    }
}
