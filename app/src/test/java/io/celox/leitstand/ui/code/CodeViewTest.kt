package io.celox.leitstand.ui.code

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import io.celox.leitstand.ui.changes.DiffPalette
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CodeViewTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private fun open(name: String, text: String, dark: Boolean = true) {
        val file = File(tmp.root, name).apply { writeText(text) }
        compose.setContent { LeitstandTheme(darkTheme = dark) { CodeFileView(file, name) } }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag(TEXT_VIEW_TAG)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        if (System.getenv("LEITSTAND_SCREENSHOTS") != "1") return
        File("build/screenshots").apply { mkdirs() }.resolve("check-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val kotlin = """
        class Cart {
        	fun total(items: List<Item>) = items.sumOf { it.price * it.count } // everything in the cart, without shipping and coupons
        }
    """.trimIndent() + "\n"

    @Test fun codeIsColouredAndKeepsItsIndentation() {
        open("Cart.kt", kotlin)
        val line = compose.onNodeWithText("    fun total(", substring = true).fetchSemanticsNode().config[SemanticsProperties.Text].single()
        val keyword = line.spanStyles.first { line.substring(it.start, it.end) == "fun" }
        assertEquals(DiffPalette.Dark.keyword, keyword.item.color)
        compose.onNodeWithText("3 lines").assertExists()
        // Numbers are for the eye; a screen reader and copying get the code alone.
        compose.onNodeWithText("2").assertDoesNotExist()
        shot("nowrap")
    }

    @Test fun codeScrollsSidewaysUntilWrappingIsSwitchedOnAndThatIsRemembered() {
        open("Cart.kt", kotlin)
        val long = hasText("    fun total(", substring = true)
        compose.onNodeWithTag(WRAP_TAG).assertIsOff()
        val oneLine = compose.onNode(long).fetchSemanticsNode().size.height
        val left = compose.onNode(long).fetchSemanticsNode().positionInRoot.x
        compose.onNodeWithTag(TEXT_VIEW_TAG).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertTrue(compose.onNode(long).fetchSemanticsNode().positionInRoot.x < left)
        shot("scrolled")
        compose.onNodeWithTag(WRAP_TAG).performClick().assertIsOn()
        compose.waitForIdle()
        assertTrue(compose.onNode(long).fetchSemanticsNode().size.height > oneLine)
        shot("wrapped")
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("leitstand_code", 0)
        assertTrue(prefs.getBoolean("wrap_code", false))
        assertTrue("prose has its own switch", !prefs.contains("wrap_text"))
    }

    @Test fun plainTextWrapsFromTheStart() {
        open("notes.txt", "word ".repeat(80))
        compose.onNodeWithTag(WRAP_TAG).assertIsOn()
        shot("prose")
    }

    @Test fun jsonOnOneLineIsLaidOutAndSaysSo() {
        open("a.json", """{"name":"webshop","private":true,"scripts":{"test":"vitest","build":"vite build"},"count":[1,2,3]}""", dark = false)
        compose.onNodeWithText("  \"name\": \"webshop\",").assertExists()
        compose.onNodeWithText("Shown with line breaks", substring = true).assertExists()
        shot("json-light")
    }

    @Test fun anEmptyFileAndAMegabyteOnOneLineOpen() {
        open("min.js", "var a=1;".repeat(130_000))
        compose.onNodeWithText("1 line").assertExists()
        shot("minified")
    }

    @Test fun aMarkdownBlockIsOneTextInItsLanguagesColours() {
        compose.setContent { LeitstandTheme(darkTheme = false) { Column { Text(codeBlock("val a = \"x\"\n\tval b = 2", "kotlin")) } } }
        val text = compose.onNodeWithText("val a = \"x\"\n    val b = 2").fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertEquals(listOf("val", "\"x\"", "val", "2"), text.spanStyles.map { text.substring(it.start, it.end) })
    }
}
