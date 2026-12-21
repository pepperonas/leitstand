package io.celox.leitstand.usage

import io.celox.leitstand.iterm.*
import org.junit.Assert.*
import org.junit.Test

class QuotaAdviceTest {
    private val h = 3600_000L
    private val now = 1000 * h
    private fun week(used: Float, initial: Float, hours: Int = 48) =
        UsageBucket("week", UsageWindow.Week, used, resetsAt = now + hours * h, history = listOf(
            UsagePoint(now - 12 * h, initial), UsagePoint(now - 6 * h, (initial + used) / 2), UsagePoint(now, used)))
    private fun provider(tool: Tool, vararg limits: UsageBucket) =
        ProviderUsage(tool, UsageState.Ok, now, limits.toList())
    private fun pick(vararg providers: ProviderUsage) = recommend(Availability.sorted(providers.toList(), now))?.pick

    @Test fun sameWeeklyRulesForAllProviders() {
        for (tool in listOf(Tool.Claude, Tool.Codex, Tool.Agy)) {
            val fast = week(.5f, .25f)
            assertEquals(now + 24 * h, pick(provider(tool, fast))!!.firstShortfall)
            assertTrue(pick(provider(tool, fast.copy(resetsAt = now + 24 * h)))!!.weekCovered)
        }
    }

    @Test fun speedAndResetCanOutweighALargerPercentage() {
        val fast = provider(Tool.Claude, week(.5f, .25f))
        val slow = provider(Tool.Codex, week(.6f, .55f))
        assertEquals(Tool.Codex, pick(fast, slow)!!.tool)
        assertEquals(Tool.Claude, pick(provider(Tool.Claude, week(.5f, .25f, 20)), slow)!!.tool)
    }

    @Test fun sharedLimitsAndBlockedGroupsAreRespected() {
        val shared = week(.95f, .95f)
        val a = provider(Tool.Agy, shared, week(1f, 1f).copy(scope = "Gemini"), week(.1f, .1f).copy(scope = "GPT"))
        assertEquals("GPT", pick(a)!!.group.scope)
        assertEquals(Tool.Codex, pick(a, provider(Tool.Codex, week(.6f, .6f)))!!.tool)
        assertNull(pick(provider(Tool.Agy, shared.copy(used = 1f), week(.1f, .1f).copy(scope = "GPT"))))
    }

    @Test fun insufficientEvidenceNeverPromisesCoverage() {
        val b = week(.4f, .2f)
        for (partial in listOf(b.copy(resetsAt = null), week(.4f, .4f), b.copy(history = b.history.takeLast(1)),
            b.copy(history = b.history.dropLast(1)), b.copy(resetsAt = now + 167 * h),
            b.copy(history = b.history + UsagePoint(now - 1000, .8f)))) {
            assertNull(UsageMath.forecast(partial, now))
        }
        val p = provider(Tool.Claude, b)
        assertNull(pick(p.copy(subscriptionWarning = true), p.copy(measuredAt = now - h),
            p.copy(message = "HTTP 429 · Cache"), p.copy(state = UsageState.Unavailable)))
        assertNull(pick(p, p.copy(tool = Tool.Codex)))
    }
}
