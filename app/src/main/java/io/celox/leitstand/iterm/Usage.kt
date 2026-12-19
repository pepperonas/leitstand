package io.celox.leitstand.iterm

import org.json.JSONArray
import org.json.JSONObject

/** Which period a usage limit counts over. */
enum class UsageWindow(val wire: String) { FiveHours("5h"), Week("week"), Month("month"), Other("other") }

enum class UsageState(val wire: String) { Ok("ok"), Unavailable("unavailable"), LoginNeeded("login_needed") }

/** One reading of a limit: [time] in ms since 1970, [used] 0..1. */
data class UsagePoint(val time: Long, val used: Float)

/**
 * One limit of a tool. [used] 0..1; [scope] the model or model group it is for (null: all, "extra":
 * Claude's paid extra usage); [resetsAt] ms since 1970; [disabled] a limit that does not apply now.
 */
data class UsageBucket(
    val id: String,
    val window: UsageWindow,
    val used: Float,
    val scope: String? = null,
    val resetsAt: Long? = null,
    val disabled: Boolean = false,
    val note: String? = null,
    val history: List<UsagePoint> = emptyList(),
)

/** A tool's limits as the helper read them; [measuredAt] ms since 1970 (Codex: its last request). */
data class ProviderUsage(
    val tool: Tool,
    val state: UsageState,
    val measuredAt: Long? = null,
    val buckets: List<UsageBucket> = emptyList(),
    val plan: String? = null,
    val message: String? = null,
    /** When the provider allows the next reading (Anthropic after "too many requests"), epoch ms. */
    val retryAt: Long? = null,
    val subscriptionWarning: Boolean = false,
)

internal object UsageWire {
    fun providers(a: JSONArray?): List<ProviderUsage> {
        if (a == null) return emptyList()
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::provider) }
    }

    private fun provider(o: JSONObject): ProviderUsage? {
        val tool = Tool.entries.firstOrNull { it.wire == o.optString("tool") && it != Tool.Shell } ?: return null
        val state = UsageState.entries.firstOrNull { it.wire == o.optString("state") } ?: UsageState.Unavailable
        val buckets = o.optJSONArray("buckets")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::bucket) } }
        return ProviderUsage(tool, state, seconds(o, "measured_at"), buckets.orEmpty(), str(o, "plan"), str(o, "message"), seconds(o, "retry_at"))
    }

    private fun bucket(o: JSONObject): UsageBucket? {
        if (!o.has("used") || o.isNull("used")) return null
        val history = o.optJSONArray("history")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val p = a.optJSONArray(i) ?: return@mapNotNull null
                if (p.length() < 2) null else UsagePoint((p.optDouble(0) * 1000).toLong(), p.optDouble(1).toFloat().coerceIn(0f, 1f))
            }
        }
        return UsageBucket(
            id = o.optString("id"),
            window = UsageWindow.entries.firstOrNull { it.wire == o.optString("window") } ?: UsageWindow.Other,
            used = o.optDouble("used").toFloat().takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: return null,
            scope = str(o, "scope"),
            resetsAt = seconds(o, "resets_at"),
            disabled = o.optBoolean("disabled", false),
            note = str(o, "note"),
            history = history.orEmpty(),
        )
    }

    private fun str(o: JSONObject, k: String): String? = if (o.isNull(k)) null else o.optString(k).ifEmpty { null }
    private fun seconds(o: JSONObject, k: String): Long? =
        if (!o.has(k) || o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() }?.let { (it * 1000).toLong() }
}
