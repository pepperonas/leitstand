package io.celox.leitstand.iterm

import io.celox.leitstand.files.FileKind
import io.celox.leitstand.files.FileKinds
import io.celox.leitstand.files.RemotePaths

/**
 * Something a session's text points at. [targets]: a web address, or paths on the computer to try
 * in this order (absolute, or below `~/`); more than one when a path may go on in the next row.
 */
data class SessionRef(val kind: Kind, val targets: List<String>) {
    /** By name alone: a [Folder] without extension may turn out to be a file, and the other way round. */
    enum class Kind { Web, Image, File, Folder, /** `[Image #20]`: [targets] holds that text; the helper knows the picture. */ Pasted }

    /** The number of a [Kind.Pasted] picture, else null. */
    val number: Int? get() = if (kind == Kind.Pasted) targets.first().filter(Char::isDigit).toIntOrNull() else null
}

/**
 * Finds paths and web links in terminal text. It only looks at the text: whether a path exists is
 * known once it is opened. So it takes few risks: absolute paths must start in a folder computers
 * really have at the root (`/api/health` and `/code-review` are none), relative ones need a known
 * file extension.
 */
object SessionRefs {
    private const val ROOTS = "Users|home|root|private|tmp|var|etc|opt|usr|srv|mnt|media|Volumes|Applications|Library|System"
    private val URL = Regex("""https?://[^\s<>"'`│|“”„]+""")
    private val TOOL = Regex("""\b(?:Read|Write|Update|Edit|Create)\(([^()…]*(?:\([^()…]*\)[^()…]*)*)\)""")
    private val QUOTED = Regex("""(["'])((?:~|/(?:$ROOTS))/[^"'…]+)\1""")
    private val ABSOLUTE = Regex("""(?<![\p{L}\p{N}_./~:@%-])(?:file://)?(?:~|/(?:$ROOTS))/(?:\\ |[^\s"'`<>│|,;:*“”„])+""")
    private val RELATIVE = Regex("""(?<![\p{L}\p{N}_./~:@%-])(?:\.{1,2}/)*[\p{L}\p{N}_.@+-]++(?:/[\p{L}\p{N}_.@+()\[\]-]++)+""")
    private val REST = Regex("""^\s*(?<rest>(?:\\ |[^\s"'`<>│|,;:*“”„])+)""")
    private val URL_REST = Regex("""^\s*(?<rest>[^\s<>"'`│|“”„]+)""")
    private val DOMAIN = Regex("""^[\p{L}\p{N}-]+(?:\.[\p{L}\p{N}-]+)*\.(?:com|de|io|org|net|dev|app|ai|eu)$""")
    private val PASTED = Regex("""\[Image #[1-9]\d{0,4}]""")
    private val LOCAL = Regex("""^https?://(?:localhost|127\.|0\.0\.0\.0|\[::1])""", RegexOption.IGNORE_CASE)
    private const val MAX_ROWS = 4

    private class Span(val start: Int, val end: Int, val ref: SessionRef)

    /** [lines] with every run that belongs to a reference carrying it in [Run.ref]; [cols]: the terminal's width; [pasted]: `[Image #20]` too. */
    fun mark(lines: List<List<Run>>, cols: Int, cwd: String?, pasted: Boolean = false): List<List<Run>> {
        val spans = scan(lines, cols, cwd, pasted)
        if (spans.all { it.isEmpty() }) return lines
        return lines.mapIndexed { i, line -> if (spans[i].isEmpty()) line else split(line, spans[i]) }
    }

    /** Every reference in [lines] once, the one mentioned last first. */
    fun list(lines: List<List<Run>>, cols: Int, cwd: String?, pasted: Boolean = false): List<SessionRef> =
        scan(lines, cols, cwd, pasted).flatten().map { it.ref }.asReversed().distinctBy { it.targets.first() }

    private fun scan(lines: List<List<Run>>, cols: Int, cwd: String?, pasted: Boolean): List<List<Span>> {
        val rows = lines.map { l -> l.joinToString("") { it.text }.trimEnd() }
        val out = List(rows.size) { mutableListOf<Span>() }
        for ((i, row) in rows.withIndex()) {
            if ('/' !in row && '(' !in row && '#' !in row) continue
            fun free(r: IntRange) = out[i].none { r.first < it.end && it.start <= r.last }
            fun add(r: IntRange, kind: SessionRef.Kind?, target: String) {
                if (free(r)) out[i] += Span(r.first, r.last + 1, SessionRef(kind ?: kindOf(target), listOf(target)))
            }
            if (pasted) for (m in PASTED.findAll(row)) add(m.range, SessionRef.Kind.Pasted, m.value)
            for (m in URL.findAll(row)) if (free(m.range)) {
                val one = trim(m.value)
                val joined = if (m.range.last == row.lastIndex && one == m.value) goOn(rows, i, cols, URL_REST) { it.any { c -> !c.isLetter() } } else null
                val target = joined?.let { trim(one + it.text) } ?: one
                if (target.substringAfter("://").isEmpty() || LOCAL.containsMatchIn(target)) continue
                val ref = SessionRef(SessionRef.Kind.Web, listOf(target))
                out[i] += Span(m.range.first, m.range.first + one.length, ref)
                joined?.mark(out, ref, one.length + joined.text.length - target.length)
            }
            for (m in TOOL.findAll(row)) {
                val g = m.groups[1]!!
                val path = g.value.trim()
                if (path.startsWith("/") || path.startsWith("~/")) clean(path)?.let { add(g.range, null, it) }
                else if (cwd != null && FileKinds.byName(path) != FileKind.OTHER && '.' in path) add(g.range, null, RemotePaths.child(cwd, path))
            }
            for (m in QUOTED.findAll(row)) clean(m.groupValues[2])?.let { add(m.groups[2]!!.range, null, it) }
            for (m in ABSOLUTE.findAll(row)) path(rows, i, m, cols, out, ::free) { clean(it) }
            if (cwd != null) for (m in RELATIVE.findAll(row)) {
                if (DOMAIN.matches(m.value.substringBefore('/'))) continue
                path(rows, i, m, cols, out, ::free) { s ->
                    s.takeIf { '.' in RemotePaths.name(it) && FileKinds.byName(it) != FileKind.OTHER }?.let { resolve(cwd, it) }
                }
            }
        }
        return out.map { l -> l.sortedBy { it.start } }
    }

