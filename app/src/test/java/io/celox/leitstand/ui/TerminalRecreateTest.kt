package io.celox.leitstand.ui

import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.LeitstandApp
import io.celox.leitstand.MainActivity
import io.celox.leitstand.container
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeSshClient
import io.celox.leitstand.session.testKeyPair
import io.celox.leitstand.ui.terminal.terminalTestTag
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalRecreateTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun sessionSurvivesActivityRecreate() {
        val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
        val client = FakeSshClient()
        app.container.sshClientOverride = client
        app.container.terminalBackendOverride = FakeBackendFactory()
        val host = HostEntity(id = 3, label = "mac", hostname = "mac.local", username = "alex", keyId = 1)
        val session = runBlocking { app.container.sessions.open(host, testKeyPair()) { true } }

        val intent = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_SESSION_ID, session.id)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            compose.onNodeWithTag(terminalTestTag(session.id)).assertExists()
            scenario.recreate()
            compose.onNodeWithTag(terminalTestTag(session.id)).assertExists()
            assertFalse(client.lastShell.isClosed)
            assertFalse(client.connections.last().isClosed)
            assertSame(session, app.container.sessions.sessions.value.single())
        }
    }
}
