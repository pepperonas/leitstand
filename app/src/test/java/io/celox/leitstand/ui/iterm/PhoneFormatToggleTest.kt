package io.celox.leitstand.ui.iterm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneFormatToggleTest {
    @get:Rule val compose = createComposeRule()

    /** An icon that toggles, no visible text; the name is still there for TalkBack. */
    @Test fun togglesWithoutText() {
        var on by mutableStateOf(false)
        compose.setContent { PhoneFormatToggle(on) { on = it } }
        compose.onNodeWithText("Phone format").assertDoesNotExist()
        compose.onNodeWithContentDescription("Phone format").assertExists()
        compose.onNodeWithTag(MIRROR_PHONE_FORMAT_TAG).assertIsOff().performClick()
        compose.onNodeWithTag(MIRROR_PHONE_FORMAT_TAG).assertIsOn().performClick()
        compose.onNodeWithTag(MIRROR_PHONE_FORMAT_TAG).assertIsOff()
    }
}
