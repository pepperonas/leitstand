package io.celox.leitstand.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.Shortcut
import io.celox.leitstand.agents.Shortcuts
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.images.ImageUploader
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.keys.FakeKeyVault
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.ledger.DayUse
import io.celox.leitstand.ledger.LedgerDatabase
import io.celox.leitstand.ledger.LedgerStore
import io.celox.leitstand.ledger.Machine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File

/** One phone: its stores, apart from any other's. */
class Phone(name: String, val computer: LocalComputer, cache: File, var now: Long = System.currentTimeMillis()) {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    /** Preferences under the phone's own names. */
    private val own = object : android.content.ContextWrapper(app) {
        override fun getApplicationContext() = this
        override fun getSharedPreferences(n: String?, mode: Int) = app.getSharedPreferences("$name-$n", mode)
    }
    val hosts = HostRepository(Room.inMemoryDatabaseBuilder(app, LeitstandDatabase::class.java).allowMainThreadQueries().build())
    val ledger = LedgerStore(Room.inMemoryDatabaseBuilder(app, LedgerDatabase::class.java).allowMainThreadQueries().build())
    val keys = KeyFactory(FakeKeyVault())
    val commands = AgentCommands(own)
    val shortcuts = Shortcuts(own)
    val prefs = BackupPrefs(own)
    val backups = Backups(hosts, keys, computer, ImageUploader(), ledger, commands, shortcuts, prefs, File(cache, name), "0.37.0", CoroutineScope(Dispatchers.Default), { now })

    suspend fun addHost(label: String = "MacBook", address: String = "mac"): HostEntity {
        val key = hosts.saveKey(keys.generateEd25519("k$label", false))
        val id = hosts.save(HostEntity(label = label, hostname = address, username = "alex", keyId = key))
        return hosts.hosts.first().first { it.id == id }
    }

    suspend fun days() = ledger.days.first().sortedBy { it.day + it.project }
    suspend fun export() = ByteArrayOutputStream().also { backups.export(it) }.toByteArray()
    suspend fun import(b: ByteArray, belongs: Map<String, String?> = emptyMap(), all: Boolean = true): Imported {
        backups.open(b.inputStream(), "file")
        val d = backups.draft.value!!
        return backups.take(d, Choice(true, belongs, d.newHosts.toSet(), if (all) d.newCommands.keys else emptySet(), all, d.newShortcuts.map { it.id }.toSet()))
    }
    suspend fun settle(id: Long) = withTimeout(20_000) { backups.states.first { it[id] != null && it[id] != SaveState.Running }[id] }
}

