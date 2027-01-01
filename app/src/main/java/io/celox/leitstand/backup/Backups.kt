package io.celox.leitstand.backup

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import io.celox.leitstand.StorageNames
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.Shortcuts
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.iterm.NoKeyException
import io.celox.leitstand.images.ImageUploader
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.ledger.LedgerStore
import io.celox.leitstand.ledger.Machine
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.RemoteFileError
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.Target
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** Which computers get a backup, and when they last got one. Kept out of Android's backup: another phone has to be told anew. */
class BackupPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(StorageNames.BACKUP_PREFS, Context.MODE_PRIVATE)
    private val _named = MutableStateFlow(prefs.getBoolean("named", false))
    private val _auto = MutableStateFlow(read("to_") { k -> prefs.getString(k, null) })
    private val _saved = MutableStateFlow(read("at_") { k -> prefs.getLong(k, 0).takeIf { it > 0 } })

    /** Whether project names go along, or only numbers. */
    val named: StateFlow<Boolean> = _named.asStateFlow()
    /** Host id to the address the switch was turned on for. */
    val auto: StateFlow<Map<Long, String>> = _auto.asStateFlow()
    val saved: StateFlow<Map<Long, Long>> = _saved.asStateFlow()

    /** Tells this phone's files from another one's of the same model. */
    val phone: String get() = prefs.getString("phone", null) ?: run {
        val model = Build.MODEL.orEmpty().lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").trim('-').take(24).ifEmpty { "phone" }
        "$model-${(1..4).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")}".replace(Regex("-+"), "-").also { prefs.edit { putString("phone", it) } }
    }

    fun setNamed(on: Boolean) { prefs.edit { putBoolean("named", on) }; _named.value = on }

    fun setAuto(hostId: Long, target: String?) {
        prefs.edit { if (target == null) remove("to_$hostId") else putString("to_$hostId", target) }
        _auto.update { if (target == null) it - hostId else it + (hostId to target) }
    }

    fun setSaved(hostId: Long, at: Long) { prefs.edit { putLong("at_$hostId", at) }; _saved.update { it + (hostId to at) } }

    fun forget(hostId: Long) { setAuto(hostId, null); prefs.edit { remove("at_$hostId") }; _saved.update { it - hostId } }

    private fun <T : Any> read(prefix: String, value: (String) -> T?): Map<Long, T> =
        prefs.all.keys.filter { it.startsWith(prefix) }.mapNotNull { k -> k.removePrefix(prefix).toLongOrNull()?.let { id -> value(k)?.let { id to it } } }.toMap()
}

/** A backup that was read and waits for the user's choice. [source]: a file name or a computer. */
data class Draft(
    val data: BackupData,
    val source: String,
    /** Days that say more than what is here, per machine of the file. */
    val news: Map<String, Int>,
    val newHosts: List<BackupHost>,
    val knownHosts: Int,
    val newShortcuts: List<io.celox.leitstand.agents.Shortcut>,
    val newCommands: Map<Tool, String>,
)

/** What the user ticked. [belongs]: for computers without an id, the one they are ([BackupFile.NO_ID]… to machine, or null for a new one). */
data class Choice(
    val usage: Boolean, val belongs: Map<String, String?>, val hosts: Set<BackupHost>, val commands: Set<Tool>, val unattended: Boolean, val shortcuts: Set<String>,
)

data class Imported(val days: Int, val hosts: Int, val commands: Int, val shortcuts: Int)

sealed interface SaveState {
    data object Running : SaveState
    data object Done : SaveState
    data class Failed(val cause: Throwable) : SaveState
}

class NoBackupThere : Exception()

