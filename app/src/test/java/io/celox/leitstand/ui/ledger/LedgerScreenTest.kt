package io.celox.leitstand.ui.ledger

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import io.celox.leitstand.ledger.DayUse
import io.celox.leitstand.ledger.LedgerState
import io.celox.leitstand.ledger.Machine
import io.celox.leitstand.ledger.Period
import io.celox.leitstand.ui.theme.LeitstandTheme
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "de-w411dp-h891dp-xhdpi")
class LedgerScreenTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.parse("2026-12-30")

    private fun days(n: Int) = sampleLedger(today, n)

    private fun show(days: List<DayUse>?, dark: Boolean = true, states: Map<Long, LedgerState> = emptyMap()) {
        compose.setContent {
            LeitstandTheme(darkTheme = dark) {
                LedgerContent(days, listOf(Machine("m", "MacBook"), Machine("w", "Werkstatt")), states, mapOf(1L to "MacBook", 2L to "Werkstatt"), today, {}, {}, Dispatchers.Unconfined)
            }
        }
        if (days != null) compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(LEDGER_LIST_TAG)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun reach(tag: String) = compose.onNodeWithTag(LEDGER_LIST_TAG).performScrollToNode(hasTestTag(tag))
    private fun reach(text: String, x: Unit) = compose.onNodeWithTag(LEDGER_LIST_TAG).performScrollToNode(hasText(text))
    private fun total() = compose.onNodeWithTag(LEDGER_TOTAL_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        if (System.getenv("LEITSTAND_SCREENSHOTS") != "1") return
        File("build/screenshots").apply { mkdirs() }.resolve("check-ledger-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shots(name: String) {
        shot("$name-1")
        reach(LEDGER_LINES_CHART_TAG); shot("$name-2")
        reach("Projekte", Unit); shot("$name-3")
    }

    @Test fun aMonthInTheDark() { show(days(200)); shots("dark") }

    @Test @Config(qualifiers = "en-w411dp-h891dp-xhdpi") fun aMonthInTheLight() {
        show(days(200), dark = false)
        shot("light-1"); reach(LEDGER_LINES_CHART_TAG); shot("light-2")
        compose.onNodeWithTag(LEDGER_LIST_TAG).performScrollToNode(hasText("Projects")); shot("light-3")
    }

    private fun pickPeriod(period: Period) {
        compose.onNodeWithTag(LEDGER_PERIOD_BUTTON_TAG).performClick()
        compose.onNodeWithTag(ledgerPeriodOptionTag(period)).performClick()
        compose.waitForIdle()
    }

    @Test fun periodDropdownSwitchesFromOneDayUpToOneYear() {
        show(days(400))
        val month = total()
        pickPeriod(Period.Day); compose.waitUntil(5_000) { total() != month }; shot("day")
        compose.onNodeWithText("gestern", substring = true).assertExists()
        val day = total()
        pickPeriod(Period.HalfYear); compose.waitUntil(5_000) { total() != day }; shot("half-year")
        val halfYear = total()
        pickPeriod(Period.Year); compose.waitUntil(5_000) { total() != halfYear }; shot("year")
        val year = total()
        pickPeriod(Period.Quarter); compose.waitUntil(5_000) { total() != year }; shot("quarter")
    }

    @Test fun linesAreBrokenDownByProviderAndFilterOnTap() {
        show(days(60))
        reach(ledgerLinesToolTag("agy"))
        val claudeCd = compose.onNodeWithTag(ledgerLinesToolTag("claude")).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        val codexCd = compose.onNodeWithTag(ledgerLinesToolTag("codex")).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        val agyCd = compose.onNodeWithTag(ledgerLinesToolTag("agy")).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue(claudeCd, claudeCd.contains("Claude Code") && claudeCd.contains("neu") && claudeCd.contains("geändert") && claudeCd.contains("gelöscht"))
        assertTrue(codexCd, codexCd.contains("Codex") && codexCd.contains("neu") && codexCd.contains("geändert") && codexCd.contains("gelöscht"))
        assertTrue(agyCd, agyCd.contains("Antigravity") && agyCd.contains("nicht erfasst"))
        shot("lines-providers")
        compose.onNodeWithTag(ledgerLinesToolTag("codex")).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ledgerLinesToolTag("claude")).assertDoesNotExist()
    }

    @Test fun oneDayOnly() { show(days(1)); shot("one") }

    @Test fun aTappedBarShowsItsNumbersAndASecondTapLetsGo() {
        show(days(60))
        reach(LEDGER_COST_CHART_TAG)
        val chart = compose.onNodeWithTag(LEDGER_COST_CHART_TAG)
        compose.onNodeWithText("Balken antippen für die Zahlen").assertExists()
        chart.performTouchInput { click(androidx.compose.ui.geometry.Offset(width - 4f, height / 2f)) }
        compose.onNodeWithText("Mi., 30. Dez. · ", substring = true).assertExists()
        shot("tapped")
        chart.performTouchInput { click(androidx.compose.ui.geometry.Offset(width - 4f, height / 2f)) }
        compose.onNodeWithText("Balken antippen für die Zahlen").assertExists()
    }

    @Test fun aScreenReaderStepsThroughTheBars() {
        show(days(60))
        reach(LEDGER_COST_CHART_TAG)
        fun node() = compose.onNodeWithTag(LEDGER_COST_CHART_TAG).fetchSemanticsNode().config
        compose.runOnUiThread { node()[SemanticsActions.CustomActions].first().action() }
        compose.waitForIdle()
        assertTrue(node()[SemanticsProperties.StateDescription], node()[SemanticsProperties.StateDescription].startsWith("Mi., 30. Dez."))
        compose.runOnUiThread { node()[SemanticsActions.CustomActions].first().action() }
        compose.waitForIdle()
        assertTrue(node()[SemanticsProperties.StateDescription].startsWith("Di., 29. Dez."))
    }

    @Test fun tappingAProviderShowsOnlyIt() {
        show(days(60))
        val all = total()
        reach(ledgerToolTag("agy"))
        compose.onNodeWithTag(ledgerToolTag("agy")).performClick()
        compose.onNodeWithTag(LEDGER_LIST_TAG).performScrollToNode(hasTestTag(LEDGER_TOTAL_TAG))
        compose.waitUntil(5_000) { total() != all }
        // Not zero lines: nobody wrote them down.
        compose.onNodeWithTag(LEDGER_LIST_TAG).performScrollToNode(hasText("Für Antigravity sind hier keine Codezeilen erfasst."))
        compose.onNodeWithTag(LEDGER_LINES_CHART_TAG).assertDoesNotExist()
        shot("agy")
    }

    private fun folds() = LedgerFolds(androidx.test.core.app.ApplicationProvider.getApplicationContext())
    private fun tapTitle(s: LedgerSection) { reach(ledgerSectionTag(s)); compose.onNodeWithTag(ledgerSectionTag(s)).performClick(); compose.waitForIdle() }

    @Test fun everyCardIsOpenAtFirst() {
        assertEquals(emptySet<LedgerSection>(), folds().folded)
        show(days(60))
        reach(LEDGER_COST_CHART_TAG); reach(ledgerToolTag("agy")); reach(LEDGER_LINES_CHART_TAG)
        LedgerSection.entries.forEach {
            reach(ledgerSectionTag(it))
            assertEquals("Aufgeklappt", compose.onNodeWithTag(ledgerSectionTag(it)).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        }
    }

    @Test fun aTapOnATitleFoldsOnlyThatCardAndIsKept() {
        show(days(60))
        tapTitle(LedgerSection.Tools)
        compose.onNodeWithTag(ledgerToolTag("agy")).assertDoesNotExist()
        reach(LEDGER_LINES_CHART_TAG)
        assertEquals(setOf(LedgerSection.Tools), folds().folded)
        tapTitle(LedgerSection.Tools)
        reach(ledgerToolTag("agy"))
        assertEquals(emptySet<LedgerSection>(), folds().folded)
    }

    @Test fun whatWasFoldedIsStillFoldedTheNextTime() {
        LedgerSection.entries.forEach { folds().toggle(it) }
        show(days(60))
        LedgerSection.entries.forEach {
            reach(ledgerSectionTag(it))
            assertEquals("Eingeklappt", compose.onNodeWithTag(ledgerSectionTag(it)).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        }
        compose.onNodeWithTag(LEDGER_COST_CHART_TAG).assertDoesNotExist()
        compose.onNodeWithTag(LEDGER_LINES_CHART_TAG).assertDoesNotExist()
        shot("folded")
    }

    @Test fun nothingYetAndTheFirstCount() {
        show(emptyList(), states = mapOf(1L to LedgerState.Reading(40), 2L to LedgerState.HelperTooOld))
        compose.onNodeWithText("MacBook zählt gerade seine Protokolle: 40", substring = true).assertExists()
        compose.onNodeWithText("Werkstatt braucht dafür den aktuellen Hilfsdienst.", substring = true).assertExists()
        compose.onNodeWithText("Noch nichts gezählt.", substring = true).assertExists()
        shot("empty")
    }

    @Test fun whatHasNoPriceIsSaid() {
        show(days(60))
        compose.onNodeWithTag(LEDGER_LIST_TAG).performScrollToNode(hasText("kein Preis veröffentlicht", substring = true))
        compose.onNodeWithText("kein Preis veröffentlicht: gpt-reserve", substring = true).assertExists()
    }

    @Test fun numbersAreWrittenTheWayThePhoneDoes() {
        val de = java.util.Locale.GERMANY
        val en = java.util.Locale.US
        fun String.plain() = replace('\u00a0', ' ').replace('\u202f', ' ')
        assertEquals(listOf("9.999", "24,2 Mrd."), listOf(9_999L, 24_200_000_000L).map { LedgerFormat.count(it, de).plain() })
        assertEquals("24.2B", LedgerFormat.count(24_200_000_000L, en))
        assertEquals(listOf("0,00 $", "<0,01 $", "12,30 $", "1.234 $"), listOf(0.0, 0.0004, 12.3, 1234.4).map { LedgerFormat.money(it, de).plain() })
        assertEquals("$1,234", LedgerFormat.money(1234.4, en))
        assertEquals(listOf(1.0, 2.0, 40.0, 300.0, 500.0, 1000.0, 0.02), listOf(0.0, 1.3, 31.0, 240.0, 401.0, 999.0, 0.013).map { LedgerFormat.niceTop(it) }.map { Math.round(it * 1e6) / 1e6 })
        assertEquals("<1 %", LedgerFormat.share(1.0, 1000.0, de).plain())
        assertEquals("Dezember 2026", LedgerFormat.span(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-31"), de))
    }
}
