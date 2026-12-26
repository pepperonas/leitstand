package io.celox.leitstand.ui.iterm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MirrorMenuTest {
    @get:Rule val compose = createComposeRule()

    /** ⋮ holds changes, phone format (checked while on) and rename. */
    @Test fun theMenuHoldsChangesPhoneFormatAndRename() {
        var phone by mutableStateOf(false)
        val calls = mutableListOf<String>()
        compose.setContent {
            MirrorMenu(phone, onPhoneFormat = { phone = it }, onOpenChanges = { calls += "changes" }, onRename = { calls += "rename" }, onColor = { calls += "color" })
        }
        compose.onNodeWithTag(MIRROR_PHONE_FORMAT_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_PHONE_FORMAT_TAG).assertIsOff().performClick()
        assertEquals(true, phone)
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_PHONE_FORMAT_TAG).assertIsOn()
        compose.onNodeWithTag(MIRROR_CHANGES_TAG).performClick()
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_RENAME_TAG).performClick()
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_COLOR_TAG).performClick()
        assertEquals(listOf("changes", "rename", "color"), calls)
    }

    @Test fun entriesWithoutAnActionAreLeftOut() {
        compose.setContent { MirrorMenu(false, onPhoneFormat = {}, onOpenChanges = null, onRename = null) }
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_CHANGES_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MIRROR_RENAME_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MIRROR_COLOR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MIRROR_PHONE_FORMAT_TAG).assertExists()
    }

    /** Auto-Format is the last entry of the menu. */
    @Test fun autoFormatIsAtTheBottom() {
        compose.setContent { MirrorMenu(true, onPhoneFormat = {}, onOpenChanges = {}, onRename = {}, onColor = {}, onUsage = {}) }
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        val top = { tag: String -> compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top }
        val auto = top(MIRROR_PHONE_FORMAT_TAG)
        listOf(MIRROR_CHANGES_TAG, MIRROR_RENAME_TAG, MIRROR_COLOR_TAG, MIRROR_USAGE_TAG).forEach { assertTrue(it, top(it) < auto) }
        compose.onNodeWithText("Auto format").assertExists()
    }

    /** „Kontingente“ only when the helper reads limits; it opens the sheet. */
    @Test fun usageEntryOnlyWithReadings() {
        var opened = 0
        var has by mutableStateOf(false)
        compose.setContent { MirrorMenu(false, onPhoneFormat = {}, onOpenChanges = null, onRename = null, onUsage = if (has) ({ opened++ }) else null) }
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_USAGE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MIRROR_PHONE_FORMAT_TAG).performClick()
        has = true
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_USAGE_TAG).performClick()
        assertEquals(1, opened)
    }

    /** The summary comes first; without a connection it is left out. */
    @Test fun theSummaryIsTheFirstEntry() {
        var opened = 0
        var live by mutableStateOf(false)
        compose.setContent { MirrorMenu(false, onPhoneFormat = {}, onOpenChanges = {}, onRename = {}, onRecap = if (live) ({ opened++ }) else null) }
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_RECAP_TAG).assertDoesNotExist()
        live = true
        compose.waitForIdle()
        val top = { tag: String -> compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top }
        assertTrue(top(MIRROR_RECAP_TAG) < top(MIRROR_CHANGES_TAG))
        compose.onNodeWithTag(MIRROR_RECAP_TAG).performClick()
        assertEquals(1, opened)
    }

    @Test fun theMenuOffersWhatTheSessionMentions() {
        var opened = 0
        compose.setContent { MirrorMenu(true, onPhoneFormat = {}, onOpenChanges = {}, onRename = null, onRefs = { opened++ }) }
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_REFS_TAG).performClick()
        assertEquals(1, opened)
    }

    @Test fun theListOpensWhatIsTappedAndSaysWhenThereIsNothing() {
        val a = io.celox.leitstand.iterm.SessionRef(io.celox.leitstand.iterm.SessionRef.Kind.Folder, listOf("/tmp/s/falke"))
        val b = io.celox.leitstand.iterm.SessionRef(io.celox.leitstand.iterm.SessionRef.Kind.Web, listOf("https://a.io/x"))
        val opened = mutableListOf<Any>()
        var refs by mutableStateOf(listOf(a, b))
        compose.setContent { RefsContent(refs, loading = false, onOpen = { opened += it }) }
        compose.onNodeWithText("falke").performClick()
        compose.onNodeWithText("a.io/x").performClick()
        assertEquals(listOf<Any>(a, b), opened)
        refs = emptyList()
        compose.onNodeWithTag(refRowTag(0)).assertDoesNotExist()
        compose.onNodeWithText("Nothing here points at", substring = true).assertExists()
    }
}
