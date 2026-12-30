package io.celox.leitstand.iterm

import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.usage.Availability
import io.celox.leitstand.usage.SessionQuota
import io.celox.leitstand.usage.sessionQuota
import java.util.Base64

data class PromptOptimizeContext(
    val draft: String,
    val tool: Tool?,
    val tabTitle: String?,
    val cwd: String?,
    val sessionLines: List<String>,
    val attachments: List<String> = emptyList(),
    val usage: List<ProviderUsage>? = null,
)

sealed interface PromptOptimizeResult {
    data class Ok(val prompt: String) : PromptOptimizeResult
    data object NoCliAvailable : PromptOptimizeResult
    data object EmptyResult : PromptOptimizeResult
    data class Failed(val cause: Throwable? = null) : PromptOptimizeResult
}

/**
 * Optimizes a rough or voice-dictated user prompt in [io.celox.leitstand.ui.iterm.PromptEditor]
 * using the full live terminal session transcript, workspace/git metadata in the tab's `cwd`, and
 * an already-authenticated headless coding-agent CLI (`claude`, `codex`, or `agy`) over the
 * mirror's existing SSH [Connection] — requiring zero API keys on the phone and zero helper changes.
 */
object PromptOptimizer {
    const val TIMEOUT_MS = 45_000L
    const val HISTORY_LINES = 220
    const val HISTORY_TIMEOUT_MS = 3_500L

    internal const val START_MARKER = "---LEITSTAND_PROMPT_START---"
    internal const val END_MARKER = "---LEITSTAND_PROMPT_END---"
    internal const val EXIT_NO_CLI = 127

    /** Nothing the repository configures may run; see `GitChanges`. */
    private const val GIT = "git -c core.fsmonitor=false -c core.hooksPath=/dev/null -c log.showSignature=false " +
        "-c gpg.program=false -c gpg.ssh.program=false -c gpg.x509.program=false"

    /** The session's text is untrusted: no tools for the CLIs (the same options as the helper's `recap.py`). */
    private const val CODEX_LOCKED = "--ignore-user-config --disable shell_tool --disable unified_exec --disable apps " +
        "--disable browser_use --disable computer_use -c 'web_search=\"disabled\"'"
    private const val AGY_LOCKED = """{"allowNonWorkspaceAccess":false,"permissions":{"allow":[],"deny":["command(*)",""" +
        """"read_file(*)","write_file(*)","read_url(*)","execute_url(*)","mcp(*)"]}}"""

    /** An environment variable on Windows holds 32,767 characters. */
    internal const val WINDOWS_MAX_COMMAND = 30_000
    private const val MAX_TRANSCRIPT_LINES = 160
    private const val MAX_TRANSCRIPT_CHARS = 12_000
    private val RULE_ONLY = Regex("""^\s*[─━═\-_=]{8,}\s*$""")
    private val ANSI_ESCAPE = Regex("""\u001B\[[0-?]*[ -/]*[@-~]""")
    private val PREAMBLE_LINE = Regex(
        """^(?:hier\s+ist\s+(?:der\s+)?optimierte[r]?\s+prompt|optimierter\s+prompt|here\s+is\s+the\s+(?:optimized|improved|rewritten)\s+prompt|optimized\s+prompt)\s*:\s*$""",
        RegexOption.IGNORE_CASE,
    )

    suspend fun optimize(
        connection: Connection,
        context: PromptOptimizeContext,
        now: Long = System.currentTimeMillis(),
    ): PromptOptimizeResult {
        if (context.draft.isBlank()) return PromptOptimizeResult.EmptyResult
        return try {
            val cmd = if (connection.isWindows) buildShortCommand(context, now) else buildCommand(context, now)
            val res = connection.exec(cmd, TIMEOUT_MS)
            parseOutput(res.exitCode, res.stdout, originalDraft = context.draft)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            PromptOptimizeResult.Failed(t)
        }
    }

