package io.celox.leitstand.ui.ledger

import io.celox.leitstand.ledger.DayUse
import java.time.LocalDate
import kotlin.random.Random

/** Invented, but shaped like real use: cache reads far above everything else, weekends quiet, one busy provider. */
fun sampleLedger(today: LocalDate, n: Int): List<DayUse> {
    val r = Random(4)
    return (0 until n).flatMap { back ->
        val d = today.minusDays(back.toLong())
        val busy = (if (d.dayOfWeek.value > 5) 0.2 else 1.0) * (0.4 + r.nextDouble())
        fun n(x: Double) = (x * busy).toLong()
        listOf(
            DayUse("m", "$d", "claude", "claude-opus-5-6", "shop", n(9e3), n(2.4e8), n(1e6), n(4e6), n(9e5), n(420.0), n(1500.0), n(220.0), n(640.0)),
            DayUse("m", "$d", "claude", "claude-sonnet-5-6", "app", n(4e3), n(9e7), n(8e5), 0, n(4e5), n(160.0), n(400.0), n(60.0), n(90.0)),
            DayUse("m", "$d", "codex", "gpt-6.3-astra", "app", n(1.2e6), n(6e7), 0, 0, n(3e5), n(130.0), n(420.0), n(90.0), n(300.0)),
            DayUse("w", "$d", "agy", "gemini-4-neon", if (back % 3 == 0) "?" else "website", n(2e6), n(5e7), 0, 0, n(2e5), n(90.0)),
        ) + listOf("docs", "tools", "infra", "games").mapIndexed { i, p -> DayUse("w", "$d", "codex", "gpt-6.1-sol", p, n(1e5 * (i + 1)), n(8e6), 0, 0, n(3e4), 5) } +
            if (back == 2) listOf(DayUse("w", "$d", "codex", "gpt-reserve", "app", 40_000, 200_000, 0, 0, 9_000, 3)) else emptyList()
    }
}