@RunWith(RobolectricTestRunner::class)
class BackupsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val mac = "a".repeat(32)
    private val computer by lazy { LocalComputer(tmp.newFolder("home")) }
    private val dir get() = File(computer.home, RemoteBackups.DIR)
    private fun phone(name: String) = Phone(name, computer, tmp.root)
    private fun use(day: String, project: String, out: Long) = DayUse(mac, day, "claude", "claude-opus-5-6", project, output = out, requests = 1)

    private suspend fun filled(name: String = "old") = phone(name).apply {
        addHost()
        ledger.add(Machine(mac, "MacBook"))
        ledger.take(mac, "s", listOf(use("2026-12-01", "shop", 10), use("2026-12-01", "app", 20), use("2026-12-02", "shop", 5)), true)
        commands.set(Tool.Claude, "claude --model opus")
        commands.setUnattended(true)
        shortcuts.save(Shortcut("1", "Tests", "Run all tests"))
    }

    @Test fun aNewPhoneGetsEverythingAndASecondImportChangesNothing() = runBlocking {
        val old = filled()
        val new = phone("new")
        val file = old.export()
        assertEquals(Imported(2, 1, 1, 1), new.import(file))
        fun List<DayUse>.sums() = groupBy { it.day }.mapValues { (_, r) -> r.sumOf { it.output } }
        assertEquals(old.days().sums(), new.days().sums())
        assertEquals(listOf("Project 1", "Project 2", "Project 2"), new.days().map { it.project })
        new.hosts.hosts.first().single().let { assertEquals(listOf("MacBook", "mac", "alex", null), listOf(it.label, it.hostname, it.username, it.keyId)) }
        assertEquals("claude --model opus", new.commands.commandFor(Tool.Claude))
        assertTrue(new.commands.unattended.value)
        assertEquals(listOf("Run all tests"), new.shortcuts.list.value.map { it.text })
        val before = new.days()
        assertEquals(Imported(0, 0, 0, 0), new.import(file))
        assertEquals(before, new.days())
        // Nothing of the key is anywhere in the file.
        val key = old.hosts.keys.first().single()
        assertFalse(key.publicKey.split(" ")[1] in file.decodeToString())
    }

    @Test fun whatIsHereIsNeverReplacedByLess() = runBlocking {
        val old = filled()
        val file = old.export()
        old.ledger.take(mac, "s", listOf(use("2026-12-02", "shop", 50)), false)
        assertEquals(0, old.import(file).days)
        assertEquals(listOf("app" to 20L, "shop" to 10L, "shop" to 50L), old.days().map { it.project to it.output })
    }

    @Test fun commandsAreOnlyTakenWhenTicked() = runBlocking {
        val new = phone("new")
        new.import(filled().export(), all = false)
        assertEquals("claude", new.commands.commandFor(Tool.Claude))
        assertFalse(new.commands.unattended.value)
    }

    /** token-tracker and others do not know our number of a computer. */
    @Test fun dataFromAnotherProgramBelongsToTheComputerTheUserNames() = runBlocking {
        val p = filled()
        val text = io.celox.leitstand.ui.backup.EXAMPLE.toByteArray()
        p.import(text, mapOf("file:0" to mac))
        assertEquals(setOf(mac), p.days().map { it.machine }.toSet())
        assertEquals("MacBook", p.ledger.machines.first().single().label)
        val q = phone("other")
        q.import(text, mapOf("file:0" to null)); q.import(text, mapOf("file:0" to null))
        assertEquals(1, q.days().size)
        assertEquals(1, q.ledger.machines.first().size)
    }

    @Test fun theComputerKeepsTheNewestThreeForItsUserOnly() = runBlocking {
        val p = filled()
        val h = p.hosts.hosts.first().single()
        dir.mkdirs(); val other = File(dir, "leitstand-other-20200101-000000.json").apply { writeText("x") }
        p.backups.setAuto(h, true)
        assertEquals(SaveState.Done, p.settle(h.id))
        repeat(4) {
            p.now += 1_000; p.backups.saveNow(h.id)
            assertEquals("running from the tap on", SaveState.Running, p.backups.states.value[h.id])
            assertEquals(SaveState.Done, p.settle(h.id))
            assertEquals(p.now, p.prefs.saved.value[h.id])
        }
        val own = dir.list()!!.filter { it.startsWith("leitstand-${p.prefs.phone}-") }.sorted()
        assertEquals(3, own.size)
        assertEquals(RemoteBackups.fileName(p.prefs.phone, java.time.Instant.ofEpochMilli(p.now)), own.last())
        assertTrue("another phone's file", other.exists())
        assertEquals("nothing half-written", 4, dir.list()!!.size)
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(File(dir, own.last()).toPath())))
        assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(dir.toPath())))
        assertEquals("nothing stays on the phone", 0, File(tmp.root, "old").list()!!.size)
        // And back: the new phone has the computer, its key, and nothing else.
        val new = phone("new")
        new.backups.fetch(new.addHost().id)
        assertEquals(2, new.backups.draft.value!!.news.getValue(mac))
        assertEquals(1, new.backups.draft.value!!.knownHosts)
    }

    @Test fun onceADayAndNotAgainRightAfterAFailure() = runBlocking {
        val p = filled()
        val h = p.hosts.hosts.first().single()
        p.backups.onReachable(h.id)
        Thread.sleep(200)     // a save would have started by now
        assertEquals("not switched on", 0, computer.targets.size)
        p.backups.setAuto(h, true); p.settle(h.id)
        p.now += Backups.DAILY_MS - 1; p.backups.onReachable(h.id); Thread.sleep(200)
        assertEquals(1, computer.targets.size)
        computer.failure = java.io.IOException("gone")
        p.now += 1; p.backups.onReachable(h.id)
        withTimeout(20_000) { p.backups.states.first { it[h.id] is SaveState.Failed } }
        p.now += Backups.RETRY_MS - 1; p.backups.onReachable(h.id); Thread.sleep(200)
        assertEquals(2, computer.targets.size)
        computer.failure = null
        p.now += 1; p.backups.onReachable(h.id)
        withTimeout(20_000) { p.prefs.saved.first { it[h.id] == p.now } }
        assertEquals(3, computer.targets.size)
    }

    /** What was allowed for one address must not go to another one. */
    @Test fun aChangedAddressSwitchesItOff() = runBlocking {
        val p = filled()
        val h = p.hosts.hosts.first().single()
        p.backups.setAuto(h, true); p.settle(h.id)
        p.hosts.save(h.copy(hostname = "elsewhere"))
        p.now += Backups.DAILY_MS
        p.backups.onReachable(h.id)
        withTimeout(20_000) { p.prefs.auto.first { h.id !in it } }
        assertEquals(listOf("mac"), computer.targets)
    }

    @Test fun anUnknownComputerGetsNothing() = runBlocking {
        val p = filled()
        computer.unknownKey = true
        val h = p.hosts.hosts.first().single()
        p.backups.setAuto(h, true)
        assertTrue((p.settle(h.id) as SaveState.Failed).cause is io.celox.leitstand.ssh.SshError.HostKeyRejected)
        assertFalse(dir.exists())
    }

    @Test fun noBackupThereAndOneThatIsTooBig() = runBlocking {
        val p = phone("new")
        val id = p.addHost().id
        suspend fun why() = runCatching { p.backups.fetch(id) }.exceptionOrNull()
        assertTrue(why() is NoBackupThere)
        dir.mkdirs(); File(dir, "notes.json").writeText("{}")
        assertTrue(why() is NoBackupThere)
        File(dir, "leitstand-x-20261201-000000.json").writeText("{}")
        assertEquals(BadBackup.Reason.NotOurs, (why() as BadBackup).reason)
        try {
            p.backups.open(object : java.io.InputStream() { override fun read() = 32; override fun read(b: ByteArray, o: Int, n: Int) = n }, "endless")
            fail("took an endless file")
        } catch (e: BadBackup) { assertEquals(BadBackup.Reason.TooBig, e.reason) }
    }
}
