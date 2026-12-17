package io.celox.leitstand.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Spacing in the About card: chip rows do not touch, the licences button lines up with the text. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "en")
class AboutSectionLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun show() = compose.setContent {
        LeitstandTheme(darkTheme = true) {
            // Narrow, like a phone card: the five chips wrap onto three rows.
            Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { AboutSection(onOpenFailed = {}) }
        }
    }

    @Test fun chipRowsHaveAGap() {
        show()
        val first = compose.onNodeWithText("Source code", useUnmergedTree = true).fetchSemanticsNode()
        val chips = listOf("Changelog", "MIT License", "celox.io").map {
            compose.onNodeWithText(it, substring = false, useUnmergedTree = true).fetchSemanticsNode()
        }
        // The chip boxes (the clickable parents) of two rows must be apart, not touching.
        val boxes = (listOf(first) + chips).map { generateSequence(it) { n -> n.parent }.first { n ->
            n.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        }.boundsInRoot }
        val rows = boxes.map { it.top }.distinct().sorted()
        assertTrue("chips wrap onto several rows", rows.size >= 2)
        val upper = boxes.filter { it.top == rows[0] }.maxOf { it.bottom }
        val gapPx = rows[1] - upper
        val density = compose.density.density
        // Chips in their 48 dp touch areas: visible air between the rows, but not a gap like a new block.
        val gapDp = gapPx / density
        assertTrue("gap between chip rows is $gapDp dp", gapDp in 8f..16f)
    }

    @Test fun licencesButtonLinesUpWithTheText() {
        show()
        val text = compose.onNodeWithText("Free software", substring = true).fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithText("Open-source licences", substring = true, useUnmergedTree = true)
            .fetchSemanticsNode()
        val label = button.boundsInRoot
        // The icon (18 dp) and its gap (8 dp) sit before the label; nothing else may indent it, so
        // the icon starts where the text column starts.
        val indentDp = (label.left - text.left) / compose.density.density
        assertEquals(18f + 8f, indentDp, 1f)
    }
}
