package io.celox.leitstand.ui.iterm

import io.celox.leitstand.iterm.Color
import io.celox.leitstand.iterm.Frame
import io.celox.leitstand.iterm.Run
import io.celox.leitstand.iterm.Tool

/**
 * Extracts a ghost / suggested prompt from a live terminal [Frame] so tapping `Tab` in the mirror
 * can copy it into Leitstand's [PromptEditor] for editing or immediate submission.
 *
 * Recognises:
 * - Boxed agent prompts (`───` / `❯ …` or `> …` / `───` in Claude Code and Antigravity),
 * - Codex `› …` prompts (filtering out generic placeholders like `"Ask Codex to do anything"`),
 * - Shell inline autosuggestions (`zsh-autosuggestions`, `fish`, etc.) where dimmed ghost text sits
 *   at/after `cursorX` on the active prompt line.
 */
object PromptSuggestion {

    private val RULE = Regex("""^\s*─{8,}""")
    private val TRAILING_HINT = Regex(
        """\s{2,}(?:↵\s*send|tab\s+to\s+[\w-]+|press\s+tab\b.*|→\s*accept.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val TRY_WRAPPER = Regex("""^Try\s+["“](.+)["”]\s*$""", RegexOption.IGNORE_CASE)
    private val GENERIC_PLACEHOLDERS = setOf(
        "ask codex to do anything",
        "ask claude anything",
        "ask claude to do anything",
        "ask antigravity anything",
        "ask anything",
        "ask anything...",
        "ask anything…",
        "type a message",
        "type a message...",
        "type a message…",
        "enter a prompt",
        "enter a prompt...",
        "enter a prompt…",
        "message...",
        "message…",
    )
    private val SHELL_PROMPT_TAIL = Regex("""(?:^|\s)(?:[%$#❯➜›>])\s+$""")

    fun extract(frame: Frame, tool: Tool? = null, agentWaiting: Boolean = false): String? {
        if (agentWaiting || frame.lines.isEmpty()) return null

        // 1. Boxed agent input (Claude Code '❯', Antigravity '>')
        extractBoxedAgentSuggestion(frame)?.let { return it }

        // 2. Codex '›' prompt suggestion
        if (tool == Tool.Codex || tool == null) {
            extractCodexSuggestion(frame)?.let { return it }
        }

        // 3. Shell autosuggestion (zsh-autosuggestions / fish): muted ghost runs at/after cursorX
        return extractShellAutosuggestion(frame)
    }

    private data class IndexedLine(val row: Int, val runs: List<Run>, val text: String)

    private fun nonBlankTail(frame: Frame, limit: Int = 20): List<IndexedLine> {
        val out = ArrayList<IndexedLine>(limit)
        for (i in frame.lines.indices.reversed()) {
            val raw = frame.lines[i].joinToString("") { it.text }
                .replace('\u0000', ' ')
                .replace('\u00a0', ' ')
                .trimEnd()
            if (raw.isNotBlank()) {
                out.add(IndexedLine(i, frame.lines[i], raw))
                if (out.size >= limit) break
            }
        }
        return out.asReversed()
    }

    private fun extractBoxedAgentSuggestion(frame: Frame): String? {
        val tail = nonBlankTail(frame, 20)
        val rules = tail.indices.filter { RULE.containsMatchIn(tail[it].text) }
        for (k in rules.size - 1 downTo 1) {
            val openIdx = rules[k - 1]
            val closeIdx = rules[k]
            if (tail.size - closeIdx - 1 > 8) break
            if (closeIdx - openIdx !in 2..7) continue
            val firstLine = tail[openIdx + 1]
            val trimmedStart = firstLine.text.trimStart()
            val promptChar = trimmedStart.firstOrNull()?.takeIf { it == '❯' || it == '>' || it == '›' } ?: continue

            val leadSpaces = firstLine.text.indexOf(promptChar)
            val afterMarker = firstLine.text.substring(leadSpaces + 1)
            val contentStartCol = leadSpaces + 1 + (afterMarker.length - afterMarker.trimStart().length)
            val firstBody = afterMarker.trimStart()
            if (firstBody.isEmpty()) return null

            val cursorOnPromptAtStart = frame.cursorY == firstLine.row && frame.cursorX <= contentStartCol + 1
            val mutedRunsAfterPrompt = hasMutedGhostAfterCol(firstLine.runs, contentStartCol)
            val hasSuggestionCue = TRAILING_HINT.containsMatchIn(firstBody) || TRY_WRAPPER.matches(firstBody.trim())

            if (cursorOnPromptAtStart || mutedRunsAfterPrompt || hasSuggestionCue) {
                val pieces = mutableListOf(cleanAgentLine(firstBody))
                for (j in (openIdx + 2) until closeIdx) {
                    val cont = cleanAgentLine(tail[j].text.trim())
                    if (cont.isNotEmpty()) pieces += cont
                }
                return normalizeCandidate(pieces.joinToString(" ").trim())
            }
            // Typed prefix + muted ghost completion after cursorX inside the box:
            if (frame.cursorY == firstLine.row && frame.cursorX > contentStartCol &&
                hasMutedGhostAfterCol(firstLine.runs, frame.cursorX)
            ) {
                return normalizeCandidate(cleanAgentLine(firstBody))
            }
            return null
        }
        return null
    }

    private fun extractCodexSuggestion(frame: Frame): String? {
        val tail = nonBlankTail(frame, 10)
        val promptLine = tail.lastOrNull { it.text.trimStart().startsWith("›") } ?: return null
        val idx = promptLine.text.indexOf('›')
        val after = promptLine.text.substring(idx + 1)
        val contentStartCol = idx + 1 + (after.length - after.trimStart().length)
        val body = after.trimStart()
        if (body.isEmpty()) return null

        val cursorAtStart = frame.cursorY == promptLine.row && frame.cursorX <= contentStartCol + 1
        val mutedGhost = hasMutedGhostAfterCol(promptLine.runs, maxOf(contentStartCol, frame.cursorX))
        val hasHint = TRAILING_HINT.containsMatchIn(body)
        if (!cursorAtStart && !mutedGhost && !hasHint) return null
        return normalizeCandidate(cleanAgentLine(body))
    }

    private fun extractShellAutosuggestion(frame: Frame): String? {
        val row = frame.lines.getOrNull(frame.cursorY) ?: return null
        if (row.isEmpty()) return null

        val before = StringBuilder()
        val after = StringBuilder()
        var col = 0
        var afterHasText = false
        var allAfterMuted = true

        for (run in row) {
            val clean = run.text.replace('\u0000', ' ').replace('\u00a0', ' ')
            for (ch in clean) {
                val w = cellWidth(ch)
                if (col < frame.cursorX) {
                    before.append(ch)
                } else {
                    after.append(ch)
                    if (!ch.isWhitespace()) {
                        afterHasText = true
                        if (!isMutedColor(run.fg)) allAfterMuted = false
                    }
                }
                col += w
            }
        }
        if (!afterHasText || !allAfterMuted) return null
        val ghost = after.toString().trimEnd()
        if (ghost.isBlank()) return null

        val beforeStr = before.toString()
        // Strip the shell prompt prefix (e.g. "user@mac ~/proj % " or "$ ") before any typed command prefix.
        val promptMatch = SHELL_PROMPT_TAIL.find(beforeStr)
        val typedPrefix = if (promptMatch != null) {
            beforeStr.substring(promptMatch.range.last + 1)
        } else {
            // Fall back to the last prompt delimiter on the line if the user already typed words after "% " or "$ ".
            val delimiterIdx = listOf("% ", "$ ", "# ", "❯ ", "➜ ", "› ", "> ")
                .map { beforeStr.lastIndexOf(it) to it.length }
                .filter { it.first >= 0 }
                .maxByOrNull { it.first }
            if (delimiterIdx != null) beforeStr.substring(delimiterIdx.first + delimiterIdx.second) else beforeStr.trimStart()
        }
        return normalizeCandidate((typedPrefix + ghost).trim())
    }

    private fun cleanAgentLine(text: String): String {
        val stripped = TRAILING_HINT.replace(text.trimEnd(), "").trim()
        val tryMatch = TRY_WRAPPER.matchEntire(stripped)
        return if (tryMatch != null) tryMatch.groupValues[1].trim() else stripped
    }

    private fun normalizeCandidate(candidate: String): String? {
        if (candidate.isBlank()) return null
        if (candidate.lowercase() in GENERIC_PLACEHOLDERS) return null
        return candidate
    }

    private fun hasMutedGhostAfterCol(runs: List<Run>, startCol: Int): Boolean {
        var col = 0
        var seenVisible = false
        var allMuted = true
        for (run in runs) {
            val clean = run.text.replace('\u0000', ' ').replace('\u00a0', ' ')
            for (ch in clean) {
                val w = cellWidth(ch)
                if (col >= startCol && !ch.isWhitespace()) {
                    seenVisible = true
                    if (!isMutedColor(run.fg)) allMuted = false
                }
                col += w
            }
        }
        return seenVisible && allMuted
    }

    /** True for ANSI bright-black / grey palette entries and muted low-luminance RGB ghost text. */
    internal fun isMutedColor(fg: Color?): Boolean = when (fg) {
        null -> false
        is Color.Palette -> fg.index == 8 || fg.index in 236..250 || fg.index == 7
        is Color.Rgb -> {
            val r = (fg.rgb shr 16) and 0xff
            val g = (fg.rgb shr 8) and 0xff
            val b = fg.rgb and 0xff
            val hi = maxOf(r, g, b)
            val spread = hi - minOf(r, g, b)
            hi in 45..175 && spread <= 48
        }
    }

    private fun cellWidth(ch: Char): Int {
        val code = ch.code
        return if (code in 0x1100..0x115F || code in 0x2E80..0xA4CF || code in 0xAC00..0xD7A3 ||
            code in 0xF900..0xFAFF || code in 0xFE10..0xFE6F || code in 0xFF00..0xFF60
        ) 2 else 1
    }
}
