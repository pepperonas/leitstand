package io.celox.leitstand.ui.iterm

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.R
import io.celox.leitstand.iterm.Recap
import io.celox.leitstand.iterm.RecapResult
import io.celox.leitstand.iterm.RecapSuggestion
import io.celox.leitstand.iterm.Tool
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecapSheetTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun text(id: Int) = context.getString(id)

    private val recap = Recap("The login works again.", listOf("Fixed the login"), emptyList(), "Only tested on one phone.",
        listOf(RecapSuggestion("Test the tablet", "Untested so far.", "Test the login\non a tablet."),
            RecapSuggestion("Release it", "If you are in a hurry.", "Prepare the release.")), Tool.Claude, screenOnly = false)

    @Test fun eachPromptIsCopiedWordForWordAndOnlyTheLastIsMarked() {
        compose.setContent { RecapContent(RecapState.Ready(recap), onAgain = {}) }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        recap.suggestions.forEachIndexed { i, s ->
            compose.onNodeWithTag(recapCopyTag(i)).performScrollTo().performClick()
            assertEquals(s.prompt, clipboard.primaryClip!!.getItemAt(0).text.toString())
            compose.onNodeWithTag(recapCopyTag(i)).assertTextEquals(text(R.string.recap_copied))
            compose.onNodeWithTag(recapCopyTag(1 - i)).assertTextEquals(text(R.string.recap_copy))
        }
    }

    @Test fun emptyPartsAndTheScreenHintAreLeftOut() {
        compose.setContent { RecapContent(RecapState.Ready(recap), onAgain = {}) }
        compose.onNodeWithText(recap.headline).assertExists()
        compose.onNodeWithText(text(R.string.recap_done)).assertExists()
        compose.onNodeWithText(text(R.string.recap_open)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.recap_screen_only), substring = true).assertDoesNotExist()
    }

    @Test fun aFailureCanBeTriedAgain() {
        var again = 0
        compose.setContent { RecapContent(recapState(RecapResult.Failed("recap_failed")), onAgain = { again++ }) }
        compose.onNodeWithText(text(R.string.recap_failed)).assertExists()
        compose.onNodeWithTag(RECAP_AGAIN_TAG).performClick()
        assertEquals(1, again)
    }
}
