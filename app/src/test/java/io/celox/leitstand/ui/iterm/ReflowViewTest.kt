package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.Color
import io.celox.leitstand.iterm.Frame
import io.celox.leitstand.iterm.Run
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Mac's 209-column screen on a phone: wrapped, readable, at the bottom, no sideways panning. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h852dp-xhdpi")
class ReflowViewTest {
    @get:Rule val compose = createComposeRule()

    private val cols = 209
    private fun pad(s: String) = s + " ".repeat((cols - s.length).coerceAtLeast(0))

    /** A Claude Code screen as the helper sends it: rows padded to 209 columns, rules across. */
    private fun claudeFrame(): Frame {
        val rows = listOf(
            listOf(Run(pad("● Ich habe neu gezählt und den Bau neu gestartet; der zweite Lauf ging durch und das Release ist jetzt veröffentlicht."))),
            listOf(Run(pad(""))),
            listOf(Run("✻ ", fg = Color.Rgb(0xD97757)), Run(pad("Sautéed for 44m 13s · done 23:47"))),
            listOf(Run(pad(""))),
            listOf(Run("─".repeat(cols), fg = Color.Palette(8))),
            listOf(Run(pad("> "))),
            listOf(Run("─".repeat(cols), fg = Color.Palette(8))),
        ) + List(38) { listOf(Run(pad(""))) }
        return Frame("S1", cols, rows.size, cursorX = 2, cursorY = 5, lines = rows)
    }

    private fun show(frame: Frame, pulled: MutableList<Unit> = mutableListOf()) = compose.setContent {
        LeitstandTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ReflowView(frame, fontSp = 11f, onPullDown = { pulled += Unit }, onZoomed = {}, modifier = Modifier.fillMaxSize())
            }
        }
    }

    @Test fun everyLineFitsTheScreenAndTheTextIsWrapped() {
        show(claudeFrame())
        val view = compose.onNodeWithTag(MIRROR_REFLOW_TAG).fetchSemanticsNode().boundsInRoot
        var i = 0
        val widths = mutableListOf<Float>()
        while (true) {
            val nodes = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(reflowLineTag(i)), useUnmergedTree = true).fetchSemanticsNodes()
            if (nodes.isEmpty()) break
            widths += nodes.single().boundsInRoot.right
            i++
        }
        // The first sentence alone needs more than one line on a phone; the rules are one line each.
        assertTrue("$i lines", i in 7..12)
        widths.forEach { assertTrue("line ends at $it, view at ${view.right}", it <= view.right + 0.5f) }
        // Save a picture to look at (not compared).
        val img = compose.onNodeWithTag(MIRROR_REFLOW_TAG).captureToImage().asAndroidBitmap()
        System.getenv("LEITSTAND_REFLOW_PNG")?.let { path ->
            java.io.File(path).outputStream().use { img.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun aShortScreenSitsAtTheBottom() {
        show(claudeFrame())
        val view = compose.onNodeWithTag(MIRROR_REFLOW_TAG).fetchSemanticsNode().boundsInRoot
        val last = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(reflowLineTag(0)), useUnmergedTree = true)
            .fetchSemanticsNodes().single().boundsInRoot
        val prompt = (0 until 20).mapNotNull { i ->
            compose.onAllNodes(androidx.compose.ui.test.hasTestTag(reflowLineTag(i)), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
        }.last().boundsInRoot
        // The newest line touches the bottom; the oldest is far below the top (no gap under the text).
        assertEquals(view.bottom, prompt.bottom, 1f)
        assertTrue(last.top > view.top + view.height / 2)
    }

    @Test fun draggingDownAtTheTopOpensTheHistory() {
        val pulled = mutableListOf<Unit>()
        show(claudeFrame(), pulled)
        compose.onNodeWithTag(MIRROR_REFLOW_TAG).performTouchInput { swipeDown(durationMillis = 400) }
        compose.waitForIdle()
        assertEquals(1, pulled.size)
    }

    /** A path is opened by a tap on its line; a line further away does nothing (Android gives small targets some room). */
    @Test fun aTapOnALineWithAPathOpensIt() {
        val opened = mutableListOf<List<io.celox.leitstand.iterm.SessionRef>>()
        val rows = listOf("Bilder von allen Seiten liegen in /private/tmp/claude-501/s/2600/scratchpad/falke.", "a", "b", "c", "d", "Fertig.").map { listOf(Run(pad(it))) }
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                ReflowView(Frame("S1", cols, rows.size, 0, 0, rows), 11f, {}, {}, Modifier.fillMaxSize(), cwd = "/w", onOpen = { opened += it })
            }
        }
        val texts = (0 until 10).mapNotNull { i ->
            compose.onAllNodes(androidx.compose.ui.test.hasTestTag(reflowLineTag(i))).fetchSemanticsNodes().singleOrNull()
                ?.config?.get(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString("")
        }
        compose.onNodeWithTag(reflowLineTag(texts.indexOfFirst { it.startsWith("Fertig") })).performTouchInput { down(center); up() }
        assertTrue(opened.isEmpty())
        val linked = texts.indices.filter { "/private" in texts[it] || "falke" in texts[it] }
        // Wrapped to the phone, every piece opens the whole path.
        linked.forEach { compose.onNodeWithTag(reflowLineTag(it)).performTouchInput { down(center); up() } }
        assertTrue(linked.isNotEmpty())
        assertEquals(List(linked.size) { listOf("/private/tmp/claude-501/s/2600/scratchpad/falke") }, opened.map { it.single().targets })
    }
}