/** Export, import, and the copy on the user's computers. */
class Backups(
    private val hosts: HostRepository,
    private val keys: KeyFactory,
    private val client: SshClient,
    private val uploader: ImageUploader,
    private val ledger: LedgerStore,
    private val commands: AgentCommands,
    private val shortcuts: Shortcuts,
    val prefs: BackupPrefs,
    private val cacheDir: File,
    private val app: String,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _states = MutableStateFlow<Map<Long, SaveState>>(emptyMap())
    val states: StateFlow<Map<Long, SaveState>> = _states.asStateFlow()
    private val _draft = MutableStateFlow<Draft?>(null)
    val draft: StateFlow<Draft?> = _draft.asStateFlow()
    private val busy: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val tried = ConcurrentHashMap<Long, Long>()

    suspend fun collect(named: Boolean = prefs.named.value): BackupData {
        val days = ledger.days.first()
        val used = days.mapTo(HashSet()) { it.machine }
        return BackupData(
            namedProjects = named,
            machines = ledger.machines.first().filter { it.machine in used },
            days = days,
            hosts = hosts.hosts.first().map { BackupHost(it.label, it.hostname, it.port, it.username) },
            unattended = commands.unattended.value,
            commands = commands.commands.value.filter { (t, c) -> t != Tool.Shell && c != commands.defaultFor(t) },
            shortcuts = shortcuts.list.value,
        )
    }

    suspend fun encoded(named: Boolean = prefs.named.value): Encoded =
        collect(named).let { withContext(Dispatchers.Default) { BackupFile.encode(it, Instant.ofEpochMilli(clock()), app) } }

    suspend fun export(out: OutputStream) = encoded().let { e -> withContext(Dispatchers.IO) { out.use { it.write(e.json.toByteArray()) } } }

    // ---- reading

    /** @throws BadBackup, IOException */
    suspend fun open(input: InputStream, source: String) {
        val bytes = withContext(Dispatchers.IO) { input.use { limited(it) } }
        val data = withContext(Dispatchers.Default) { BackupFile.decode(bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"), LocalDate.now()) }
        _draft.value = look(data, source)
    }

    private suspend fun look(d: BackupData, source: String): Draft {
        val have = hosts.hosts.first().mapTo(HashSet()) { Triple(it.hostname.lowercase(), it.port, it.username) }
        val (known, new) = d.hosts.partition { Triple(it.address.lowercase(), it.port, it.user) in have }
        val texts = shortcuts.list.value.mapTo(HashSet()) { it.text }
        val rows = d.days.groupBy { it.machine }
        return Draft(
            d, source, rows.mapValues { (m, r) -> ledger.news(m, r) }, new, known.size,
            d.shortcuts.filter { it.text !in texts }.take((Shortcuts.MAX - texts.size).coerceAtLeast(0)),
            d.commands.filter { (t, c) -> commands.commandFor(t) != c },
        )
    }

    fun discard() { _draft.value = null }

    suspend fun knownMachines(): List<Machine> = ledger.machines.first()
    val unattended: Boolean get() = commands.unattended.value

    suspend fun take(d: Draft, c: Choice): Imported {
        var days = 0
        if (c.usage) {
            val names = d.data.machines.associateBy { it.machine }
            d.data.days.groupBy { it.machine }.forEach { (m, rows) ->
                // The same name from another program is the same computer next time, too.
                val id = if (!m.startsWith(BackupFile.NO_ID)) m else c.belongs[m] ?: hash("import:" + names[m]?.label.orEmpty())
                days += ledger.news(id, rows)
                ledger.take(id, "file", rows, whole = true, news = true)
                ledger.add(Machine(id, names[m]?.label.orEmpty()))
            }
        }
        val at = (hosts.hosts.first().maxOfOrNull { it.sortOrder } ?: 0) + 1
        val added = d.newHosts.filter { it in c.hosts }.onEachIndexed { i, h ->
            hosts.save(HostEntity(label = h.name.ifBlank { h.address }, hostname = h.address, port = h.port, username = h.user, keyId = null, sortOrder = at + i))
        }.size
        if (c.unattended && d.data.unattended) commands.setUnattended(true)
        val set = d.newCommands.filterKeys { it in c.commands }.onEach { (t, x) -> commands.set(t, x) }.size
        val short = d.newShortcuts.filter { it.id in c.shortcuts }.count { shortcuts.save(it) }
        _draft.value = null
        return Imported(days, added, set, short)
    }

    // ---- on the computers

    fun target(h: HostEntity) = "${h.username}@${h.hostname}:${h.port}"

    fun setAuto(h: HostEntity, on: Boolean) {
        prefs.setAuto(h.id, if (on) target(h) else null)
        if (on) saveNow(h.id)
    }

    /** [hostId] just answered: once a day is enough, and after a failure the next try is an hour later. */
    fun onReachable(hostId: Long) {
        if (hostId !in prefs.auto.value) return
        val now = clock()
        if (now - (prefs.saved.value[hostId] ?: 0) < DAILY_MS || now - (tried[hostId] ?: 0) < RETRY_MS) return
        saveNow(hostId)
    }

    fun saveNow(hostId: Long) {
        if (!busy.add(hostId)) return
        tried[hostId] = clock()
        scope.launch {
            _states.update { it + (hostId to SaveState.Running) }
            val end = try {
                save(hostId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SaveState.Failed(e)
            } finally {
                busy.remove(hostId)
                _states.update { if (it[hostId] == SaveState.Running) it - hostId else it }
            }
            _states.update { if (end == null) it - hostId else it + (hostId to end) }
        }
    }

    /** Null if the entry now leads somewhere else: what was allowed for one address does not hold for another. */
    private suspend fun save(hostId: Long): SaveState? {
        val host = hosts.hosts.first().firstOrNull { it.id == hostId }
        if (host == null || prefs.auto.value[hostId] != target(host)) { prefs.setAuto(hostId, null); return null }
        val now = clock()
        val file = withContext(Dispatchers.IO) { cacheDir.mkdirs(); File.createTempFile("save", ".json", cacheDir) }
        try {
            val json = encoded().json
            withContext(Dispatchers.IO) { file.writeText(json) }
            connected(host) { conn -> uploader.send(conn, file, { RemoteBackups.command(RemoteBackups.fileName(prefs.phone, Instant.ofEpochMilli(now)), it) }, RemoteBackups::parseResult) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
        prefs.setSaved(hostId, now)
        return SaveState.Done
    }

    /** Reads the newest backup on [hostId], of whichever phone. @throws NoBackupThere, BadBackup, SshError… */
    suspend fun fetch(hostId: Long) {
        val host = hosts.hosts.first().first { it.id == hostId }
        val bytes = connected(host) { conn ->
            val files = conn.openFiles()
            try {
                val list = try { files.list(files.home().trimEnd('/') + "/" + RemoteBackups.DIR) } catch (_: RemoteFileError.NotFound) { emptyList() }
                val newest = list.filter { !it.isDir && it.size in 1..BackupFile.MAX_BYTES }.mapNotNull { e -> RemoteBackups.time(e.name)?.let { it to e } }.maxByOrNull { it.first }?.second
                    ?: throw NoBackupThere()
                ByteArrayOutputStream().also { files.download(newest.path, Limit(it)) }.toByteArray()
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { files.close() } }
            }
        }
        open(bytes.inputStream(), host.label.ifBlank { host.hostname })
    }

    /** Its own connection, only to a computer whose host key is known: nobody is there to be asked. */
    private suspend fun <T> connected(host: HostEntity, use: suspend (Connection) -> T): T {
        val key = host.keyId?.let { id -> hosts.keys.first().firstOrNull { it.id == id } } ?: throw NoKeyException()
        val pair = withContext(Dispatchers.Default) { keys.loadKeyPair(key) }
        val conn = client.connect(Target(host.hostname, host.port, host.username, pair)) { false }
        return try { use(conn) } finally { withContext(NonCancellable + Dispatchers.IO) { runCatching { conn.close() } } }
    }

    private class Limit(private val out: ByteArrayOutputStream) : OutputStream() {
        private fun room(n: Int) { if (out.size() + n > BackupFile.MAX_BYTES) throw BadBackup(BadBackup.Reason.TooBig) }
        override fun write(b: Int) { room(1); out.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { room(len); out.write(b, off, len) }
    }

    private fun limited(input: InputStream): ByteArray = ByteArrayOutputStream().also { input.copyTo(Limit(it)) }.toByteArray()
    private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    companion object {
        const val DAILY_MS = 20 * 60 * 60 * 1000L
        const val RETRY_MS = 60 * 60 * 1000L
    }
}
