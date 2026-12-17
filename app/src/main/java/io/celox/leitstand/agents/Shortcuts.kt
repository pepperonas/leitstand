package io.celox.leitstand.agents

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A prompt the user sends often („Tests laufen lassen“, `/compact`), one tap in the mirror.
 * [send]: typed and sent at once; otherwise it goes into the prompt field to be finished first.
 */
data class Shortcut(val id: String, val label: String, val text: String, val send: Boolean = true)

/**
 * The user's shortcuts, in their order. Stored as JSON in plain preferences: prompts, not secrets
 * (so not in StorageNames), and the user writes them.
 */
class Shortcuts(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<Shortcut>> = _list.asStateFlow()

    /** Adds [s] at the end, or replaces the one with its id. False if it is empty or the list is full. */
    fun save(s: Shortcut): Boolean {
        val c = clean(s) ?: return false
        val cur = _list.value
        val next = if (cur.any { it.id == c.id }) cur.map { if (it.id == c.id) c else it }
        else if (cur.size >= MAX) return false else cur + c
        store(next)
        return true
    }

    fun remove(id: String) = store(_list.value.filterNot { it.id == id })

    /** Moves [id] one place up (-1) or down (+1). */
    fun move(id: String, delta: Int) {
        val cur = _list.value.toMutableList()
        val i = cur.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in cur.indices) return
        cur.add(j, cur.removeAt(i))
        store(cur)
    }

    /** A few common ones, for an empty list. */
    fun addExamples(examples: List<Pair<String, String>>) {
        examples.forEach { (label, text) -> save(Shortcut(newId(), label, text, send = true)) }
    }

    private fun store(list: List<Shortcut>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("label", it.label).put("text", it.text).put("send", it.send)) }
        prefs.edit { putString(KEY, arr.toString()) }
        _list.value = list
    }

    private fun load(): List<Shortcut> = try {
        val arr = JSONArray(prefs.getString(KEY, "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            clean(Shortcut(o.optString("id").ifEmpty { newId() }, o.optString("label"), o.optString("text"), o.optBoolean("send", true)))
        }.distinctBy { it.id }.take(MAX)
    } catch (_: Exception) {
        emptyList()
    }

    companion object {
        const val PREFS = "leitstand_shortcuts"
        private const val KEY = "list"
        const val MAX = 12
        const val MAX_LABEL = 24
        const val MAX_TEXT = 2_000

        fun newId(): String = UUID.randomUUID().toString()

        /**
         * One-line label, text with its line breaks and tabs but no other control characters (they
         * could end the paste the text is sent in); both trimmed and cut. Null if either is empty.
         */
        fun clean(s: Shortcut): Shortcut? {
            val label = s.label.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
                .trim().take(MAX_LABEL).trim()
            val text = s.text.filter { c -> c == '\n' || c == '\t' || !(c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt()) }
                .trim().take(MAX_TEXT).trim()
            if (label.isEmpty() || text.isEmpty()) return null
            return s.copy(label = label, text = text)
        }
    }
}
