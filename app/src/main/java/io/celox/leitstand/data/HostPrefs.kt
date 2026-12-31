package io.celox.leitstand.data

import android.content.Context
import androidx.core.content.edit

/**
 * Non-secret per-host UI options (such as resuming a `tmux` session on connect), stored outside the
 * encrypted key/host database so schema v1 stays untouched.
 */
class HostPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun tmux(hostId: Long): Boolean = prefs.getBoolean("tmux_$hostId", false)

    fun setTmux(hostId: Long, enabled: Boolean) {
        prefs.edit { if (enabled) putBoolean("tmux_$hostId", true) else remove("tmux_$hostId") }
    }

    /** Whether the host card shows only its header (usage and resources folded away). */
    fun detailsHidden(hostId: Long): Boolean = hostId in hiddenDetails()

    fun hiddenDetails(): Set<Long> =
        prefs.getStringSet(HIDDEN, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun setDetailsHidden(hostId: Long, hidden: Boolean) {
        val next = if (hidden) hiddenDetails() + hostId else hiddenDetails() - hostId
        prefs.edit { if (next.isEmpty()) remove(HIDDEN) else putStringSet(HIDDEN, next.map { it.toString() }.toSet()) }
    }

    /** Computers whose helper offers screen, lock and sound; remembered, because it works while iTerm2 is silent. */
    fun controllable(): Set<Long> =
        prefs.getStringSet(CONTROL, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun setControllable(hostId: Long, can: Boolean) {
        val next = if (can) controllable() + hostId else controllable() - hostId
        prefs.edit { if (next.isEmpty()) remove(CONTROL) else putStringSet(CONTROL, next.map { it.toString() }.toSet()) }
    }

    fun forget(hostId: Long) {
        prefs.edit { remove("tmux_$hostId") }
        setDetailsHidden(hostId, false)
        setControllable(hostId, false)
    }

    companion object {
        const val PREFS = "leitstand_host_prefs"
        private const val HIDDEN = "details_hidden"
        private const val CONTROL = "controllable"
    }
}
