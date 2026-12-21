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

    private const val MAX_FOOTER_LINES = 12
    private const val MAX_UNBOXED_FOOTER_LINES = 6
    private const val MAX_BOX_SPAN = 10
    private const val MAX_OPTION_GAP = 6

    private const val H_RULE_CHARS = "─━═╭╮╰╯┌┐└┘├┤┬┴┼╔╗╚╝╠╣╦╩╬▔▁"
    private const val V_FRAME_CHARS = "│┃║▏▕"

    private val ANSI_ESCAPE = Regex(
        """\u001b\[[0-?]*[ -/]*[@-~]|\u001b\][^\u0007\u001b]*(?:\u0007|\u001b\\)|\u001b[@-Z\\-_]""",
    )
    private val OPTION = Regex("""^[❯›>▶➜→]?\s*(\d{1,2})[.)]\s+(.+?)\s*$""")
    private val TRAILING_SHORTCUT = Regex(
        """\s*\((?:esc|y|n|a|p|enter|tab|shift\+tab|ctrl\+\w)\)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val FOOTER = Regex(
        """\?\s*for shortcuts|esc to (?:interrupt|cancel|go back|exit|decline)|↑/↓\s*navigate|←\s*for agents|""" +
            """press enter|ctrl\+|⌃|⏎|⇧|shift\+tab|accept edits|bypass permissions|plan mode|""" +
            """context left|auto-compact|\d[\d.,kKmM]*\s*tokens?\b|\btokens?\s*(?:used|left|remaining)\b|⏵""",
        RegexOption.IGNORE_CASE,
    )
    private val UPDATE_BANNER = Regex(
        """^(?:[✔✓•*ℹ⚠!]\s*)?Update (?:installed|available)\b.*|.*\bUpdate installed\s*[·•-]\s*Restart to update\b.*""",
        RegexOption.IGNORE_CASE,
    )
    private val STATUS_BAR = Regex(
        """[█▓▒░|]{4,}\s*\d+%|\b(?:5h|7d)\s+[█▓▒░|]{2,}|^Σ\s+(?:today|session)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val TURN_TIMER = Regex(
        """^[·✢✳✶✻✽⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏⣾⣽⣻⢿⡿⣟⣯⣷◐◓◑◒]\s+\S+(?:\s+\S+)?\s+for\s+\d+\s*[hms]\b.*""",
        RegexOption.IGNORE_CASE,
    )
    private val ACTIVE_SPINNER = Regex(
        """^[·✢✳✶✻✽⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏⣾⣽⣻⢿⡿⣟⣯⣷◐◓◑◒]\s+\S+.*(?:…|\.\.\.)\s*(?:\([^)]*\))?$""",
    )
    private val CODE_FENCE = Regex("""^`{3,}[\w.-]*$""")
    private val BARE_PROMPT = Regex("""^[>›❯][\s█▏▎▍▌▊▉]*$""")
    private val BOX_PROMPT = Regex("""^[>›❯](?:[\s█▏▎▍▌▊▉].*)?$""")
    private val TUI_PROMPT = Regex("""^[❯›](?:[\s█▏▎▍▌▊▉].*)?$""")
    private val CODEX_FOOTER = Regex(
        """^(?:gpt-|o[134]-|codex-|claude-|gemini-)\S*.*|.*\b\d+%\s*context\b.*|^~/\S+.*""",
        RegexOption.IGNORE_CASE,
    )
    private val TURN_START_MARKER = Regex("""^[⏺✦]\s+""")
    private val BULLET = Regex("""^[⏺✦●•◦∙✻✶✳✢·*]\s+""")

    private data class Row(val text: String, val isRule: Boolean)

    fun plain(lines: List<List<Run>>): List<String> = lines.map { l -> l.joinToString("") { it.text } }

    /** A waiting agent: its question and numbered choices. */
    fun question(screen: List<String>): AgentExcerpt {
        val rows = screen.map(::toRow)
        val stripped = stripComposerTail(rows)
        if (stripped.size == rows.size) {
            val block = optionBlock(rows)
            if (block != null) {
                val (first, options) = block
                return AgentExcerpt(above(rows, first, MAX_QUESTION_LINES), options)
            }
        }
        return AgentExcerpt(lastText(stripped, MAX_QUESTION_LINES, oneParagraph = true), emptyList())
    }

    /** A finished agent: its last lines of output. */
    fun summary(screen: List<String>): AgentExcerpt {
        val stripped = stripComposerTail(screen.map(::toRow))
        return AgentExcerpt(lastText(stripped, MAX_SUMMARY_LINES, oneParagraph = false), emptyList())
    }

    /** Without frame characters at the ends, NFC, no control characters, trimmed, at most [MAX_LINE]. */
    internal fun clean(raw: String): String = toRow(raw).text

    private fun normalizeRaw(raw: String): String {
        val stripped = ANSI_ESCAPE.replace(raw, "")
        val nfc = Normalizer.normalize(stripped, Normalizer.Form.NFC)
        val sb = StringBuilder(nfc.length)
        for (c in nfc) {
            when {
                c == '\u0000' || c == '\t' || c == '\u00a0' || c == '\u2007' || c == '\u202f' -> sb.append(' ')
                c < ' ' || c == '\u007f' || c in '\u0080'..'\u009f' -> Unit
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun isHorizontalRule(normalized: String): Boolean {
        val s = normalized.trim()
        if (s.length < 2) return false
        val ruleChars = s.count { it in H_RULE_CHARS }
        if (ruleChars >= 2 && s.all { it in H_RULE_CHARS || it == ' ' }) return true
        val lead = s.takeWhile { it in H_RULE_CHARS }.length
        val trail = s.takeLastWhile { it in H_RULE_CHARS }.length
        return lead >= 8 || trail >= 8 || (lead >= 2 && trail >= 2 && ruleChars >= 4)
    }

    private fun toRow(raw: String): Row {
        val norm = normalizeRaw(raw)
        if (isHorizontalRule(norm)) return Row("", isRule = true)
        val inner = norm.trim().trim { it in V_FRAME_CHARS || it == ' ' }
        val capped = if (inner.length <= MAX_LINE) inner else inner.take(MAX_LINE - 1).trimEnd() + "…"
        return Row(capped, isRule = false)
    }

    private fun isNoise(text: String): Boolean =
        text.isEmpty() ||
            BARE_PROMPT.matches(text) ||
            CODE_FENCE.matches(text) ||
            FOOTER.containsMatchIn(text) ||
            UPDATE_BANNER.matches(text) ||
            STATUS_BAR.containsMatchIn(text) ||
            TURN_TIMER.matches(text) ||
            ACTIVE_SPINNER.matches(text)

    /**
     * Strips the bottom input composer box (including labeled session-title rules, draft prompt
     * lines, and any custom status/quota bars below the box) or an unboxed bottom prompt.
     */
    private fun stripComposerTail(rows: List<Row>): List<Row> {
        val rules = rows.indices.filter { rows[it].isRule }
        for (k in rules.lastIndex downTo 1) {
            val opening = rules[k - 1]
            val close = rules[k]
            val nonEmptyBelow = (close + 1..rows.lastIndex).count { rows[it].text.isNotEmpty() || rows[it].isRule }
            if (nonEmptyBelow > MAX_FOOTER_LINES) break
            val inside = (opening + 1 until close).map { rows[it].text }.filter { it.isNotEmpty() }
            if (close - opening in 2..MAX_BOX_SPAN &&
                inside.isNotEmpty() &&
                inside.none { OPTION.matches(it) } &&
                inside.any { BOX_PROMPT.matches(it) }
            ) {
                return rows.subList(0, opening)
            }
        }
        var nonEmptyBelow = 0
        for (i in rows.lastIndex downTo 0) {
            val r = rows[i]
            if (r.isRule || r.text.isEmpty()) continue
            val isBare = BARE_PROMPT.matches(r.text)
            val isTuiPrompt = TUI_PROMPT.matches(r.text) && !OPTION.matches(r.text)
            if (isBare || isTuiPrompt) {
                val allBelowFooter = (i + 1..rows.lastIndex).all { j ->
                    rows[j].isRule || rows[j].text.isEmpty() || isNoise(rows[j].text) || CODEX_FOOTER.matches(rows[j].text)
                }
                if (isBare || allBelowFooter) return rows.subList(0, i)
            }
            if (++nonEmptyBelow > MAX_UNBOXED_FOOTER_LINES) break
        }
        return rows
    }

    /**
     * The last run of numbered options counting 1, 2, 3 …: returns the row index of option 1 and the
     * options. Description lines between options (Claude indents them) are allowed.
     */
    private fun optionBlock(rows: List<Row>): Pair<Int, List<AgentOption>>? {
        var i = rows.lastIndex
        // The block sits at the end: skip footer, custom status bars, frame edges and blank lines below it.
        while (i >= 0 && (rows[i].isRule || isNoise(rows[i].text))) i--
        val found = ArrayList<Pair<Int, AgentOption>>()
        var gap = 0
        while (i >= 0) {
            val text = rows[i].text
            val m = if (rows[i].isRule) null else OPTION.matchEntire(text)
            if (m != null) {
                val n = m.groupValues[1].toInt()
                val expected = found.lastOrNull()?.second?.key?.toInt()?.minus(1)
                if (expected != null && n != expected) break
                found += i to AgentOption(n.toString(), label(m.groupValues[2]))
                gap = 0
                if (n == 1) break
            } else {
                if (found.isEmpty() || rows[i].isRule || ++gap > MAX_OPTION_GAP) return null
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
    private fun above(rows: List<Row>, index: Int, max: Int): List<String> {
        val out = ArrayList<String>()
        var i = index - 1
        var scanned = 0
        while (i >= 0 && out.size < max && scanned < 14) {
            val row = rows[i]
            if (row.isRule) break
            if (!isNoise(row.text) && !(TUI_PROMPT.matches(row.text) && !OPTION.matches(row.text))) {
                out += row.text.replace(BULLET, "")
            }
            i--; scanned++
        }
        return out.reversed()
    }

    /**
     * The last lines of output above the input box and footer: only the last paragraph for a
     * question ([oneParagraph]), up to [max] lines of the final response for a summary.
     */
    private fun lastText(rows: List<Row>, max: Int, oneParagraph: Boolean): List<String> {
        var i = rows.lastIndex
        while (i >= 0 && (rows[i].isRule || isNoise(rows[i].text))) i--
        val out = ArrayList<String>()
        var blanks = 0
        while (i >= 0 && out.size < max) {
            val row = rows[i]
            val r = row.text
            if (row.isRule) break
            if (TUI_PROMPT.matches(r) && !OPTION.matches(r)) break
            if (r.isEmpty()) {
                if (oneParagraph || ++blanks >= 2) break
            } else if (!isNoise(r)) {
                blanks = 0
                val isTurnStart = TURN_START_MARKER.containsMatchIn(r)
                val cleaned = r.replace(BULLET, "").trim()
                if (cleaned.isNotEmpty()) out += cleaned
                if (isTurnStart) break
            }
            i--
        }
        return out.reversed()
    }
}
