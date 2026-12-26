package io.celox.leitstand

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Intent
import android.net.Uri
import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.PendingShare
import io.celox.leitstand.images.PreparedAttachment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import java.security.Security

@RunWith(AndroidJUnit4::class)
class MainActivityTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun launches() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            val title = ApplicationProvider.getApplicationContext<LeitstandApp>().getString(R.string.app_name)
            compose.onNodeWithText(title).assertIsDisplayed()
        }
    }

    /** Another app must not choose the screen: Navigation would follow a route in the intent by itself. */
    @Test
    fun anIntentCannotPickAScreen() {
        val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
        val route = "android-app://androidx.navigation/" + io.celox.leitstand.ui.Routes.SETTINGS
        val byAddress = Intent(app, MainActivity::class.java).setData(Uri.parse(route))
        val byId = Intent(app, MainActivity::class.java)
            .putExtra("android-support-nav:controller:deepLinkIds", intArrayOf(route.hashCode()))
        for (intent in listOf(byAddress, byId)) {
            val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
            compose.onNodeWithText(app.getString(R.string.app_name)).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.settings_security)).assertDoesNotExist()
            // Nor when it arrives later and the activity is then recreated.
            controller.newIntent(Intent(intent).apply { if (this.data == null) putExtra("android-support-nav:controller:deepLinkIds", intArrayOf(route.hashCode())) else data = Uri.parse(route) })
            controller.recreate()
            compose.onNodeWithText(app.getString(R.string.app_name)).assertIsDisplayed()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun withTheLockOnTheAppOpensCoveredAndNothingOfTheAppIsComposed() {
        val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
        app.getSharedPreferences(io.celox.leitstand.security.AppLock.PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", true).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag(io.celox.leitstand.ui.security.LOCK_SCREEN_TAG).assertExists()
            compose.onNodeWithText(app.getString(R.string.lock_title)).assertIsDisplayed()
            // The app's screens are not composed while locked (dialogs would be windows above the lock).
            compose.onNodeWithText(app.getString(R.string.app_name)).assertDoesNotExist()
            app.container.appLock.unlocked()
            compose.onNodeWithText(app.getString(R.string.app_name)).assertIsDisplayed()
        }
    }

    @Test
    fun lockingKeepsTheScreenTheUserWasOn() {
        val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
        app.container.appLock.setEnabled(true)
        ActivityScenario.launch(MainActivity::class.java).use {
            val settings = app.getString(R.string.settings_title)
            compose.onNodeWithContentDescription(settings).performClick()
            compose.onNodeWithText(app.getString(R.string.settings_security)).assertExists()
            app.container.appLock.lockNow()
            compose.onNodeWithTag(io.celox.leitstand.ui.security.LOCK_SCREEN_TAG).assertExists()
            compose.onNodeWithText(app.getString(R.string.settings_security)).assertDoesNotExist()
            app.container.appLock.unlocked()
            compose.onNodeWithText(settings).assertIsDisplayed() // still in Settings, not back at the host list
        }
    }

    // --- Share target: images other apps send wait in the container's PendingShare ---

    private val offered = mutableListOf<String>()
    private val discardedShare = mutableListOf<String>()
    private val share = PendingShare(
        prepare = { u ->
            offered += u.toString()
            PreparedAttachment(u.lastPathSegment!!, File("/nonexistent/x"), UploadName.Jpg, 1, null)
        },
        discardImage = { discardedShare += it.id },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )

    private fun app() = ApplicationProvider.getApplicationContext<LeitstandApp>().also { it.container.pendingShareOverride = share }

    private fun uri(name: String) = Uri.parse("content://other.provider/$name")

    private fun sendIntent(vararg names: String): Intent {
        val ctx = app()
        return Intent(ctx, MainActivity::class.java).apply {
            if (names.size == 1) {
                action = Intent.ACTION_SEND
                putExtra(Intent.EXTRA_STREAM, uri(names[0]))
            } else {
                action = Intent.ACTION_SEND_MULTIPLE
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(names.map(::uri)))
            }
            type = "image/png"
        }
    }

    @Test
    fun launchingWithSendFillsThePendingShare() {
        ActivityScenario.launch<MainActivity>(sendIntent("a")).use {
            assertEquals(listOf("a"), share.images.value.map { img -> img.id })
        }
    }

    @Test
    fun sendMultipleOffersEveryUri() {
        ActivityScenario.launch<MainActivity>(sendIntent("a", "b")).use {
            assertEquals(listOf("a", "b"), share.images.value.map { img -> img.id })
        }
    }

    @Test
    fun recreationDoesNotOfferTwice() {
        ActivityScenario.launch<MainActivity>(sendIntent("a")).use { scenario ->
            share.take()
            scenario.recreate()
            assertTrue(share.images.value.isEmpty())
            assertEquals(1, offered.size)
        }
    }

    @Test
    fun anIntentWithoutStreamIsIgnored() {
        val ctx = app()
        val intent = Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("image/png")
        ActivityScenario.launch<MainActivity>(intent).use {
            assertTrue(share.images.value.isEmpty())
            assertTrue(offered.isEmpty())
        }
    }

    @Test
    fun anIntentReplayedFromRecentsIsNotOfferedAgain() {
        val intent = sendIntent("a").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        ActivityScenario.launch<MainActivity>(intent).use {
            assertTrue(offered.isEmpty())
            assertTrue(share.images.value.isEmpty())
        }
    }

    @Test
    fun aFileUriShareIsNeverPrepared() {
        val ctx = app()
        val intent = Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///data/data/io.celox.leitstand/databases/leitstand.db"))
        ActivityScenario.launch<MainActivity>(intent).use {
            assertTrue(offered.isEmpty())
        }
    }

    @Test
    fun aShareWhileRunningReplacesThePendingOne() {
        app()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.newIntent(sendIntent("early"))
        assertEquals(listOf("early"), share.images.value.map { img -> img.id })
        controller.newIntent(sendIntent("late"))
        assertEquals(listOf("late"), share.images.value.map { img -> img.id })
        assertEquals("the first share's files are gone", listOf("early"), discardedShare)
        controller.pause().stop().destroy()
    }

    /** sshj needs the full BouncyCastle provider in front of the platform ones (entscheidungen.md). */
    @Test
    fun appStartInstallsFullBouncyCastleFirst() {
        ApplicationProvider.getApplicationContext<LeitstandApp>()
        val first = Security.getProviders().first()
        assertEquals("BC", first.name)
        assertTrue(first is org.bouncycastle.jce.provider.BouncyCastleProvider)
    }
}
