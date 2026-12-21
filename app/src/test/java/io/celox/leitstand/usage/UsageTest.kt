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
import io.celox.leitstand.ui.usage.UsageFormat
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
        val b = ItermBridge(7L, { conn }, scope, onUsage = { synchronized(seen) { seen += it } }, usageLiveMs = 200)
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
        val b = ItermBridge(7L, { conn }, scope, usageLiveMs = 50)
        ready(b, """"rename"""")
        delay(300)
        assertEquals(0, usageRequests().size)
        assertNull(b.usage.value)
        b.close()
    }

    private fun sent(op: String): List<JSONObject> =
        String(cmd.sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }.filter { it.getString("op") == op }

    private suspend fun answerUsage(upTo: Int) {
        withTimeout(5_000) {
            while (usageRequests().size < upTo) delay(10)
            usageRequests().forEach { remote(reply.format(it.getString("req")).replace("\n", "")) }
        }
    }

    /** The helper hears whether the app is in front, at once and on every change. */
    @Test fun theBridgeTellsTheHelperItsPace() = runBlocking {
        val live = kotlinx.coroutines.flow.MutableStateFlow(false)
        val b = ItermBridge(7L, { conn }, scope, live = live)
        ready(b, """"pace"""")
        withTimeout(5_000) { while (sent("pace").isEmpty()) delay(10) }
        assertEquals(false, sent("pace").last().getBoolean("live"))
        live.value = true
        withTimeout(5_000) { while (sent("pace").size < 2) delay(10) }
        assertEquals(true, sent("pace").last().getBoolean("live"))
        assertEquals("""{"op":"pace","live":true}""", BridgeProtocol.encode(BridgeRequest.Pace(true)).trim())
        b.close()
    }

    @Test fun anOlderHelperGetsNoPace() = runBlocking {
        val live = kotlinx.coroutines.flow.MutableStateFlow(false)
        val b = ItermBridge(7L, { conn }, scope, live = live)
        ready(b, """"rename"""")
        live.value = true
        delay(300)
        assertEquals(0, sent("pace").size)
        b.close()
    }

    /** In the background the limits are read seldom; back in front, at once. */
    @Test fun limitsAreReadSeldomInTheBackgroundAndAtOnceInFront() = runBlocking {
        val live = kotlinx.coroutines.flow.MutableStateFlow(false)
        val b = ItermBridge(7L, { conn }, scope, live = live, usageLiveMs = 50, usageIdleMs = 60_000)
        ready(b, """"usage"""")
        answerUsage(1)
        delay(400) // many live intervals, but the app is in the background
        assertEquals(1, usageRequests().size)
        live.value = true
        withTimeout(2_000) { while (usageRequests().size < 2) delay(10) }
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
        assertEquals(UsageForecast.FullAt(now + 75 * min), UsageMath.forecast(bucket5(0.25f, h, now + 90 * min), now))
    }

    @Test fun textsUseThePlatformFormats() {
        val zone = ZoneId.of("Europe/Berlin")
        val base = java.time.ZonedDateTime.of(2026, 12, 17, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val de = Locale.GERMANY
        val en = Locale.US
        assertEquals("81\u00a0%", UsageFormat.percentText(0.81f, de))
        assertEquals("81%", UsageFormat.percentText(0.81f, en))
        assertEquals("2 Tage, 2 Stunden", UsageFormat.duration((2 * 24 * 60 + 2 * 60 + 14) * min, de))
        assertEquals("1 Tag, 8 Stunden", UsageFormat.duration(32 * 60 * min + 54 * min, de)) // no „32 h 54 min“
        assertEquals("2 Stunden, 14 Minuten", UsageFormat.duration(134 * min, de))
        assertEquals("45 Minuten", UsageFormat.duration(45 * min, de))
        assertEquals("2 days, 2 hours", UsageFormat.duration((2 * 24 * 60 + 2 * 60) * min, en))
        assertEquals("1 Minute", UsageFormat.duration(10_000, de)) // never „0 Minuten“
        assertEquals("12:14", UsageFormat.moment(base + 134 * min, base, h24 = true, zone, de))
        assertEquals("Sa., 13:00", UsageFormat.moment(base + 51 * 60 * min, base, h24 = true, zone, de))
        assertEquals("Sat, 1:00 PM", UsageFormat.moment(base + 51 * 60 * min, base, h24 = false, zone, en))
        assertEquals("vor 34 Stunden", UsageFormat.ago(base - 34 * 60 * min, base, de))
        assertEquals("vor 3 Tagen", UsageFormat.ago(base - 3 * 24 * 60 * min, base, de))
        assertEquals("2 minutes ago", UsageFormat.ago(base - 2 * min, base, en))
        assertNull(UsageFormat.ago(base - 20_000, base, de))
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
        assertTrue(shown[0].extras.getString("android.title")!!.contains("2% free"))
        prefs.setUsageAlerts(false)
        val other = listOf(ProviderUsage(Tool.Claude, UsageState.Ok, buckets = listOf(bucket(0.9f))))
        assertEquals(0, io.celox.leitstand.notify.UsageNotifications.check(ctx, prefs, other, now))
    }

    @Test fun comparisonHonoursSharedLimitsAndKeepsModelsSeparate() {
        val p = ProviderUsage(Tool.Claude, UsageState.Ok, now, listOf(
            bucket(0.7f), bucket5(0.1f).copy(scope = "A"), bucket5(1f).copy(scope = "B"),
            bucket(1f).copy(scope = "extra"), bucket(1f, disabled = true),
        ))
        val a = Availability(p, now)
        assertEquals("A", a.best?.scope)
        assertEquals(0.7f, a.rank)
        assertEquals(1f, a.groups.single { it.scope == "B" }.narrowest.used)
        val blocked = QuotaGroup(null, listOf(bucket(1f, resetsAt = now + 500), bucket5(1f, resetsAt = now + 20)))
        assertEquals(now + 500, blocked.readyAt)
        assertNull(blocked.copy(limits = blocked.limits + bucket(1f)).readyAt)
    }

    @Test fun cachedExpiredAndUnmeasuredLimitsDoNotWin() {
        val p = ProviderUsage(Tool.Codex, UsageState.Ok, now, listOf(bucket(0.1f)))
        val cache = p.copy(message = "HTTP 429 · Cache")
        val expired = p.copy(buckets = listOf(bucket(0f, resetsAt = now - min)))
        val fresh = p.copy(buckets = listOf(bucket(0.65f)))
        assertEquals(fresh, Availability.sorted(listOf(cache, expired, p.copy(measuredAt = null),
            p.copy(measuredAt = now - 16 * min), fresh), now).first().provider)
        assertTrue(UsageAlerts.crossed(listOf(cache.copy(buckets = listOf(bucket(1f)))), emptySet()).isEmpty())
        val history = listOf(UsagePoint(now - 30 * min, 0.1f), UsagePoint(now, 0.3f))
        assertNull(UsageMath.forecast(bucket5(0.3f, history), now))
        assertNull(UsageMath.forecast(bucket5(0.3f, history, now + 60 * min), now + 16 * min))
    }

    @Test fun sessionHintsRespectModelBoundariesAndFreshness() {
        fun state(vararg limits: UsageBucket, age: Long = 0, message: String? = null) =
            Availability(ProviderUsage(Tool.Agy, UsageState.Ok, now - age, limits.toList(), message = message), now).sessionQuota()
        val full = bucket(1f, resetsAt = now + min)
        val a = full.copy(scope = "A")
        val b = bucket5(0.1f).copy(scope = "B")
        assertEquals(SessionQuota.Meter(0.79f), state(bucket(0.79f)))
        assertEquals(1f, (state(bucket(0f)) as SessionQuota.Meter).remaining, 0f)
        assertEquals(0.13f, (state(bucket(0.87f), bucket5(0.23f)) as SessionQuota.Meter).remaining, 0.001f)
        assertNull(state(a.copy(used = 0.5f), b))
        val points = listOf(UsagePoint(now - min, 0.2f), UsagePoint(now, 0.5f))
        assertEquals(SessionQuota.Meter(0.5f, points), state(bucket(0.5f, points.reversed())))
        assertEquals(SessionQuota.Meter(0.8f), state(bucket(0.8f)))
        assertEquals(SessionQuota.Meter(0.95f), state(bucket(0.95f)))
        assertEquals(SessionQuota.Partial("A"), state(a, b))
        assertEquals(SessionQuota.Empty(now + min), state(full, b))
        assertEquals(SessionQuota.Empty(now + 2 * min), state(a, b.copy(used = 1f, resetsAt = now + 2 * min)))
        assertEquals(SessionQuota.Empty(null), state(full.copy(resetsAt = null)))
        assertEquals(SessionQuota.Empty(now + min), state(full, age = 16 * min))
        assertEquals(SessionQuota.LastEmpty, state(full.copy(resetsAt = null), age = 16 * min))
        assertEquals(SessionQuota.LastEmpty, state(full, message = "HTTP 429 · Cache"))
        assertEquals(
            SessionQuota.LastEmpty,
            Availability(ProviderUsage(Tool.Codex, UsageState.Ok, null, listOf(full)), now).sessionQuota(),
        )
        assertEquals(SessionQuota.Old, state(a, b, age = 16 * min))
        assertEquals(SessionQuota.Old, state(b, age = 16 * min))
        assertNull(state(full.copy(resetsAt = now)))
        assertNull(state(full.copy(disabled = true), full.copy(scope = "extra")))
    }
}
