package io.celox.leitstand.ui.hosts

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.LostTab
import io.celox.leitstand.iterm.LostTabs
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecallSheetTest {
    @get:Rule val compose = createComposeRule()

    private val lost = LostTabs(listOf(
        LostTab("a", Tool.Claude, "fix flaky test", "/Users/dev/projects/webshop", true),
        LostTab("b", Tool.Codex, "", "/Users/dev/projects/docs", false),
        LostTab("c", Tool.Shell, "zsh", "/Users/dev/projects/infra", true),
    ), 1_765_000_000)
    private var restored: List<String>? = null
    private var forgotten = 0

    private fun show(l: LostTabs = lost) = compose.setContent {
        LeitstandTheme { RecallContent(l, { restored = it }, { forgotten++ }) }
    }

    @Test fun agentsAreChosenAndShellsAreNot() {
        show()
        compose.onNodeWithTag(recallItemTag("a")).assertIsOn()
        compose.onNodeWithTag(recallItemTag("c")).assertIsOff()
        compose.onNodeWithText("docs").assertExists()   // no title: the folder names it
        compose.onNodeWithText("Conversation unknown: you choose it in the tab").assertExists()
        compose.onNodeWithTag(RECALL_BUTTON_TAG).assertTextEquals("Restore 2").performClick()
        assertEquals(listOf("a", "b"), restored)
    }

    @Test fun theChoiceIsTheUsers() {
        show()
        compose.onNodeWithTag(recallItemTag("a")).performClick()
        compose.onNodeWithTag(recallItemTag("c")).performClick()
        compose.onNodeWithTag(RECALL_BUTTON_TAG).performClick()
        assertEquals(listOf("b", "c"), restored)
        compose.onNodeWithTag(recallItemTag("b")).performClick()
        compose.onNodeWithTag(recallItemTag("c")).performClick()
        compose.onNodeWithTag(RECALL_BUTTON_TAG).assertIsNotEnabled()
    }

    @Test fun dismissing() {
        show()
        compose.onNodeWithTag(RECALL_FORGET_TAG).performClick()
        assertEquals(1, forgotten)
    }

    @Test fun manyTabsKeepTheButtonsOnScreen() {
        show(LostTabs(List(60) { LostTab("t$it", Tool.Claude, "t$it", "/p/$it", true) }, 1))
        compose.onNodeWithTag(RECALL_BUTTON_TAG).performClick()
        assertEquals(60, restored?.size)
    }
}