    /**
     * Picks the order in which remote CLIs (`claude`, `codex`, `agy`) are tried:
     * 1. The tab's active agent if it has usable quota and no billing/login block.
     * 2. Other healthy tools sorted by remaining reserve ([Availability.sorted]).
     * 3. Any remaining tool as last-resort fallback.
     */
    internal fun toolOrder(
        activeTool: Tool?,
        usage: List<ProviderUsage>?,
        now: Long = System.currentTimeMillis(),
    ): List<Tool> {
        val candidates = listOf(Tool.Claude, Tool.Codex, Tool.Agy)
        if (usage.isNullOrEmpty()) {
            return buildList {
                if (activeTool in candidates && activeTool != null) add(activeTool)
                candidates.filterTo(this) { it !in this }
            }
        }
        val byTool = usage.associateBy { it.tool }
        fun isBlocked(t: Tool): Boolean {
            val p = byTool[t] ?: return false
            if (p.subscriptionWarning || p.state == UsageState.LoginNeeded) return true
            return p.state == UsageState.Ok && Availability(p, now).sessionQuota() is SessionQuota.Empty
        }

        val rankedHealthy = Availability.sorted(usage, now)
            .map { it.provider.tool }
            .filter { it in candidates && !isBlocked(it) }

        return buildList {
            if (activeTool != null && activeTool in candidates && !isBlocked(activeTool)) {
                add(activeTool)
            }
            rankedHealthy.filterTo(this) { it !in this }
            candidates.filterTo(this) { !isBlocked(it) && it !in this }
            candidates.filterTo(this) { it !in this }
        }
    }

    /** Compresses terminal lines into a clean, dense session transcript tail. */
    internal fun prepareTranscript(lines: List<String>): String {
        if (lines.isEmpty()) return ""
        val cleaned = ArrayList<String>(minOf(lines.size, MAX_TRANSCRIPT_LINES))
        var prevSeparator = false
        for (raw in lines) {
            val line = raw.replace('\u0000', ' ').replace('\u00a0', ' ').trimEnd()
            if (line.isBlank()) continue
            val isRule = RULE_ONLY.matches(line)
            if (isRule && prevSeparator) continue
            prevSeparator = isRule
            cleaned += if (isRule) "────────" else line
        }
        val tail = cleaned.takeLast(MAX_TRANSCRIPT_LINES).joinToString("\n")
        return if (tail.length <= MAX_TRANSCRIPT_CHARS) tail
        else tail.takeLast(MAX_TRANSCRIPT_CHARS).substringAfter('\n', tail.takeLast(MAX_TRANSCRIPT_CHARS))
    }

    internal fun buildMetaPrompt(context: PromptOptimizeContext): String {
        val transcript = prepareTranscript(context.sessionLines)
        val targetName = when (context.tool) {
            Tool.Claude -> "Claude Code"
            Tool.Codex -> "OpenAI Codex CLI"
            Tool.Agy -> "Google Antigravity CLI"
            Tool.Shell -> "Interactive Shell / Terminal"
            null -> "Coding Agent Session"
        }
        return buildString {
            appendLine("You are an expert prompt optimizer built into Leitstand (an Android client for supervising coding agents).")
            appendLine("The user typed or voice-dictated a rough draft message on their phone for the active terminal session.")
            appendLine("Rewrite <USER_DRAFT_TO_OPTIMIZE> into the best possible, clear, precise, and immediately actionable prompt for this session.")
            appendLine()
            appendLine("Strict rules:")
            appendLine("1. Keep the EXACT SAME human language as <USER_DRAFT_TO_OPTIMIZE> (e.g. German stays German, English stays English).")
            appendLine("2. Fix voice-dictation speech-to-text errors, homophones, typos, and broken grammar by inferring the intended technical or UI terms from <SESSION_TRANSCRIPT> and <WORKSPACE_CONTEXT>.")
            appendLine("3. Resolve vague references ('that file', 'this error', 'the button', 'as discussed') with concrete file names, symbols, commands, or UI elements ONLY when clearly visible in the session or workspace context. Never hallucinate features, files, or constraints the user did not ask for.")
            appendLine("4. Preserve the user's intent, tone, and scope: keep simple requests concise and direct; structure multi-part engineering requests clearly.")
            appendLine("5. If attachments are listed in <SESSION_METADATA>, keep references to attached screenshots/files natural and intact.")
            appendLine("6. Output ONLY the final rewritten prompt text itself — NO preamble ('Here is the optimized prompt:'), NO explanations, NO surrounding quotes, and NO outer markdown code fences.")
            appendLine()
            appendLine("<SESSION_METADATA>")
            appendLine("Active session tool: $targetName")
            context.tabTitle?.takeIf { it.isNotBlank() }?.let { appendLine("Tab title: $it") }
            context.cwd?.takeIf { it.isNotBlank() }?.let { appendLine("Working directory: $it") }
            if (context.attachments.isNotEmpty()) {
                appendLine("Attachments queued with this prompt (${context.attachments.size}): ${context.attachments.joinToString(", ")}")
            }
            appendLine("</SESSION_METADATA>")
            appendLine()
            if (transcript.isNotBlank()) {
                appendLine("<SESSION_TRANSCRIPT>")
                appendLine(transcript)
                appendLine("</SESSION_TRANSCRIPT>")
                appendLine()
            }
            appendLine("<USER_DRAFT_TO_OPTIMIZE>")
            appendLine(context.draft.trim())
            appendLine("</USER_DRAFT_TO_OPTIMIZE>")
        }
    }

