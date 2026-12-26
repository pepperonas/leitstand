package io.celox.leitstand.changes

import java.text.Normalizer

/** One line of a diff as shown: a hunk header, an added, removed or unchanged line. */
data class DiffLine(val kind: Kind, val text: String) {
    enum class Kind { Hunk, Add, Remove, Context, Note }
}

/** One file of a diff. [lines] is cut at [GitChanges.MAX_LINES_PER_FILE] ([cut] says so). */
data class DiffFile(
    val path: String,
    val oldPath: String?,
    val kind: Kind,
    val added: Int,
    val removed: Int,
    val lines: List<DiffLine>,
    val cut: Boolean = false,
) {
    enum class Kind { Modified, Added, Deleted, Renamed, Binary }
}

/** [time]: commit time, seconds since 1970. [pushed]: on the remote branch; null without one. */
data class Commit(val sha: String, val subject: String, val time: Long, val pushed: Boolean? = null)

/**
 * The branch against its remote branch, as the computer knows it (last push or fetch; Leitstand
 * never goes to the network). [ahead]: own commits not pushed; [behind]: remote commits not here.
 */
data class PushState(val upstream: String, val ahead: Int, val behind: Int)

/** What the folder's repository looks like now. */
data class GitReport(
    val branch: String,
    val commits: List<Commit>,
    /** Uncommitted changes to tracked files, then new (untracked) files. */
    val files: List<DiffFile>,
    /** Some output was cut at the size limits. */
    val truncated: Boolean,
    /** Null: the branch has no remote branch (never pushed, or detached HEAD). */
    val push: PushState? = null,
)

sealed interface GitResult {
    data class Ok(val report: GitReport) : GitResult
    data object NotARepo : GitResult
    data object NoFolder : GitResult
    data object NoGit : GitResult
    /** The repository names a filter `-c` cannot override (its name holds `=`); nothing was read. */
    data object UnsafeConfig : GitResult
}

/**
 * Reads a repository over SSH without changing anything in it. Agents work in these folders, and a
 * repository's own configuration can make git run programs (external diff tools, textconv
 * filters, fsmonitor hooks), so every call switches exactly those off.
 */
object GitChanges {
    const val MAX_TRACKED_BYTES = 1_500_000
    const val MAX_NEW_BYTES = 500_000
    const val MAX_LINES_PER_FILE = 2_000
    const val COMMITS = 8
    const val TIMEOUT_MS = 20_000L

    /** Exit code of a script that refused a repository; see [GitResult.UnsafeConfig]. */
    const val UNSAFE_EXIT = 6
    private const val SEP = '\u001e'
    private const val FIELD = '\u001f'

    /**
     * git without anything a repository could configure to run: fsmonitor, hooks, external diff,
     * signature checks, and (through `"$@"`, filled by [FILTERS]) every clean/smudge filter.
     */
    private const val GIT = "git -c core.fsmonitor=false -c core.hooksPath=/dev/null " +
        "-c diff.external= -c core.quotepath=off -c color.ui=false " +
        "-c log.showSignature=false -c gpg.program=false -c gpg.ssh.program=false -c gpg.x509.program=false \"\$@\""

    /**
     * Filters are looked up by name, so no fixed `-c` switches them off: read every configured
     * `filter.<name>.*` and override that name's commands with empty ones (an empty command is no
     * filter; checked against git 2.56). Collected into the positional parameters [GIT] passes on.
     */
    private val FILTERS = listOf(
        "set --",
        "while IFS= read -r k; do",
        "  case \"\$k\" in filter.*) ;; *) continue ;; esac",
        "  n=\${k#filter.}; n=\${n%.*}",
        // `-c key=value` splits at the first `=`: such a name could not be overridden. Refuse.
        "  case \"\$n\" in *=*) exit $UNSAFE_EXIT ;; esac",
        // A filter without a name (`[filter \"\"]`) cannot be overridden either.
        "  case \"\$k\" in filter..*) exit $UNSAFE_EXIT ;; esac",
        "  [ -n \"\$n\" ] && set -- \"\$@\" -c \"filter.\$n.clean=\" -c \"filter.\$n.smudge=\" -c \"filter.\$n.process=\" -c \"filter.\$n.required=false\"",
        "done <<LEITSTAND_FILTERS",
        // Not `--get-regexp`: that skips names that are no valid text in the locale.
        "\$(git config --name-only --list 2>/dev/null)",
        "LEITSTAND_FILTERS",
    ).joinToString("\n")

