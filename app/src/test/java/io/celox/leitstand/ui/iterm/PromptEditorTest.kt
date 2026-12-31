package io.celox.leitstand.ui.iterm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PromptEditorTest {
    @get:Rule val compose = createComposeRule()

    private fun fieldIs(text: String) =
        compose.onNodeWithTag(PROMPT_FIELD_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text)))

    /** Plays the view model: a send that [result]s true raises the sent count. */
    private var sentCount by mutableIntStateOf(0)

    private fun setEditor(
        sent: MutableList<String> = mutableListOf(),
        result: () -> Boolean = { true },
        hasAttachments: Boolean = false,
        busy: Boolean = false,
        enabled: Boolean = true,
    ) = compose.setContent {
        PromptEditor(
            onSend = { sent += it; if (result()) sentCount++ },
            sentCount = sentCount,
            onImages = {},
            onFiles = {},
            hasAttachments = hasAttachments,
            busy = busy,
            enabled = enabled,
        )
    }

    @Test fun theRawTextGoesToOnSendAndTheFieldEmpties() {
        val sent = mutableListOf<String>()
        setEditor(sent)
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput("Fix the tests\nthen commit ✓ äö")
        compose.onNodeWithTag(PROMPT_SEND_TAG).performClick()
        assertEquals(listOf("Fix the tests\nthen commit ✓ äö"), sent)
        fieldIs("")
        compose.onNodeWithTag(PROMPT_SEND_TAG).assertIsNotEnabled().performClick()
        assertEquals(1, sent.size)
    }

    @Test fun emptyPromptWithoutImagesSendsNothing() {
        val sent = mutableListOf<String>()
        setEditor(sent)
        compose.onNodeWithTag(PROMPT_SEND_TAG).assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun sendIsEnabledWithEmptyTextWhenImagesAreAttached() {
        val sent = mutableListOf<String>()
        setEditor(sent, hasAttachments = true)
        compose.onNodeWithTag(PROMPT_SEND_TAG).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf(""), sent)
    }

    @Test fun sendIsDisabledWhileBusyEvenWithTextAndImages() {
        var busy by mutableStateOf(false)
        val sent = mutableListOf<String>()
        compose.setContent {
            PromptEditor(onSend = { sent += it; sentCount++ }, sentCount = sentCount, onImages = {}, onFiles = {}, hasAttachments = true, busy = busy)
        }
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput("x")
        busy = true
        compose.onNodeWithTag(PROMPT_SEND_TAG).assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun paperclipOpensTheMenuWithPhotoImageFileAndVoice() {
        setEditor()
        compose.onNodeWithTag(PROMPT_ATTACH_TAG).assertIsEnabled().performClick()
        compose.onNodeWithTag(io.celox.leitstand.ui.images.ATTACH_MENU_PHOTO_TAG).assertExists()
        compose.onNodeWithTag(io.celox.leitstand.ui.images.ATTACH_MENU_IMAGE_TAG).assertExists()
        compose.onNodeWithTag(io.celox.leitstand.ui.images.ATTACH_MENU_FILE_TAG).assertExists()
        compose.onNodeWithTag(io.celox.leitstand.ui.images.ATTACH_MENU_VOICE_TAG).assertExists()
    }

    @Test fun paperclipIsDisabledWhenBusyOrNotEnabled() {
        var busy by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var attached = 0
        compose.setContent {
            PromptEditor(onSend = {}, sentCount = 0, onImages = { attached++ }, onFiles = { attached++ }, hasAttachments = false, busy = busy, enabled = enabled)
        }
        busy = true
        compose.onNodeWithTag(PROMPT_ATTACH_TAG).assertIsNotEnabled().performClick()
        busy = false
        enabled = false
        compose.onNodeWithTag(PROMPT_ATTACH_TAG).assertIsNotEnabled().performClick()
        compose.onNodeWithTag(io.celox.leitstand.ui.images.ATTACH_MENU_FILE_TAG).assertDoesNotExist()
        assertEquals(0, attached)
    }

    @Test fun aPromptThatCouldNotBeSentStaysInTheField() {
        var ok = false
        val sent = mutableListOf<String>()
        setEditor(sent, result = { ok })
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput("keep me")
        compose.onNodeWithTag(PROMPT_SEND_TAG).performClick()
        compose.waitForIdle()
        assertEquals(1, sent.size)
        fieldIs("keep me")
        ok = true
        compose.onNodeWithTag(PROMPT_SEND_TAG).performClick()
        compose.waitForIdle()
        assertEquals(2, sent.size)
        fieldIs("")
    }

    @Test fun aRunningPrepareCountsAsSomethingToSend() {
        assertEquals(true, hasSendableImages(attached = 0, preparing = true))
        assertEquals(true, hasSendableImages(attached = 2, preparing = false))
        assertEquals(false, hasSendableImages(attached = 0, preparing = false))
    }

    @Test fun theFieldIsReadOnlyWhileBusyAndEmptyAfterASuccessfulSend() {
        var busy by mutableStateOf(false)
        val sent = mutableListOf<String>()
        compose.setContent {
            PromptEditor(onSend = { sent += it; sentCount++ }, sentCount = sentCount, onImages = {}, onFiles = {}, hasAttachments = false, busy = busy)
        }
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput("look")
        busy = true
        // Read-only: the text stays readable, but no input action is offered.
        compose.onNodeWithTag(PROMPT_FIELD_TAG).assert(SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsActions.SetText))
        compose.onNodeWithTag(PROMPT_FIELD_TAG).assert(SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsActions.InsertTextAtCursor))
        fieldIs("look")
        busy = false
        compose.onNodeWithTag(PROMPT_SEND_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf("look"), sent)
        fieldIs("")
    }

    @Test fun theFieldClearsWhenTheSentCountChangesNotOnSend() {
        val sent = mutableListOf<String>()
        compose.setContent {
            PromptEditor(onSend = { sent += it }, sentCount = sentCount, onImages = {}, onFiles = {}, hasAttachments = false, busy = false)
        }
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput("later")
        compose.onNodeWithTag(PROMPT_SEND_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf("later"), sent)
        fieldIs("later") // the send has not gone out yet
        sentCount++
        compose.waitForIdle()
        fieldIs("")
    }

    @Test fun aSendThatEndsWhileTheScreenIsRecreatedStillClearsTheField() {
        var shown by mutableStateOf(true)
        compose.setContent {
            // The editor leaves the composition with its saved state, as in an activity recreation.
            val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            if (shown) holder.SaveableStateProvider("editor") {
                PromptEditor(onSend = {}, sentCount = sentCount, onImages = {}, onFiles = {}, hasAttachments = false, busy = false)
            }
        }
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput("rotate me")
        compose.onNodeWithTag(PROMPT_SEND_TAG).performClick()
        shown = false
        compose.waitForIdle()
        sentCount++ // the view model finished while the screen was gone
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        fieldIs("")
    }

    @Test fun aRecreationWithoutASendKeepsTheText() {
        val restore = StateRestorationTester(compose)
        sentCount = 3
        restore.setContent {
            PromptEditor(onSend = {}, sentCount = sentCount, onImages = {}, onFiles = {}, hasAttachments = false, busy = false)
        }
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput("keep")
        restore.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        fieldIs("keep")
    }

    @Test fun aDraftRestoredAfterProcessDeathIsKeptUntilASend() {
        var shown by mutableStateOf(true)
        sentCount = 3
        compose.setContent {
            val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            if (shown) holder.SaveableStateProvider("editor") {
                PromptEditor(onSend = { sentCount++ }, sentCount = sentCount, onImages = {}, onFiles = {}, hasAttachments = false, busy = false)
            }
        }
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput("draft")
        shown = false
        compose.waitForIdle()
        sentCount = 0 // the process died: a fresh view model starts counting at 0
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        fieldIs("draft")
        compose.onNodeWithTag(PROMPT_SEND_TAG).performClick()
        compose.waitForIdle()
        fieldIs("")
    }

    @Test fun aiButtonSitsBelowPaperclipOptimizesDraftAndSupportsCancel() {
        val optimizedCalls = mutableListOf<String>()
        var cancelled = 0
        var optimizing by mutableStateOf(false)
        var injected by mutableStateOf<Pair<Int, String>?>(null)

        compose.setContent {
            PromptEditor(
                onSend = {},
                sentCount = 0,
                onImages = {},
                onFiles = {},
                hasAttachments = false,
                busy = false,
                injectedPrompt = injected,
                onOptimize = { optimizedCalls += it },
                optimizing = optimizing,
                onCancelOptimize = { cancelled++ },
            )
        }

        val attachBounds = compose.onNodeWithTag(PROMPT_ATTACH_TAG).fetchSemanticsNode().boundsInRoot
        val optimizeBounds = compose.onNodeWithTag(PROMPT_OPTIMIZE_TAG).fetchSemanticsNode().boundsInRoot
        val fieldBounds = compose.onNodeWithTag(PROMPT_FIELD_TAG).fetchSemanticsNode().boundsInRoot
        // Stacked directly beneath the paperclip, to the left of the prompt input field
        org.junit.Assert.assertTrue(optimizeBounds.top >= attachBounds.bottom - 1f)
        org.junit.Assert.assertTrue(optimizeBounds.right <= fieldBounds.left + 4f)

        // Disabled while empty, enabled once the user types or dictates text
        compose.onNodeWithTag(PROMPT_OPTIMIZE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(PROMPT_FIELD_TAG).performTextInput("Pommes Eingabefeld Mädels KI")
        compose.onNodeWithTag(PROMPT_OPTIMIZE_TAG).assertIsEnabled().performClick()
        assertEquals(listOf("Pommes Eingabefeld Mädels KI"), optimizedCalls)

        // While optimizing, send & attach lock, and tapping the spinner cancels
        optimizing = true
        compose.waitForIdle()
        compose.onNodeWithTag(PROMPT_SEND_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(PROMPT_ATTACH_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(PROMPT_OPTIMIZE_TAG).assertIsEnabled().performClick()
        assertEquals(1, cancelled)

        // Delivering the optimized prompt replaces the draft in the input field
        optimizing = false
        injected = 1 to "Optimierter KI-Prompt anhand des Session-Kontexts"
        compose.waitForIdle()
        fieldIs("Optimierter KI-Prompt anhand des Session-Kontexts")
    }
}
