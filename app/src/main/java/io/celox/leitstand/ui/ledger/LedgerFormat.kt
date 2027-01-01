package io.celox.leitstand.ui.ledger

import android.icu.text.CompactDecimalFormat
import android.icu.text.NumberFormat
import android.icu.util.Currency
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.pow

/** Numbers and dates of the history in the phone's own way of writing them. */
object LedgerFormat {
    /** „24,2 Mrd.“ / "24.2B"; whole numbers below ten thousand. */
    fun count(n: Long, locale: Locale = Locale.getDefault()): String =
        if (abs(n) < 10_000) NumberFormat.getIntegerInstance(locale).format(n)
        else CompactDecimalFormat.getInstance(locale, CompactDecimalFormat.CompactStyle.SHORT).apply { maximumSignificantDigits = 3 }.format(n)

    /** Dollars: with cents below a hundred, whole above. Something that cost less than a cent is not free. */
    fun money(d: Double, locale: Locale = Locale.getDefault()): String {
        val f = NumberFormat.getCurrencyInstance(locale).apply {
            currency = Currency.getInstance("USD")
            val digits = if (d >= 100) 0 else 2
            minimumFractionDigits = digits
            maximumFractionDigits = digits
        }
        val text = f.format(if (d > 0 && d < 0.01) 0.01 else d).replace("US$", "$")
        return if (d > 0 && d < 0.01) "<$text" else text
    }

    /** An axis mark: short, without cents it does not need. */
    fun axisMoney(d: Double, locale: Locale = Locale.getDefault()): String =
        NumberFormat.getCurrencyInstance(locale).apply {
            currency = Currency.getInstance("USD")
            maximumFractionDigits = if (d in 0.001..0.999 || d % 1 > 0.001) 2 else 0
            minimumFractionDigits = 0
        }.format(d).replace("US$", "$")

    fun share(part: Double, whole: Double, locale: Locale = Locale.getDefault()): String {
        val p = if (whole > 0) part / whole else 0.0
        return if (p > 0 && p < 0.01) "<" + percent(0.01, locale) else percent(p, locale)
    }

    fun percent(p: Double, locale: Locale = Locale.getDefault()): String =
        NumberFormat.getPercentInstance(locale).apply { maximumFractionDigits = 0 }.format(p)

    fun day(d: LocalDate, locale: Locale = Locale.getDefault()): String =
        d.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMM"), locale))

    /** One bar: a day with its weekday, a whole month by its name, else from and to. */
    fun span(from: LocalDate, to: LocalDate, locale: Locale = Locale.getDefault()): String {
        fun best(skeleton: String, d: LocalDate) = d.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale))
        return when {
            from == to -> best("EEEdMMM", from)
            from.dayOfMonth == 1 && to == from.withDayOfMonth(from.lengthOfMonth()) -> best("MMMMyyyy", from)
            from.year == to.year -> "${day(from, locale)} – ${day(to, locale)}"
            else -> "${best("dMMMyyyy", from)} – ${best("dMMMyyyy", to)}"
        }
    }

    /** The round number at or above [max] for the top of an axis whose half is round, too. */
    fun niceTop(max: Double): Double {
        if (max <= 0) return 1.0
        val ten = 10.0.pow(ceil(log10(max)) - 1)
        return listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0).map { it * ten }.first { it >= max * 0.9999 }
    }
}
