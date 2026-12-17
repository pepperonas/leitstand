package io.celox.leitstand.ui.iterm

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgentBarTest {
    @get:Rule val compose = createComposeRule()

    @Test fun everyKeySendsExactlyItsBytes() {
        val sent = mutableListOf<String>()
        compose.setContent { AgentBar(onSend = { sent += it }) }
        val expected = linkedMapOf(
            AgentKey.Enter to "\r",
            AgentKey.Esc to "\u001b",
            AgentKey.Tab to "\t",
            AgentKey.ShiftTab to "\u001b[Z",
            AgentKey.CtrlC to "\u0003",
            AgentKey.Up to "\u001b[A",
            AgentKey.Down to "\u001b[B",
        )
        for ((key, _) in expected) {
            compose.onNodeWithTag(agentKeyTag(key)).performScrollTo().performClick()
        }
        assertEquals(expected.values.toList(), sent)
    }

    @Test fun aNarrowBarShowsThatMoreKeysFollowAndEveryKeyIsReachable() {
        compose.setContent { AgentBar(onSend = {}, modifier = Modifier.width(240.dp)) }
        compose.onNodeWithTag(AGENT_BAR_FADE_END_TAG).assertExists()
        compose.onNodeWithTag(AGENT_BAR_FADE_START_TAG).assertDoesNotExist()
        compose.onNodeWithTag(agentKeyTag(AgentKey.Down)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(agentKeyTag(AgentKey.CtrlC)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(AGENT_BAR_FADE_START_TAG).assertExists()
        for (key in AgentKey.entries) {
            val h = with(compose.density) { compose.onNodeWithTag(agentKeyTag(key)).fetchSemanticsNode().size.height.toDp() }
            assertTrue("$key is ${h}", h >= 48.dp)
        }
    }

    @Test fun aWideBarHasNoFades() {
        compose.setContent { AgentBar(onSend = {}, modifier = Modifier.requiredWidth(2000.dp)) }
        compose.onNodeWithTag(AGENT_BAR_FADE_END_TAG).assertDoesNotExist()
        compose.onNodeWithTag(AGENT_BAR_FADE_START_TAG).assertDoesNotExist()
    }

    @Test fun disabledBarSendsNothing() {
        val sent = mutableListOf<String>()
        compose.setContent { AgentBar(onSend = { sent += it }, enabled = false) }
        compose.onNodeWithTag(agentKeyTag(AgentKey.Enter)).assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun pasteEndMarkerInsideThePromptCannotEndThePaste() {
        assertEquals("\u001b[200~a [201~b\u001b[201~\r", promptPayload("a \u001b[201~b"))
    }
}

@RunWith(AndroidJUnit4::class)
class AgentBarOrderTest {
    @get:Rule val compose = createComposeRule()

    /** Up and down come first, directly left of Enter. */
    @Test fun theArrowsSitLeftOfEnter() {
        compose.setContent { AgentBar(onSend = {}, modifier = Modifier.requiredWidth(2000.dp)) }
        fun left(k: AgentKey) = compose.onNodeWithTag(agentKeyTag(k)).fetchSemanticsNode().boundsInRoot.left
        assertTrue(left(AgentKey.Up) < left(AgentKey.Down))
        assertTrue(left(AgentKey.Down) < left(AgentKey.Enter))
        assertTrue(left(AgentKey.Enter) < left(AgentKey.Esc))
    }
}

@RunWith(AndroidJUnit4::class)
class AgentBarShortcutsTest {
    @get:Rule val compose = createComposeRule()

    private val send = io.celox.leitstand.agents.Shortcut("s", "Tests", "Run the tests", send = true)
    private val draft = io.celox.leitstand.agents.Shortcut("d", "Draft", "Look at", send = false)

    @Test fun tapRunsAndLongPressEditsAndPlusAdds() {
        val used = mutableListOf<String>()
        val edited = mutableListOf<String?>()
        compose.setContent {
            AgentBar(onSend = {}, shortcuts = listOf(send, draft), onShortcut = { used += it.id }, onEditShortcut = { edited += it?.id })
        }
        compose.onNodeWithTag(shortcutTag("s")).performClick()
        compose.onNodeWithTag(shortcutTag("d")).performTouchInput { longClick() }
        compose.onNodeWithTag(SHORTCUT_ADD_TAG).performScrollTo().performClick()
        assertEquals(listOf("s"), used)
        assertEquals(listOf("d", null), edited)
    }

    @Test fun withoutAnEditorThereIsNoPlusAndOfflineShortcutsDoNothing() {
        val used = mutableListOf<String>()
        compose.setContent { AgentBar(onSend = {}, enabled = false, shortcuts = listOf(send), onShortcut = { used += it.id }) }
        compose.onNodeWithTag(SHORTCUT_ADD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(shortcutTag("s")).performClick()
        assertTrue(used.isEmpty())
    }
}
