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
            MirrorMenu(phone, onPhoneFormat = { phone = it }, onOpenChanges = { calls += "changes" }, onRename = { calls += "rename" })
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
        assertEquals(listOf("changes", "rename"), calls)
    }

    @Test fun entriesWithoutAnActionAreLeftOut() {
        compose.setContent { MirrorMenu(false, onPhoneFormat = {}, onOpenChanges = null, onRename = null) }
        compose.onNodeWithTag(MIRROR_MENU_TAG).performClick()
        compose.onNodeWithTag(MIRROR_CHANGES_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MIRROR_RENAME_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MIRROR_PHONE_FORMAT_TAG).assertExists()
    }
}
