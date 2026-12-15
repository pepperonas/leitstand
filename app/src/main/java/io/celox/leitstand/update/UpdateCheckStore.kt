package io.celox.leitstand.update

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * The switch (on unless switched off) and what the last check found. SharedPreferences rather than
 * DataStore because the worker reads it synchronously; [changes] lets the UI follow it live.
 * Nothing secret in here (versions and a timestamp), so it is not excluded from backups.
 */
class UpdateCheckStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** On unless the user switched it off. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_ENABLED, value) }

    /** The newest version the last answered check reported (as published, e.g. "v0.4.0"). */
    val latestSeen: String? get() = prefs.getString(KEY_LATEST, null)

    fun recordLatest(version: String) = prefs.edit { putString(KEY_LATEST, version) }

    /** When a check last got an answer (epoch ms), 0 if never. */
    val checkedAt: Long get() = prefs.getLong(KEY_CHECKED_AT, 0L)

    fun recordCheck(atMs: Long) = prefs.edit { putLong(KEY_CHECKED_AT, atMs) }

    /** The version the user was told about by notification. */
    val notifiedVersion: String? get() = prefs.getString(KEY_NOTIFIED, null)

    fun markNotified(version: String) = prefs.edit { putString(KEY_NOTIFIED, version) }

    /** Whether the notification permission was asked for (once is enough; Android remembers a "no"). */
    val notificationAsked: Boolean get() = prefs.getBoolean(KEY_NOTIFICATION_ASKED, false)

    fun markNotificationAsked() = prefs.edit { putBoolean(KEY_NOTIFICATION_ASKED, true) }

    /** Switching off forgets the finding, so a stale banner cannot outlive the switch. */
    fun clearFindings() = prefs.edit { remove(KEY_LATEST); remove(KEY_NOTIFIED); remove(KEY_CHECKED_AT) }

    /**
     * Emits once on collection and after every change — a counter, not Unit: collectAsState drops
     * a value equal to the previous one, so a constant would never trigger a recomposition.
     */
    fun changes(): Flow<Int> = callbackFlow {
        var n = 0
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(++n) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(n)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    companion object {
        const val PREFS = "leitstand_updates"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_LATEST = "latest_seen"
        private const val KEY_NOTIFIED = "notified_version"
        private const val KEY_CHECKED_AT = "checked_at"
        private const val KEY_NOTIFICATION_ASKED = "notification_asked"
    }
}
