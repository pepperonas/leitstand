package io.celox.leitstand.security

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The optional app lock (Settings → Sicherheit): off unless the user turns it on. When on, the app
 * is locked at process start and after it stayed in the background for [GRACE_MS]; unlocking needs
 * the fingerprint (or face) or the device's screen lock, see `ui/security/Authenticator`.
 *
 * It guards the app's own screens. Keys stay usable for background work the user already started
 * (agent notifications, uploads), and notification actions need the device unlocked anyway.
 * Not secret (a switch), hence not in StorageNames.
 */
class AppLock(
    context: Context,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _locked = MutableStateFlow(_enabled.value)

    /** True while the app's screens must stay covered. */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var backgroundSince: Long? = null

    /** Turning it on does not lock at once: the user just proved who they are. */
    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean(KEY_ENABLED, on) }
        _enabled.value = on
        if (!on) _locked.value = false
    }

    /** The whole app went to the background (no activity visible). */
    fun onBackground() {
        backgroundSince = clock()
    }

    /** The app is visible again: lock if it was away for [GRACE_MS] or longer. */
    fun onForeground() {
        val since = backgroundSince ?: return
        backgroundSince = null
        if (_enabled.value && clock() - since >= GRACE_MS) _locked.value = true
    }

    /** Locks at once (tests; the user locks by leaving the app). */
    @androidx.annotation.VisibleForTesting
    internal fun lockNow() {
        if (_enabled.value) _locked.value = true
    }

    fun unlocked() {
        _locked.value = false
    }

    companion object {
        const val PREFS = "leitstand_app_lock"
        private const val KEY_ENABLED = "enabled"

        /** Short trips (a file picker, a glance at another app) do not lock. */
        const val GRACE_MS = 60_000L
    }
}
