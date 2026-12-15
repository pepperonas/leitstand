package io.celox.leitstand.ui.settings

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertTextContains
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.BuildConfig
import io.celox.leitstand.LeitstandApp
import io.celox.leitstand.R
import io.celox.leitstand.container
import io.celox.leitstand.ui.theme.LeitstandTheme
import io.celox.leitstand.update.CheckState
import io.celox.leitstand.update.UpdateControls
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
    private fun s(id: Int, vararg args: Any) = app.getString(id, *args)

    private class FakeControls(private val app: LeitstandApp) : UpdateControls {
        val enabledCalls = mutableListOf<Boolean>()
        var checks = 0
        override val checking = MutableStateFlow(CheckState.IDLE)
        override fun setEnabled(enabled: Boolean) {
            enabledCalls += enabled
            app.container.updateStore.enabled = enabled
        }
        override fun checkNow() { checks++ }
    }

    private val controls = FakeControls(app)
    private var backs = 0

    private fun show() = compose.setContent {
        LeitstandTheme { SettingsScreen(onBack = { backs++ }, controls = controls) }
    }

    @Test
    fun `both cards are shown, with the version from the build`() {
        show()
        compose.onNodeWithText(s(R.string.settings_updates)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.settings_about)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.about_made_by, AboutLinks.AUTHOR)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the switch shows the store and changes it`() {
        show()
        compose.onNodeWithTag(UPDATE_SWITCH_TAG).assertIsOn()
        compose.onNodeWithTag(UPDATE_SWITCH_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf(false), controls.enabledCalls)
        compose.onNodeWithTag(UPDATE_SWITCH_TAG).assertIsOff()
        // Switched off, there is nothing to check.
        compose.onNodeWithText(s(R.string.update_check_now)).assertDoesNotExist()
    }

    @Test
    fun `check now asks the scheduler, and shows that it is checking`() {
        show()
        compose.onNodeWithText(s(R.string.update_check_now)).performClick()
        assertEquals(1, controls.checks)
        controls.checking.value = CheckState.RUNNING
        compose.onNodeWithText(s(R.string.update_checking)).assertIsDisplayed()
        controls.checking.value = CheckState.WAITING
        compose.onNodeWithText(s(R.string.update_waiting_for_network)).assertIsDisplayed()
    }

    @Test
    fun `a known newer version shows the install card`() {
        app.container.updateStore.recordLatest("v9.9.9")
        show()
        compose.onNodeWithText(s(R.string.update_card_title, "9.9.9")).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.update_action_install)).assertIsDisplayed()
    }

    @Test
    fun `the open-source notices open as a list`() {
        show()
        compose.onNodeWithText(s(R.string.about_open_source)).performScrollTo().performClick()
        compose.onNodeWithText("sshj").assertIsDisplayed()
        compose.onNodeWithText("termlib").assertIsDisplayed()
    }

    @Test
    fun `licence rows are buttons, and an MIT row shows its notice`() {
        show()
        compose.onNodeWithText(s(R.string.about_open_source)).performScrollTo().performClick()
        compose.onNode(hasText("sshj") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertExists()
        compose.onNode(hasText("libvterm") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        compose.onNodeWithText("Paul Evans", substring = true).assertExists()
    }

    @Test
    fun `agent commands can be edited and reset`() {
        show()
        val field = compose.onNodeWithTag(agentCommandTag(io.celox.leitstand.iterm.Tool.Codex))
        field.performScrollTo().assertTextContains("codex --dangerously-bypass-approvals-and-sandbox")
        field.performTextReplacement("codex --no-daemon --dangerously-bypass-approvals-and-sandbox")
        assertEquals("codex --no-daemon --dangerously-bypass-approvals-and-sandbox",
            app.container.agentCommands.commandFor(io.celox.leitstand.iterm.Tool.Codex))
        compose.onNodeWithTag(agentResetTag(io.celox.leitstand.iterm.Tool.Codex)).performScrollTo().performClick()
        field.assertTextContains("codex --dangerously-bypass-approvals-and-sandbox")
        assertEquals("codex --dangerously-bypass-approvals-and-sandbox",
            app.container.agentCommands.commandFor(io.celox.leitstand.iterm.Tool.Codex))
        // Emptied, the default is started (the field says so).
        field.performTextReplacement("")
        assertEquals("codex --dangerously-bypass-approvals-and-sandbox",
            app.container.agentCommands.commandFor(io.celox.leitstand.iterm.Tool.Codex))
    }

    /** The mascot greets in About; the launcher layers it replaced are gone from the card. */
    @Test
    fun `about shows the mascot`() {
        show()
        compose.onNodeWithTag(ABOUT_MASCOT_TAG).performScrollTo().assertIsDisplayed()
        val src = java.io.File(
            (java.io.File("src/main").takeIf { it.exists() } ?: java.io.File("app/src/main")),
            "java/io/celox/leitstand/ui/settings/AboutSection.kt",
        ).readText()
        assertEquals(false, src.contains("R.drawable.ic_launcher_"))
    }

    @Test
    fun `notification switches default to on and persist toggles`() {
        val prefs = app.container.notificationPrefs
        prefs.setAgentWaiting(true)
        prefs.setAgentDone(true)
        show()
        compose.onNodeWithText(s(R.string.settings_notifications)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(NOTIFICATION_WAITING_SWITCH_TAG).performScrollTo().assertIsOn().performClick()
        compose.onNodeWithTag(NOTIFICATION_WAITING_SWITCH_TAG).assertIsOff()
        assertEquals(false, prefs.agentWaiting.value)

        compose.onNodeWithTag(NOTIFICATION_DONE_SWITCH_TAG).performScrollTo().assertIsOn().performClick()
        compose.onNodeWithTag(NOTIFICATION_DONE_SWITCH_TAG).assertIsOff()
        assertEquals(false, prefs.agentDone.value)
    }

    @Test
    fun `back goes back`() {
        show()
        compose.onNodeWithContentDescription(s(R.string.back)).performClick()
        assertEquals(1, backs)
    }
}
