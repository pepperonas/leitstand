package io.celox.leitstand.ui.iterm

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Long press on an iTerm2 tab: rename it or close it (also as accessibility actions). */
@RunWith(AndroidJUnit4::class)
class ItermTabManageTest {
    @get:Rule val compose = createComposeRule()

    private var tab = ItermTab("S1", 0, 0, "claude work", "/Users/m/p", Tool.Claude, Status.Done, 80, 24)

    private val renamed = mutableListOf<Pair<String, String>>()
    private val closed = mutableListOf<String>()
    private val opened = mutableListOf<String>()

    private val kept = mutableListOf<Pair<String, Boolean>>()
    private var fire = false

    private fun section(manage: Boolean = true) = compose.setContent { io.celox.leitstand.ui.theme.LeitstandTheme(darkTheme = true) {
        ItermTabsSection(
            BridgeState.Ready(listOf(tab)), host = "mac", onOpenTab = { opened += it.id }, onRetry = {},
            onRenameTab = if (manage) ({ t, n -> renamed += t.id to n }) else null,
            onCloseTab = if (manage) ({ t -> closed += t.id }) else null,
            onKeepTab = if (fire) ({ t, on -> kept += t.id to on }) else null,
        )
    } }

    private fun longPress() = compose.onNodeWithTag(itermTabTag("S1")).performTouchInput { longClick() }

    @Test fun tapStillOpensTheTab() {
        section()
        compose.onNodeWithTag(itermTabTag("S1")).performClick()
        assertEquals(listOf("S1"), opened)
        compose.onNodeWithTag(TAB_MENU_RENAME_TAG).assertDoesNotExist()
    }

    @Test fun longPressRenamesWithThePrefilledTitle() {
        section()
        longPress()
        compose.onNodeWithTag(TAB_MENU_RENAME_TAG).assertIsDisplayed().performClick()
        val field = compose.onNodeWithTag(TAB_RENAME_FIELD_TAG).fetchSemanticsNode()
        assertEquals("claude work", field.config[SemanticsProperties.EditableText].text)
        compose.onNodeWithTag(TAB_RENAME_FIELD_TAG).performTextReplacement("   ")
        compose.onNodeWithTag(TAB_RENAME_CONFIRM_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(TAB_RENAME_FIELD_TAG).performTextReplacement(" Build\u0007 ")
        compose.onNodeWithTag(TAB_RENAME_CONFIRM_TAG).assertIsEnabled().performClick()
        assertEquals(listOf("S1" to "Build"), renamed)
        assertTrue(opened.isEmpty())
        compose.onNodeWithTag(TAB_RENAME_FIELD_TAG).assertDoesNotExist()
    }

    /** iTerm2 titles the tab "Build (claude)"; the field starts with the name alone. */
    @Test fun theRenameFieldLeavesOutTheJobName() {
        tab = tab.copy(title = "Build (claude)")
        section()
        longPress()
        compose.onNodeWithTag(TAB_MENU_RENAME_TAG).performClick()
        assertEquals("Build", compose.onNodeWithTag(TAB_RENAME_FIELD_TAG).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test fun longPressClosesAfterConfirming() {
        section()
        longPress()
        compose.onNodeWithTag(TAB_MENU_CLOSE_TAG).performClick()
        compose.onNodeWithText("Close tab “claude work”? A running agent is stopped.").assertIsDisplayed()
        assertTrue(closed.isEmpty())
        compose.onNodeWithTag(TAB_CLOSE_CONFIRM_TAG).performClick()
        assertEquals(listOf("S1"), closed)
    }

    @Test fun longPressSwitchesFireOnAndOff() {
        fire = true
        section()
        compose.onNodeWithTag(tabKeepTag("S1"), useUnmergedTree = true).assertDoesNotExist()
        longPress()
        compose.onNodeWithText("Fire: keep going").assertIsDisplayed()
        compose.onNodeWithTag(TAB_MENU_KEEP_TAG).performClick()
        compose.onNodeWithTag(TAB_MENU_KEEP_TAG).assertDoesNotExist()
        assertEquals(listOf("S1" to true), kept)
        assertTrue(opened.isEmpty())
    }

    @Test fun aSessionOnFireShowsTheFlameAndCanBeSwitchedOff() {
        fire = true
        tab = tab.copy(keep = true, tool = Tool.Shell) // its agent has ended meanwhile
        section()
        compose.onNodeWithTag(tabKeepTag("S1"), useUnmergedTree = true).assertIsDisplayed()
        longPress()
        compose.onNodeWithText("Turn Fire off").assertIsDisplayed()
        compose.onNodeWithTag(TAB_MENU_KEEP_TAG).performClick()
        assertEquals(listOf("S1" to false), kept)
    }

    @Test fun aPlainShellIsNotOfferedFire() {
        fire = true
        tab = tab.copy(tool = Tool.Shell)
        section()
        longPress()
        compose.onNodeWithTag(TAB_MENU_RENAME_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TAB_MENU_KEEP_TAG).assertDoesNotExist()
    }

    @Test fun cancellingClosesNothing() {
        section()
        longPress()
        compose.onNodeWithTag(TAB_MENU_CLOSE_TAG).performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(closed.isEmpty())
    }

    @Test fun withoutTheHelpersCapsThereIsNoMenuAndNoAction() {
        section(manage = false)
        longPress()
        compose.onNodeWithTag(TAB_MENU_RENAME_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_MENU_CLOSE_TAG).assertDoesNotExist()
        val node = compose.onNodeWithTag(itermTabTag("S1")).fetchSemanticsNode()
        assertTrue(node.config.getOrElseNullable(SemanticsActions.CustomActions) { null }.isNullOrEmpty())
        assertEquals(null, node.config.getOrElseNullable(SemanticsActions.OnLongClick) { null })
    }

    @Test fun renameAndCloseAreAccessibilityActions() {
        section()
        val node = compose.onNodeWithTag(itermTabTag("S1")).fetchSemanticsNode()
        val actions = node.config[SemanticsActions.CustomActions]
        assertEquals(listOf("Rename", "Close"), actions.map { it.label })
        compose.runOnIdle { actions.first { it.label == "Close" }.action() }
        compose.onNodeWithTag(TAB_CLOSE_CONFIRM_TAG).performClick()
        assertEquals(listOf("S1"), closed)
        compose.runOnIdle { actions.first { it.label == "Rename" }.action() }
        compose.onNodeWithTag(TAB_RENAME_FIELD_TAG).assertIsDisplayed()
        // The tap stays the row's click action.
        assertTrue(node.config.contains(SemanticsActions.OnClick))
    }

    @Test fun thePickerOffersTheSameActions() {
        compose.setContent {
            MirrorTabPicker(
                tabs = listOf(tab), currentTabId = "S1", onSelect = {},
                onRenameTab = { t, n -> renamed += t.id to n }, onCloseTab = { closed += it.id },
            )
        }
        compose.onNodeWithTag("mirror-picker-tab-S1").performTouchInput { longClick() }
        compose.onNodeWithTag(TAB_MENU_CLOSE_TAG).performClick()
        compose.onNodeWithTag(TAB_CLOSE_CONFIRM_TAG).performClick()
        assertEquals(listOf("S1"), closed)
    }
}
