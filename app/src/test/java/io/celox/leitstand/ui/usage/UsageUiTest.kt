package io.celox.leitstand.ui.usage

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.UsagePoint
import io.celox.leitstand.iterm.UsageState
import io.celox.leitstand.iterm.UsageWindow
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** The host card strip and the sheet with every limit. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsageUiTest {
    @get:Rule val compose = createComposeRule()

    private val now = 1_800_000_000_000L
    private val min = 60_000L

    private fun codex(five: Float, week: Float) = ProviderUsage(Tool.Codex, UsageState.Ok, now - 2 * min, buckets = listOf(
        UsageBucket("primary", UsageWindow.FiveHours, five, resetsAt = now + 90 * min),
        UsageBucket("secondary", UsageWindow.Week, week, resetsAt = now + 3 * 24 * 60 * min),
    ), plan = "plus")

    private val claudeLogin = ProviderUsage(Tool.Claude, UsageState.LoginNeeded)

    private fun strip(list: List<ProviderUsage>, onOpen: () -> Unit = {}) = compose.setContent {
        LeitstandTheme(darkTheme = true) { UsageStrip(list, onOpen, now = now) }
    }

    @Test fun exhaustedWindowIncludesTimeLeftAndClock() {
        val p = codex(1f, .4f)
        val expected = UsageFormat.duration(90 * min, short = true)
        compose.setContent { LeitstandTheme { UsageSheetContent(listOf(p), "mac", now) } }
        compose.onNodeWithText("Available again in $expected · ", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test fun codexOwnErrorStandsInTheSheetWithAWayToItsUsagePage() {
        val p = codex(1f, .66f).copy(message = "You've hit your usage limit.")
        compose.setContent { LeitstandTheme { UsageSheetContent(listOf(p), "mac", now) } }
        compose.onNodeWithText("You've hit your usage limit.", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Open Codex usage", useUnmergedTree = true).assertExists()
    }

    @Test fun recommendationAndUnknownWeeklyPace() {
        val alternative = codex(.95f, .3f).copy(tool = Tool.Claude, plan = null)
        compose.setContent {
            LeitstandTheme { UsageSheetContent(listOf(codex(.1f, .25f), alternative), "mac", now) }
        }
        compose.onNodeWithTag("quota-advice").assertExists()
        compose.onNodeWithText("Prefer now · Codex").assertExists()
        compose.onNodeWithText("Claude Code has only 5% left.", substring = true).assertExists()
        compose.onNodeWithText("Plus").performClick()
        compose.onNodeWithText("Weekly forecast pending", substring = true).assertExists()
    }

    @Test fun billingWarningWorksEvenWithoutUsage() {
        val tab = io.celox.leitstand.iterm.ItermTab("a", 1, 1, "test", null, Tool.Claude,
            io.celox.leitstand.iterm.Status.Done, 80, 24, hint = "subscription")
        val rows = io.celox.leitstand.iterm.withTabWarnings(null, io.celox.leitstand.iterm.BridgeState.Ready(listOf(tab)))!!
        strip(rows)
        compose.onNodeWithText("Check plan", substring = true, useUnmergedTree = true).assertExists()
        assertTrue(io.celox.leitstand.iterm.withTabWarnings(null, io.celox.leitstand.iterm.BridgeState.Ready(emptyList())) == null)
    }

    @Test fun stripShowsBothWindowsAndSpeaksThem() {
        var opened = 0
        strip(listOf(codex(0.3f, 0.98f), claudeLogin)) { opened++ }
        compose.onNodeWithTag(usageBarTag("codex", UsageWindow.FiveHours), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(usageBarTag("codex", UsageWindow.Week), useUnmergedTree = true).assertExists()
        compose.onNodeWithText("2%", useUnmergedTree = true).assertExists()
        // The strip is one button; TalkBack reads one sentence per tool.
        val spoken = compose.onNodeWithTag(USAGE_STRIP_TAG).fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        assertTrue(spoken.containsAll(listOf("Codex", "5-hour limit 70% free", "Weekly limit 2% free", "Claude Code")))
        compose.onNodeWithTag(USAGE_STRIP_TAG).performClick()
        assertEquals(1, opened)
    }

    @Test fun exhaustedGroupComesBeforeTheAlternative() {
        strip(listOf(ProviderUsage(Tool.Agy, UsageState.Ok, now, listOf(
            UsageBucket("g", UsageWindow.Week, 1f, "Gemini"),
            UsageBucket("c", UsageWindow.Week, 0f, "Claude")
        ))))
        val blocked = compose.onNodeWithText("0 % left · Gemini", useUnmergedTree = true).fetchSemanticsNode()
        val alternative = compose.onNodeWithText("Claude · 100% free", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(blocked.boundsInRoot.top < alternative.boundsInRoot.top)
    }

    /**
     * Codex reports its limits only while it is used. An old reading is still worth showing: without
     * use nothing was spent, and a window whose reset has passed is free again. The age is named.
     */
    @Test fun anOldReadingStillShowsBarsWithItsTime() {
        val measured = now - 3 * 60 * min
        val old = ProviderUsage(Tool.Codex, UsageState.Ok, measured, buckets = listOf(
            UsageBucket("primary", UsageWindow.FiveHours, 0.7f, resetsAt = now - 30 * min),
            UsageBucket("secondary", UsageWindow.Week, 0.98f, resetsAt = now + 3 * 24 * 60 * min),
        ))
        strip(listOf(old))
        compose.onNodeWithText("Last known only", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(usageBarTag("codex", UsageWindow.FiveHours), useUnmergedTree = true).assertExists()
        compose.onNodeWithText("100%", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("2%", useUnmergedTree = true).assertExists()
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clock = UsageFormat.moment(measured, now, android.text.format.DateFormat.is24HourFormat(ctx))
        compose.onNodeWithText("As of $clock", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test fun nothingWithoutReadings() {
        strip(emptyList())
        compose.onNodeWithTag(USAGE_STRIP_TAG).assertDoesNotExist()
    }

    /** The bar's filled part, sampled near its left end. */
    private fun barPixel(): Int {
        val img = compose.onNodeWithTag(usageBarTag("codex", UsageWindow.Week), useUnmergedTree = true).captureToImage().toPixelMap()
        val c = img[1, img.height / 2]
        return ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()
    }

    @Test fun barColourFollowsTheTrafficLight() {
        strip(listOf(codex(0.1f, 0.95f)))
        val red = barPixel()
        assertTrue("red #%06x".format(red), (red shr 16 and 0xFF) > 200 && (red shr 8 and 0xFF) < 120)
    }

    @Test fun barColourIsGreenWhenThereIsRoom() {
        strip(listOf(codex(0.1f, 0.4f)))
        val green = barPixel()
        assertTrue("green #%06x".format(green), (green shr 8 and 0xFF) > 150 && (green shr 16 and 0xFF) < 120)
    }

    @Test fun sheetExplainsEachTool() {
        val rising = codex(0.6f, 0.5f).let { p ->
            p.copy(buckets = listOf(p.buckets[0].copy(history = listOf(UsagePoint(now - 30 * min, 0.4f), UsagePoint(now, 0.6f))), p.buckets[1]))
        }
        compose.setContent { LeitstandTheme(darkTheme = true) { UsageSheetContent(listOf(rising, claudeLogin), "mac", now) } }
        compose.onNodeWithTag(usageCardTag("codex")).assertExists()
        compose.onNodeWithText("Plus").assertExists()
        compose.onNodeWithText("Plus").performClick()
        compose.onAllNodesWithText("40% free", useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithTag(USAGE_FORECAST_TAG, useUnmergedTree = true).assertExists() // full in 60 min, before the 90-min reset
        compose.onNodeWithText("Open Claude Code on the computer and sign in; then the numbers appear here.").assertExists()
        compose.onNodeWithText("Last used 2 minutes ago").assertExists()
    }

    @Test fun fullestGroupFirstAndDisabledLast() {
        fun b(id: String, w: UsageWindow, used: Float, scope: String?, disabled: Boolean = false) = UsageBucket(id, w, used, scope, disabled = disabled)
        val got = ordered(listOf(
            b("cw", UsageWindow.Week, 0.2f, "Claude and GPT"), b("c5", UsageWindow.FiveHours, 0.1f, "Claude and GPT"),
            b("g5", UsageWindow.FiveHours, 0.04f, "Gemini", disabled = true), b("gw", UsageWindow.Week, 1f, "Gemini"),
        )).map { it.id }
        assertEquals(listOf("gw", "c5", "cw", "g5"), got)
    }

    /** German reads „noch 3 Tage, 3 Stunden“, never the ungrammatical „in 3 Tage“. */
    @Test @org.robolectric.annotation.Config(qualifiers = "de")
    fun germanResetLine() {
        val p = codex(0.3f, 0.5f)
        compose.setContent { LeitstandTheme(darkTheme = true) { UsageSheetContent(listOf(p), "mac", now) } }
        compose.onNodeWithText("Plus").performClick()
        compose.onNodeWithText("(noch 3 Tage)", substring = true).assertExists()
        compose.onNodeWithText("(noch 1 Stunde, 30 Minuten)", substring = true).assertExists()
    }

    @Test fun cachedValuesNeverOfferAGreenLightOrForecast() {
        val p = codex(0.1f, 0.2f).copy(tool = Tool.Claude, message = "HTTP 429 · Cache")
        compose.setContent { LeitstandTheme(darkTheme = true) { UsageSheetContent(listOf(p), "mac", now) } }
        compose.onNodeWithText("No free quota confirmed right now.").assertExists()
        compose.onNodeWithText("How to read these limits").performClick()
        compose.onNodeWithText("15 minutes", substring = true).assertExists()
        compose.onNodeWithText("Plus").performClick()
        compose.onNodeWithTag(USAGE_FORECAST_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    /** Anthropic refuses for a while: the app says until when, and that it is not Claude Code. */
    @Test fun refusedReadingNamesWhenItAsksAgain() {
        val at = now + 28 * min
        val p = ProviderUsage(Tool.Claude, UsageState.Unavailable, message = "http_429", retryAt = at)
        compose.setContent { LeitstandTheme(darkTheme = true) { UsageSheetContent(listOf(p), "mac", now) } }
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clock = UsageFormat.moment(at, now, android.text.format.DateFormat.is24HourFormat(ctx))
        compose.onNodeWithText("Anthropic accepts the next check from $clock", substring = true).assertExists()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Claude Code is limiting", substring = true)).assertCountEquals(0)
    }

    @Test fun cachedReadingNamesWhenItAsksAgain() {
        val at = now + 28 * min
        val p = codex(0.1f, 0.2f).copy(tool = Tool.Claude, message = "HTTP 429 · Cache", retryAt = at)
        compose.setContent { LeitstandTheme(darkTheme = true) { UsageSheetContent(listOf(p), "mac", now) } }
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clock = UsageFormat.moment(at, now, android.text.format.DateFormat.is24HourFormat(ctx))
        compose.onNodeWithText("next check from $clock", substring = true).assertExists()
    }

    @Test fun antigravityPrioritisesGoogleQuotasOverThirdPartyFallbackInStripAndSheet() {
        val agy = ProviderUsage(Tool.Agy, UsageState.Ok, now - min, buckets = listOf(
            UsageBucket("3p-5h", UsageWindow.FiveHours, 0f, scope = "Claude and GPT models"),
            UsageBucket("3p-wk", UsageWindow.Week, 0f, scope = "Claude and GPT models"),
            UsageBucket("gem-5h", UsageWindow.FiveHours, 0.24f, scope = "Gemini Models", resetsAt = now + 120 * min),
            UsageBucket("gem-wk", UsageWindow.Week, 0.80f, scope = "Gemini Models", resetsAt = now + 2 * 24 * 60 * min),
        ))
        strip(listOf(agy))
        compose.onNodeWithText("Gemini Models", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("76%", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("20%", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Claude and GPT models", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun antigravityOrdersGoogleQuotasAboveThirdPartyEvenWhenBothAreFullOfRoom() {
        val agy = ProviderUsage(Tool.Agy, UsageState.Ok, now - min, buckets = listOf(
            UsageBucket("3p-5h", UsageWindow.FiveHours, 0.5f, scope = "Claude and GPT models"),
            UsageBucket("gem-5h", UsageWindow.FiveHours, 0.1f, scope = "Gemini Models"),
        ))
        assertEquals(listOf("gem-5h", "3p-5h"), ordered(agy.buckets, Tool.Agy).map { it.id })
        compose.setContent { LeitstandTheme(darkTheme = true) { UsageSheetContent(listOf(agy), "mac", now) } }
        val inAgyCard = androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(usageCardTag("agy")))
        val googleNode = compose.onNode(androidx.compose.ui.test.hasText("Gemini Models") and inAgyCard, useUnmergedTree = true).fetchSemanticsNode()
        val thirdPartyNode = compose.onNode(androidx.compose.ui.test.hasText("Claude and GPT models") and inAgyCard, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(googleNode.boundsInRoot.top < thirdPartyNode.boundsInRoot.top)
    }

    @Test fun retryTimeIsRead() {
        val list = io.celox.leitstand.iterm.UsageWire.providers(org.json.JSONArray(
            """[{"tool":"claude","state":"unavailable","message":"http_429","retry_at":1800001680.0,"buckets":[]}]"""))
        assertEquals(1_800_001_680_000L, list.single().retryAt)
    }
}