    /**
     * git fetches missing objects on demand, over a transport the repository names
     * (`core.sshCommand` …): with these exported there is no fetching and no transport. The
     * allowed protocol is a name nobody can know: a fixed one could be an alias (`remote-<name>`).
     */
    const val NO_FETCH = "export GIT_NO_LAZY_FETCH=1 GIT_ALLOW_PROTOCOL=\"_$(od -An -N16 -tx1 /dev/urandom | tr -d ' \\n')_\""

    /** Before any git call: no pager, no external diff from the environment, no fetching. */
    private const val ENV = "$NO_FETCH; export GIT_PAGER=cat PAGER=cat; unset GIT_EXTERNAL_DIFF GIT_DIFF_OPTS"
    private const val DIFF_FLAGS = "--no-color --no-ext-diff --no-textconv --ignore-submodules=all"

    private val SHA = Regex("[0-9a-f]{7,40}")

    /** POSIX single quotes: everything literal, `'` as `'\''`. */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /** The whole read, run by `sh` (whatever the login shell is). */
    fun reportCommand(cwd: String): String {
        val script = """
            $ENV
            cd -- ${quote(cwd)} 2>/dev/null || exit 3
            command -v git >/dev/null 2>&1 || exit 5
            $FILTERS
            $GIT rev-parse --is-inside-work-tree >/dev/null 2>&1 || exit 4
            printf '${SEP}BRANCH\n'; $GIT rev-parse --abbrev-ref HEAD 2>/dev/null
            printf '${SEP}LOG\n'; $GIT log --no-show-signature -n $COMMITS --format='%h${FIELD}%s${FIELD}%ct' 2>/dev/null
            printf '${SEP}UPSTREAM\n'; $GIT rev-parse --abbrev-ref --symbolic-full-name '@{upstream}' 2>/dev/null
            printf '${SEP}AHEAD\n'; $GIT rev-list --left-right --count 'HEAD...@{upstream}' 2>/dev/null
            printf '${SEP}UNPUSHED\n'; $GIT log --no-show-signature -n $COMMITS --format=%h 'HEAD' '^@{upstream}' 2>/dev/null
            printf '${SEP}DIFF\n'
            if $GIT rev-parse --verify -q HEAD >/dev/null 2>&1; then
              $GIT diff $DIFF_FLAGS HEAD -- 2>/dev/null | head -c $MAX_TRACKED_BYTES
            else
              { $GIT diff $DIFF_FLAGS --cached -- ; $GIT diff $DIFF_FLAGS -- ; } 2>/dev/null | head -c $MAX_TRACKED_BYTES
            fi
            printf '\n${SEP}NEW\n'
            $GIT ls-files -z --others --exclude-standard 2>/dev/null | xargs -0 -n 1 $GIT diff $DIFF_FLAGS --no-index -- /dev/null 2>/dev/null | head -c $MAX_NEW_BYTES
            printf '\n${SEP}END\n'
        """.trimIndent()
        return "sh -c " + quote(script)
    }

    /** One commit's changes; null for anything that is not a plain abbreviated or full hash. */
    fun commitCommand(cwd: String, sha: String): String? {
        if (!SHA.matches(sha)) return null
        val script = """
            $ENV
            cd -- ${quote(cwd)} 2>/dev/null || exit 3
            $FILTERS
            $GIT show $DIFF_FLAGS --no-show-signature --format= $sha -- 2>/dev/null | head -c $MAX_TRACKED_BYTES
        """.trimIndent()
        return "sh -c " + quote(script)
    }

    fun parseReport(exitCode: Int?, stdout: String): GitResult = when (exitCode) {
        3 -> GitResult.NoFolder
        4 -> GitResult.NotARepo
        5 -> GitResult.NoGit
        UNSAFE_EXIT -> GitResult.UnsafeConfig
        else -> {
            val sections = sections(stdout)
            val tracked = sections["DIFF"].orEmpty()
            val new = sections["NEW"].orEmpty()
            val push = pushState(sections["UPSTREAM"], sections["AHEAD"])
            val unpushed = sections["UNPUSHED"].orEmpty().lines().map { it.trim() }.filter { SHA.matches(it) }.toSet()
            GitResult.Ok(
                GitReport(
                    branch = sections["BRANCH"].orEmpty().trim().ifEmpty { "?" },
                    commits = sections["LOG"].orEmpty().lines().mapNotNull(::commit)
                        .map { c -> c.copy(pushed = push?.let { c.sha !in unpushed }) },
                    files = parseDiff(tracked) + parseDiff(new),
                    truncated = tracked.length >= MAX_TRACKED_BYTES || new.length >= MAX_NEW_BYTES || "END" !in sections,
                    push = push,
                ),
            )
        }
    }

