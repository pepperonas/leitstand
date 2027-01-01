package io.celox.leitstand.backup

import io.celox.leitstand.agents.Shortcut
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ledger.DayUse
import io.celox.leitstand.ledger.Machine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class BackupFileTest {
    private val today = LocalDate.parse("2026-12-30")
    private val now = Instant.parse("2026-12-30T10:00:00Z")
    private val mac = "a".repeat(32)
    private val token = "sk-ant-api03-Zx8Kq2Lm9Pw4Rt7Yv1Bn6Cd3"

    private fun day(day: String, project: String, out: Long = 10, machine: String = mac) = DayUse(machine, day, "claude", "claude-opus-5-6", project, 1, 2, 3, 4, out, 6, 7, 8, 9)
    private fun encode(d: BackupData) = BackupFile.encode(d, now, "0.37.0")
    private fun decode(s: String) = BackupFile.decode(s, today)
    private fun reason(s: String) = runCatching { decode(s) }.exceptionOrNull().let { (it as BadBackup).reason }

    private val full = BackupData(
        namedProjects = true, machines = listOf(Machine(mac, "MacBook")), days = listOf(day("2026-12-01", "shop"), day("2026-12-02", "?")),
        hosts = listOf(BackupHost("MacBook", "mac.example.com", 2222, "alex")), unattended = true,
        commands = mapOf(Tool.Claude to "claude --model opus"), shortcuts = listOf(Shortcut("1", "Tests", "Run all tests\nand report", false)),
    )

    @Test fun whatGoesInComesOut() {
        val d = decode(encode(full).json)
        assertEquals(full, d.copy(created = "", shortcuts = d.shortcuts.map { it.copy(id = "1") }))
        assertEquals("2026-12-30T10:00:00Z", d.created)
        assertTrue(encode(full).omitted.isEmpty())
    }

    /** The whole file, looked through for everything that is not allowed in it. */
    @Test fun aSecretInAFreeTextStaysOutAndIsNamed() {
        val dirty = full.copy(
            machines = listOf(Machine(mac, "Mac password=hunter2")), days = listOf(day("2026-12-01", token)),
            hosts = full.hosts + BackupHost("token: abc123", "b.example.com", 22, "alex"),
            commands = mapOf(Tool.Claude to "ANTHROPIC_API_KEY=$token claude", Tool.Codex to "codex --profile work"),
            shortcuts = full.shortcuts + Shortcut("2", "Login", "log in with --password hunter2"),
        )
        val e = encode(dirty)
        for (s in listOf("hunter2", token, "abc123")) assertFalse(s, s in e.json)
        assertEquals(listOf("b.example.com", "claude", "Login"), e.omitted)
        val d = decode(e.json)
        assertEquals(listOf("mac.example.com"), d.hosts.map { it.address })
        assertEquals(mapOf(Tool.Codex to "codex --profile work"), d.commands)
        assertEquals("?", d.days.single().project)
    }

    /** What is shown before the export is what is in it, also when two entries share a name. */
    @Test fun aNameSharedWithAnOmittedEntryHidesNothing() {
        val e = encode(full.copy(shortcuts = listOf(Shortcut("1", "Deploy", "deploy --password hunter2"), Shortcut("2", "Deploy", "deploy the site"), Shortcut("3", "claude", "API_KEY=abcd"))))
        assertEquals(listOf("deploy the site"), e.shortcuts.map { it.text })
        assertEquals(full.commands, e.commands)
        val d = decode(e.json)
        assertEquals(d.shortcuts.map { it.text } to d.commands, e.shortcuts.map { it.text } to e.commands)
    }

    @Test fun ordinaryTextsAreNoSecrets() {
        for (t in listOf("claude --dangerously-skip-permissions --model claude-opus-5-6", "Lies docs/superpowers/specs/2026-12-29-linux-design.md und setze es um",
            "Prüfe Token-Verbrauch und Passwort-Dialog", "codex -c model_reasoning_effort=high", "https://example.com/a/b?c=d", "git show 2bf970a", "x --max-tokens 1000", "x -c max_output_tokens=32000", "git log --author alex", "claude -p --verbose")) assertFalse(t, Secrets.suspicious(t))
        for (t in listOf("https://alex:geheim@example.com", "Authorization: Bearer abcdefghijklmnop", "passwort: geheim", "ghp_" + "a1".repeat(18), "x 9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
            "-----BEGIN OPENSSH PRIVATE KEY-----", "tool --token abcd", "x --password 12345678", "x --pass=123456", "DB_PASSWORD=123456", "x --token 123456", "x --api-key 1234", "x --openai-api-key abcd", "x --db-password=abcd", "OPENAI_KEY=abcd codex", "DB_PASS=abcd x",
            "curl -u alex:geheim https://x", "curl --user alex:geheim https://x", "mysql -pgeheim db", "x --auth-token \"abcd\"", "x --client-credentials abcd")) assertTrue(t, Secrets.suspicious(t))
    }

    @Test fun withoutNamesProjectsAreNumberedTheSameWayEveryTime() {
        val d = full.copy(namedProjects = false, days = listOf(day("2026-12-02", "alpha"), day("2026-12-01", "zulu"), day("2026-12-02", "?")))
        val e = encode(d)
        assertFalse("alpha" in e.json || "zulu" in e.json)
        fun projects(x: BackupData) = decode(encode(x).json).days.associate { it.day + it.project to it.output }
        assertEquals(setOf("2026-12-01Project 1", "2026-12-02Project 2", "2026-12-02?"), projects(d).keys)
        // A project that comes later changes no number that was given.
        assertTrue(projects(d.copy(days = d.days + day("2026-12-03", "aaa"))).keys.containsAll(projects(d).keys))
    }

    @Test fun strangeFilesAreRefused() {
        assertEquals(BadBackup.Reason.Damaged, reason("no json"))
        assertEquals(BadBackup.Reason.Damaged, reason("[".repeat(200_000)))
        assertEquals(BadBackup.Reason.Damaged, reason("""{"format":"leitstand-backup","version":1,"x":${"[".repeat(100_000)}"""))
        assertEquals(BadBackup.Reason.NotOurs, reason("{}"))
        assertEquals(BadBackup.Reason.TooNew, reason("""{"format":"leitstand-backup","version":2}"""))
        assertEquals(BadBackup.Reason.Damaged, reason("""{"format":"leitstand-backup","version":1,"usage":{"columns":["day"],"rows":[[]]}}"""))
        assertEquals(BackupData(), decode("""{"format":"leitstand-backup","version":1}"""))
    }

    @Test fun badEntriesAreLeftOutAndNumbersHaveBounds() {
        val o = JSONObject(encode(full).json)
        val rows = o.getJSONObject("usage").getJSONArray("rows")
        fun add(vararg x: Any) { rows.put(org.json.JSONArray(x.toList())) }
        add(7, "2026-12-01", "claude", "m", "p", 1); add(0, "yesterday", "claude", "m", "p", 1); add(0, "2031-01-01", "claude", "m", "p", 1)
        add(0, "1999-01-01", "claude", "m", "p", 1); add(0, "2026-12-03", "Bad Tool", "m", "p", 1)
        add(0, "2026-12-03", "codex", "m\u202ex", "p\n", -5, 9e30)
        o.getJSONArray("hosts").put(JSONObject("""{"address":"a b","user":"x"}""")).put(JSONObject("""{"address":"a","user":"x","port":0}""")).put(JSONObject("""{"address":"ok","user":"x"}"""))
        o.getJSONObject("agents").getJSONObject("commands").put("shell", "rm -rf /").put("codex", "codex\nrm -rf /")
        val d = decode(o.toString())
        assertEquals(listOf("2026-12-01", "2026-12-02", "2026-12-03"), d.days.map { it.day })
        d.days.last().let { assertEquals(listOf("mx", "p", 0L, 1_000_000_000_000_000L), listOf(it.model, it.project, it.input, it.cacheRead)) }
        assertEquals(listOf("mac.example.com", "ok"), d.hosts.map { it.address })
        assertEquals(mapOf(Tool.Claude to "claude --model opus", Tool.Codex to "codex rm -rf /"), d.commands)
    }

    /** The example given to an AI must be a file this app takes. */
    @Test fun theExampleInThePromptIsValid() {
        val d = decode(io.celox.leitstand.ui.backup.EXAMPLE)
        assertEquals("file:0", d.machines.single().machine)
        assertEquals(DayUse("file:0", "2026-12-30", "claude", "claude-opus-5-6", "my-project", 1200, 350000, 0, 48000, 9100, 14, 220, 35, 60), d.days.single())
    }
}
