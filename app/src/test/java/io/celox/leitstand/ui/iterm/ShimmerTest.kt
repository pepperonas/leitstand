package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xhdpi")
class ShimmerTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun theBandStartsBeforeTheWordAndEndsBehindIt() {
        val width = 200f
        val half = 40f
        // Fully left of the word at the start, fully right of it at the end: no tint at either end.
        assertEquals(-half, shimmerBandCentre(0f, width, half), 0.001f)
        assertEquals(width + half, shimmerBandCentre(1f, width, half), 0.001f)
        assertEquals(width / 2, shimmerBandCentre(0.5f, width, half), 0.001f)
    }

    @Test
    fun aPassSweepsThenRestsOffTheWord() {
        // The sweep takes the first part of the cycle, then the word stays plain for a moment.
        assertEquals(0f, shimmerProgress(0f), 0.001f)
        assertTrue(shimmerProgress(0.35f) in 0.3f..0.7f)
        assertEquals(1f, shimmerProgress(SHIMMER_SWEEP_SHARE), 0.001f)
        assertEquals(1f, shimmerProgress(0.95f), 0.001f)
        // Eased: slow at the edges, faster in the middle.
        val edge = shimmerProgress(0.05f) - shimmerProgress(0f)
        val middle = shimmerProgress(SHIMMER_SWEEP_SHARE / 2 + 0.025f) - shimmerProgress(SHIMMER_SWEEP_SHARE / 2 - 0.025f)
        assertTrue(middle > edge)
    }

    /** The cause of the jitter: the word was laid out again on every frame. Now once. */
    @Test
    fun theWordIsLaidOutOnceWhileTheBandMoves() {
        var layouts = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShimmerText("läuft…", Color(0xFFB0BEC5), TextStyle(fontSize = 14.sp), onLayout = { layouts++ })
        }
        compose.mainClock.advanceTimeBy(100)
        val first = layouts
        repeat(40) { compose.mainClock.advanceTimeBy(50) }
        assertEquals(first, layouts)
    }

    @Test
    fun theBandBrightensTheLettersItPasses() {
        val base = Color(0xFF607D8B)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.background(Color.Black).testTag("s")) {
                ShimmerText("läuft…", base, TextStyle(fontSize = 28.sp))
            }
        }
        fun brightest(): Float {
            val map = compose.onNodeWithTag("s").captureToImage().toPixelMap()
            var best = 0f
            for (x in 0 until map.width) for (y in 0 until map.height) {
                val c = map[x, y]
                best = maxOf(best, c.red + c.green + c.blue)
            }
            return best
        }
        // Mid sweep: some letter is lit beyond its own colour.
        compose.mainClock.advanceTimeBy((SHIMMER_CYCLE_MS * SHIMMER_SWEEP_SHARE / 2).toLong())
        val lit = brightest()
        // Resting off the word: plain colour again.
        compose.mainClock.advanceTimeBy((SHIMMER_CYCLE_MS * (1 - SHIMMER_SWEEP_SHARE / 2) - 50).toLong())
        val plain = brightest()
        assertTrue("lit $lit vs plain $plain", lit > plain + 0.3f)
        assertEquals(base.red + base.green + base.blue, plain, 0.05f)
    }

    @Test
    fun badgeWordsWithoutDescendersAreShiftedDown() {
        assertTrue(hasDescender("fertig"))
        assertTrue(!hasDescender("läuft…"))
        assertTrue(!hasDescender("wartet"))
        assertTrue(!hasDescender("done"))
    }
}
