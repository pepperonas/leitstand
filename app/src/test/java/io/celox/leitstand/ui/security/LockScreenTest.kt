package io.celox.leitstand.ui.security

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.ui.settings.APP_LOCK_SWITCH_TAG
import io.celox.leitstand.ui.settings.LockConfirm
import io.celox.leitstand.ui.settings.SecuritySection
import io.celox.leitstand.security.AppLock
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LockScreenTest {
    @get:Rule val compose = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun asksOnceByItselfThenOnTheButtonAndSaysWhenItFailed() {
        var asks = 0
        var answer = AuthResult.Cancelled
        compose.setContent { LockScreen(onUnlock = { r -> asks++; r(answer) }, onLeave = {}) }
        compose.waitForIdle()
        assertEquals(1, asks)
        compose.onNodeWithText("Leitstand is locked").assertIsDisplayed()
        answer = AuthResult.Failed
        compose.onNodeWithTag(LOCK_UNLOCK_TAG).performClick()
        assertEquals(2, asks)
        compose.onNodeWithText("Unlocking did not work. Try again.").assertIsDisplayed()
    }

    @Test fun theSwitchNeedsTheFingerprintBothWays() {
        val lock = AppLock(ctx)
        var answer = AuthResult.Success
        var asked = 0
        compose.setContent {
            SecuritySection(lock, confirm = LockConfirm { r -> asked++; r(answer) }, available = true)
        }
        val sw = compose.onNodeWithTag(APP_LOCK_SWITCH_TAG)
        sw.assertIsOff()
        sw.performClick()
        sw.assertIsOn()
        assertTrue(lock.enabled.value)
        answer = AuthResult.Failed
        sw.performClick()
        sw.assertIsOn() // a failed check does not switch it off
        compose.onNodeWithText("That did not work. The setting stays as it was.").assertIsDisplayed()
        answer = AuthResult.Cancelled
        sw.performClick()
        assertTrue(lock.enabled.value)
        answer = AuthResult.Success
        sw.performClick()
        assertFalse(lock.enabled.value)
        assertEquals(4, asked)
    }

    @Test fun withoutAScreenLockTheSwitchIsOffAndSaysWhy() {
        compose.setContent { SecuritySection(AppLock(ctx), confirm = LockConfirm { error("no prompt") }, available = false) }
        compose.onNodeWithTag(APP_LOCK_SWITCH_TAG).assertIsNotEnabled()
        compose.onNodeWithText("Set up a screen lock on this phone first.").assertIsDisplayed()
    }
}
