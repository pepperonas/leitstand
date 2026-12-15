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

    fun forget(hostId: Long) = prefs.edit { remove("tmux_$hostId") }

    companion object {
        const val PREFS = "leitstand_host_prefs"
    }
}
