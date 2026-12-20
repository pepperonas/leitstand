package io.celox.leitstand.ui.usage

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.UsagePoint
import io.celox.leitstand.iterm.UsageState
import io.celox.leitstand.iterm.UsageWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsageBackdropTest {
    @get:Rule val compose = createComposeRule()

    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun bucket(
        used: Float,
        window: UsageWindow = UsageWindow.FiveHours,
        resetsAt: Long? = now + hour,
        history: List<UsagePoint> = emptyList(),
    ) = UsageBucket(id = window.name, window = window, used = used, resetsAt = resetsAt, history = history)

    private fun provider(
        tool: Tool,
        vararg b: UsageBucket,
        at: Long = now,
        state: UsageState = UsageState.Ok,
    ) = ProviderUsage(tool, state, measuredAt = at, buckets = b.toList())

    @Test fun oneDomainPerToolAndNewestReadingWins() {
        val blobs = UsageBackdrop.blobs(
            mapOf(
                1L to listOf(provider(Tool.Claude, bucket(0.9f), at = now - hour)),
                2L to listOf(provider(Tool.Claude, bucket(0.2f)), provider(Tool.Codex, bucket(0.5f))),
            ),
            now,
        )
        assertEquals(listOf(Tool.Claude, Tool.Codex), blobs.map { it.tool })
        assertEquals(0.8f, blobs[0].free, 1e-4f)
    }

    @Test fun scarcestActiveLimitSetsFreeShareAndPassedResetCountsAsFree() {
        val blob = UsageBackdrop.blobs(
            mapOf(
                1L to listOf(
                    provider(
                        Tool.Codex,
                        bucket(0.3f),
                        bucket(0.95f, UsageWindow.Week, resetsAt = now - 1),
                    ),
                ),
            ),
            now,
        ).single()
        assertEquals(0.7f, blob.free, 1e-4f)
    }

    @Test fun toolWithAnotherUsableModelGroupDoesNotBurn() {
        val blob = UsageBackdrop.blobs(
            mapOf(
                1L to listOf(
                    provider(
                        Tool.Agy,
                        UsageBucket("g", UsageWindow.Week, 1f, "Gemini", resetsAt = now + hour),
                        UsageBucket("c", UsageWindow.Week, 0.2f, "Claude", resetsAt = now + hour),
                    ),
                ),
            ),
            now,
        ).single()
        assertEquals(0.8f, blob.free, 1e-4f)
    }

    @Test fun limitWhoseResetPassedIsWhollyFree() {
        val blob = UsageBackdrop.blobs(
            mapOf(1L to listOf(provider(Tool.Agy, bucket(1f, resetsAt = now - 1)))),
            now,
        ).single()
        assertEquals(1f, blob.free, 0f)
    }

    @Test fun readingWithoutTimestampHasNoPace() {
        val rising = listOf(UsagePoint(now - hour, 0.1f), UsagePoint(now, 0.3f))
        val p = ProviderUsage(Tool.Claude, UsageState.Ok, measuredAt = null, buckets = listOf(bucket(0.3f, history = rising)))
        val blob = UsageBackdrop.blobs(mapOf(1L to listOf(p)), now).single()
        assertEquals(0f, blob.pace, 0f)
        assertTrue(!blob.fresh)
    }

    @Test fun noReadingMeansNoDomainsAndNoCardBorder() {
        val blobs = UsageBackdrop.blobs(
            mapOf(
                1L to listOf(
                    provider(Tool.Claude),
                    provider(Tool.Agy, bucket(0.1f), state = UsageState.LoginNeeded),
                ),
            ),
            now,
        )
        assertTrue(blobs.isEmpty())
        assertNull(UsageBackdrop.cardBorder(blobs, dark = true))
    }

    @Test fun paceFollowsLastHourAndOldReadingRests() {
        val rising = listOf(UsagePoint(now - hour, 0.1f), UsagePoint(now, 0.3f))
        val busy = UsageBackdrop.blobs(mapOf(1L to listOf(provider(Tool.Claude, bucket(0.3f, history = rising)))), now).single()
        val flat = listOf(UsagePoint(now - hour, 0.3f), UsagePoint(now, 0.3f))
        val calm = UsageBackdrop.blobs(mapOf(1L to listOf(provider(Tool.Claude, bucket(0.3f, history = flat)))), now).single()
        val old = UsageBackdrop.blobs(
            mapOf(
                1L to listOf(
                    provider(
                        Tool.Claude,
                        bucket(0.3f, history = rising.map { it.copy(time = it.time - 3 * hour) }),
                        at = now - 3 * hour,
                    ),
                ),
            ),
            now,
        ).single()
        assertTrue(busy.pace > 0.5f)
        assertEquals(0f, calm.pace, 0f)
        assertEquals(0f, old.pace, 0f)
        assertTrue(!old.fresh && busy.fresh)
    }

    @Test fun plentyBloomsInToolColourAndScarcityBurns() {
        fun m(free: Float) = UsageBackdrop.mood(BackdropBlob(Tool.Claude, free = free, pace = 0f, fresh = true))
        val full = m(1f)
        val half = m(0.5f)
        val low = m(0.15f)
        val gone = m(0f)
        assertEquals(BackdropMood.Bloom, full.mood)
        assertEquals(BackdropMood.Bloom, half.mood)
        assertTrue(full.intensity > half.intensity)
        assertTrue(full.weight > half.weight)
        assertEquals(BackdropMood.Fire, low.mood)
        assertEquals(BackdropMood.Fire, gone.mood)
        assertTrue(gone.intensity > low.intensity)
        assertEquals(1f, gone.intensity, 0.001f)
        val stale = UsageBackdrop.mood(BackdropBlob(Tool.Claude, free = 1f, pace = 0f, fresh = false))
        assertTrue(stale.intensity < full.intensity)
    }

    @Test fun busyDomainFlowsMuchFasterWhileRestingDomainStillUndulates() {
        val rest = UsageBackdrop.mood(BackdropBlob(Tool.Codex, free = 0.5f, pace = 0f, fresh = true))
        val busy = UsageBackdrop.mood(BackdropBlob(Tool.Codex, free = 0.5f, pace = 1f, fresh = true))
        assertTrue(rest.speed > 0f)
        assertTrue(busy.speed > 3f * rest.speed)
    }

    @Test fun stocksCardBorderReflectsFireOrDominantTool() {
        val bloomBorder = UsageBackdrop.cardBorder(
            listOf(BackdropBlob(Tool.Codex, free = 0.9f, pace = 0f, fresh = true)),
            dark = true,
        )
        assertNotNull(bloomBorder)
        val fireBorder = UsageBackdrop.cardBorder(
            listOf(
                BackdropBlob(Tool.Codex, free = 0.9f, pace = 0f, fresh = true),
                BackdropBlob(Tool.Claude, free = 0.05f, pace = 0.5f, fresh = true),
            ),
            dark = true,
        )
        assertNotNull(fireBorder)
    }

    @Test fun exhaustedLimitSetsBottomOnFire() {
        val base = Color(0xFF101418)
        val blobs = listOf(BackdropBlob(Tool.Codex, free = 0f, pace = 0f, fresh = true))
        compose.setContent {
            Box(Modifier.size(200.dp).testTag("bd").usageBackdrop(blobs, base, dark = true, animate = false))
        }
        val px = compose.onNodeWithTag("bd").captureToImage().toPixelMap()
        var red = 0
        for (x in 0 until px.width step 4) {
            for (y in px.height * 3 / 4 until px.height step 4) {
                val c = px[x, y]
                if (c.red > c.green + 0.1f && c.red > c.blue + 0.1f) red++
            }
        }
        assertTrue("fire glows at the bottom ($red)", red > 50)
    }

    @Test fun bloomDomainTintsBackgroundInToolColour() {
        val base = Color(0xFF101418)
        val blobs = listOf(BackdropBlob(Tool.Codex, free = 1f, pace = 0f, fresh = true))
        compose.setContent {
            Box(Modifier.size(200.dp).testTag("bd").usageBackdrop(blobs, base, dark = true, animate = false))
        }
        val px = compose.onNodeWithTag("bd").captureToImage().toPixelMap()
        var green = 0
        for (x in 0 until px.width step 4) {
            for (y in 0 until px.height / 2 step 4) {
                val c = px[x, y]
                if (c.green > c.red + 0.05f && c.green > base.green + 0.05f) green++
            }
        }
        assertTrue("codex green glows from the top ($green)", green > 50)
    }

    @Test fun adjacentBloomAndFireDomainsBlendWithoutHardClipCliff() {
        val base = Color(0xFF101418)
        val blobs = listOf(
            BackdropBlob(Tool.Claude, free = 1f, pace = 0f, fresh = true),
            BackdropBlob(Tool.Codex, free = 0f, pace = 0f, fresh = true),
        )
        compose.setContent {
            Box(Modifier.size(240.dp).testTag("bd").usageBackdrop(blobs, base, dark = true, animate = false))
        }
        val px = compose.onNodeWithTag("bd").captureToImage().toPixelMap()
        val y = px.height / 6
        var maxStep = 0f
        for (x in 1 until px.width) {
            val prev = px[x - 1, y]
            val cur = px[x, y]
            val step = maxOf(abs(cur.red - prev.red), abs(cur.green - prev.green), abs(cur.blue - prev.blue))
            if (step > maxStep) maxStep = step
        }
        assertTrue("no razor-sharp clip step across top seam (maxStep=$maxStep)", maxStep < 0.22f)
    }

    @Test fun stillBackgroundRedrawsWhenReadingChanges() {
        val base = Color(0xFF101418)
        var blobs by mutableStateOf(listOf(BackdropBlob(Tool.Codex, free = 1f, pace = 0f, fresh = true)))
        compose.setContent {
            Box(Modifier.size(200.dp).testTag("bd").usageBackdrop(blobs, base, dark = true, animate = false))
        }
        fun greens(): Int {
            val px = compose.onNodeWithTag("bd").captureToImage().toPixelMap()
            var n = 0
            for (x in 0 until px.width step 4) {
                for (y in 0 until px.height step 4) {
                    if (px[x, y].green > base.green + 0.05f) n++
                }
            }
            return n
        }
        val before = greens()
        blobs = emptyList()
        compose.waitForIdle()
        assertTrue("the mass clears after readings disappear ($before -> ${greens()})", greens() < before / 4)
    }

    @Test fun withoutReadingsBackgroundStaysPlain() {
        val base = Color(0xFF101418)
        compose.setContent {
            Box(Modifier.size(120.dp).testTag("bd").usageBackdrop(emptyList(), base, dark = true, animate = false))
        }
        val px = compose.onNodeWithTag("bd").captureToImage().toPixelMap()
        val c = px[px.width / 2, px.height / 2]
        assertEquals(base.red, c.red, 0.01f)
        assertEquals(base.green, c.green, 0.01f)
    }
}