    /**
     * Single-line POSIX `sh -c '…'` command (safe across bash, zsh, fish, csh/tcsh login shells).
     * All variable strings travel strictly as Base64 (`[A-Za-z0-9+/=]`), eliminating shell injection.
     */
    /** Windows passes the command on in an environment variable: with less of the session if it would not fit. */
    internal fun buildShortCommand(context: PromptOptimizeContext, now: Long = System.currentTimeMillis()): String {
        var lines = context.sessionLines.takeLast(MAX_TRANSCRIPT_LINES)
        while (true) {
            val cmd = buildCommand(context.copy(sessionLines = lines), now)
            if (cmd.length <= WINDOWS_MAX_COMMAND || lines.isEmpty()) return cmd
            lines = lines.drop((lines.size + 3) / 4)
        }
    }

    internal fun buildCommand(
        context: PromptOptimizeContext,
        now: Long = System.currentTimeMillis(),
    ): String {
        val metaB64 = Base64.getEncoder().encodeToString(buildMetaPrompt(context).toByteArray(Charsets.UTF_8))
        val cwdB64 = Base64.getEncoder().encodeToString(context.cwd.orEmpty().trim().toByteArray(Charsets.UTF_8))
        val clis = toolOrder(context.tool, context.usage, now).map { it.wire }
        require(clis.all { it == "claude" || it == "codex" || it == "agy" })

        val decodeHelper = "dec() { printf '%s' \"\$1\" | base64 -d 2>/dev/null || printf '%s' \"\$1\" | base64 -D 2>/dev/null || python3 -c 'import base64,sys;sys.stdout.buffer.write(base64.b64decode(sys.argv[1]))' \"\$1\"; }"

        val script = listOf(
            "umask 077",
            io.celox.leitstand.changes.GitChanges.NO_FETCH,
            "export PATH=\"\$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:\$HOME/.npm-global/bin:\$HOME/bin:\$HOME/.cargo/bin:\$PATH\"",
            "for nb in \"\$HOME\"/.nvm/versions/node/*/bin; do [ -d \"\$nb\" ] && PATH=\"\$nb:\$PATH\"; done",
            decodeHelper,
            "in_f=\"\${TMPDIR:-/tmp}/leitstand-opt-in-\$\$\"",
            "out_f=\"\${TMPDIR:-/tmp}/leitstand-opt-out-\$\$\"",
            "run_d=\"\${TMPDIR:-/tmp}/leitstand-opt-run-\$\$\"",
            "trap 'cd /; rm -f \"\$in_f\" \"\$out_f\"; rmdir \"\$run_d\" 2>/dev/null' EXIT INT TERM",
            "dec '$metaB64' > \"\$in_f\" || exit 1",
            "cwd=\$(dec '$cwdB64' 2>/dev/null || true)",
            "case \"\$cwd\" in '~/'*) cwd=\"\$HOME/\${cwd#~/}\" ;; '~') cwd=\"\$HOME\" ;; esac",
            "if [ -n \"\$cwd\" ] && [ -d \"\$cwd\" ] && cd \"\$cwd\" 2>/dev/null; then " +
                "{ printf '\\n<WORKSPACE_CONTEXT>\\nDirectory: %s\\n' \"\$(pwd)\"; " +
                // `status` runs clean filters: skipped where the repository itself brings some.
                // Not `--get-regexp`: that skips names that are no valid text in the locale.
                "if ! { git config --local --includes --name-only --list; git config --worktree --includes --name-only --list; } " +
                "2>/dev/null | LC_ALL=C grep -q '^filter[.]'; then " +
                "$GIT status --short --branch --ignore-submodules=all 2>/dev/null | head -n 40; fi; " +
                "$GIT log --no-show-signature -n 5 --oneline 2>/dev/null; " +
                "printf 'Files:\\n'; ls -1 2>/dev/null | head -n 40; " +
                "if [ -f CLAUDE.md ]; then printf 'CLAUDE.md:\\n'; head -n 50 CLAUDE.md 2>/dev/null; " +
                "elif [ -f AGENTS.md ]; then printf 'AGENTS.md:\\n'; head -n 50 AGENTS.md 2>/dev/null; fi; " +
                "printf '</WORKSPACE_CONTEXT>\\n'; } >> \"\$in_f\"; fi",
            "printf '\\nOutput ONLY the final optimized prompt text for <USER_DRAFT_TO_OPTIMIZE>:\\n' >> \"\$in_f\"",
            // Away from the folder: its agent settings (hooks, MCP servers) must not load.
            "mkdir \"\$run_d\" && cd \"\$run_d\" || exit 1",
            "found=0; ok=0",
            "for cli in ${clis.joinToString(" ")}; do " +
                "[ \"\$ok\" = 1 ] && break; " +
                "case \"\$cli\" in " +
                "claude) if command -v claude >/dev/null 2>&1; then found=1; : > \"\$out_f\"; " +
                "claude -p --no-session-persistence --tools \"\" --disable-slash-commands --strict-mcp-config --effort low < \"\$in_f\" > \"\$out_f\" 2>/dev/null && [ -s \"\$out_f\" ] && ok=1; fi ;; " +
                "codex) if command -v codex >/dev/null 2>&1; then found=1; rm -f \"\$out_f\"; " +
                "codex exec --ephemeral --skip-git-repo-check $CODEX_LOCKED -s read-only --color never -o \"\$out_f\" - < \"\$in_f\" >/dev/null 2>&1 && [ -s \"\$out_f\" ] && ok=1; fi ;; " +
                "agy) if command -v agy >/dev/null 2>&1; then found=1; : > \"\$out_f\"; " +
                "agy --sandbox --settings '$AGY_LOCKED' --disable-slash-commands --effort low --output-format text < \"\$in_f\" > \"\$out_f\" 2>/dev/null && [ -s \"\$out_f\" ] && ok=1; fi ;; " +
                "esac; done",
            "if [ \"\$ok\" = 1 ]; then printf '\\n$START_MARKER\\n'; cat \"\$out_f\"; printf '\\n$END_MARKER\\n'; exit 0; fi",
            "[ \"\$found\" = 0 ] && exit $EXIT_NO_CLI",
            "exit 1",
        ).joinToString("; ")

        return "sh -c '" + script.replace("'", "'\\''") + "'"
    }

