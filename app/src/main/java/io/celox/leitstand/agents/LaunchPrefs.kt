package io.celox.leitstand.agents

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray

/**
 * Per host: the base folder of the agent sheet, the folders used last (most recent first) and
 * whether the warning about agents without confirmations was read. Not secret, hence not in
 * StorageNames.
 */
class LaunchPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun baseDir(hostId: Long): String = prefs.getString("base_$hostId", null)?.trim()?.ifEmpty { null } ?: DEFAULT_BASE

    fun setBaseDir(hostId: Long, base: String) {
        val b = base.trim()
        prefs.edit { if (b.isEmpty() || b == DEFAULT_BASE) remove("base_$hostId") else putString("base_$hostId", b) }
    }

    fun recent(hostId: Long): List<String> {
        val raw = prefs.getString("recent_$hostId", null) ?: return emptyList()
        return try {
            JSONArray(raw).let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }.take(MAX_RECENT)
        } catch (e: org.json.JSONException) {
            emptyList()
        }
    }

    fun addRecent(hostId: Long, path: String) = putRecent(hostId, (listOf(path) + recent(hostId).filter { it != path }).take(MAX_RECENT))

    fun removeRecent(hostId: Long, path: String) = putRecent(hostId, recent(hostId).filter { it != path })

    fun warned(hostId: Long): Boolean = prefs.getBoolean("warned_$hostId", false)

    fun setWarned(hostId: Long) = prefs.edit { putBoolean("warned_$hostId", true) }

    /** The host was deleted. */
    fun forget(hostId: Long) = prefs.edit { remove("base_$hostId"); remove("recent_$hostId"); remove("warned_$hostId") }

    private fun putRecent(hostId: Long, list: List<String>) =
        prefs.edit { if (list.isEmpty()) remove("recent_$hostId") else putString("recent_$hostId", JSONArray(list).toString()) }

    companion object {
        const val PREFS = "leitstand_launch"
        const val DEFAULT_BASE = "~"
        const val MAX_RECENT = 8
    }
}
