package io.celox.leitstand.iterm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UsageCacheTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences(UsageCache.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun persistsAndReloadsPerHostUsageAndForgetsDeletedHost() {
        val t0 = 1_800_000_000_000L
        val providers = listOf(
            ProviderUsage(
                tool = Tool.Claude,
                state = UsageState.Ok,
                measuredAt = t0,
                plan = "max",
                buckets = listOf(
                    UsageBucket(
                        id = "session",
                        window = UsageWindow.FiveHours,
                        used = 0.12f,
                        resetsAt = t0 + 3_600_000L,
                        history = listOf(UsagePoint(t0 - 600_000L, 0.08f), UsagePoint(t0, 0.12f)),
                    ),
                ),
            ),
            ProviderUsage(
                tool = Tool.Agy,
                state = UsageState.Ok,
                measuredAt = t0,
                buckets = listOf(
                    UsageBucket(id = "gemini-5h", window = UsageWindow.FiveHours, used = 0.47f, scope = "Gemini Models"),
                    UsageBucket(id = "3p-5h", window = UsageWindow.FiveHours, used = 0f, scope = "Claude and GPT models"),
                ),
            ),
        )

        val first = UsageCache(context)
        assertTrue(first.byHost.value.isEmpty())
        first.put(7L, providers)
        assertEquals(2, first.byHost.value[7L]?.size)

        val reloaded = UsageCache(context)
        val got = reloaded.byHost.value[7L]!!
        assertEquals(listOf(Tool.Claude, Tool.Agy), got.map { it.tool })
        assertEquals(0.12f, got[0].buckets.single().used, 1e-4f)
        assertEquals(2, got[0].buckets.single().history.size)
        assertEquals("Gemini Models", got[1].buckets[0].scope)

        reloaded.forget(7L)
        assertTrue(reloaded.byHost.value.isEmpty())
        assertTrue(UsageCache(context).byHost.value.isEmpty())
    }
}
