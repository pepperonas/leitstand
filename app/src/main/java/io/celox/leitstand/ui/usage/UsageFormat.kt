package io.celox.leitstand.ui.usage

import android.icu.text.MeasureFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The texts of the usage sheet in the platform's own formats (as Android's guidelines ask): ICU for
 * durations and "… ago", the locale's percent format ("81 %" in German, "81%" in English), the
 * device's 12/24-hour setting for times. Pure, so tests can pin both languages.
 */
object UsageFormat {
    /** Whole percent of [used] (0..1), as the sheet, the strip and the warnings show it. */
    fun percent(used: Float): Int = (used * 100).roundToInt().coerceIn(0, 100)

    fun percentText(used: Float, locale: Locale = Locale.getDefault()): String =
        NumberFormat.getPercentInstance(locale).format(percent(used) / 100.0)

    fun remaining(used: Float): String {
        val free = 1f - used
        return when {
            free > 0f && free < 0.01f -> "<" + percentText(0.01f)
            used > 0f && used < 0.01f -> ">" + percentText(0.99f)
            else -> percentText(free)
        }
    }

    /** „2 Tage, 3 Stunden“ / „5 Stunden, 12 Minuten“ / „45 Minuten“: the two largest units. */
    fun duration(ms: Long, locale: Locale = Locale.getDefault(), short: Boolean = false): String {
        val mins = (ms / 60_000L).coerceAtLeast(1)
        val days = mins / (24 * 60)
        val hours = (mins % (24 * 60)) / 60
        val rest = mins % 60
        val parts = when {
            days > 0 -> listOf(Measure(days, MeasureUnit.DAY)) + if (hours > 0) listOf(Measure(hours, MeasureUnit.HOUR)) else emptyList()
            hours > 0 -> listOf(Measure(hours, MeasureUnit.HOUR)) + if (rest > 0) listOf(Measure(rest, MeasureUnit.MINUTE)) else emptyList()
            else -> listOf(Measure(rest, MeasureUnit.MINUTE))
        }
        return MeasureFormat.getInstance(locale, if (short) MeasureFormat.FormatWidth.SHORT else MeasureFormat.FormatWidth.WIDE).formatMeasures(*parts.toTypedArray())
    }

    /** The clock time, with the short weekday when it is not today: „16:40“, „So., 00:00“. */
    fun moment(at: Long, now: Long, h24: Boolean, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        val today = t.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val time = if (h24) "HH:mm" else "h:mm a"
        return t.format(DateTimeFormatter.ofPattern(if (today) time else "EEE, $time", locale))
    }

    /** „vor 34 Stunden“ / „vor 2 Tagen“; null under a minute (the caller says „just now“). */
    fun ago(at: Long, now: Long, locale: Locale = Locale.getDefault()): String? {
        val mins = (now - at) / 60_000L
        if (mins < 1) return null
        val f = RelativeDateTimeFormatter.getInstance(locale)
        val dir = RelativeDateTimeFormatter.Direction.LAST
        return when {
            mins < 60 -> f.format(mins.toDouble(), dir, RelativeDateTimeFormatter.RelativeUnit.MINUTES)
            mins < 48 * 60 -> f.format((mins / 60).toDouble(), dir, RelativeDateTimeFormatter.RelativeUnit.HOURS)
            else -> f.format((mins / (24 * 60)).toDouble(), dir, RelativeDateTimeFormatter.RelativeUnit.DAYS)
        }
    }
}
