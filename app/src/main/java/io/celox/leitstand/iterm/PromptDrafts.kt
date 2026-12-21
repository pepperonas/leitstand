package io.celox.leitstand.iterm

/**
 * Process-wide in-memory draft text per mirrored session `(hostId, tabId)`.
 *
 * Keeps unsent prompt drafts alive when the user navigates back to the host overview, switches
 * between tabs, or backgrounds the app, without ever writing potentially sensitive prompt text to
 * unencrypted disk storage or cloud backups. Cleared when the prompt is sent, the user empties the
 * field, the tab closes, or the host is deleted.
 */
class PromptDrafts(private val maxEntries: Int = MAX_ENTRIES) {
    private val lock = Any()
    private val drafts = object : LinkedHashMap<Pair<Long, String>, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Long, String>, String>?): Boolean =
            size > maxEntries
    }

    fun get(hostId: Long, tabId: String): String = synchronized(lock) {
        drafts[hostId to tabId].orEmpty()
    }

    fun set(hostId: Long, tabId: String, text: String) = synchronized(lock) {
        val key = hostId to tabId
        if (text.isEmpty()) drafts.remove(key) else drafts[key] = text
    }

    fun clear(hostId: Long, tabId: String) = synchronized(lock) {
        drafts.remove(hostId to tabId)
    }

    fun clearHost(hostId: Long) = synchronized(lock) {
        drafts.keys.removeAll { it.first == hostId }
    }

    /** Drops drafts for tabs on [hostId] that no longer exist in the live [activeTabIds] list. */
    fun retainTabs(hostId: Long, activeTabIds: Set<String>) = synchronized(lock) {
        drafts.keys.removeAll { (h, tabId) -> h == hostId && tabId !in activeTabIds }
    }

    companion object {
        const val MAX_ENTRIES = 256
    }
}
