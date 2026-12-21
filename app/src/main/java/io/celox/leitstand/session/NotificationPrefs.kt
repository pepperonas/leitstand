package io.celox.leitstand.session

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Preferences for local background agent notifications (waiting for input / finished a turn) and
 * whether Android's one-time runtime permission prompt was already shown when supervising agents.
 * Not secret, hence not in StorageNames.
 */
class NotificationPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _agentWaiting = MutableStateFlow(prefs.getBoolean(KEY_WAITING, true))
    val agentWaiting: StateFlow<Boolean> = _agentWaiting.asStateFlow()

    private val _agentDone = MutableStateFlow(prefs.getBoolean(KEY_DONE, true))
    val agentDone: StateFlow<Boolean> = _agentDone.asStateFlow()

    private val _usageAlerts = MutableStateFlow(prefs.getBoolean(KEY_USAGE, true))

    /** Warn when an AI tool's limit passes 80 % and when it is used up. */
    val usageAlerts: StateFlow<Boolean> = _usageAlerts.asStateFlow()

    fun setUsageAlerts(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_USAGE, enabled) }
        _usageAlerts.value = enabled
    }

    /** Limit warnings already shown (tool/limit/reset/step), so each shows once. */
    @Synchronized
    fun usageWarned(): Set<String> = readOrderedWarned().toSet()

    /** Remembers [keys] as warned; keeps the newest [USAGE_SEEN_MAX] in insertion order (old reset periods drop out). */
    @Synchronized
    fun markUsageWarned(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val ordered = LinkedHashSet(readOrderedWarned())
        keys.forEach { ordered.add(it.replace('\n', ' ')) }
        val trimmed = ordered.toList().takeLast(USAGE_SEEN_MAX)
        prefs.edit {
            remove(KEY_USAGE_SEEN)
            putString(KEY_USAGE_SEEN_LIST, trimmed.joinToString("\n"))
        }
    }

    private fun readOrderedWarned(): List<String> {
        val list = prefs.getString(KEY_USAGE_SEEN_LIST, null)
        if (list != null) {
            return if (list.isEmpty()) emptyList() else list.split('\n').filter { it.isNotEmpty() }
        }
        val legacy = prefs.all[KEY_USAGE_SEEN] as? Set<*>
        return legacy?.filterIsInstance<String>().orEmpty()
    }

    fun setAgentWaiting(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_WAITING, enabled) }
        _agentWaiting.value = enabled
    }

    fun setAgentDone(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_DONE, enabled) }
        _agentDone.value = enabled
    }

    val agentPermissionAsked: Boolean
        get() = prefs.getBoolean(KEY_ASKED, false)

    fun markAgentPermissionAsked() {
        prefs.edit { putBoolean(KEY_ASKED, true) }
    }

    companion object {
        const val PREFS = "leitstand_notifications"
        private const val KEY_WAITING = "agent_waiting"
        private const val KEY_DONE = "agent_done"
        private const val KEY_ASKED = "agent_permission_asked"
        private const val KEY_USAGE = "usage_alerts"
        private const val KEY_USAGE_SEEN = "usage_warned"
        private const val KEY_USAGE_SEEN_LIST = "usage_warned_list"
        const val USAGE_SEEN_MAX = 200
    }
}
