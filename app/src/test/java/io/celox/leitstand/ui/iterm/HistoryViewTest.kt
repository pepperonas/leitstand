package io.celox.leitstand.ui.iterm

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.Color
import io.celox.leitstand.iterm.Run
import io.celox.leitstand.session.TermlibBackendFactory
import io.celox.leitstand.session.TerminalPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryViewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun lines(n: Int) = List(n) { listOf(Run("line $it")) }

    @Test fun redrawPaddingDoesNotHideThePreviousPrompt() {
        val blank = List(80) { listOf(Run("  ")) }
        val sample = blank + listOf(listOf(Run("› first"))) + blank + listOf(listOf(Run("last"))) + blank
        assertEquals(listOf(80, 160, 161), historyRows(sample))
        compose.setContent {
            Box(Modifier.size(300.dp, 400.dp)) { HistoryView(sample, 12f, Modifier.fillMaxSize()) }
        }
        compose.onNodeWithText("› first").assertIsDisplayed()
        compose.onNodeWithText("last").assertIsDisplayed()
        assertEquals(82, historySelectedText(sample, 80..161).lines().size)
    }

    @Test fun startsAtTheLastLineWithTheStartMarkerAtTheTop() {
        compose.setContent { Box(Modifier.size(300.dp, 400.dp)) { HistoryView(lines(200), fontSp = 12f, modifier = Modifier.fillMaxSize()) } }
        compose.onNodeWithTag(HISTORY_TAG).assertIsDisplayed()
        compose.onNodeWithText("line 199").assertIsDisplayed()
        compose.onNodeWithText("line 0").assertDoesNotExist()
        compose.onNodeWithTag(HISTORY_START_TAG).assertDoesNotExist()
        compose.onNodeWithTag(HISTORY_TAG).performScrollToNode(hasTestTag(HISTORY_START_TAG))
        compose.onNodeWithTag(HISTORY_START_TAG).assertIsDisplayed()
        compose.onNodeWithText("line 0").assertIsDisplayed()
    }

    @Test fun aShortHistoryShowsAllLinesAndTheMarker() {
        compose.setContent { Box(Modifier.size(300.dp, 400.dp)) { HistoryView(lines(3), fontSp = 12f, modifier = Modifier.fillMaxSize()) } }
        compose.onNodeWithTag(HISTORY_START_TAG).assertIsDisplayed()
        compose.onNodeWithText("line 0").assertIsDisplayed()
        compose.onNodeWithText("line 2").assertIsDisplayed()
    }

    @Test fun runsMapToSpanStyles() {
        val text = historyLineText(
            listOf(
                Run("a"),
                Run("b", fg = Color.Rgb(0x112233), bg = Color.Palette(4), bold = true, italic = true, underline = true),
                Run("c", fg = Color.Palette(196), inverse = true),
                Run("d", inverse = true),
            ),
        )
        assertEquals("abcd", text.text)
        val spans = text.spanStyles.associate { text.text.substring(it.start, it.end) to it.item }
        assertNull(spans["a"]?.color?.takeIf { it != androidx.compose.ui.graphics.Color.Unspecified })
        val b = spans.getValue("b")
        assertEquals(0xFF112233.toInt(), b.color.toArgb())
        assertEquals(TerminalPalette.argb(4), b.background.toArgb())
        assertEquals(FontWeight.Bold, b.fontWeight)
        assertEquals(FontStyle.Italic, b.fontStyle)
        assertEquals(TextDecoration.Underline, b.textDecoration)
        val c = spans.getValue("c") // inverse: fg on default background swaps
        assertEquals(TermlibBackendFactory.Background.toArgb(), c.color.toArgb())
        assertEquals(TerminalPalette.argb(196), c.background.toArgb())
        val d = spans.getValue("d")
        assertEquals(TermlibBackendFactory.Background.toArgb(), d.color.toArgb())
        assertEquals(TermlibBackendFactory.Foreground.toArgb(), d.background.toArgb())
    }

    @Test fun theLeaveConnectionFiresOncePastTheThresholdForADragThatStartedAtTheEnd() {
        var left = 0
        val c = HistoryLeaveConnection(thresholdPx = 100f) { left++ }
        c.startGesture()
        c.onPostScroll(Offset.Zero, Offset(0f, -60f), NestedScrollSource.UserInput)
        assertEquals(0, left)
        c.onPostScroll(Offset.Zero, Offset(0f, -50f), NestedScrollSource.UserInput)
        assertEquals(1, left)
        c.onPostScroll(Offset.Zero, Offset(0f, -500f), NestedScrollSource.UserInput)
        assertEquals("once per pull", 1, left)
        // A fling's leftover never leaves; a new drag after lifting can.
        kotlinx.coroutines.runBlocking { c.onPreFling(androidx.compose.ui.unit.Velocity.Zero) }
        c.onPostScroll(Offset.Zero, Offset(0f, -500f), NestedScrollSource.SideEffect)
        assertEquals(1, left)
        c.startGesture()
        c.onPostScroll(Offset.Zero, Offset(0f, -150f), NestedScrollSource.UserInput)
        assertEquals(2, left)
    }

    @Test fun aDragThatScrolledTheListNeverLeavesEvenWhenItOvershoots() {
        var left = 0
        val c = HistoryLeaveConnection(thresholdPx = 100f) { left++ }
        c.startGesture()
        c.onPostScroll(Offset(0f, -60f), Offset.Zero, NestedScrollSource.UserInput) // scrolls to the end
        c.onPostScroll(Offset.Zero, Offset(0f, -500f), NestedScrollSource.UserInput) // and keeps going
        assertEquals(0, left)
        // The next drag starts at the end: it may leave.
        c.startGesture()
        c.onPostScroll(Offset.Zero, Offset(0f, -150f), NestedScrollSource.UserInput)
        assertEquals(1, left)
    }

    @Test fun pullingTheOtherWayDoesNotLeave() {
        var left = 0
        val c = HistoryLeaveConnection(thresholdPx = 100f) { left++ }
        c.onPostScroll(Offset.Zero, Offset(0f, 500f), NestedScrollSource.UserInput)
        assertEquals(0, left)
    }

    @Test fun theOverlayShowsLoadingOrTheBackButtonWithItsStates() {
        var state by mutableStateOf<MirrorHistory>(MirrorHistory.Loading)
        var closed = 0
        compose.setContent { Box(Modifier.size(300.dp, 400.dp)) { HistoryOverlay(state, onClose = { closed++ }) } }
        compose.onNodeWithTag(HISTORY_LOADING_TAG).assertIsDisplayed()
        compose.onNodeWithTag(HISTORY_BACK_TAG).assertDoesNotExist()

        state = MirrorHistory.Shown(lines(2), newBelow = false, agentWaiting = false)
        compose.onNodeWithTag(HISTORY_LOADING_TAG).assertDoesNotExist()
        compose.onNodeWithTag(HISTORY_BACK_TAG).assertIsDisplayed()
        // The FAB clears its text's semantics into its own node; Robolectric measures the label narrow.
        compose.onNodeWithText("Back to live", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(HISTORY_NEW_BADGE_TAG, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(HISTORY_BACK_TAG).performClick()
        assertEquals(1, closed)

        state = MirrorHistory.Shown(lines(2), newBelow = true, agentWaiting = false)
        compose.onNodeWithTag(HISTORY_NEW_BADGE_TAG, useUnmergedTree = true).assertContentDescriptionEquals("New output below")

        state = MirrorHistory.Shown(lines(2), newBelow = true, agentWaiting = true)
        compose.onNodeWithText("Agent is waiting", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Back to live", useUnmergedTree = true).assertDoesNotExist()

        state = MirrorHistory.Off
        compose.onNodeWithTag(HISTORY_BACK_TAG).assertDoesNotExist()
        compose.onNodeWithTag(HISTORY_LOADING_TAG).assertDoesNotExist()
    }

    @Test fun systemBackClosesHistoryBeforeLeavingTheScreen() {
        var state by mutableStateOf<MirrorHistory>(MirrorHistory.Shown(lines(2), newBelow = false, agentWaiting = false))
        var leftScreen = 0
        compose.setContent {
            BackHandler { leftScreen++ } // the navigation's back
            HistoryOverlay(state, onClose = { state = MirrorHistory.Off })
        }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(MirrorHistory.Off, state)
        assertEquals(0, leftScreen)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, leftScreen)
    }

    @Test fun backWhileLoadingCancelsTheLoad() {
        var state by mutableStateOf<MirrorHistory>(MirrorHistory.Loading)
        compose.setContent { HistoryOverlay(state, onClose = { state = MirrorHistory.Off }) }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(MirrorHistory.Off, state)
    }

    @Test fun aDownwardPullAtTheTopOpensHistory() {
        val slop = 10f
        // Finger down, mostly vertical, past the slop, view at its top: opens.
        assertTrue(pullOpensHistory(Offset(3f, 20f), slop, panY = 0f, live = true))
        // Not yet past the slop.
        assertFalse(pullOpensHistory(Offset(0f, 8f), slop, panY = 0f, live = true))
        // Upward or sideways.
        assertFalse(pullOpensHistory(Offset(0f, -20f), slop, panY = 0f, live = true))
        assertFalse(pullOpensHistory(Offset(30f, 20f), slop, panY = 0f, live = true))
        // The live view can still pan down (it is scrolled): it pans instead.
        assertFalse(pullOpensHistory(Offset(0f, 20f), slop, panY = -40f, live = true))
        // Not live (connecting, tab gone, disconnected): history cannot open, the drag pans.
        assertFalse(pullOpensHistory(Offset(3f, 20f), slop, panY = 0f, live = false))
    }

    /** A slow one-finger drag by [dy] px from the centre, held still before lifting (no fling). */
    private fun slowDrag(dy: Float) = compose.onNodeWithTag(HISTORY_TAG).performTouchInput {
        down(center)
        repeat(20) { moveBy(Offset(0f, dy / 20)) }
        advanceEventTime(500)
        move()
        up()
    }

    @Test fun aDragStartingAtTheLastLineLeavesExactlyOnce() {
        var left = 0
        compose.setContent { Box(Modifier.size(300.dp, 400.dp)) { HistoryView(lines(200), fontSp = 12f, modifier = Modifier.fillMaxSize(), onLeave = { left++ }) } }
        slowDrag(-300f)
        compose.waitForIdle()
        assertEquals(1, left)
        compose.onNodeWithText("line 199").assertIsDisplayed()
    }

    @Test fun aDragThatScrollsBackToTheEndAndOvershootsKeepsTheHistory() {
        var left = 0
        compose.setContent { Box(Modifier.size(300.dp, 400.dp)) { HistoryView(lines(200), fontSp = 12f, modifier = Modifier.fillMaxSize(), onLeave = { left++ }) } }
        slowDrag(100f) // into the history
        compose.waitForIdle()
        compose.onNodeWithText("line 199").assertDoesNotExist()
        slowDrag(-300f) // back to the end and 200 px further in the same drag
        compose.waitForIdle()
        assertEquals(0, left)
        compose.onNodeWithText("line 199").assertIsDisplayed()
        slowDrag(-300f) // a new drag from the end leaves
        compose.waitForIdle()
        assertEquals(1, left)
    }

    @Test fun aDownwardSwipeAtTheLastLineDoesNotLeave() {
        var left = 0
        compose.setContent { Box(Modifier.size(300.dp, 400.dp)) { HistoryView(lines(200), fontSp = 12f, modifier = Modifier.fillMaxSize(), onLeave = { left++ }) } }
        compose.onNodeWithTag(HISTORY_TAG).performTouchInput { swipeDown(durationMillis = 300) }
        compose.waitForIdle()
        assertEquals(0, left)
        compose.onNodeWithText("line 199").assertDoesNotExist()
    }

    @Test fun aOneLineHistoryShowsTheStartMarkerAndTheLine() {
        compose.setContent { Box(Modifier.size(300.dp, 400.dp)) { HistoryView(lines(1), fontSp = 12f, modifier = Modifier.fillMaxSize()) } }
        compose.onNodeWithText("Start of the loaded history").assertIsDisplayed()
        compose.onNodeWithText("line 0").assertIsDisplayed()
    }

    @Test fun longPressAndTapSelectContiguousLinesAndCopyInChronologicalOrder() {
        val sample = listOf(
            listOf(Run("first   ")),
            listOf(Run("second "), Run("part   ")),
            listOf(Run("third")),
            listOf(Run("fourth   ")),
        )
        compose.setContent { Box(Modifier.size(300.dp, 400.dp)) { HistoryView(sample, fontSp = 12f, modifier = Modifier.fillMaxSize()) } }
        compose.onNodeWithTag(HISTORY_COPY_TAG).assertDoesNotExist()
        // Long-press line 3, then tap line 1 -> selects lines 1..3 (3 lines) in reading order.
        compose.onNodeWithTag(historyLineTag(3)).performTouchInput { longClick() }
        compose.onNodeWithTag(HISTORY_COPY_TAG).assertIsDisplayed()
        compose.onNodeWithText("Copy (1)", useUnmergedTree = true).assertExists()

        compose.onNodeWithTag(historyLineTag(1)).performClick()
        compose.onNodeWithText("Copy (3)", useUnmergedTree = true).assertExists()

        compose.onNodeWithTag(HISTORY_COPY_TAG).performClick()
        compose.onNodeWithTag(HISTORY_COPY_TAG).assertDoesNotExist()
        val cm = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("second part\nthird\nfourth", cm.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test fun systemBackClearsSelectionBeforeClosingHistory() {
        var closedHistory = 0
        compose.setContent {
            Box(Modifier.size(300.dp, 400.dp)) {
                BackHandler { closedHistory++ }
                HistoryView(lines(4), fontSp = 12f, modifier = Modifier.fillMaxSize())
            }
        }
        compose.onNodeWithTag(historyLineTag(2)).performTouchInput { longClick() }
        compose.onNodeWithTag(HISTORY_COPY_TAG).assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithTag(HISTORY_COPY_TAG).assertDoesNotExist()
        assertEquals(0, closedHistory)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, closedHistory)
    }

    /** A tap opens a path only while nothing is selected: then it extends the selection as before. */
    @Test fun aTapOpensAPathButNotWhileSelecting() {
        val opened = mutableListOf<String>()
        val lines = io.celox.leitstand.iterm.SessionRefs.mark(
            listOf(listOf(Run("eins")), listOf(Run("in /tmp/x/a.png")), listOf(Run("drei"))), 80, null)
        compose.setContent { HistoryView(lines, 11f, Modifier.fillMaxSize(), onOpen = { r -> opened += r.single().targets.single() }) }
        compose.onNodeWithTag(historyLineTag(1), useUnmergedTree = true).performClick()
        assertEquals(listOf("/tmp/x/a.png"), opened)
        compose.onNodeWithTag(historyLineTag(0), useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithTag(historyLineTag(1), useUnmergedTree = true).performClick()
        assertEquals(1, opened.size)
        compose.onNodeWithTag(HISTORY_COPY_TAG).assertExists()
    }
}
