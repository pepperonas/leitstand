package io.celox.leitstand.ui.hosts

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.LeitstandApp
import io.celox.leitstand.MainActivity
import io.celox.leitstand.R
import io.celox.leitstand.container
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The start screen offers an update only when a newer version is known and the check is on. */
@RunWith(AndroidJUnit4::class)
class HostListUpdateBannerTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
    private fun title(v: String) = app.getString(R.string.update_card_title, v)

    @Test fun aNewerVersionIsOffered() {
        app.container.updateStore.recordLatest("v9.9.9")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText(title("9.9.9")).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.update_action_install)).assertIsDisplayed()
        }
    }

    @Test fun anOfferAsksForTheNotificationPermissionOnce() {
        app.container.updateStore.recordLatest("v9.9.9")
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            compose.onNodeWithText(title("9.9.9")).assertIsDisplayed()
            sc.onActivity { a ->
                val asked = org.robolectric.Shadows.shadowOf(a).lastRequestedPermission
                assertEquals(listOf(android.Manifest.permission.POST_NOTIFICATIONS), asked?.requestedPermissions?.toList())
            }
        }
        assertTrue(app.container.updateStore.notificationAsked)
        // Shown again later: not asked a second time.
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            compose.onNodeWithText(title("9.9.9")).assertIsDisplayed()
            sc.onActivity { a -> assertNull(org.robolectric.Shadows.shadowOf(a).lastRequestedPermission) }
        }
    }

    @Test fun noOfferNoPermissionQuestion() {
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            compose.onNodeWithText(app.getString(R.string.app_name)).assertIsDisplayed()
            sc.onActivity { a -> assertNull(org.robolectric.Shadows.shadowOf(a).lastRequestedPermission) }
        }
        assertFalse(app.container.updateStore.notificationAsked)
    }

    @Test fun switchedOffNothingIsOffered() {
        app.container.updateStore.recordLatest("v9.9.9")
        app.container.updateStore.enabled = false
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText(app.getString(R.string.app_name)).assertIsDisplayed()
            compose.onNodeWithText(title("9.9.9")).assertDoesNotExist()
        }
    }

    @Test fun theRunningOrAPreReleaseIsNotOffered() {
        for (seen in listOf("v0.0.1", "v9.9.9-rc.1")) {
            app.container.updateStore.recordLatest(seen)
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.onNodeWithText(app.getString(R.string.app_name)).assertIsDisplayed()
                compose.onNodeWithText(app.getString(R.string.update_action_install)).assertDoesNotExist()
            }
        }
    }
}