    /** `origin/main` and `2\t0` (ahead, behind); null without a remote branch. */
    private fun pushState(upstream: String?, counts: String?): PushState? {
        val name = clean(upstream.orEmpty().trim())
        if (name.isEmpty() || name == "@{upstream}") return null
        val n = counts.orEmpty().trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
        if (n.size != 2) return null
        return PushState(name, ahead = n[0], behind = n[1])
    }

    private fun sections(out: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (part in out.split(SEP).drop(1)) {
            val nl = part.indexOf('\n')
            if (nl < 0) { map[part.trim()] = ""; continue }
            map[part.substring(0, nl)] = part.substring(nl + 1)
        }
        return map
    }

    private fun commit(line: String): Commit? {
        val f = line.split(FIELD)
        if (f.size < 3 || !SHA.matches(f[0])) return null
        return Commit(f[0], clean(f[1]), f[2].trim().toLongOrNull() ?: 0L)
    }

    private fun clean(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC)
        .filter { c -> c == '\t' || !(c < ' ' || c == '\u007f' || c in '\u0080'..'\u009f') }

    /** Unified diff (`git diff` / `git show`) into files. */
    fun parseDiff(text: String): List<DiffFile> {
        val files = ArrayList<DiffFile>()
        var cur: Builder? = null
        for (raw in text.lineSequence()) {
            if (raw.startsWith("diff --git ")) {
                cur?.let { files += it.build() }
                cur = Builder(raw)
                continue
            }
            val b = cur ?: continue
            b.line(raw)
        }
        cur?.let { files += it.build() }
        return files
    }

    private class Builder(header: String) {
        var path: String = pathsOf(header).second
        var oldPath: String? = null
        var kind = DiffFile.Kind.Modified
        var added = 0
        var removed = 0
        val lines = ArrayList<DiffLine>()
        var cut = false
        var inHunk = false

        fun line(raw: String) {
            if (!inHunk) {
                when {
                    raw.startsWith("new file mode") -> kind = DiffFile.Kind.Added
                    raw.startsWith("deleted file mode") -> kind = DiffFile.Kind.Deleted
                    raw.startsWith("rename from ") -> { oldPath = clean(raw.removePrefix("rename from ")); kind = DiffFile.Kind.Renamed }
                    raw.startsWith("rename to ") -> path = clean(raw.removePrefix("rename to "))
                    raw.startsWith("Binary files ") -> kind = DiffFile.Kind.Binary
                    raw.startsWith("+++ ") -> raw.removePrefix("+++ ").let { p -> if (p != "/dev/null") path = clean(p.removePrefix("b/")) }
                    raw.startsWith("--- ") -> raw.removePrefix("--- ").let { p -> if (p != "/dev/null" && kind == DiffFile.Kind.Deleted) path = clean(p.removePrefix("a/")) }
                    raw.startsWith("@@") -> { inHunk = true; add(DiffLine.Kind.Hunk, raw) }
                }
                return
            }
            when {
                raw.startsWith("@@") -> add(DiffLine.Kind.Hunk, raw)
                raw.startsWith("+") -> { added++; add(DiffLine.Kind.Add, raw.substring(1)) }
                raw.startsWith("-") -> { removed++; add(DiffLine.Kind.Remove, raw.substring(1)) }
                raw.startsWith("\\") -> add(DiffLine.Kind.Note, raw)
                raw.startsWith(" ") -> add(DiffLine.Kind.Context, raw.substring(1))
                raw.isEmpty() -> Unit
            }
        }

        private fun add(k: DiffLine.Kind, text: String) {
            if (lines.size >= MAX_LINES_PER_FILE) { cut = true; return }
            lines += DiffLine(k, clean(text))
        }

        fun build() = DiffFile(path, oldPath, kind, added, removed, lines, cut)
    }

    /** `diff --git a/x b/y` → (x, y); quoted names (git quotes unusual ones) lose their quotes. */
    private fun pathsOf(header: String): Pair<String, String> {
        val rest = header.removePrefix("diff --git ")
        val i = rest.indexOf(" b/")
        if (rest.startsWith("a/") && i > 0) return clean(rest.substring(2, i)) to clean(rest.substring(i + 3))
        val parts = rest.split(' ')
        return clean(parts.first().trim('"').removePrefix("a/")) to clean(parts.last().trim('"').removePrefix("b/"))
    }
}
