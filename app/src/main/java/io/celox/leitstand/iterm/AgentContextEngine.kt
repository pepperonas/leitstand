package io.celox.leitstand.iterm

enum class Interaction { Normal, Queued, Choice, Approval }
enum class Landmark { Question, Error, Prompt, Quota }

/** History supplies navigation targets only. Actions require a live screen for this tab. */
object AgentContextEngine {
    private val queue = Regex("""queued follow-up inputs\s+[?？]?\s*(\d+) questions?\s+(?:⇧|shift\s*\+?)\s*(?:←|left)\s+to answer$""", RegexOption.IGNORE_CASE)
    private val permission = Regex("""\b(allow|approve|permission|proceed|trust|execute|erlauben|genehmigen|ausführen)\b|esc to decline""", RegexOption.IGNORE_CASE)
    private val failure = Regex("""^(?:error\b|fatal:|exception\b|traceback \(|build failed|tests? failed|failure:|failed\s|fehler\b)|\berror:""", RegexOption.IGNORE_CASE)
    private val antigravityQuota = Regex("""(?:quota limit reached|reached your google ai (?:ultra|pro) quota limit)""", RegexOption.IGNORE_CASE)
    private val prompt = Regex("""^[›❯>]\s+(?!\d+[.)]\s)\S""")
    fun sensitive(text: String) = permission.containsMatchIn(text)

    fun detect(tool: Tool?, lines: List<String>, waiting: Boolean): Interaction {
        if (tool == null || tool == Tool.Shell) return Interaction.Normal
        val rows = lines.takeLast(24).map { it.replace('\u0000',' ').replace('\u00a0',' ').trim() }.filter { it.isNotEmpty() }
        val pos = rows.indexOfLast { it.startsWith("›") }
        if (tool == Tool.Codex && pos >= 3 && rows.size - pos <= 9 &&
            queue.containsMatchIn(rows.take(pos).takeLast(6).joinToString(" "))) return Interaction.Queued
        if (!waiting) return Interaction.Normal
        if (sensitive(rows.takeLast(10).joinToString(" "))) return Interaction.Approval
        return Interaction.Choice
    }

    fun landmarks(lines: List<String>): Map<Landmark, List<Int>> {
        val result = mutableMapOf<Landmark, MutableList<Int>>()
        lines.forEachIndexed { index, raw ->
            val line = raw.trim()
            val kind = when {
                antigravityQuota.containsMatchIn(line) -> Landmark.Quota
                prompt.containsMatchIn(line) -> Landmark.Prompt
                failure.containsMatchIn(line) -> Landmark.Error
                line.endsWith("?") || line.contains("Queued follow-up inputs") -> Landmark.Question
                else -> return@forEachIndexed
            }
            result.getOrPut(kind) { mutableListOf() }.add(index)
        }
        return result
    }
}
