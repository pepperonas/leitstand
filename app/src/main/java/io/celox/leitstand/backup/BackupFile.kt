package io.celox.leitstand.backup

import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.Shortcut
import io.celox.leitstand.agents.Shortcuts
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ledger.DayUse
import io.celox.leitstand.ledger.Machine
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException

data class BackupHost(val name: String, val address: String, val port: Int, val user: String)

/**
 * What a backup holds, and all it may ever hold: keys, passwords, host keys and anything said in a session have no
 * place here, so they cannot be exported by mistake. [machines] without an id ([NO_ID]…) come from other programs.
 */
data class BackupData(
    val created: String = "",
    val namedProjects: Boolean = false,
    val machines: List<Machine> = emptyList(),
    val days: List<DayUse> = emptyList(),
    val hosts: List<BackupHost> = emptyList(),
    val unattended: Boolean = false,
    /** Only what the user typed, not the defaults. */
    val commands: Map<Tool, String> = emptyMap(),
    val shortcuts: List<Shortcut> = emptyList(),
)

/** [omitted]: names of free texts that looked like they hold a secret and stayed out; the rest is what is in. */
data class Encoded(val json: String, val omitted: List<String>, val hosts: Int, val commands: Map<Tool, String>, val shortcuts: List<Shortcut>)

class BadBackup(val reason: Reason) : Exception(reason.name) {
    enum class Reason { NotOurs, TooNew, Damaged, TooBig }
}

/** The file format `leitstand-backup` (docs/backup-format.md). Reading treats every file as written by a stranger. */
object BackupFile {
    const val FORMAT = "leitstand-backup"
    const val VERSION = 1
    const val MAX_BYTES = 32 * 1024 * 1024
    const val NO_ID = "file:"
    private const val MAX_ROWS = 300_000
    private const val MAX_NUMBER = 1_000_000_000_000_000L
    val COLUMNS = listOf("computer", "day", "tool", "model", "project", "input", "cacheRead", "cacheWrite5m", "cacheWrite1h", "output", "requests", "added", "changed", "removed")
    private val MACHINE = Regex("[0-9a-f]{32}")
    private val TOOL = Regex("[a-z0-9_-]{1,20}")

    fun encode(d: BackupData, now: Instant, app: String): Encoded {
        val omitted = mutableListOf<String>()
        fun safe(name: String, vararg texts: String) = texts.none(Secrets::suspicious).also { if (!it) omitted += name }
        val number = d.machines.withIndex().associate { it.value.machine to it.index }
        val rows = d.days.filter { it.machine in number }.sortedWith(compareBy({ it.day }, { number.getValue(it.machine) }, { it.tool }, { it.model }, { it.project }))
        val projects = if (d.namedProjects) emptyMap() else hidden(rows)
        // Behind one number there may be two names on one day; then their rows are one.
        val out = rows.map { it.copy(project = if (d.namedProjects) it.project.takeUnless(Secrets::suspicious) ?: "?" else projects.getValue(it.project)) }
            .groupBy { listOf(it.machine, it.day, it.tool, it.model, it.project) }.values.map { it.reduce(::sum) }
        val o = JSONObject().put("format", FORMAT).put("version", VERSION).put("created", now.toString()).put("app", app)
            .put("projects", if (d.namedProjects) "named" else "numbered")
        o.put("computers", JSONArray(d.machines.map { m -> JSONObject().put("id", m.machine).put("name", m.label.takeUnless(Secrets::suspicious).orEmpty()) }))
        o.put("usage", JSONObject().put("columns", JSONArray(COLUMNS)).put("rows", JSONArray(out.map { r ->
            JSONArray(listOf<Any>(number.getValue(r.machine), r.day, r.tool, r.model, r.project, r.input, r.cacheRead, r.cache5m, r.cache1h, r.output, r.requests, r.added, r.changed, r.removed))
        })))
        val hosts = d.hosts.filter { safe(it.address.ifBlank { it.name }, it.name, it.address, it.user) }
        o.put("hosts", JSONArray(hosts.map { JSONObject().put("name", it.name).put("address", it.address).put("port", it.port).put("user", it.user) }))
        val commands = d.commands.filter { (t, c) -> safe(t.wire, c) }
        o.put("agents", JSONObject().put("unattended", d.unattended).put("commands", JSONObject(commands.entries.associate { it.key.wire to it.value })))
        val shortcuts = d.shortcuts.filter { s -> safe(s.label, s.label, s.text) }
        o.put("shortcuts", JSONArray(shortcuts.map { JSONObject().put("label", it.label).put("text", it.text).put("send", it.send) }))
        return Encoded(o.toString(), omitted, hosts.size, commands, shortcuts)
    }

