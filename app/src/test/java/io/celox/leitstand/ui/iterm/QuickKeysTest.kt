package io.celox.leitstand.ui.iterm

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QuickKeysTest {
    private val digits = (1..9).map { it.toString() }

    /** Numbered menus ("1: Learn more  2: …") are answered with one tap on the digit. */
    @Test fun choiceRowOffersTheDigitsOneToNine() {
        val row = choiceKeys().map { (label, code) -> label to encoded(code) }
        digits.forEach { d -> assertEquals(d, row.single { it.first == d }.second) }
    }

    @Test fun keyPanelOffersEveryDigit() {
        val panel = panelKeys().map { (label, code) -> label to encoded(code) }
        (digits + "0").forEach { d -> assertEquals(d, panel.single { it.first == d }.second) }
    }
}