    internal fun parseOutput(
        exitCode: Int?,
        stdout: String,
        originalDraft: String = "",
    ): PromptOptimizeResult {
        if (exitCode == EXIT_NO_CLI) return PromptOptimizeResult.NoCliAvailable
        val startIdx = stdout.indexOf(START_MARKER)
        val endIdx = stdout.lastIndexOf(END_MARKER)
        if (exitCode != 0 || startIdx < 0 || endIdx <= startIdx) {
            return PromptOptimizeResult.Failed()
        }
        val raw = stdout.substring(startIdx + START_MARKER.length, endIdx)
        val cleaned = cleanModelText(raw, originalDraft)
        return if (cleaned.isBlank()) PromptOptimizeResult.EmptyResult else PromptOptimizeResult.Ok(cleaned)
    }

    internal fun cleanModelText(raw: String, originalDraft: String = ""): String {
        var text = ANSI_ESCAPE.replace(raw, "").replace("\r\n", "\n").trim()
        if (text.isEmpty()) return ""

        // Strip a leading single-line preamble like "Optimierter Prompt:" if the model still included one.
        val firstNewline = text.indexOf('\n')
        if (firstNewline > 0) {
            val firstLine = text.substring(0, firstNewline).trim()
            if (PREAMBLE_LINE.matches(firstLine)) {
                text = text.substring(firstNewline + 1).trim()
            }
        }

        // Unwrap a single outer ```...``` fence if the whole response was fenced.
        if (text.startsWith("```") && text.endsWith("```")) {
            val firstBreak = text.indexOf('\n')
            if (firstBreak > 0) {
                val inner = text.substring(firstBreak + 1, text.length - 3).trim()
                if ("```" !in inner && inner.isNotEmpty()) {
                    text = inner
                }
            }
        }

        // Unwrap outer matching quotes if the original draft did not start/end with quotes.
        val origTrim = originalDraft.trim()
        if (text.length >= 4 &&
            ((text.startsWith('"') && text.endsWith('"') && !origTrim.startsWith('"')) ||
                (text.startsWith('„') && text.endsWith('“') && !origTrim.startsWith('„')))
        ) {
            val inner = text.substring(1, text.length - 1).trim()
            if (inner.isNotEmpty() && '"' !in inner) {
                text = inner
            }
        }

        return text
    }
}