    /** „Project 1“, 2, … in the order they first appear, so that a later backup gives the same numbers. */
    private fun hidden(rows: List<DayUse>): Map<String, String> {
        val first = rows.groupBy { it.project }.mapValues { (_, r) -> r.minOf { it.day } }
        return (first.keys - "?").sortedWith(compareBy({ first.getValue(it) }, { it })).withIndex().associate { it.value to "Project ${it.index + 1}" } + ("?" to "?")
    }

    private fun sum(a: DayUse, b: DayUse) = a.copy(input = a.input + b.input, cacheRead = a.cacheRead + b.cacheRead, cache5m = a.cache5m + b.cache5m, cache1h = a.cache1h + b.cache1h,
        output = a.output + b.output, requests = a.requests + b.requests, added = a.added + b.added, changed = a.changed + b.changed, removed = a.removed + b.removed)

    /** @throws BadBackup; single bad entries are left out. */
    fun decode(text: String, today: LocalDate): BackupData = try {
        read(JSONObject(text), today)
    } catch (e: JSONException) {
        throw BadBackup(BadBackup.Reason.Damaged)
    } catch (e: StackOverflowError) {     // thousands of brackets inside each other
        throw BadBackup(BadBackup.Reason.Damaged)
    }

    private fun read(o: JSONObject, today: LocalDate): BackupData {
        if (o.optString("format") != FORMAT) throw BadBackup(BadBackup.Reason.NotOurs)
        if (o.optInt("version", 0) !in 1..VERSION) throw BadBackup(BadBackup.Reason.TooNew)
        val machines = objects(o.optJSONArray("computers"), 100).mapIndexed { i, m ->
            Machine(m.optString("id").takeIf(MACHINE::matches) ?: "$NO_ID$i", line(m.optString("name"), 60))
        }
        return BackupData(
            created = o.optString("created").takeIf { runCatching { Instant.parse(it) }.isSuccess }.orEmpty(),
            namedProjects = o.optString("projects") == "named",
            machines = machines,
            days = rows(o.optJSONObject("usage"), machines, today),
            hosts = objects(o.optJSONArray("hosts"), 200).mapNotNull(::host).distinctBy { Triple(it.address.lowercase(), it.port, it.user) },
            unattended = o.optJSONObject("agents")?.optBoolean("unattended") == true,
            commands = o.optJSONObject("agents")?.optJSONObject("commands")?.let { c ->
                listOf(Tool.Claude, Tool.Codex, Tool.Agy).mapNotNull { t -> AgentCommands.clean(c.optString(t.wire)).ifEmpty { null }?.let { t to it } }.toMap()
            }.orEmpty(),
            shortcuts = objects(o.optJSONArray("shortcuts"), 100)
                .mapNotNull { Shortcuts.clean(Shortcut(Shortcuts.newId(), it.optString("label"), it.optString("text"), it.optBoolean("send", false))) },
        )
    }

    private fun objects(a: JSONArray?, max: Int): List<JSONObject> = if (a == null) emptyList() else (0 until minOf(a.length(), max)).mapNotNull { a.optJSONObject(it) }

