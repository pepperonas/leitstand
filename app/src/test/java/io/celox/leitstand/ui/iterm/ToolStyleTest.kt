package io.celox.leitstand.ui.iterm

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.theme.DarkSurfaceContainer
import io.celox.leitstand.ui.theme.DarkSurfaceContainerLowest
import io.celox.leitstand.ui.theme.LightSurfaceContainer
import io.celox.leitstand.ui.theme.LightSurfaceContainerLowest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolStyleTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test fun everyToolHasItsOwnGlyph() {
        val icons = Tool.entries.map { toolStyle(it).icon }
        assertEquals(Tool.entries.size, icons.toSet().size)
        assertEquals(Tool.entries.size, icons.map { it.name }.toSet().size)
    }

    @Test fun vendorLogosParseToNonEmptyVectorPaths() {
        assertEquals("Leitstand.ClaudeLogo", toolStyle(Tool.Claude).icon.name)
        assertEquals("Leitstand.CodexLogo", toolStyle(Tool.Codex).icon.name)
        assertEquals("Leitstand.AntigravityLogo", toolStyle(Tool.Agy).icon.name)
        listOf(Tool.Claude, Tool.Codex, Tool.Agy).forEach { tool ->
            val path = toolStyle(tool).icon.root.first() as androidx.compose.ui.graphics.vector.VectorPath
            assertTrue("$tool vector path must have curves", path.pathData.size >= 6)
        }
    }

    @Test fun everyToolHasItsOwnColourInBothSchemes() {
        assertEquals(Tool.entries.size, Tool.entries.map { toolStyle(it).dark }.toSet().size)
        assertEquals(Tool.entries.size, Tool.entries.map { toolStyle(it).light }.toSet().size)
    }

    @Test fun colourStandsOutFromTheTabRowInBothSchemes() {
        Tool.entries.forEach { tool ->
            val s = toolStyle(tool)
            val dark = contrast(s.dark, DarkSurfaceContainer)
            val light = contrast(s.light, LightSurfaceContainer)
            assertTrue("$tool dark $dark", dark >= 3.0)
            assertTrue("$tool light $light", light >= 3.0)
        }
    }

    @Test fun claudeIsOrangeCodexGreenAgyBlue() {
        // Hue families as in the spec: the dominant channel names the colour.
        fun hue(c: Color) = when {
            c.red > c.green && c.red > c.blue -> "orange"
            c.green > c.red && c.green > c.blue -> "green"
            c.blue > c.red && c.blue > c.green -> "blue"
            else -> "neutral"
        }
        listOf(Tool.Claude to "orange", Tool.Codex to "green", Tool.Agy to "blue").forEach { (t, h) ->
            assertEquals("$t dark", h, hue(toolStyle(t).dark))
            assertEquals("$t light", h, hue(toolStyle(t).light))
        }
    }

    @Test fun textOnAToolButtonIsReadable() {
        // AgentLaunchSheet: the tool tone as container, surfaceContainerLowest as text (≥ 4.5:1).
        listOf(Tool.Claude, Tool.Codex, Tool.Agy).forEach { tool ->
            val s = toolStyle(tool)
            assertTrue("$tool dark", contrast(s.dark, DarkSurfaceContainerLowest) >= 4.5)
            assertTrue("$tool light", contrast(s.light, LightSurfaceContainerLowest) >= 4.5)
        }
    }
}
