package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class QuickKeysTest {
    @get:Rule val compose = createComposeRule()
    private val digits = (1..9).map { it.toString() }

    /** Numbered menus ("1: Learn more  2: …") are answered with one tap on the digit. */
    @Test fun choiceRowOffersTheDigitsOneToNine() {
        val row = choiceKeys().map { (label, code) -> label to encoded(code) }
        digits.forEach { d -> assertEquals(d, row.single { it.first == d }.second) }
    }

    @Test fun keyPanelOffersEveryDigit() {
        val panel = (panelTop + panelBottom).flatten().flatten().map { (label, code) -> label to encoded(code) }
        (digits + "0").forEach { d -> assertEquals(d, panel.single { it.first == d }.second) }
    }

    /** Sorting must not lose or double a key. */
    @Test fun keyPanelKeepsEveryKeyOnce() {
        val labels = (panelTop + panelBottom).flatten().flatten().map { it.first }
        val expected = (0..9).map { "$it" } + ('A'..'Z').map { "$it" } + (1..12).map { "F$it" } +
            listOf("←", "↑", "↓", "→", "Enter", "Esc", "Tab", "⌫", "Del", "Home", "End", "PgUp", "PgDn")
        assertEquals(expected.sorted(), labels.sorted())
    }

    /** Most used on top; the arrows form a real cross; the modifiers sit right above the letters. */
    @Test @Config(qualifiers = "w360dp-h900dp")
    fun keyPanelIsSortedByUse() {
        compose.setContent { LeitstandTheme(darkTheme = true) { Column(Modifier.verticalScroll(rememberScrollState())) { KeyPanel(true) {} } } }
        fun at(label: String) = compose.onNode(hasText(label) and hasClickAction()).getUnclippedBoundsInRoot()
        val order = listOf("Enter", "1", "6", "↑", "↓", "Ctrl", "A", "F1").map { at(it).top }
        assertEquals(order.sorted(), order)
        assertEquals(order.size, order.toSet().size)
        assertEquals(at("↑").left, at("↓").left)
        assertEquals(at("←").top, at("↓").top)
        assertEquals("the short last row keeps the columns", at("B").left, at("Z").left)
        assertEquals(at("→").top, at("↓").top)
        assertTrue(at("←").right <= at("↓").left && at("↓").right <= at("→").left)
        listOf("Enter", "1", "↑", "Z", "F12").forEach {
            assertTrue("$it is wide enough to hit", at(it).width >= 48.dp && at(it).height >= 40.dp)
            assertTrue("$it stays on screen", at(it).right <= 360.dp)
        }
    }

    @Test fun modifierAppliesToOneKeyOnly() {
        val sent = mutableListOf<String>()
        compose.setContent { LeitstandTheme(darkTheme = true) { Column(Modifier.verticalScroll(rememberScrollState())) { KeyPanel(true) { sent += it } } } }
        fun tap(label: String) = compose.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
        tap("Ctrl"); tap("C"); tap("C")
        tap("⇧ Shift"); tap("Tab")
        assertEquals(listOf("\u0003", "c", "\u001b[Z"), sent)
    }
}
