package io.celox.leitstand.ui.hosts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.ComputerCommand
import io.celox.leitstand.iterm.ComputerState
import io.celox.leitstand.iterm.ComputerUi
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "de-w360dp-h740dp")
class ControlSheetTest {
    @get:Rule val compose = createComposeRule()
    private val sent = mutableListOf<ComputerCommand>()
    private var edited = 0
    private var ui by mutableStateOf(ComputerUi(ComputerState(63, false, false, true)))

    private fun show() = compose.setContent { LeitstandTheme { ControlContent("MacBook", ui, { sent += it }, { edited++ }) } }

    @Test fun everyButtonSendsItsCommand() {
        show()
        compose.onNodeWithText("Entsperrt").assertIsDisplayed()
        compose.onNodeWithText("63 %").assertIsDisplayed()
        compose.onNodeWithTag(CONTROL_MUTE_TAG).assertIsOff().performClick()
        compose.onNodeWithTag(CONTROL_DOWN_TAG).performClick()
        compose.onNodeWithTag(CONTROL_UP_TAG).performClick()
        compose.onNodeWithTag(CONTROL_VOLUME_TAG).performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        compose.onNodeWithText("Bildschirm aus").performClick()
        compose.onNodeWithText("Sperren").performClick()
        assertEquals(listOf(ComputerCommand.Mute(true), ComputerCommand.Volume(57), ComputerCommand.Volume(69), ComputerCommand.Volume(20),
            ComputerCommand.Display(false), ComputerCommand.Lock), sent)
        compose.onNodeWithTag(CONTROL_EDIT_TAG).performClick()
        assertEquals(1, edited)
    }

    @Test fun aLockedMacIsWokenButNotUnlocked() {
        ui = ComputerUi(ComputerState(63, true, true, false))
        show()
        compose.onNodeWithText("Gesperrt, Bildschirm aus").assertIsDisplayed()
        compose.onNodeWithText("stumm").assertIsDisplayed()
        compose.onNodeWithTag(CONTROL_LOCK_TAG).assertIsNotEnabled()
        compose.onNodeWithText("Entsperren geht nur am Mac selbst.").assertIsDisplayed()
        compose.onNodeWithText("Bildschirm an").performClick()
        assertEquals(listOf<ComputerCommand>(ComputerCommand.Display(true)), sent)
    }

    @Test fun withoutAnAnswerOnlyEditingWorks() {
        ui = ComputerUi(offline = true)
        show()
        compose.onNodeWithText("Nicht erreichbar", substring = true).assertIsDisplayed()
        for (t in listOf(CONTROL_MUTE_TAG, CONTROL_DOWN_TAG, CONTROL_UP_TAG, CONTROL_VOLUME_TAG, CONTROL_DISPLAY_TAG, CONTROL_LOCK_TAG))
            compose.onNodeWithTag(t).assertIsNotEnabled()
        compose.onNodeWithTag(CONTROL_EDIT_TAG).assertIsEnabled()
    }

    @Test fun anOutputWithItsOwnVolumeSaysSo() {
        ui = ComputerUi(ComputerState(null, null, false, true), failed = true)
        show()
        compose.onNodeWithText("nur am Ausgabegerät").assertIsDisplayed()
        compose.onNodeWithText("Das hat nicht geklappt.").assertIsDisplayed()
        compose.onNodeWithTag(CONTROL_VOLUME_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(CONTROL_LOCK_TAG).assertIsEnabled()
    }
}