    /** Adds the path [m] found in row [i]; [target] makes it absolute, or null when it is not one after all. */
    private fun path(
        rows: List<String>, i: Int, m: MatchResult, cols: Int, out: List<MutableList<Span>>,
        free: (IntRange) -> Boolean, target: (String) -> String?,
    ) {
        if (!free(m.range)) return
        val one = trim(m.value)
        // „…“ is a shortened path: nothing to open.
        if ('…' in m.value || one.isEmpty()) return
        val alone = target(one)
        val finished = one != m.value || known(one)
        val joined = if (m.range.last == rows[i].lastIndex) goOn(rows, i, cols, REST) { true } else null
        val whole = joined?.let { trim(one + it.text) }?.takeIf { '…' !in it && (!finished || one == m.value && known(it)) }
        val targets = listOfNotNull(whole?.let(target), alone).distinct()
        if (targets.isEmpty()) return
        val ref = SessionRef(kindOf(targets.first()), targets)
        out[i] += Span(m.range.first, m.range.first + one.length, ref)
        if (joined != null && whole != null && targets.first() != alone) joined.mark(out, ref, one.length + joined.text.length - whole.length)
    }

    private fun known(path: String) = '.' in path.substringAfterLast('/') && FileKinds.byName(path) != FileKind.OTHER

    /** What follows in the next rows: [parts] are row, start and length of each piece. */
    private class Joined(val text: String, val parts: List<Triple<Int, Int, Int>>) {
        fun mark(out: List<MutableList<Span>>, ref: SessionRef, cut: Int) {
            for ((n, p) in parts.withIndex()) {
                val end = p.second + p.third - if (n == parts.lastIndex) cut else 0
                if (end > p.second) out[p.first] += Span(p.second, end, ref)
            }
        }
    }

    /** The word row [i] breaks off in goes on below only if the row is filled to its last column. */
    private fun goOn(rows: List<String>, i: Int, cols: Int, rest: Regex, accept: (String) -> Boolean): Joined? {
        val parts = mutableListOf<Triple<Int, Int, Int>>()
        val text = StringBuilder()
        var at = i
        while (parts.size < MAX_ROWS - 1 && at + 1 < rows.size && cells(rows[at]) >= cols - 1) {
            val g = rest.find(rows[at + 1])?.groups?.get(1) ?: break
            if (parts.isEmpty() && !accept(g.value)) break
            text.append(g.value)
            parts += Triple(at + 1, g.range.first, g.value.length)
            if (g.range.last != rows[at + 1].lastIndex) break
            at++
        }
        return if (parts.isEmpty()) null else Joined(text.toString(), parts)
    }

    private fun cells(s: String): Int = s.codePointCount(0, s.length)

    /** Without the sentence's punctuation, and without a closing bracket that was opened outside. */
    private fun trim(s: String): String {
        var t = s
        while (t.isNotEmpty()) {
            val c = t.last()
            val drop = c in ".,;:!?*" || c == ')' && t.count { it == ')' } > t.count { it == '(' } ||
                c == ']' && t.count { it == ']' } > t.count { it == '[' } || c in "}\\"
            if (!drop) break
            t = t.dropLast(1)
        }
        return t
    }

    private fun clean(path: String): String? {
        val p = if (path.startsWith("file://")) RemotePaths.resolveRelative("/", path.removePrefix("file://")) ?: return null
        else path.replace("\\ ", " ")
        val rest = if (p.startsWith("~/")) p.drop(2) else p.drop(1).substringAfter('/', "")
        return p.takeIf { rest.trim('/').isNotEmpty() }?.trimEnd('/')
    }

    /**
     * [path] in [cwd]. An agent may count `../` from a deeper folder than the tab's; where that
     * would climb out of the root, it is meant from the home folder (`../../../../.claude/…`).
     */
    private fun resolve(cwd: String, path: String): String {
        val ups = path.split('/').takeWhile { it == ".." }.size
        val depth = RemotePaths.normalize(cwd).split('/').count { it.isNotEmpty() }
        return if (ups > depth) "~/" + path.split('/').drop(ups).joinToString("/") else RemotePaths.child(cwd, path)
    }

    private fun kindOf(path: String): SessionRef.Kind = when {
        FileKinds.byName(RemotePaths.name(path)) == FileKind.IMAGE -> SessionRef.Kind.Image
        '.' in RemotePaths.name(path).drop(1) -> SessionRef.Kind.File
        else -> SessionRef.Kind.Folder
    }

    private fun split(line: List<Run>, spans: List<Span>): List<Run> = buildList {
        var at = 0
        for (run in line) {
            var from = 0
            while (from < run.text.length) {
                val pos = at + from
                val span = spans.firstOrNull { pos >= it.start && pos < it.end }
                val next = span?.end ?: spans.firstOrNull { it.start > pos }?.start ?: Int.MAX_VALUE
                val to = minOf(run.text.length.toLong(), next.toLong() - at).toInt()
                add(run.copy(text = run.text.substring(from, to), ref = span?.ref))
                from = to
            }
            at += run.text.length
        }
    }
}
