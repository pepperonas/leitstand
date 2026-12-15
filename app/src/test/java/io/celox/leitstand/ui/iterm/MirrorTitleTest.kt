package io.celox.leitstand.ui.iterm

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MirrorTitleTest {
    @get:Rule val compose = createComposeRule()

    @Test fun showsTheToolGlyphNextToTheTitle() {
        compose.setContent { MirrorTitle("proj", Tool.Codex) }
        compose.onNodeWithText("proj").assertIsDisplayed()
        compose.onNodeWithTag(MIRROR_TOOL_GLYPH_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasContentDescription("Codex"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(MIRROR_TITLE_SWITCH_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MIRROR_OTHER_WAITING_TAG).assertDoesNotExist()
    }

    @Test fun noGlyphWhileTheToolIsUnknown() {
        compose.setContent { MirrorTitle("iTerm2", null) }
        compose.onNodeWithTag(MIRROR_TOOL_GLYPH_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun multipleTabsMakeTheTitleTappableAndShowOtherWaitingCount() {
        var clicks = 0
        compose.setContent {
            MirrorTitle("api", Tool.Claude, otherWaiting = 2, canSwitch = true, onClick = { clicks++ })
        }
        compose.onNodeWithTag(MIRROR_OTHER_WAITING_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(MIRROR_TITLE_SWITCH_TAG).performClick()
        assertEquals(1, clicks)
    }

    @Test fun pickerListsTabsAndReportsSelection() {
        val tabs = listOf(
            ItermTab("t1", 0, 0, "waiting agent", "/Users/m/a", Tool.Claude, Status.Waiting, 80, 24),
            ItermTab("t2", 0, 1, "current agent", "/Users/m/b", Tool.Codex, Status.Running, 80, 24),
        )
        val picked = mutableListOf<String>()
        compose.setContent {
            MirrorTabPicker(tabs = tabs, currentTabId = "t2", onSelect = { picked += it.id })
        }
        compose.onNodeWithTag(mirrorPickerTabTag("t1")).performClick()
        assertEquals(listOf("t1"), picked)
    }
}
