package io.celox.leitstand.ledger

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PriceSyncTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000_000L
    private var asked = 0
    private var answer: String? = null
    private var allowed = true
    private lateinit var file: File

    private fun book(stamp: String = "2030-01-01T00:00:00Z", models: String = """"claude-opus-5-6":[{"from":null,"price":[4,0.2,5,8,20]},{"from":"2029-12-01","price":[6,0.3,7.5,12,30]}]""", version: Int = 1) =
        """{"format":"leitstand-prices","version":$version,"asOf":"2027-01-02","checked":{"anthropic":"$stamp","openai":"2031-01-01T00:00:00Z"},"models":{$models}}"""

    private fun sync() = PriceSync(file, CoroutineScope(Dispatchers.Unconfined), { allowed }, { asked++; answer }, { now }, Dispatchers.Unconfined)
    private fun out(day: String) = Prices.of("claude-opus-5-6", day)?.output

    @Before fun start() { Prices.reset(); file = File(tmp.root, "prices.json") }
    @After fun end() = Prices.reset()

    @Test fun aNewPriceArrivesAndTheOldDaysKeepTheirs() {
        answer = book()
        sync().refresh()
        assertEquals(listOf(20.0, 30.0), listOf(out("2029-11-30"), out("2029-12-01")))
        assertEquals("the oldest check counts", "2030-01-01", Prices.book.value.checked)
        assertNotNull("a model the new book lacks keeps its price", Prices.of("gpt-6.3-astra", "2030-01-01"))
    }

    @Test fun onceADayAndKeptForTheNextStart() {
        answer = book()
        val s = sync()
        s.refresh(); s.refresh()
        assertEquals(1, asked)
        Prices.reset()
        answer = null
        sync().refresh()
        assertEquals("from the file, without asking", 30.0, out("2030-01-01"))
        assertEquals(1, asked)
        now += PriceSync.DAY_MS
        sync().refresh()
        assertEquals(2, asked)
        assertEquals("no answer changes nothing", 30.0, out("2030-01-01"))
    }

    @Test fun neverAsksWhenUpdatesAreSwitchedOff() {
        allowed = false
        answer = book()
        sync().refresh()
        assertEquals(0, asked)
        assertFalse(file.exists())
    }

    @Test fun anOlderBookDoesNotReplaceTheOneOfANewApp() {
        answer = book("2026-01-01T00:00:00Z")
        sync().refresh()
        assertEquals(20.0, out("2030-01-01"))
    }

    @Test fun whatIsNotRightIsNotTaken() {
        val p = "[4,0.2,5,8,20]"
        val bad = listOf("", "<html>", "{}", book(version = 2), book(stamp = "today"), book(models = ""),
            book(models = """"A B":[{"from":null,"price":$p}]"""),
            book(models = """"m1":[{"from":"2027-01-01","price":$p}]"""),
            book(models = """"m1":[{"from":null,"price":$p},{"from":"2027-02-01","price":$p},{"from":"2027-01-01","price":$p}]"""),
            book(models = """"m1":[{"from":null,"price":$p},{"from":null,"price":$p}]"""),
            book(models = """"m1":[{"from":null,"price":$p},{"from":"2027-13-01","price":$p}]"""),
            book(models = """"m1":[{"from":null,"price":[4,0.2,5,8]}]"""),
            book(models = """"m1":[{"from":null,"price":[0,0,0,0,20]}]"""),
            book(models = """"m1":[{"from":null,"price":[4,-1,5,8,20]}]"""),
            book(models = """"m1":[{"from":null,"price":[4,0.2,5,8,1e9]}]"""),
            book(models = """"m1":[{"from":null,"price":["4",0.2,5,8,20]}]"""),
            book(models = """"m1":[{"from":null,"price":$p,"long":{"over":1}}]"""),
            book() + " ".repeat(PriceBook.MAX_CHARS))
        bad.forEach { assertNull(it.take(200), PriceBook.parse(it)) }
        for (b in bad) { answer = b; sync().refresh() }
        assertEquals(20.0, out("2030-01-01"))
        assertFalse(file.exists())
        assertTrue(Prices.builtIn === Prices.book.value)
    }
}
