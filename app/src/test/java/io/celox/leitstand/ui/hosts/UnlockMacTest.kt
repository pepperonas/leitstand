package io.celox.leitstand.ui.hosts

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.ComputerCommand
import io.celox.leitstand.iterm.ComputerState
import io.celox.leitstand.iterm.ComputerUi
import io.celox.leitstand.iterm.UnlockResult
import io.celox.leitstand.keys.LoadedPassword
import io.celox.leitstand.ui.theme.LeitstandTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** On Robolectric's small default screen: on larger ones any dialog with a text field never gets idle there. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "de")
class UnlockMacTest {
    @get:Rule val compose = createComposeRule()

    private class Kept(var text: String? = null, var possible: Boolean = true) : KeptPassword {
        var answer: LoadedPassword? = null
        var asked = 0
        override fun has() = text != null
        override fun canSave() = possible
        override suspend fun save(text: String): Boolean { this.text = text; return true }
        override suspend fun load(): LoadedPassword {
            asked++
            return (answer ?: LoadedPassword.Text(text!!)).also { if (it == LoadedPassword.Gone) text = null }
        }
        override fun forget() { text = null }
    }

    private val typed = mutableListOf<String>()
    private val sent = mutableListOf<ComputerCommand>()
    private var result: suspend () -> UnlockResult = { UnlockResult.Done }
    private lateinit var flow: UnlockFlow

    private fun show(kept: Kept, locked: Boolean = true, allowed: Boolean? = true) {
        compose.setContent {
            val scope = rememberCoroutineScope()
            flow = androidx.compose.runtime.remember { UnlockFlow(scope, kept) { typed += it; result() } }
            LeitstandTheme {
                ControlContent("MacBook", ComputerUi(ComputerState(5, false, locked, true, allowed)), { sent += it }, {}, unlock = flow)
                if (flow.entering) UnlockDialog("MacBook", flow.saved, kept.canSave(), flow::enter, flow::cancel)
            }
        }
    }

    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); compose.waitForIdle() }
    private fun type(text: String) = compose.onNodeWithTag(UNLOCK_FIELD_TAG).performTextInput(text)

    @Test fun enteringItEachTimeIsTheDefaultAndKeepsNothing() {
        val kept = Kept()
        show(kept)
        tap(CONTROL_UNLOCK_TAG)
        compose.onNodeWithTag(UNLOCK_ASK_TAG).assertIsSelected()
        compose.onNodeWithTag(UNLOCK_SEND_TAG).assertIsNotEnabled()
        type("geheim")
        tap(UNLOCK_SEND_TAG)
        assertEquals(listOf("geheim"), typed)
        assertNull(kept.text)
        compose.onNodeWithTag(CONTROL_FORGET_TAG).assertDoesNotExist()
        tap(CONTROL_UNLOCK_TAG)
        compose.onNodeWithTag(UNLOCK_FIELD_TAG).assertIsDisplayed()
    }

    @Test fun aKeptOneNeedsOnlyThePhonesPromptAndCanBeDeleted() {
        val kept = Kept()
        show(kept)
        tap(CONTROL_UNLOCK_TAG)
        type("geheim")
        tap(UNLOCK_KEEP_TAG)
        tap(UNLOCK_SEND_TAG)
        assertEquals("geheim", kept.text)
        tap(CONTROL_UNLOCK_TAG)
        assertEquals(1, kept.asked)
        assertEquals(listOf("geheim", "geheim"), typed)
        tap(CONTROL_FORGET_TAG)
        assertNull(kept.text)
    }

    @Test fun aWrongOneIsNeitherKeptNorRepeated() {
        val kept = Kept()
        result = { UnlockResult.Refused }
        show(kept)
        tap(CONTROL_UNLOCK_TAG)
        type("falsch")
        tap(UNLOCK_KEEP_TAG)
        tap(UNLOCK_SEND_TAG)
        assertNull(kept.text)
        assertEquals(1, typed.size)
        compose.onNodeWithText("Stimmt das Passwort?", substring = true).assertIsDisplayed()
    }

    @Test fun aKeptOneThatIsRefusedIsAskedForInsteadOfSentAgain() {
        val kept = Kept("alt")
        result = { UnlockResult.Refused }
        show(kept)
        tap(CONTROL_UNLOCK_TAG)
        tap(CONTROL_UNLOCK_TAG)
        assertEquals(listOf("alt"), typed)
        compose.onNodeWithTag(UNLOCK_KEEP_TAG).assertIsSelected()
        result = { UnlockResult.Done }
        type("neu")
        tap(UNLOCK_SEND_TAG)
        assertEquals("neu", kept.text)
    }

    @Test fun choosingToEnterItEachTimeDeletesTheKeptOne() {
        val kept = Kept("alt")
        result = { UnlockResult.Refused }
        show(kept)
        tap(CONTROL_UNLOCK_TAG)
        tap(CONTROL_UNLOCK_TAG)
        tap(UNLOCK_ASK_TAG)
        type("neu")
        tap(UNLOCK_SEND_TAG)
        assertNull(kept.text)
    }

    @Test fun cancellingThePromptSendsNothingAndALostKeyAsksAnew() {
        val kept = Kept("alt").apply { answer = LoadedPassword.Cancelled }
        show(kept)
        tap(CONTROL_UNLOCK_TAG)
        assertTrue(typed.isEmpty())
        compose.onNodeWithTag(UNLOCK_FIELD_TAG).assertDoesNotExist()
        kept.answer = LoadedPassword.Gone
        tap(CONTROL_UNLOCK_TAG)
        assertTrue(typed.isEmpty())
        compose.onNodeWithTag(UNLOCK_FIELD_TAG).assertIsDisplayed()
    }

    @Test fun oneAtATime() {
        val gate = CompletableDeferred<UnlockResult>()
        result = { gate.await() }
        show(Kept("alt"))
        tap(CONTROL_UNLOCK_TAG)
        compose.onNodeWithTag(CONTROL_UNLOCK_TAG).assertIsNotEnabled()
        compose.runOnIdle { flow.start(); flow.enter("x", false) }
        gate.complete(UnlockResult.Done)
        compose.waitForIdle()
        assertEquals(listOf("alt"), typed)
    }

    @Test fun withoutAScreenLockItCannotBeKept() {
        show(Kept(possible = false))
        tap(CONTROL_UNLOCK_TAG)
        compose.onNodeWithTag(UNLOCK_KEEP_TAG).assertIsNotEnabled()
        compose.onNodeWithText("Dafür braucht das Handy", substring = true).assertIsDisplayed()
    }

    @Test fun thePermissionIsSetUpWhileTheMacIsOpen() {
        show(Kept(), locked = false, allowed = false)
        compose.onNodeWithTag(CONTROL_LOCK_TAG).assertIsDisplayed()
        tap(CONTROL_SETUP_TAG)
        assertEquals(listOf<ComputerCommand>(ComputerCommand.UnlockSetup), sent)
        compose.onNodeWithText("Leitstand Unlock", substring = true).assertIsDisplayed()
    }

    @Test fun aLockedMacWithoutThePermissionSaysWhenItWorks() {
        show(Kept(), allowed = false)
        compose.onNodeWithTag(CONTROL_UNLOCK_TAG).assertDoesNotExist()
        compose.onNodeWithTag(CONTROL_SETUP_TAG).assertDoesNotExist()
        compose.onNodeWithText("noch nicht eingerichtet", substring = true).assertIsDisplayed()
    }
}
