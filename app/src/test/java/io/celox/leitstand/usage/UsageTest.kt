package io.celox.leitstand.usage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.celox.leitstand.iterm.BridgeEvent
import io.celox.leitstand.iterm.BridgeProtocol
import io.celox.leitstand.iterm.BridgeRequest
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.UsagePoint
import io.celox.leitstand.iterm.UsageState
import io.celox.leitstand.iterm.UsageWindow
import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import io.celox.leitstand.session.NotificationPrefs
import io.celox.leitstand.ui.usage.resetText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.util.Locale

/** The AI tools' usage limits: wire format, polling, traffic light, forecast, warnings. */
@RunWith(RobolectricTestRunner::class)
class UsageTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cmd = FakeCommandChannel()
    private val conn = FakeConnection(FakeShellChannel(), command = cmd)

    @After fun tearDown() { runCatching { cmd.remote.close() }; scope.cancel() }

    private val reply = """{"op":"usage","req":"%s","providers":[
        {"tool":"codex","state":"ok","measured_at":1797400000.5,"plan":"plus","message":null,"buckets":[
          {"id":"primary","window":"5h","used":0.3,"scope":null,"resets_at":1797433048,"disabled":false,"note":null,
           "history":[[1797390000,0.1],[1797400000,0.3]]},
          {"id":"secondary","window":"week","used":0.98,"scope":null,"resets_at":1797659431,"disabled":false,"note":null,"history":[]}]},
        {"tool":"claude","state":"login_needed","measured_at":null,"buckets":[]},
        {"tool":"shell","state":"ok","buckets":[]},
        {"tool":"agy","state":"ok","measured_at":1797400000,"buckets":[
          {"id":"g","window":"5h","used":0.04,"scope":"Gemini Models","resets_at":null,"disabled":true,"note":"x","history":[]},
          {"id":"bad","window":"5h","used":null}]}]}"""

    @Test fun parsesTheHelpersAnswer() {
        val e = BridgeProtocol.parse(reply.format("u1").replace("\n", "")) as BridgeEvent.Usage
        assertEquals("u1", e.req)
        assertEquals(listOf(Tool.Codex, Tool.Claude, Tool.Agy), e.providers.map { it.tool }) // no shell
        val codex = e.providers[0]
        assertEquals(1797400000500L, codex.measuredAt)
        assertEquals("plus", codex.plan)
        assertEquals(UsageWindow.FiveHours, codex.buckets[0].window)
        assertEquals(0.3f, codex.buckets[0].used, 1e-6f)
        assertEquals(1797433048000L, codex.buckets[0].resetsAt)
        assertEquals(listOf(UsagePoint(1797390000000L, 0.1f), UsagePoint(1797400000000L, 0.3f)), codex.buckets[0].history)
        assertEquals(UsageState.LoginNeeded, e.providers[1].state)
        val agy = e.providers[2]
        assertEquals(1, agy.buckets.size) // the one without a number is dropped
        assertTrue(agy.buckets[0].disabled)
        assertEquals("Gemini Models", agy.buckets[0].scope)
        assertEquals("""{"op":"usage","req":"r9"}""", BridgeProtocol.encode(BridgeRequest.Usage("r9")).trim())
    }

    private fun remote(line: String) { cmd.remote.write((line + "\n").toByteArray(Charsets.UTF_8)); cmd.remote.flush() }

    private fun usageRequests(): List<JSONObject> =
        String(cmd.sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }.filter { it.getString("op") == "usage" }

    private suspend fun ready(b: ItermBridge, caps: String) {
        remote("""{"op":"hello","version":1,"iterm":"3.7.4","caps":[$caps]}""")
        remote("""{"op":"tabs","tabs":[]}""")
        withTimeout(5_000) { b.state.first { it is BridgeState.Ready } }
    }

    @Test fun theBridgeReadsTheLimitsAgainAndAgain() = runBlocking {
        val seen = mutableListOf<List<ProviderUsage>>()
        val b = ItermBridge(7L, { conn }, scope, onUsage = { synchronized(seen) { seen += it } }, usageIntervalMs = 200)
        ready(b, """"rename","usage"""")
        withTimeout(5_000) {
            var answered = 0
            while (answered < 2) {
                val reqs = usageRequests()
                if (reqs.size > answered) { remote(reply.format(reqs[answered].getString("req")).replace("\n", "")); answered++ }
                delay(10)
            }
            while (synchronized(seen) { seen.size } < 2) delay(10)
        }
        assertEquals(3, b.usage.value!!.size)
        b.close()
    }

    @Test fun anOlderHelperIsNotAsked() = runBlocking {
        val b = ItermBridge(7L, { conn }, scope, usageIntervalMs = 50)
        ready(b, """"rename"""")
        delay(300)
        assertEquals(0, usageRequests().size)
        assertNull(b.usage.value)
        b.close()
    }

    // --- math -----------------------------------------------------------------

    private fun bucket(used: Float, history: List<UsagePoint> = emptyList(), resetsAt: Long? = null, disabled: Boolean = false, id: String = "b", window: UsageWindow = UsageWindow.Week) =
        UsageBucket(id, window, used, resetsAt = resetsAt, disabled = disabled, history = history)

    @Test fun trafficLight() {
        assertEquals(UsageLevel.Ok, UsageMath.level(0.79f))
        assertEquals(UsageLevel.Warn, UsageMath.level(0.80f))
        assertEquals(UsageLevel.Critical, UsageMath.level(0.95f))
        assertEquals(UsageLevel.Exhausted, UsageMath.level(1f))
    }

    @Test fun theFullestActiveLimitCounts() {
        val p = ProviderUsage(Tool.Agy, UsageState.Ok, buckets = listOf(
            bucket(0.99f, disabled = true, id = "off"), bucket(0.4f, id = "a"), bucket(0.6f, id = "b", window = UsageWindow.FiveHours)))
        assertEquals("b", UsageMath.critical(p)!!.id)
        assertEquals("a", UsageMath.worst(p, UsageWindow.Week)!!.id)
        assertNull(UsageMath.worst(p, UsageWindow.Month))
    }

    private fun bucket5(used: Float, history: List<UsagePoint> = emptyList(), resetsAt: Long? = null) =
        bucket(used, history, resetsAt, window = UsageWindow.FiveHours)

    private val now = 1_800_000_000_000L
    private val min = 60_000L

    @Test fun forecastFromTheLastHour() {
        // 40 % → 60 % in 30 min: full in another 60 min.
        val b = bucket5(0.6f, listOf(UsagePoint(now - 30 * min, 0.4f), UsagePoint(now, 0.6f)), resetsAt = now + 300 * min)
        assertEquals(UsageForecast.FullAt(now + 60 * min), UsageMath.forecast(b, now))
        // The reset comes first.
        assertEquals(UsageForecast.LastsUntilReset, UsageMath.forecast(b.copy(resetsAt = now + 30 * min), now))
        // Not filling, too few readings, too short a span, already full, readings older than an hour.
        assertNull(UsageMath.forecast(bucket5(0.6f, listOf(UsagePoint(now - 30 * min, 0.6f), UsagePoint(now, 0.6f))), now))
        assertNull(UsageMath.forecast(bucket5(0.6f, listOf(UsagePoint(now, 0.6f))), now))
        assertNull(UsageMath.forecast(bucket5(0.6f, listOf(UsagePoint(now - 5 * min, 0.4f), UsagePoint(now, 0.6f))), now))
        assertNull(UsageMath.forecast(bucket5(1f, listOf(UsagePoint(now - 30 * min, 0.4f), UsagePoint(now, 1f))), now))
        assertNull(UsageMath.forecast(bucket5(0.6f, listOf(UsagePoint(now - 120 * min, 0.1f), UsagePoint(now - 61 * min, 0.6f))), now))
    }

    @Test fun aResetInTheHourStartsThePaceAgain() {
        // 90 % → reset → 5 % → 25 % in 20 min: pace from the reset on, not across it.
        val h = listOf(UsagePoint(now - 50 * min, 0.9f), UsagePoint(now - 20 * min, 0.05f), UsagePoint(now, 0.25f))
        assertEquals(UsageForecast.FullAt(now + 75 * min), UsageMath.forecast(bucket5(0.25f, h), now))
    }

    @Test fun resetTimeReads() {
        val zone = ZoneId.of("Europe/Berlin")
        val base = java.time.ZonedDateTime.of(2026, 12, 17, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("2 h 14 min · 12:14", resetText(base + 134 * min, base, zone, Locale.GERMAN))
        assertEquals("45 min · 10:45", resetText(base + 45 * min, base, zone, Locale.GERMAN))
        assertEquals("2 d 3 h · Sa. 13:00", resetText(base + (51 * 60) * min, base, zone, Locale.GERMAN))
    }

        @Test fun aWeekIsForecastFromTheLastDay() {
        // One busy hour (+10 %) after a quiet day: a week's forecast keeps to the day's pace.
        val h = listOf(UsagePoint(now - 23 * 60 * min, 0.50f), UsagePoint(now - 60 * min, 0.52f), UsagePoint(now, 0.62f))
        val f = UsageMath.forecast(bucket(0.62f, h), now) as UsageForecast.FullAt
        assertEquals(now + Math.round(0.38 / (0.12 / (23 * 60 * min)) / 1000.0) * 1000, f.at)
        val fast = UsageMath.forecast(bucket5(0.62f, h), now) as UsageForecast.FullAt
        assertEquals(now + 228 * min, fast.at) // the 5-hour limit uses the hour: 0.38 at 0.1 per hour
    }

    // --- warnings ---------------------------------------------------------------

    @Test fun eachStepWarnsOncePerResetPeriod() {
        val p = { used: Float, reset: Long -> listOf(ProviderUsage(Tool.Codex, UsageState.Ok, buckets = listOf(bucket(used, resetsAt = reset)))) }
        assertTrue(UsageAlerts.crossed(p(0.79f, 1), emptySet()).isEmpty())
        val warn = UsageAlerts.crossed(p(0.82f, 1), emptySet())
        assertEquals(listOf(false), warn.map { it.full })
        val seen = warn.map { it.key }.toSet()
        assertTrue(UsageAlerts.crossed(p(0.9f, 1), seen).isEmpty())
        assertEquals(listOf(true), UsageAlerts.crossed(p(1f, 1), seen).map { it.full })
        assertEquals(1, UsageAlerts.crossed(p(0.85f, 2), seen).size) // new week
        val disabled = listOf(ProviderUsage(Tool.Agy, UsageState.Ok, buckets = listOf(bucket(1f, disabled = true))))
        assertTrue(UsageAlerts.crossed(disabled, emptySet()).isEmpty())
    }

    @Test fun theWarningIsRememberedAndShownOnce() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val prefs = NotificationPrefs(ctx)
        val list = listOf(ProviderUsage(Tool.Codex, UsageState.Ok, buckets = listOf(bucket(0.98f, resetsAt = now + 60 * min))))
        assertEquals(1, io.celox.leitstand.notify.UsageNotifications.check(ctx, prefs, list, now))
        assertEquals(0, io.celox.leitstand.notify.UsageNotifications.check(ctx, NotificationPrefs(ctx), list, now))
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        val shown = org.robolectric.Shadows.shadowOf(nm).allNotifications
        assertEquals(1, shown.size)
        assertTrue(shown[0].extras.getString("android.title")!!.contains("98"))
        prefs.setUsageAlerts(false)
        val other = listOf(ProviderUsage(Tool.Claude, UsageState.Ok, buckets = listOf(bucket(0.9f))))
        assertEquals(0, io.celox.leitstand.notify.UsageNotifications.check(ctx, prefs, other, now))
    }
}
