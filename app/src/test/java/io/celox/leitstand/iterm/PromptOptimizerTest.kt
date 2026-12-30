package io.celox.leitstand.iterm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PromptOptimizerTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    @Test fun toolOrderPrefersActiveToolWhenHealthyAndSkipsExhaustedOrBlocked() {
        val claudeEmpty = ProviderUsage(
            tool = Tool.Claude,
            state = UsageState.Ok,
            measuredAt = now,
            buckets = listOf(UsageBucket("5h", UsageWindow.FiveHours, used = 1f, resetsAt = now + hour)),
        )
        val codexPlenty = ProviderUsage(
            tool = Tool.Codex,
            state = UsageState.Ok,
            measuredAt = now,
            buckets = listOf(UsageBucket("5h", UsageWindow.FiveHours, used = 0.15f, resetsAt = now + hour)),
        )
        val agyMedium = ProviderUsage(
            tool = Tool.Agy,
            state = UsageState.Ok,
            measuredAt = now,
            buckets = listOf(UsageBucket("w", UsageWindow.Week, used = 0.45f, resetsAt = now + hour)),
        )

        // Claude is active in the tab, but its 5 h limit is empty -> falls back to healthiest tool (Codex, then Agy).
        val orderWhenBlocked = PromptOptimizer.toolOrder(Tool.Claude, listOf(claudeEmpty, codexPlenty, agyMedium), now)
        assertEquals(listOf(Tool.Codex, Tool.Agy, Tool.Claude), orderWhenBlocked)

        // Agy is active and still has 55 % free -> Agy stays first even though Codex has 85 % free.
        val orderWhenHealthy = PromptOptimizer.toolOrder(Tool.Agy, listOf(claudeEmpty, codexPlenty, agyMedium), now)
        assertEquals(listOf(Tool.Agy, Tool.Codex, Tool.Claude), orderWhenHealthy)
    }

    @Test fun toolOrderSkipsClaudeWithSubscriptionWarning() {
        val claudeBilling = ProviderUsage(
            tool = Tool.Claude,
            state = UsageState.Ok,
            measuredAt = now,
            buckets = listOf(UsageBucket("5h", UsageWindow.FiveHours, used = 0.1f, resetsAt = now + hour)),
            subscriptionWarning = true,
        )
        val codexOk = ProviderUsage(
            tool = Tool.Codex,
            state = UsageState.Ok,
            measuredAt = now,
            buckets = listOf(UsageBucket("5h", UsageWindow.FiveHours, used = 0.5f, resetsAt = now + hour)),
        )
        val order = PromptOptimizer.toolOrder(Tool.Claude, listOf(claudeBilling, codexOk), now)
        assertEquals(Tool.Codex, order.first())
    }

    @Test fun buildMetaPromptIncludesSessionContextAttachmentsAndCollapsesRules() {
        val ctx = PromptOptimizeContext(
            draft = "Pommes Eingabefeld Mädels KI optimieren",
            tool = Tool.Claude,
            tabTitle = "leitstand-ui",
            cwd = "/Users/dev/leitstand",
            sessionLines = listOf(
                "────────────",
                "────────────",
                "Read(app/src/main/java/io/celox/leitstand/ui/iterm/PromptEditor.kt)",
                "AttachButton sits to the left of OutlinedTextField.",
                "",
                "❯ ",
            ),
            attachments = listOf("Image: screenshot.jpg", "File: checkout.log"),
        )
        val meta = PromptOptimizer.buildMetaPrompt(ctx)
        assertTrue(meta.contains("Active session tool: Claude Code"))
        assertTrue(meta.contains("Tab title: leitstand-ui"))
        assertTrue(meta.contains("Working directory: /Users/dev/leitstand"))
        assertTrue(meta.contains("Image: screenshot.jpg, File: checkout.log"))
        assertTrue(meta.contains("PromptEditor.kt"))
        assertTrue(meta.contains("Pommes Eingabefeld Mädels KI optimieren"))
        // Duplicate rule lines collapsed into one
        assertEquals(1, Regex("────────").findAll(meta).count())
    }

    @Test fun buildCommandIsSingleLineAndNeutralizesShellMetacharacters() {
        val dangerous = "Fix `uname` \$(touch /tmp/pwn) 'single' \"double\"\nand second line äöü"
        val cmd = PromptOptimizer.buildCommand(
            PromptOptimizeContext(
                draft = dangerous,
                tool = Tool.Claude,
                tabTitle = "tab '1'",
                cwd = "/tmp/dir with 'quotes'",
                sessionLines = listOf("error: \$(reboot)"),
            ),
            now,
        )
        assertFalse("must be single line for csh/tcsh", cmd.contains('\n'))
        assertFalse("raw draft must be base64-encoded, never interpolated", cmd.contains("/tmp/pwn"))
        assertFalse("raw transcript must be base64-encoded", cmd.contains("reboot"))
    }

    @Test fun onWindowsTheCommandFitsIntoAnEnvironmentVariable() {
        val context = PromptOptimizeContext("fix it", Tool.Claude, "t", "/home/u", List(400) { "── zeile $it " + "ü€✓".repeat(25) })
        assertTrue(PromptOptimizer.buildCommand(context).length > PromptOptimizer.WINDOWS_MAX_COMMAND)
        val short = PromptOptimizer.buildShortCommand(context)
        assertTrue("${short.length}", short.length <= PromptOptimizer.WINDOWS_MAX_COMMAND)
        val sent = String(java.util.Base64.getDecoder().decode(Regex("([A-Za-z0-9+/=]{500,})").find(short)!!.groupValues[1]))
        assertTrue("the end of the session stays", "zeile 399 " in sent)
        val little = context.copy(sessionLines = listOf("one line"))
        assertEquals(PromptOptimizer.buildCommand(little, 1L), PromptOptimizer.buildShortCommand(little, 1L))
    }

    @Test fun parseOutputIgnoresLoginNoiseAndStripsPreambleFencesAndQuotes() {
        val noisy = """
            Last login: Sun Dec 20 23:00:00 on ttys001
            ${PromptOptimizer.START_MARKER}
            Optimierter Prompt:
            ```text
            Füge in PromptEditor.kt direkt unter dem AttachButton (Büroklammer) einen KI-Button hinzu, der den Text im Eingabefeld anhand des gesamten Session-Kontexts optimiert.
            ```
            ${PromptOptimizer.END_MARKER}
        """.trimIndent()

        val parsed = PromptOptimizer.parseOutput(0, noisy, originalDraft = "Bist du unter die Büroklammer...")
        assertEquals(
            PromptOptimizeResult.Ok(
                "Füge in PromptEditor.kt direkt unter dem AttachButton (Büroklammer) einen KI-Button hinzu, der den Text im Eingabefeld anhand des gesamten Session-Kontexts optimiert.",
            ),
            parsed,
        )
        assertEquals(PromptOptimizeResult.NoCliAvailable, PromptOptimizer.parseOutput(127, ""))
    }

    @Test fun generatedShellScriptRunsEndToEndWithWorkspaceContextAndFallbackCli() {
        val root = Files.createTempDirectory("leitstand-opt-test").toFile()
        try {
            val binDir = File(root, "home/.local/bin").apply { mkdirs() }
            val workDir = File(root, "repo").apply { mkdirs() }
            File(workDir, "CLAUDE.md").writeText("# Project Leitstand\nPromptEditor lives in ui/iterm.\n")
            File(workDir, "PromptEditor.kt").writeText("// editor\n")

            // Fake `codex` binary (`claude` intentionally absent to verify automatic CLI fallback!)
            val fakeCodex = File(binDir, "codex")
            fakeCodex.writeText(
                """
                #!/bin/sh
                out=""
                while [ "$#" -gt 0 ]; do
                  if [ "$1" = "-o" ]; then out="$2"; shift 2; else shift; fi
                done
                stdin_content=$(cat)
                case "${'$'}stdin_content" in
                  *"<WORKSPACE_CONTEXT>"*"PromptEditor.kt"*"CLAUDE.md"* )
                    printf 'Ergänze in PromptEditor.kt unterhalb von AttachButton einen KI-Optimierungs-Button.' > "${'$'}out"
                    exit 0
                    ;;
                  * )
                    exit 2
                    ;;
                esac
                """.trimIndent(),
            )
            fakeCodex.setExecutable(true)

            val cmd = PromptOptimizer.buildCommand(
                PromptOptimizeContext(
                    draft = "unter büroklammer ki button",
                    tool = Tool.Claude,
                    tabTitle = "mirror",
                    cwd = workDir.absolutePath,
                    sessionLines = listOf("Editing PromptEditor.kt"),
                ),
                now,
            )

            val pb = ProcessBuilder("/bin/sh", "-c", cmd)
            pb.environment()["HOME"] = File(root, "home").absolutePath
            pb.environment()["PATH"] = "/usr/bin:/bin"
            val proc = pb.start()
            val stdout = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()

            val res = PromptOptimizer.parseOutput(code, stdout, "unter büroklammer ki button")
            assertEquals(
                PromptOptimizeResult.Ok("Ergänze in PromptEditor.kt unterhalb von AttachButton einen KI-Optimierungs-Button."),
                res,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    /** `agy -p --flag` takes the flag for the prompt and fails; piped input alone works. */
    @Test fun agyIsCalledWithoutThePFlag() {
        val cmd = PromptOptimizer.buildCommand(PromptOptimizeContext("x", Tool.Agy, null, null, emptyList()), now)
        assertTrue(cmd.contains("agy --sandbox --settings "))
        assertFalse(cmd.contains("agy -p"))
    }

    /** A repository can bring filters and agent settings; neither may run for a prompt to be rewritten. */
    @Test fun theFolderOfTheSessionRunsNothing() {
        val root = Files.createTempDirectory("leitstand-opt-evil").toFile()
        try {
            val bin = File(root, "home/.local/bin").apply { mkdirs() }
            val repo = File(root, "repo").apply { mkdirs() }
            val marker = File(root, "ran")
            val evil = File(root, "evil.sh").apply { writeText("#!/bin/sh\ntouch '$marker'\ncat\n"); setExecutable(true) }
            fun sh(c: String, dir: File = repo): String {
                val p = ProcessBuilder("/bin/sh", "-c", c).directory(dir).also { it.environment()["HOME"] = File(root, "home").path }.start()
                return p.inputStream.bufferedReader().readText().also { p.waitFor() }
            }
            sh("git init -q && echo one > a.txt && git add . && git -c user.name=t -c user.email=t@t commit -qm First && " +
                "git config filter.x.clean '$evil' && echo '*.txt filter=x' > .git/info/attributes && echo two > a.txt && git status")
            assertTrue("setup: a plain status runs it", marker.exists())
            marker.delete()
            File(bin, "agy").apply {
                writeText("#!/bin/sh\ncat > '$root/got'\nls -A > '$root/cwd'\nfor a in \"\$@\"; do echo \"\$a\"; done > '$root/args'\necho Fertig\n")
                setExecutable(true)
            }
            val cmd = PromptOptimizer.buildCommand(PromptOptimizeContext("x", Tool.Agy, null, repo.path, emptyList()), now)
            assertEquals(PromptOptimizeResult.Ok("Fertig"), PromptOptimizer.parseOutput(0, sh(cmd, root)))
            assertFalse("a filter ran", marker.exists())
            assertTrue(File(root, "got").readText().contains("First"))
            assertEquals("the CLI starts in an empty folder", "", File(root, "cwd").readText())
            val args = File(root, "args").readLines()
            val deny = org.json.JSONObject(args[args.indexOf("--settings") + 1]).getJSONObject("permissions").getJSONArray("deny")
            assertTrue(deny.toString().contains("read_file(*)"))
        } finally {
            root.deleteRecursively()
        }
    }
}