    private fun host(h: JSONObject): BackupHost? {
        val address = h.optString("address").trim()
        val user = h.optString("user").trim()
        val port = h.optInt("port", 22)
        fun odd(s: String) = s.isEmpty() || s.length > 253 || s.any { it.isWhitespace() || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        if (odd(address) || odd(user) || port !in 1..65535) return null
        return BackupHost(line(h.optString("name"), 60), address, port, user)
    }

    private fun rows(u: JSONObject?, machines: List<Machine>, today: LocalDate): List<DayUse> {
        val a = u?.optJSONArray("rows") ?: return emptyList()
        // The columns are named in the file, so that another order or a column of a later version does no harm.
        val names = u.optJSONArray("columns") ?: throw BadBackup(BadBackup.Reason.Damaged)
        val at = COLUMNS.map { c -> (0 until names.length()).firstOrNull { names.optString(it) == c } ?: throw BadBackup(BadBackup.Reason.Damaged) }
        if (a.length() > MAX_ROWS) throw BadBackup(BadBackup.Reason.TooBig)
        return (0 until a.length()).mapNotNull { i ->
            val r = a.optJSONArray(i) ?: return@mapNotNull null
            val m = machines.getOrNull(r.optInt(at[0], -1)) ?: return@mapNotNull null
            val day = try { LocalDate.parse(r.optString(at[1])) } catch (_: DateTimeParseException) { return@mapNotNull null }
            if (day.year < 2020 || day > today.plusDays(1)) return@mapNotNull null
            val tool = r.optString(at[2]).takeIf(TOOL::matches) ?: return@mapNotNull null
            val n = (5..13).map { r.optLong(at[it], 0).coerceIn(0, MAX_NUMBER) }
            DayUse(m.machine, day.toString(), tool, line(r.optString(at[3]), 100).ifEmpty { "?" }, line(r.optString(at[4]), 100).ifEmpty { "?" },
                n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8])
        }.groupBy { listOf(it.machine, it.day, it.tool, it.model, it.project) }.values.map { it.reduce(::sum) }
    }

    private fun line(s: String, max: Int) = s.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.trim().take(max).trim()
}

/** Free text the user wrote may hold a secret: what looks like one is not exported. The shapes are those of `recap.py`. */
object Secrets {
    private val shapes = listOf(
        "-----BEGIN [A-Z ]*PRIVATE KEY-----", "\\bsk-[A-Za-z0-9_\\-]{20,}", "\\b(?:gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,})",
        "\\b(?:AKIA|ASIA)[A-Z0-9]{16}\\b", "\\bAIza[0-9A-Za-z_\\-]{30,}", "\\bxox[abposr]-[A-Za-z0-9\\-]{10,}", "\\b(?:sk|rk)_(?:live|test)_[A-Za-z0-9]{16,}",
        "\\beyJ[\\w\\-]{8,}\\.eyJ[\\w\\-]{8,}\\.[\\w\\-]{8,}", // A flag or setting named after a secret, whatever stands around the word: --openai-api-key x, DB_PASS=x. Only
        // "tokens" with a number is a limit; a password may be all digits.
        "(?i)(?:^|[\\s\"'])--?(?![\\w-]*tokens[ =]\\d+(?:\\s|$))[\\w-]*(?:passw|passphrase|pass\\b|pwd|token|secret|credential|key\\b|auth(?!or))[\\w-]*[ =]\\S{3,}",
        "(?i)(?<![\\w-])(?![\\w-]*tokens[ =]\\d+(?:\\s|$))[\\w-]*(?:passw|passphrase|pass\\b|pwd|token|secret|credential|key\\b|auth(?!or))[\\w-]*=\\S{3,}",
        "(?:^|\\s)(?:-u|--user)[ =]?[^\\s:]+:\\S+", "\\b(?:mysql\\w*|mariadb\\w*|sshpass)\\b.*\\s-p\\s?\\S",
        "://[^/\\s:@]+:[^/\\s@]+@", "(?i)\\b(?:bearer|basic) [A-Za-z0-9._~+/\\-]{12,}",
        "(?i)(?:passw(?:or)?[dt]|kennwort|pwd|passphrase|secret|token|api[_-]?key|access[_-]?key|private[_-]?key)[\"']?\\s*[:=]\\s*\\S{3,}",
    ).map(::Regex)
    private val long = Regex("[A-Za-z0-9+/_=-]{32,}")

    fun suspicious(text: String): Boolean = shapes.any { it.containsMatchIn(text) } ||
        // A long run of letters and digits mixed is a key more often than a word.
        long.findAll(text).any { m -> m.value.count(Char::isDigit) >= 4 && m.value.count(Char::isLetter) >= 8 && m.value.count { it == '-' || it == '/' || it == '_' } <= 3 }
}
