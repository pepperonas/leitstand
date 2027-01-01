package io.celox.leitstand.ui.ledger

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.celox.leitstand.ui.theme.DarkSurfaceContainer
import io.celox.leitstand.ui.theme.LightSurfaceContainer
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerPaletteTest {
    private fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

    @Test fun everyColourStandsOutFromItsCard() {
        for ((p, card) in listOf(LedgerPalette.Dark to DarkSurfaceContainer, LedgerPalette.Light to LightSurfaceContainer))
            for (c in listOf(p.claude, p.codex, p.agy, p.added, p.removed)) assertTrue("$c on $card: ${contrast(c, card)}", contrast(c, card) >= 3f)
    }
}
