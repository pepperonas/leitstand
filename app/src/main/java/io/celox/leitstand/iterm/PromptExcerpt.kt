package io.celox.leitstand.iterm

import java.security.MessageDigest
import java.text.Normalizer

/** A numbered choice an agent offers, e.g. `1. Yes`; [key] is what selects it (the digit). */
data class AgentOption(val key: String, val label: String)

/**
 * What an agent shows at the bottom of its tab, read for a notification: the question (or, for a
 * finished agent, its last lines) and the numbered choices if there are any. [fingerprint] names
 * exactly this question; an answer from the notification is only sent while the tab still shows it.
 */
data class AgentExcerpt(val lines: List<String>, val options: List<AgentOption>) {
    val text: String get() = lines.joinToString("\n")
    val fingerprint: String = fingerprintOf(lines, options)

    val isEmpty: Boolean get() = lines.isEmpty() && options.isEmpty()

    companion object {
        val EMPTY = AgentExcerpt(emptyList(), emptyList())

        private fun fingerprintOf(lines: List<String>, options: List<AgentOption>): String {
            val md = MessageDigest.getInstance("SHA-256")
            lines.forEach { md.update(it.toByteArray()); md.update(0) }
            md.update(1)
            options.forEach { md.update(it.key.toByteArray()); md.update(0); md.update(it.label.toByteArray()); md.update(0) }
            return md.digest().take(12).joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Reads the end of a tab's screen the way a person glancing at it would: skips the input box, the
 * status footer and frame lines, and finds the agent's question and its numbered choices
 * (Claude Code's `❯ 1. Yes`, Codex's `› 1. Yes, proceed (y)`).
 */
object PromptExcerpt {
    /** Lines read from the end of the tab: the question and its choices always fit. */
    const val SCREEN_LINES = 60
    const val MAX_QUESTION_LINES = 4
    const val MAX_SUMMARY_LINES = 6
    const val MAX_LINE = 160
    const val MAX_LABEL = 28

    private val OPTION = Regex("""^[❯›>▶➜→]?\s*(\d{1,2})[.)]\s+(.+?)\s*$""")
    private val TRAILING_SHORTCUT = Regex("""\s*\((?:esc|y|n|a|p|enter|tab|shift\+tab|ctrl\+\w)\)\s*$""", RegexOption.IGNORE_CASE)
    private val FOOTER = Regex(
        """\?\s*for shortcuts|esc to (?:interrupt|cancel|go back|exit)|press enter|ctrl\+|⌃|⏎|⇧|shift\+tab|accept edits|""" +
            """bypass permissions|plan mode|context left|auto-compact|\btokens?\b|⏵""",
        RegexOption.IGNORE_CASE,
    )
    private val PROMPT_LINE = Regex("""^[>›❯]( .*)?$""")
    private val BULLET = Regex("""^[⏺●•◦∙✻✶✳✢·*]\s+""")
    private const val FRAME = "─━│┃╭╮╰╯┌┐└┘├┤┬┴┼═║╔╗╚╝╠╣╦╩╬▔▁▏▕ "

    fun plain(lines: List<List<Run>>): List<String> = lines.map { l -> l.joinToString("") { it.text } }

    /** A waiting agent: its question and numbered choices. */
    fun question(screen: List<String>): AgentExcerpt {
        val rows = screen.map(::clean)
        val block = optionBlock(rows)
        if (block != null) {
            val (first, options) = block
            return AgentExcerpt(above(rows, first, MAX_QUESTION_LINES), options)
        }
        return AgentExcerpt(lastText(rows, MAX_QUESTION_LINES, oneParagraph = true), emptyList())
    }

    /** A finished agent: its last lines of output. */
    fun summary(screen: List<String>): AgentExcerpt =
        AgentExcerpt(lastText(screen.map(::clean), MAX_SUMMARY_LINES, oneParagraph = false), emptyList())

    /** Without frame characters at the ends, NFC, no control characters, trimmed, at most [MAX_LINE]. */
    internal fun clean(raw: String): String {
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
            .filter { c -> !(c < ' ' || c == '\u007f' || c in '\u0080'..'\u009f') }
        val inner = nfc.trim().trim { it in FRAME }.trim()
        return if (inner.length <= MAX_LINE) inner else inner.take(MAX_LINE - 1).trimEnd() + "…"
    }

    private fun isFrame(row: String) = row.isNotEmpty() && row.all { it in FRAME }
    private fun isNoise(row: String) = row.isEmpty() || FOOTER.containsMatchIn(row) || PROMPT_LINE.matches(row)

    /**
     * The last run of numbered options counting 1, 2, 3 …: returns the row index of option 1 and the
     * options. Description lines between options (Claude indents them) are allowed.
     */
    private fun optionBlock(rows: List<String>): Pair<Int, List<AgentOption>>? {
        var i = rows.lastIndex
        // The block sits at the end: skip footer and blank lines below it.
        while (i >= 0 && rows[i].let { it.isEmpty() || FOOTER.containsMatchIn(it) || isFrame(it) }) i--
        val found = ArrayList<Pair<Int, AgentOption>>()
        var gap = 0
        while (i >= 0) {
            val m = OPTION.matchEntire(rows[i])
            if (m != null) {
                val n = m.groupValues[1].toInt()
                val expected = found.lastOrNull()?.second?.key?.toInt()?.minus(1)
                if (expected != null && n != expected) break
                found += i to AgentOption(n.toString(), label(m.groupValues[2]))
                gap = 0
                if (n == 1) break
            } else {
                if (found.isEmpty() || ++gap > 2) return null
            }
            i--
        }
        if (found.isEmpty() || found.last().second.key != "1") return null
        return found.last().first to found.reversed().map { it.second }
    }

    private fun label(raw: String): String {
        val l = raw.replace(TRAILING_SHORTCUT, "").trim()
        return if (l.length <= MAX_LABEL) l else l.take(MAX_LABEL - 1).trimEnd() + "…"
    }

    /** Up to [max] meaningful rows above [index], stopping at a frame edge. */
    private fun above(rows: List<String>, index: Int, max: Int): List<String> {
        val out = ArrayList<String>()
        var i = index - 1
        var scanned = 0
        while (i >= 0 && out.size < max && scanned < 14) {
            val r = rows[i]
            if (isFrame(r)) break
            if (!isNoise(r)) out += r.replace(BULLET, "")
            i--; scanned++
        }
        return out.reversed()
    }

    /**
     * The last lines of output above the input box and footer: only the last paragraph for a
     * question ([oneParagraph]), up to two paragraphs' worth of lines for a summary.
     */
    private fun lastText(rows: List<String>, max: Int, oneParagraph: Boolean): List<String> {
        var i = rows.lastIndex
        while (i >= 0 && (isNoise(rows[i]) || isFrame(rows[i]))) i--
        val out = ArrayList<String>()
        var blanks = 0
        while (i >= 0 && out.size < max) {
            val r = rows[i]
            if (isFrame(r)) break
            if (r.isEmpty()) {
                if (oneParagraph || ++blanks >= 2) break
            } else {
                blanks = 0
                if (!FOOTER.containsMatchIn(r)) out += r.replace(BULLET, "")
            }
            i--
        }
        return out.reversed()
    }
}
