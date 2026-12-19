package io.celox.leitstand.ui.iterm

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** iTerm2's tab colour: shown as the row's frame, chosen from the long-press menu. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabColorTest {
    @get:Rule val compose = createComposeRule()

    private fun tab(color: Int?) = ItermTab("S1", 0, 0, "Build", "/Users/m/p", Tool.Claude, Status.Done, 80, 24, color)

    private fun section(t: ItermTab, picked: MutableList<Int?>) = compose.setContent {
        LeitstandTheme(darkTheme = true) {
            ItermTabsSection(BridgeState.Ready(listOf(t)), host = "mac", onOpenTab = {}, onRetry = {},
                onColorTab = { _, c -> picked += c })
        }
    }

    /** The pixel at the row's left edge, half way down: where the frame is drawn (2 dp wide). */
    private fun edge(): Int {
        val img = compose.onNodeWithTag(itermTabTag("S1")).captureToImage().toPixelMap()
        val c = img[0, img.height / 2]
        return ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()
    }

    @Test fun theFrameHasTheTabColour() {
        section(tab(0xFB6B62), mutableListOf())
        val c = edge()
        val r = c shr 16 and 0xFF; val g = c shr 8 and 0xFF; val b = c and 0xFF
        assertTrue("frame pixel #%06x".format(c), r > 200 && g < 110 && b < 110)
    }

    @Test fun theMenuSetsAndClearsTheColour() {
        val picked = mutableListOf<Int?>()
        section(tab(0x5FA3F8), picked)
        compose.onNodeWithTag(itermTabTag("S1")).performTouchInput { longClick() }
        compose.onNodeWithTag(TAB_MENU_COLOR_TAG).performClick()
        compose.onNodeWithTag(tabColorSwatchTag(0x5FA3F8)).assertIsSelected()
        compose.onNodeWithTag(tabColorSwatchTag(0xB5D749)).performClick()
        compose.onNodeWithTag(itermTabTag("S1")).performTouchInput { longClick() }
        compose.onNodeWithTag(TAB_MENU_COLOR_TAG).performClick()
        compose.onNodeWithTag(TAB_COLOR_NONE_TAG).performClick()
        assertEquals(listOf<Int?>(0xB5D749, null), picked)
    }

    /** The same seven colours as iTerm2's Tab Color menu, in its order. */
    @Test fun thePaletteIsITerm2s() {
        assertEquals(listOf(0xFB6B62, 0xF6AC47, 0xF0DC4F, 0xB5D749, 0x5FA3F8, 0xC18ED9, 0x787878), TAB_COLORS)
    }

    /**
     * iTerm2 hands its preset back converted to the display's colour space (orange #F6AC47 arrives
     * as #EBAF5A): it is that preset, ticked, and no extra swatch appears.
     */
    @Test fun aPresetSetOnTheMacIsRecognised() {
        section(tab(0xEBAF5A), mutableListOf())
        compose.onNodeWithTag(itermTabTag("S1")).performTouchInput { longClick() }
        compose.onNodeWithTag(TAB_MENU_COLOR_TAG).performClick()
        compose.onNodeWithTag(tabColorSwatchTag(0xF6AC47)).assertIsSelected()
        compose.onNodeWithTag(tabColorSwatchTag(0xEBAF5A)).assertDoesNotExist()
    }

    /** A colour set on the Mac that is not in the palette still shows, ticked. */
    @Test fun aColourFromTheMacIsOffered() {
        section(tab(0x12A594), mutableListOf())
        compose.onNodeWithTag(itermTabTag("S1")).performTouchInput { longClick() }
        compose.onNodeWithTag(TAB_MENU_COLOR_TAG).performClick()
        compose.onNodeWithTag(tabColorSwatchTag(0x12A594)).assertIsSelected()
    }
}
