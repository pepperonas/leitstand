package io.celox.leitstand.ui.iterm

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.Tool
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Renders each brand mark the way the app does (Compose's own path parser) and checks the painted
 * area spans the 24-unit canvas. 0.4.0–0.4.2 shipped a Codex mark whose compact SVG arc flags
 * (`0 00.107`) Compose misread: half the cloud was missing on the phone while browsers drew it fine.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolLogoRenderTest {
    @get:Rule val compose = createComposeRule()

    /** Share of the 24x24 canvas the mark paints, and whether a probe point inside it is painted. */
    private fun render(tool: Tool): Bitmap {
        compose.setContent {
            Box(Modifier.background(Color.Black).testTag("logo")) {
                Icon(toolStyle(tool).icon, null, Modifier.size(96.dp), tint = Color.White)
            }
        }
        return compose.onNodeWithTag("logo").captureToImage().asAndroidBitmap()
    }

    private fun Bitmap.painted(ux: Float, uy: Float): Boolean =
        (getPixel((ux / 24f * width).toInt(), (uy / 24f * height).toInt()) and 0xFF) > 128

    private fun Bitmap.coverage(): Float {
        var n = 0
        for (y in 0 until height) for (x in 0 until width) if ((getPixel(x, y) and 0xFF) > 128) n++
        return n.toFloat() / (width * height)
    }

    @Test fun codexMarkIsWhole() {
        val bmp = render(Tool.Codex)
        val cover = bmp.coverage()
        println("codex coverage $cover")
        // The cloud fills most of the canvas around the >_ cutout; each lobe is painted.
        assertTrue("coverage $cover", cover > 0.55f)
        listOf(12f to 2f, 21.5f to 10f, 17f to 20.5f, 6f to 20f, 2.5f to 12f, 4f to 5f).forEach { (x, y) ->
            assertTrue("lobe at $x,$y", bmp.painted(x, y))
        }
        // The cutout stays empty.
        assertTrue("prompt bar", !bmp.painted(15f, 15.6f))
    }

    @Test fun claudeMarkIsWhole() {
        val cover = render(Tool.Claude).coverage()
        println("claude coverage $cover")
        assertTrue("coverage $cover", cover > 0.2f)
    }
}
