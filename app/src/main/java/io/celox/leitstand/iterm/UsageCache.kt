package io.celox.leitstand.iterm

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Last known [ProviderUsage] snapshot per host id, persisted locally so the usage backdrop and
 * quota strip appear immediately (0 ms) on app start or foreground resume instead of waiting for
 * SSH connect + remote CLI queries. Contains only public numbers and timestamps (no secrets), so
 * it is not listed in `StorageNames`.
 */
class UsageCache(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _byHost = MutableStateFlow(load())
    val byHost: StateFlow<Map<Long, List<ProviderUsage>>> = _byHost.asStateFlow()

    @Synchronized
    fun put(hostId: Long, providers: List<ProviderUsage>) {
        val clean = providers.filter { it.tool != Tool.Shell }
        val current = _byHost.value
        if (current[hostId] == clean) return
        val next = if (clean.isEmpty()) current - hostId else current + (hostId to clean)
        _byHost.value = next
        save(next)
    }

    @Synchronized
    fun forget(hostId: Long) {
        val current = _byHost.value
        if (hostId !in current) return
        val next = current - hostId
        _byHost.value = next
        save(next)
    }

    private fun load(): Map<Long, List<ProviderUsage>> {
        val raw = prefs.getString(KEY, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val id = k.toLongOrNull() ?: continue
                    val list = UsageWire.providers(obj.optJSONArray(k))
                    if (list.isNotEmpty()) put(id, list)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun save(map: Map<Long, List<ProviderUsage>>) {
        val obj = JSONObject()
        for ((id, providers) in map) {
            val arr: JSONArray = UsageWire.encode(providers)
            if (arr.length() > 0) obj.put(id.toString(), arr)
        }
        prefs.edit { putString(KEY, obj.toString()) }
    }

    companion object {
        const val PREFS = "leitstand_usage_cache"
        private const val KEY = "by_host"
    }
}
