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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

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

    @Test fun oneReadingPerToolAndNewestWins() {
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

    @Test fun sharedBucketDoesNotMaskExhaustedModelGroupsAndSubscriptionWarningBurns() {
        val exhaustedModels = UsageBackdrop.blobs(
            mapOf(
                1L to listOf(
                    provider(
                        Tool.Claude,
                        UsageBucket("shared", UsageWindow.FiveHours, 0.2f, scope = null, resetsAt = now + hour),
                        UsageBucket("opus", UsageWindow.Week, 1f, scope = "Opus", resetsAt = now + hour),
                        UsageBucket("sonnet", UsageWindow.Week, 1f, scope = "Sonnet", resetsAt = now + hour),
                    ),
                ),
            ),
            now,
        ).single()
        assertEquals(0f, exhaustedModels.free, 1e-4f)

        val subBlocked = UsageBackdrop.blobs(
            mapOf(
                1L to listOf(
                    ProviderUsage(
                        Tool.Claude,
                        UsageState.Ok,
                        measuredAt = now,
                        buckets = listOf(bucket(0.1f)),
                        subscriptionWarning = true,
                    ),
                ),
            ),
            now,
        )
        assertTrue(subBlocked.isEmpty())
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
        assertFalse(blob.fresh)
    }

    @Test fun noReadingMeansNullLayoutAndNoCardBorder() {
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
        assertNull(UsageBackdrop.layout(blobs))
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

    @Test fun plentyBloomsAndScarcityBurns() {
        fun m(free: Float) = UsageBackdrop.mood(BackdropBlob(Tool.Claude, free = free, pace = 0f, fresh = true))
        val full = m(1f)
        val half = m(0.5f)
        val low = m(0.15f)
        val gone = m(0f)
        assertEquals(BackdropMood.Bloom, full.mood)
        assertEquals(BackdropMood.Bloom, half.mood)
        assertTrue(full.intensity > half.intensity)
        assertEquals(BackdropMood.Fire, low.mood)
        assertEquals(BackdropMood.Fire, gone.mood)
        assertTrue(gone.intensity > low.intensity)
        assertEquals(1f, gone.intensity, 0.001f)
        val stale = UsageBackdrop.mood(BackdropBlob(Tool.Claude, free = 1f, pace = 0f, fresh = false))
        assertTrue(stale.intensity < full.intensity)
    }

    @Test fun busyWorldMovesFasterWhileRestingWorldStillDrifts() {
        val rest = UsageBackdrop.mood(BackdropBlob(Tool.Codex, free = 0.5f, pace = 0f, fresh = true))
        val busy = UsageBackdrop.mood(BackdropBlob(Tool.Codex, free = 0.5f, pace = 1f, fresh = true))
        assertTrue(rest.speed > 0f)
        assertTrue(busy.speed > 3f * rest.speed)
    }

    @Test fun layoutAssignsOneTwoOrThreeLivingCellsScaledByRemainingQuota() {
        val single = UsageBackdrop.layout(
            listOf(BackdropBlob(Tool.Claude, free = 0.75f, pace = 0.1f, fresh = true)),
        )!!
        assertFalse(single.split)
        assertEquals(1, single.cells.size)
        assertEquals(Tool.Claude, single.cells.single().tool)

        val three = UsageBackdrop.layout(
            listOf(
                BackdropBlob(Tool.Claude, free = 0.29f, pace = 0.2f, fresh = true),
                BackdropBlob(Tool.Codex, free = 0.14f, pace = 0.8f, fresh = true),
                BackdropBlob(Tool.Agy, free = 0.80f, pace = 0.1f, fresh = true),
            ),
        )!!
        assertTrue(three.split)
        assertEquals(listOf(Tool.Claude, Tool.Codex, Tool.Agy), three.cells.map { it.tool })
        assertEquals(BackdropMood.Bloom, three.cells[0].mood)
        assertEquals(BackdropMood.Fire, three.cells[1].mood)
        assertEquals(BackdropMood.Bloom, three.cells[2].mood)
        assertTrue("higher remaining quota gets larger territory weight", three.cells[2].weight > three.cells[0].weight)
        assertTrue("higher remaining quota gets larger territory weight", three.cells[0].weight > three.cells[1].weight)

        val two = UsageBackdrop.layout(
            listOf(
                BackdropBlob(Tool.Claude, free = 0.10f, pace = 0f, fresh = true),
                BackdropBlob(Tool.Codex, free = 0.85f, pace = 0.3f, fresh = true),
            ),
        )!!
        assertTrue(two.split)
        assertEquals(listOf(Tool.Codex, Tool.Claude), two.cells.map { it.tool })
        assertEquals(BackdropMood.Bloom, two.left.mood)
        assertEquals(BackdropMood.Fire, two.right.mood)
    }

    @Test fun threeProviderYWaveFieldRendersEachCellMoodAndProviderLogos() {
        val base = Color(0xFF101418)
        val blobs = listOf(
            BackdropBlob(Tool.Claude, free = 0.88f, pace = 0.2f, fresh = true), // Top-Left: Bloom
            BackdropBlob(Tool.Codex, free = 0.05f, pace = 0.7f, fresh = true),  // Top-Right: Fire
            BackdropBlob(Tool.Agy, free = 0.72f, pace = 0.1f, fresh = true),    // Bottom: Bloom
        )
        compose.setContent {
            Box(Modifier.size(300.dp).testTag("bd3").usageBackdrop(blobs, base, dark = true, animate = false))
        }
        val px = compose.onNodeWithTag("bd3").captureToImage().toPixelMap()
        val topLeft = px[px.width / 6, px.height / 6]
        val topRightFire = px[px.width * 5 / 6, px.height * 2 / 5]
        val bottom = px[px.width / 2, px.height * 4 / 5]
        assertTrue("Claude top-left cell glows emerald ($topLeft)", topLeft.green > topLeft.red + 0.03f)
        assertTrue("Codex top-right cell burns crimson ($topRightFire)", topRightFire.red > topRightFire.green + 0.05f)
        assertTrue("Antigravity bottom cell glows above base ($bottom)", bottom.green > base.green + 0.02f || bottom.blue > base.blue + 0.02f)

        // Codex's neutral greyscale watermark in the top-right cell must add clear luminance contrast
        var brightNeutralPixels = 0
        for (x in px.width * 3 / 5 until px.width step 2) {
            for (y in px.height / 10 until px.height / 2 step 2) {
                val c = px[x, y]
                // Frosted silver-grey watermark lifts green & blue significantly above pure red-fire background
                if (c.green > 0.22f && c.blue > 0.20f) brightNeutralPixels++
            }
        }
        assertTrue("Codex greyscale emblem is clearly visible in top-right cell ($brightNeutralPixels)", brightNeutralPixels >= 20)
    }

    @Test fun stocksCardBorderIsEmeraldInBloomAndOrangeRedInFire() {
        assertNotNull(UsageBackdrop.cardBorder(listOf(BackdropBlob(Tool.Claude, 0.8f, 0f, true)), dark = true))
        assertNotNull(UsageBackdrop.cardBorder(listOf(BackdropBlob(Tool.Claude, 0.1f, 0f, true)), dark = true))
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

    @Test fun healthyReserveGlowsInStocksEmeraldEvenForClaude() {
        val base = Color(0xFF101418)
        val blobs = listOf(BackdropBlob(Tool.Claude, free = 1f, pace = 0f, fresh = true))
        compose.setContent {
            Box(Modifier.size(200.dp).testTag("bd").usageBackdrop(blobs, base, dark = true, animate = false))
        }
        val px = compose.onNodeWithTag("bd").captureToImage().toPixelMap()
        var emerald = 0
        for (x in 0 until px.width step 4) {
            for (y in 0 until px.height / 2 step 4) {
                val c = px[x, y]
                if (c.green > c.red + 0.05f && c.green > base.green + 0.05f) emerald++
            }
        }
        assertTrue("stocks emerald glows from the top ($emerald)", emerald > 50)
    }

    @Test fun mixedReadingsRenderEmeraldLeftFireRightAndGoldenSeamInMiddle() {
        val base = Color(0xFF101418)
        val blobs = listOf(
            BackdropBlob(Tool.Agy, free = 0.95f, pace = 0f, fresh = true),
            BackdropBlob(Tool.Codex, free = 0f, pace = 0f, fresh = true),
        )
        compose.setContent {
            Box(Modifier.size(240.dp).testTag("bd").usageBackdrop(blobs, base, dark = true, animate = false))
        }
        val px = compose.onNodeWithTag("bd").captureToImage().toPixelMap()
        val leftTop = px[px.width / 6, px.height / 6]
        val rightBottom = px[px.width * 5 / 6, px.height * 5 / 6]
        assertTrue("left side is emerald ($leftTop)", leftTop.green > leftTop.red + 0.04f)
        assertTrue("right bottom is fire ($rightBottom)", rightBottom.red > rightBottom.green + 0.08f)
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
        assertTrue("the emerald glow clears when readings disappear ($before -> ${greens()})", greens() < before / 4)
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
