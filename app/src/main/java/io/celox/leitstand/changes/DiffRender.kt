package io.celox.leitstand.changes

/**
 * A diff line ready to draw: line numbers from the hunk headers, and for a changed line the part
 * that actually changed. Pure, so the arithmetic is tested without Compose.
 */
data class DiffRow(
    val kind: DiffLine.Kind,
    val text: String,
    /** Line number in the old file (removed and unchanged lines). */
    val oldNo: Int? = null,
    /** Line number in the new file (added and unchanged lines). */
    val newNo: Int? = null,
    /** The changed words of a removed/added line paired with its counterpart; empty: the whole line. */
    val changed: List<IntRange> = emptyList(),
    /** For a hunk header: the function or section git names after `@@ … @@`. */
    val section: String? = null,
)

object DiffRender {
    private val HUNK = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@ ?(.*)$""")

    /** Tabs as four spaces: a terminal font has no tab stops, and code keeps its indentation. */
    fun expandTabs(s: String): String = if ('\t' !in s) s else s.replace("\t", "    ")

    /**
     * Work allowed for word marks in one file, in compared word pairs (LCS table cells). A diff is
     * input from the remote machine; without a cap a large or crafted one would keep the phone
     * busy for minutes. Spent, the remaining lines are shown without word marks.
     */
    const val WORK_BUDGET = 2_000_000L

    /** Counts down [WORK_BUDGET]; shared by every comparison of one file. */
    class Budget(var left: Long = WORK_BUDGET) {
        fun take(cells: Long): Boolean = (left >= cells).also { if (it) left -= cells }
    }

    fun rows(lines: List<DiffLine>, budget: Budget = Budget()): List<DiffRow> {
        val out = ArrayList<DiffRow>(lines.size)
        var old = 0
        var new = 0
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            when (l.kind) {
                DiffLine.Kind.Hunk -> {
                    val m = HUNK.find(l.text)
                    if (m != null) {
                        old = m.groupValues[1].toInt()
                        new = m.groupValues[2].toInt()
                    }
                    out += DiffRow(l.kind, l.text, oldNo = m?.let { old }, newNo = m?.let { new },
                        section = m?.groupValues?.get(3)?.trim()?.takeIf { it.isNotEmpty() })
                    i++
                }
                DiffLine.Kind.Context -> { out += DiffRow(l.kind, expandTabs(l.text), old++, new++); i++ }
                DiffLine.Kind.Note -> { out += DiffRow(l.kind, l.text.removePrefix("\\ ")); i++ }
                DiffLine.Kind.Remove, DiffLine.Kind.Add -> {
                    // A block of removals followed by additions: pair them line by line, so a
                    // line that was only edited shows what in it changed.
                    var r = i
                    while (r < lines.size && lines[r].kind == DiffLine.Kind.Remove) r++
                    var a = r
                    while (a < lines.size && lines[a].kind == DiffLine.Kind.Add) a++
                    val removed = lines.subList(i, r).map { expandTabs(it.text) }
                    val added = lines.subList(r, a).map { expandTabs(it.text) }
                    val removedMarks = arrayOfNulls<List<IntRange>>(removed.size)
                    val addedMarks = arrayOfNulls<List<IntRange>>(added.size)
                    for ((ri, ai) in pair(removed, added, budget)) {
                        val (a, b) = changedRanges(removed[ri], added[ai], budget)
                        removedMarks[ri] = a
                        addedMarks[ai] = b
                    }
                    removed.forEachIndexed { k, t -> out += DiffRow(DiffLine.Kind.Remove, t, oldNo = old++, changed = removedMarks[k].orEmpty()) }
                    added.forEachIndexed { k, t -> out += DiffRow(DiffLine.Kind.Add, t, newNo = new++, changed = addedMarks[k].orEmpty()) }
                    i = a
                }
            }
        }
        return out
    }

    /** Most removed/added lines in one block that are matched up; a bigger block is marked as a whole. */
    const val MAX_PAIR_BLOCK = 40

    /**
     * Which removed line became which added line, in order: each removed line takes the most
     * similar related line among the added lines after the last match.
     */
    fun pair(removed: List<String>, added: List<String>, budget: Budget = Budget()): List<Pair<Int, Int>> {
        if (removed.isEmpty() || added.isEmpty() || removed.size > MAX_PAIR_BLOCK || added.size > MAX_PAIR_BLOCK) return emptyList()
        val out = ArrayList<Pair<Int, Int>>()
        var from = 0
        for (r in removed.indices) {
            var best = -1
            var bestScore = 0.0
            for (a in from until added.size) {
                val score = similarity(removed[r], added[a], budget)
                if (score > bestScore) { bestScore = score; best = a }
            }
            // Any related line qualifies (changedRanges decides that); the most similar one wins.
            if (best >= 0) { out += r to best; from = best + 1 }
        }
        return out
    }

    /** Share of the longer line's characters that both lines have, by common words (0..1). */
    private fun similarity(a: String, b: String, budget: Budget): Double {
        if (a == b) return 1.0
        val (ra, rb) = changedRanges(a, b, budget)
        if (ra.isEmpty() && rb.isEmpty()) return 0.0
        val len = maxOf(a.length, b.length).toDouble()
        return 1.0 - maxOf(ra.sumOf { it.count() }, rb.sumOf { it.count() }) / len
    }

    /** Longest lines compared word by word; longer ones are marked as a whole (cost grows with n²). */
    const val MAX_TOKENS = 160

    /**
     * What changed between two lines, word by word: the words of each line that are not in their
     * longest common sequence. Empty for both when the lines share too little (under half of the
     * shorter line's visible characters, or a quarter of the longer's), because then the whole line is the change and marks would only be noise.
     */
    fun changedRanges(old: String, new: String, budget: Budget = Budget()): Pair<List<IntRange>, List<IntRange>> {
        if (old == new) return emptyList<IntRange>() to emptyList()
        val a = words(old)
        val b = words(new)
        if (a.size > MAX_TOKENS || b.size > MAX_TOKENS) return emptyList<IntRange>() to emptyList()
        if (!budget.take((a.size + 1L) * (b.size + 1L))) return emptyList<IntRange>() to emptyList()
        // LCS table over the words.
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            dp[i][j] = if (a[i].second == b[j].second) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val keepA = BooleanArray(a.size)
        val keepB = BooleanArray(b.size)
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            when {
                a[i].second == b[j].second -> { keepA[i] = true; keepB[j] = true; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        fun sharedChars(w: List<Pair<Int, String>>, keep: BooleanArray) =
            w.indices.filter { keep[it] && w[it].second.isNotBlank() }.sumOf { w[it].second.length }
        // Related lines: most of the shorter one survives, and at least a quarter of the longer.
        // Visible characters only: indentation and spaces say nothing about relatedness.
        val shorter = minOf(visible(old), visible(new))
        val longer = maxOf(visible(old), visible(new))
        val shared = sharedChars(a, keepA)
        if (longer == 0 || shared * 2 < shorter || shared * 4 < longer) return emptyList<IntRange>() to emptyList()
        return ranges(a, keepA) to ranges(b, keepB)
    }

    /** Words, runs of spaces and single other characters, with their start offset. */
    private fun words(s: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var i = 0
        while (i < s.length) {
            var j = i + 1
            when {
                isWord(s[i]) -> while (j < s.length && isWord(s[j])) j++
                s[i] == ' ' -> while (j < s.length && s[j] == ' ') j++
            }
            out += i to s.substring(i, j)
            i = j
        }
        return out
    }

    /** Neighbouring changed words become one range; a lone space between two changes joins them. */
    private fun ranges(w: List<Pair<Int, String>>, keep: BooleanArray): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = -1
        var end = -1
        for (k in w.indices) {
            val (pos, t) = w[k]
            val joinsGap = keep[k] && t.isBlank() && start >= 0 && k + 1 < w.size && !keep[k + 1]
            if (!keep[k] || joinsGap) {
                if (start < 0) start = pos
                end = pos + t.length - 1
            } else if (start >= 0) {
                out += start..end; start = -1
            }
        }
        if (start >= 0) out += start..end
        return out
    }

    private fun visible(s: String) = s.count { !it.isWhitespace() }

    private fun isWord(c: Char) = c.isLetterOrDigit() || c == '_'
}

/** A coloured stretch of a code line. */
data class Token(val start: Int, val end: Int, val type: Type) {
    enum class Type { Keyword, Str, Comment, Number, TypeName, Annotation }
}

/**
 * A small highlighter for the languages agents usually write: keywords, strings, comments,
 * numbers, type names and annotations. Line by line; [Syntax.State] carries an open block comment
 * from one line to the next. It colours, it does not parse — wrong colours are the worst case.
 */
object Syntax {
    enum class Lang(
        val keywords: Set<String>,
        val line: List<String>,
        val block: Pair<String, String>?,
        val annotation: Char? = null,
        val backtick: Boolean = false,
        val singleQuoteStrings: Boolean = true,
    ) {
        Kotlin(kw("package import class interface object fun val var if else when for while do return break continue try catch finally throw is as in out by data sealed enum open override private protected internal public abstract final companion inline suspend operator infix lateinit const typealias this super null true false init get set where reified vararg"), listOf("//"), "/*" to "*/", '@', singleQuoteStrings = false),
        Java(kw("package import class interface enum extends implements new return if else for while do switch case default break continue try catch finally throw throws static final private protected public abstract void int long short byte char boolean float double this super null true false instanceof synchronized volatile transient var record"), listOf("//"), "/*" to "*/", '@', singleQuoteStrings = false),
        Script(kw("import export from as default function return const let var if else for while do switch case break continue try catch finally throw new class extends super this null undefined true false typeof instanceof in of async await yield static get set interface type enum implements readonly public private protected declare namespace keyof void never any unknown"), listOf("//"), "/*" to "*/", '@', backtick = true),
        Python(kw("import from as def class return if elif else for while in not and or is None True False try except finally raise with lambda yield pass break continue global nonlocal async await self assert del"), listOf("#"), null, '@'),
        Go(kw("package import func var const type struct interface map chan go defer return if else for range switch case default break continue select fallthrough goto nil true false"), listOf("//"), "/*" to "*/", backtick = true, singleQuoteStrings = false),
        Rust(kw("fn let mut const static struct enum impl trait pub use mod crate self super return if else match for while loop in break continue as where move ref async await dyn unsafe type true false Some None Ok Err"), listOf("//"), "/*" to "*/", '#', singleQuoteStrings = false),
        Swift(kw("import class struct enum protocol extension func var let return if else guard switch case default for while in break continue throw throws try catch do self super nil true false init deinit static private public internal fileprivate override mutating some any async await"), listOf("//"), "/*" to "*/", '@', singleQuoteStrings = false),
        C(kw("include define ifdef ifndef endif if else for while do switch case default break continue return struct union enum typedef static const extern void int long short char float double unsigned signed sizeof class public private protected virtual namespace using template typename new delete this nullptr true false auto"), listOf("//"), "/*" to "*/", '#', singleQuoteStrings = false),
        Shell(kw("if then else elif fi for while until do done case esac in function return local export readonly set unset shift exit echo source"), listOf("#"), null),
        Sql(kw("select from where insert into values update set delete create table alter drop index join left right inner outer on group by order having limit and or not null as distinct primary key references"), listOf("--"), "/*" to "*/"),
        Css(kw("important"), emptyList(), "/*" to "*/", '@'),
        Yaml(kw("true false null yes no"), listOf("#"), null),
        Plain(emptySet(), emptyList(), null, singleQuoteStrings = false),
    }

    private fun kw(s: String) = s.split(' ').toSet()

    fun lang(path: String): Lang {
        val name = path.substringAfterLast('/').lowercase()
        if (name == "dockerfile" || name == "makefile") return Lang.Shell
        return when (name.substringAfterLast('.', "")) {
            "kt", "kts", "gradle" -> Lang.Kotlin
            "java", "scala", "groovy", "dart", "cs" -> Lang.Java
            "js", "jsx", "ts", "tsx", "mjs", "cjs", "vue", "svelte" -> Lang.Script
            "py", "pyi" -> Lang.Python
            "go" -> Lang.Go
            "rs" -> Lang.Rust
            "swift" -> Lang.Swift
            "c", "h", "cc", "cpp", "hpp", "m", "mm" -> Lang.C
            "sh", "bash", "zsh", "fish", "env" -> Lang.Shell
            "sql" -> Lang.Sql
            "css", "scss", "less" -> Lang.Css
            "yml", "yaml", "toml", "ini", "properties" -> Lang.Yaml
            else -> Lang.Plain
        }
    }

    /** Whether a block comment is still open at the end of a line. */
    data class State(val inBlock: Boolean = false)

    fun tokens(text: String, lang: Lang, state: State = State()): Pair<List<Token>, State> {
        if (lang == Lang.Plain) return emptyList<Token>() to state
        val out = ArrayList<Token>()
        var i = 0
        var inBlock = state.inBlock
        val n = text.length
        while (i < n) {
            val block = lang.block
            if (inBlock && block != null) {
                val end = text.indexOf(block.second, i)
                val stop = if (end < 0) n else end + block.second.length
                out += Token(i, stop, Token.Type.Comment)
                inBlock = end < 0
                i = stop
                continue
            }
            val c = text[i]
            if (block != null && text.startsWith(block.first, i)) { inBlock = true; continue }
            if (lang.line.any { text.startsWith(it, i) } && !(lang == Lang.Shell && i > 0 && text[i - 1] == '$')) {
                out += Token(i, n, Token.Type.Comment); break
            }
            if (c == '"' || (c == '\'' && lang.singleQuoteStrings) || (c == '`' && lang.backtick)) {
                var j = i + 1
                while (j < n && text[j] != c) j += if (text[j] == '\\') 2 else 1
                val stop = minOf(n, j + 1)
                out += Token(i, stop, Token.Type.Str); i = stop; continue
            }
            if (c == '\'' && !lang.singleQuoteStrings) {
                // A char literal ('a', '\n'), not an apostrophe in a comment-less line.
                val close = text.indexOf('\'', i + 1)
                if (close in i + 2..i + 3 || (close == i + 3 && text[i + 1] == '\\')) {
                    out += Token(i, close + 1, Token.Type.Str); i = close + 1; continue
                }
            }
            if (lang.annotation != null && c == lang.annotation && (i == 0 || !text[i - 1].isLetterOrDigit())) {
                var j = i + 1
                if (j < n && text[j] == '[') { val e = text.indexOf(']', j); j = if (e < 0) n else e + 1 } // Rust #[...]
                else while (j < n && (text[j].isLetterOrDigit() || text[j] == '_' || text[j] == '.')) j++
                if (j > i + 1) { out += Token(i, j, Token.Type.Annotation); i = j; continue }
            }
            if (c.isDigit() && (i == 0 || !(text[i - 1].isLetterOrDigit() || text[i - 1] == '_'))) {
                var j = i + 1
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '.' || text[j] == '_')) j++
                out += Token(i, j, Token.Type.Number); i = j; continue
            }
            if (c.isLetter() || c == '_' || c == '$') {
                var j = i + 1
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '_')) j++
                val word = text.substring(i, j)
                val keyword = if (lang == Lang.Sql) word.lowercase() in lang.keywords else word in lang.keywords
                when {
                    keyword -> out += Token(i, j, Token.Type.Keyword)
                    word[0].isUpperCase() && word.length > 1 && lang != Lang.Shell && lang != Lang.Sql && lang != Lang.Yaml ->
                        out += Token(i, j, Token.Type.TypeName)
                }
                i = j; continue
            }
            i++
        }
        return out to State(inBlock)
    }
}
