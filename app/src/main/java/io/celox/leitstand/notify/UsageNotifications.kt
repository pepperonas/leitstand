package io.celox.leitstand.notify

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.celox.leitstand.R
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.UsageWindow
import io.celox.leitstand.session.NotificationPrefs
import io.celox.leitstand.ui.iterm.toolName
import io.celox.leitstand.ui.usage.UsageFormat
import io.celox.leitstand.usage.UsageAlerts

/** Warnings when an AI tool's limit passes 80 % or runs out: once per limit, step and reset period. */
object UsageNotifications {
    const val CHANNEL = "usage_limits"
    private const val ID_BASE = 7000

    /** Shows the new warnings for [providers] and remembers them; returns how many were shown. */
    fun check(context: Context, prefs: NotificationPrefs, providers: List<ProviderUsage>, now: Long = System.currentTimeMillis()): Int {
        if (!prefs.usageAlerts.value) return 0
        val alerts = UsageAlerts.crossed(providers.filter { p ->
            p.measuredAt == null || now - p.measuredAt <= io.celox.leitstand.usage.Availability.FRESH_MS
        }, prefs.usageWarned()).filter { (it.bucket.resetsAt ?: Long.MAX_VALUE) > now }
        if (alerts.isEmpty()) return 0
        val app = context.applicationContext
        // Remember them even if Android blocks notifications: no burst of stale warnings later.
        prefs.markUsageWarned(alerts.map { it.key })
        if (!AgentNotifications.mayNotify(app)) return 0
        app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, app.getString(R.string.usage_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        alerts.forEach { a ->
            val tool = app.getString(toolName(a.tool))
            val window = when {
                a.bucket.scope == "extra" -> app.getString(R.string.usage_extra)
                else -> when (a.bucket.window) {
                    UsageWindow.FiveHours -> app.getString(R.string.usage_window_5h)
                    UsageWindow.Week -> app.getString(R.string.usage_window_week)
                    UsageWindow.Month -> app.getString(R.string.usage_window_month)
                    UsageWindow.Other -> app.getString(R.string.usage_window_other)
                } + (a.bucket.scope?.let { " (${it})" } ?: "")
            }
            val title = if (a.full) app.getString(R.string.usage_alert_full, tool, window)
            else app.getString(R.string.usage_alert_warn, tool, window, UsageFormat.remaining(a.bucket.used))
            val text = a.bucket.resetsAt?.takeIf { it > now }?.let { app.getString(R.string.usage_alert_text_reset,
                UsageFormat.moment(it, now, android.text.format.DateFormat.is24HourFormat(app)), UsageFormat.duration(it - now)) }
            val b = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_leitstand)
                .setContentTitle(title)
                .setAutoCancel(true)
                .setContentIntent(AgentNotifications.openApp(app, ID_BASE))
            text?.let(b::setContentText)
            post(app, ID_BASE + (a.tool.ordinal * 64 + (a.bucket.id.hashCode() and 0x3F)), b)
        }
        return alerts.size
    }

    @SuppressLint("MissingPermission")
    private fun post(app: Context, id: Int, b: NotificationCompat.Builder) {
        runCatching { NotificationManagerCompat.from(app).notify(id, b.build()) }
    }
}
