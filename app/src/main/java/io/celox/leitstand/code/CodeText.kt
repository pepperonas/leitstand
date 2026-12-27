package io.celox.leitstand.code

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** One row of the viewer. [number] is null where a very long line goes on. */
data class CodeRow(val number: Int?, val text: String, val tokens: List<Token> = emptyList())

/**
 * A text file, ready to draw. [code]: it has a known language; [indented]: JSON that came on one line,
 * shown with line breaks; [columns]: width of the widest row in characters.
 */
class CodeDocument(val rows: List<CodeRow>, val lines: Int, val columns: Int, val code: Boolean, val indented: Boolean)

/** Turns a file's bytes into rows. Pure, so it is tested without Compose. */
object CodeText {
    const val TAB = 4

    /** Longer rows are split: a phone cannot lay out one line of a megabyte. */
    const val MAX_ROW = 1000

    /** UTF-8, UTF-16 with a byte order mark, otherwise Windows-1252 (old German source files). */
    fun decode(b: ByteArray): String {
        fun at(i: Int) = if (i < b.size) b[i].toInt() and 0xFF else -1
        if (at(0) == 0xFF && at(1) == 0xFE) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        if (at(0) == 0xFE && at(1) == 0xFF) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        val skip = if (at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF) 3 else 0
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b, skip, b.size - skip)).toString()
        } catch (_: CharacterCodingException) {
            String(b, skip, b.size - skip, charset("windows-1252"))
        }
    }

    /** Lines without their ends; the newline that closes a file opens no further line. */
    fun lines(text: String): List<String> {
        val all = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        return if (all.size > 1 && all.last().isEmpty()) all.dropLast(1) else all
    }

    /** Tabs filled up to the next multiple of four, so columns line up as in an editor. */
    fun expandTabs(s: String): String {
        if ('\t' !in s) return s
        val out = StringBuilder(s.length + 16)
        for (c in s) if (c == '\t') repeat(TAB - out.length % TAB) { out.append(' ') } else out.append(c)
        return out.toString()
    }

    /**
     * The document for [text]. [coloured] false skips the colours (a first, quick picture); [check]
     * runs before every line and may throw to stop the work of a viewer that was closed.
     */
    fun document(name: String, text: String, coloured: Boolean = true, check: () -> Unit = {}): CodeDocument {
        val first = text.take(300).substringBefore('\n').trimEnd('\r')
        val lang = Syntax.lang(name, first)
        val ext = name.lowercase().substringAfterLast('.', "")
        val pretty = if (lang == Syntax.Lang.Json && ext != "jsonl" && ext != "ndjson") indentJson(text) else null
        val lines = lines(pretty ?: text)
        val rows = ArrayList<CodeRow>(lines.size)
        var state = Syntax.start(lang)
        var columns = 0
        lines.forEachIndexed { i, raw ->
            check()
            val line = expandTabs(raw)
            var tokens = emptyList<Token>()
            if (coloured) {
                val r = Syntax.tokens(line, lang, state)
                tokens = r.first
                state = r.second
            }
            for (row in split(i + 1, line, tokens)) {
                rows += row
                columns = maxOf(columns, width(row.text))
            }
        }
        return CodeDocument(rows, lines.size, columns, lang != Syntax.Lang.Plain, pretty != null)
    }

    private fun split(number: Int, line: String, tokens: List<Token>): List<CodeRow> {
        if (line.length <= MAX_ROW) return listOf(CodeRow(number, line, tokens))
        val out = ArrayList<CodeRow>()
        var from = 0
        var t = 0
        while (from < line.length) {
            var to = minOf(line.length, from + MAX_ROW)
            if (to < line.length && line[to - 1].isHighSurrogate()) to--
            while (t < tokens.size && tokens[t].end <= from) t++
            val part = ArrayList<Token>()
            var k = t
            while (k < tokens.size && tokens[k].start < to) {
                part += Token(maxOf(tokens[k].start, from) - from, minOf(tokens[k].end, to) - from, tokens[k].type)
                k++
            }
            out += CodeRow(if (from == 0) number else null, line.substring(from, to), part)
            from = to
        }
        return out
    }

    /** Columns in a monospaced font: East Asian characters take two. */
    private fun width(s: String): Int = s.length + s.count { it.code in 0x1100..0x115F || it.code in 0x2E80..0xA4CF || it.code in 0xAC00..0xD7A3 || it.code in 0xF900..0xFAFF || it.code in 0xFF00..0xFF60 }

    private const val MAX_DEPTH = 60
    private const val MAX_INDENTED = 6_000_000

    /**
     * JSON written without line breaks, with them: only spaces and line ends between the parts are
     * new, every value stays character for character. Null when [text] is already laid out, is no
     * complete JSON, or would grow too large.
     */
    fun indentJson(text: String): String? {
        val body = text.trim()
        if (body.length < 60 || body[0] !in "{[") return null
        // Laid out already: more than the odd line break for its length.
        if (body.count { it == '\n' } > body.length / 400) return null
        val out = StringBuilder(body.length * 2)
        val open = ArrayList<Char>()
        var i = 0
        fun line() { out.append('\n'); repeat(open.size * 2) { out.append(' ') } }
        while (i < body.length) {
            if (out.length > MAX_INDENTED) return null
            // Something after the end: several documents or no JSON at all.
            if (i > 0 && open.isEmpty() && !body[i].isWhitespace()) return null
            when (val c = body[i]) {
                '"' -> {
                    var j = i + 1
                    while (j < body.length && body[j] != '"') j += if (body[j] == '\\') 2 else 1
                    if (j >= body.length) return null
                    out.append(body, i, j + 1)
                    i = j
                }
                '{', '[' -> {
                    val shut = if (c == '{') '}' else ']'
                    var j = i + 1
                    while (j < body.length && body[j].isWhitespace()) j++
                    out.append(c)
                    if (j < body.length && body[j] == shut) { out.append(shut); i = j } else {
                        open += shut
                        if (open.size > MAX_DEPTH) return null
                        line()
                    }
                }
                '}', ']' -> {
                    if (open.isEmpty() || open.removeAt(open.lastIndex) != c) return null
                    line()
                    out.append(c)
                }
                ',' -> { if (open.isEmpty()) return null; out.append(c); line() }
                ':' -> out.append(": ")
                '/', '\'' -> return null // comments or JSON5: leave it alone
                else -> if (!c.isWhitespace()) out.append(c)
            }
            i++
        }
        return if (open.isEmpty()) out.toString() else null
    }
}
