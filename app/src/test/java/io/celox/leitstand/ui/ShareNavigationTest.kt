package io.celox.leitstand.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.LeitstandApp
import io.celox.leitstand.MainActivity
import io.celox.leitstand.R
import io.celox.leitstand.container
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.PendingShare
import io.celox.leitstand.images.PreparedAttachment
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeSshClient
import io.celox.leitstand.session.testKeyPair
import io.celox.leitstand.ui.terminal.terminalTestTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import java.io.File

@RunWith(AndroidJUnit4::class)
class ShareNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A share arriving while a session screen is open must not pop it (its upload / draft would be lost). */
    @Test fun aShareDoesNotPopAnOpenTerminal() {
        val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
        app.container.sshClientOverride = FakeSshClient()
        app.container.terminalBackendOverride = FakeBackendFactory()
        val share = PendingShare(
            prepare = { u -> PreparedAttachment(u.lastPathSegment!!, File("/nonexistent"), UploadName.Jpg, 1, null) },
            discardImage = {},
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        app.container.pendingShareOverride = share
        val host = HostEntity(id = 3, label = "mac", hostname = "mac.local", username = "alex", keyId = 1)
        val session = runBlocking { app.container.sessions.open(host, testKeyPair()) { true } }

        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_SESSION_ID, session.id),
        ).setup()
        compose.onNodeWithTag(terminalTestTag(session.id)).assertExists()

        controller.newIntent(
            Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://other.provider/a")),
        )
        compose.waitForIdle()

        compose.onNodeWithTag(terminalTestTag(session.id)).assertExists()
        assertEquals(1, share.images.value.size) // waiting, not lost
        controller.pause().stop().destroy()
    }

    /** Like the keys screen, the settings screen gives way to a share: the banner waits on the host list. */
    @Test fun aSharePopsTheSettingsScreen() {
        val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
        val share = PendingShare(
            prepare = { u -> PreparedAttachment(u.lastPathSegment!!, File("/nonexistent"), UploadName.Jpg, 1, null) },
            discardImage = {},
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        app.container.pendingShareOverride = share
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent(app, MainActivity::class.java)).setup()

        compose.onNodeWithContentDescription(app.getString(R.string.settings_title)).performClick()
        compose.onNodeWithText(app.getString(R.string.settings_updates)).assertExists()

        controller.newIntent(
            Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://other.provider/a")),
        )
        compose.waitForIdle()

        compose.onNodeWithText(app.getString(R.string.settings_updates)).assertDoesNotExist()
        compose.onNodeWithContentDescription(app.getString(R.string.settings_title)).assertExists() // host list's top bar
        assertEquals(1, share.images.value.size)
        controller.pause().stop().destroy()
    }
}
