package io.celox.leitstand.ui.iterm

import android.content.Context
import androidx.core.content.edit
import io.celox.leitstand.iterm.ItermTab

/** A move request for the helper: put the tab of [id] right before or after the tab of [to]. */
data class TabMoveStep(val id: String, val to: String, val before: Boolean)

object TabMove {
    /**
     * One step up or down in [tabs] (iTerm2's order). Rows are sessions; split panes share a tab,
     * so the neighbour is the next row that belongs to another tab. Null at the top or bottom.
     */
    fun step(tabs: List<ItermTab>, id: String, up: Boolean): TabMoveStep? {
        val i = tabs.indexOfFirst { it.id == id }
        if (i < 0) return null
        val own = tabs[i].window to tabs[i].tab
        val range = if (up) (i - 1 downTo 0) else (i + 1 until tabs.size)
        val other = range.map { tabs[it] }.firstOrNull { (it.window to it.tab) != own } ?: return null
        return TabMoveStep(id, other.id, before = up)
    }

    /** The names iTerm2 appends to a session's title as " (job)"; stripped when renaming. */
    private val JOBS = setOf("claude", "codex", "agy", "gemini", "node", "python", "python3",
        "zsh", "-zsh", "bash", "-bash", "fish", "-fish", "sh", "login", "ssh", "tmux")

    /** [title] without iTerm2's trailing " (claude)"-style job name, for prefilling „Umbenennen“. */
    fun withoutJob(title: String): String {
        val m = Regex("""^(.*\S)\s+\(([^()\s]+)\)$""").find(title.trim()) ?: return title.trim()
        return if (m.groupValues[2].lowercase() in JOBS) m.groupValues[1] else title.trim()
    }
}

/** Which hosts' tab lists are collapsed; open by default, kept across app starts. Not secret. */
class TabListPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun collapsed(): Set<Long> =
        prefs.getStringSet(KEY, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun setCollapsed(hostId: Long, collapsed: Boolean) {
        val next = collapsed().let { if (collapsed) it + hostId else it - hostId }
        prefs.edit { putStringSet(KEY, next.map { it.toString() }.toSet()) }
    }

    companion object {
        const val PREFS = "leitstand_tab_list"
        private const val KEY = "collapsed_hosts"
    }
}
