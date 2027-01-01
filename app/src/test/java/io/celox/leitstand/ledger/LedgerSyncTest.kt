package io.celox.leitstand.ledger

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.celox.leitstand.iterm.BridgeEvent
import io.celox.leitstand.iterm.BridgeProtocol
import io.celox.leitstand.iterm.BridgeRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LedgerSyncTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LedgerDatabase::class.java).allowMainThreadQueries().build()
    private val store = LedgerStore(db)
    private val sync = LedgerSync(store, CoroutineScope(Dispatchers.Default), { emptyMap() }, { "" }, pollMs = 1)

    @After fun tearDown() = db.close()

    private fun row(day: String, out: Long, project: String = "shop") = DayUse("", day, "claude", "claude-opus-5-6", project, output = out, requests = 1)

    /** A helper: its rows with their revs, two to a page. */
    private inner class Helper(var machine: String = "m", var store: String = "s") {
        val rows = LinkedHashMap<String, Pair<DayUse, Long>>()
        var rev = 0L
        var scans = 0
        val asked = mutableListOf<Long>()
        fun put(r: DayUse) { rows[r.day + r.project] = r to ++rev }
        fun ask(since: Long): LedgerAnswer {
            asked += since
            val all = rows.values.filter { it.second > since }.sortedBy { it.second }
            return LedgerAnswer.Page(LedgerPage(machine, store, all.take(2).map { it.first }, all.take(2).lastOrNull()?.second, all.size > 2, scans-- > 0, 50))
        }
    }

    private fun read(h: Helper, host: Long = 1) = runBlocking { sync.read(host, "Mac") { h.ask(it) } }
    private fun days() = runBlocking { store.days.first() }.sortedBy { it.day + it.project }

    @Test fun onlyWhatChangedIsAskedForTheSecondTime() {
        val h = Helper()
        (1..5).forEach { h.put(row("2026-12-0$it", it.toLong())) }
        assertTrue(read(h) is LedgerState.Done)
        assertEquals(listOf(1L, 2, 3, 4, 5), days().map { it.output })
        h.asked.clear()
        h.put(row("2026-12-03", 30))
        read(h)
        assertEquals(listOf(5L), h.asked)
        assertEquals(listOf(1L, 2, 30, 4, 5), days().map { it.output })
        assertEquals(listOf(Machine("m", "Mac")), runBlocking { store.machines.first() })
    }

    @Test fun twoEntriesForOneComputerCountOnce() {
        val h = Helper()
        h.put(row("2026-12-01", 7))
        read(h, host = 1); read(h, host = 2)
        assertEquals(7L, days().sumOf { it.output })
    }

    /** A helper installed anew counts from the logs that are left; older days must not shrink or vanish. */
    @Test fun aNewBookOfTheSameComputerTakesNothingAway() {
        val old = Helper()
        old.put(row("2026-11-01", 100)); old.put(row("2026-12-01", 40)); old.put(row("2026-12-02", 5))
        read(old)
        val new = Helper(store = "s2")
        new.put(row("2026-12-01", 10)); new.put(row("2026-12-02", 50))
        read(new)
        assertEquals(listOf(100L, 40L, 50L), days().map { it.output })
        new.put(row("2026-12-01", 60))
        read(new)
        assertEquals(listOf(100L, 60L, 50L), days().map { it.output })
    }

    /** An imported day has other project names: adding the computer's rows to it would count it twice. */
    @Test fun aDayFromAFileIsReplacedByTheComputersOwn() {
        runBlocking { store.take("m", "file", listOf(row("2026-12-01", 30, "Projekt 1"), row("2026-10-01", 9, "Projekt 1")), true) }
        val h = Helper()
        h.put(row("2026-12-01", 10, "a")); h.put(row("2026-12-01", 20, "b")); h.put(row("2026-12-02", 1, "a"))
        read(h)
        assertEquals(listOf("2026-10-01" to 9L, "2026-12-01" to 10L, "2026-12-01" to 20L, "2026-12-02" to 1L), days().map { it.day to it.output })
    }

    /** Only one project of an imported day changed: taking in that row alone would mix both counts of the day. */
    @Test fun aChangeOnAnImportedDayBringsTheWholeDay() {
        val h = Helper()
        h.put(row("2026-12-01", 10, "a")); h.put(row("2026-12-01", 20, "b"))
        read(h)
        runBlocking { store.take("m", "file", listOf(row("2026-12-01", 31, "Projekt 1")), true) }
        assertEquals(listOf(31L), days().map { it.output })
        h.put(row("2026-12-01", 12, "a"))
        read(h)
        assertEquals(listOf("a" to 12L, "b" to 20L), days().map { it.project to it.output })
    }

    @Test fun whileTheComputerStillCountsItGoesOn() {
        val h = Helper().apply { machine = ""; scans = 3 }
        runBlocking {
            val s = sync.read(1, "Mac") { since ->
                if (h.asked.size == 2) { h.machine = "m"; h.put(row("2026-12-01", 3)) }
                h.ask(since)
            }
            assertTrue(s is LedgerState.Done)
        }
        assertEquals(4, h.asked.size)
        assertEquals(3L, days().single().output)
    }

    @Test fun aComputerThatNeverComesToAnEndIsLeft() {
        fun page(rev: Long?, n: Int = 1) = LedgerAnswer.Page(LedgerPage("m", "s", List(n) { row("2026-12-01", 1) }, rev, true, false, 0))
        runBlocking {
            var asked = 0
            assertEquals(LedgerState.Failed, sync.read(1, "") { asked++; page(5) })
            assertEquals("the same place twice", 2, asked)
            assertEquals(LedgerState.Failed, sync.read(1, "") { page(null) })
            asked = 0
            assertEquals(LedgerState.Failed, sync.read(1, "") { page(it + 1, 50_000).also { asked++ } })
            assertEquals(7, asked)
            var now = 0L
            val slow = LedgerSync(store, CoroutineScope(Dispatchers.Default), { emptyMap() }, { "" }, clock = { now })
            assertEquals(LedgerState.Failed, slow.read(1, "") { now += 60_000; page(it + 1) })
        }
        assertTrue(days().isEmpty())
    }

    @Test fun anOldHelperAndSilenceAreTold() {
        runBlocking {
            assertEquals(LedgerState.HelperTooOld, sync.read(1, "") { LedgerAnswer.TooOld })
            assertEquals(LedgerState.Failed, sync.read(1, "") { LedgerAnswer.None })
        }
        assertTrue(days().isEmpty())
    }

    @Test fun theWire() {
        assertEquals("""{"op":"ledger","since":7,"req":"r1"}""", BridgeProtocol.encode(BridgeRequest.Ledger(7, "r1")).trim())
        val e = BridgeProtocol.parse("""{"op":"ledger","req":"r1","machine":"m","store":"s","more":true,"scanning":true,"progress":30,"rows":[
            ["2026-12-01","claude","claude-opus-5-6","shop",1,2,3,4,5,6,7,8,9,11],["nonsense","claude","x","y",1,2,3,4,5,6,7,8,9,12],[1],["2026-12-02","codex","g","p",-5,0,0,0,0,0,0,0,0,13]]}""".replace("\n", ""))
        val p = (e as BridgeEvent.Ledger).page
        assertEquals(DayUse("", "2026-12-01", "claude", "claude-opus-5-6", "shop", 1, 2, 3, 4, 5, 6, 7, 8, 9), p.rows[0])
        assertEquals(listOf(2, 0L, 13L, true, true, 30), listOf(p.rows.size, p.rows[1].input, p.rev, p.more, p.scanning, p.progress))
    }
}
