package io.celox.leitstand.ui.hosts

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostPrefs
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.keys.FakeKeyVault
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeSshClient
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.ssh.HostResourceSnapshot
import io.celox.leitstand.ui.theme.LeitstandTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Tapping the host card folds its details; the terminal button opens the shell. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "en-w393dp-h852dp")
class HostCardCollapseTest {
    @get:Rule val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val db = Room.inMemoryDatabaseBuilder(context, LeitstandDatabase::class.java).allowMainThreadQueries().build()
    private val repo = HostRepository(db)
    private val client = FakeSshClient()
    private val keys = KeyFactory(FakeKeyVault())

    @org.junit.Before fun clearPrefs() {
        context.getSharedPreferences(HostPrefs.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() { scope.cancel(); db.close() }

    private fun host(): HostEntity {
        val keyId = runBlocking { repo.saveKey(keys.generateEd25519("k", requireUserAuth = false)) }
        val draft = HostEntity(label = "studio-mac", hostname = "mac.local", username = "dev", keyId = keyId)
        return draft.copy(id = runBlocking { repo.save(draft) })
    }

    private fun vm(prefs: HostPrefs, hostId: Long) = HostsViewModel(
        repo = repo, keys = keys,
        sessions = SessionManager(client, scope, FakeBackendFactory()),
        hostPrefs = prefs,
    ).also { it.seedTelemetry(hostId, snapshot) }

    private val snapshot = HostResourceSnapshot(
        os = "Darwin", arch = "arm64", cores = 10, cpuPercent = 28f,
        ramUsedBytes = 18L shl 30, ramTotalBytes = 32L shl 30,
        diskUsedBytes = 210L shl 30, diskTotalBytes = 500L shl 30,
        loadAvg = Triple(2.4f, 2.1f, 1.8f), uptimeSeconds = 90_000L, topProcesses = emptyList(),
    )

    private fun details(id: Long) = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(hostTelemetryStripTag(id)))
        .fetchSemanticsNodes().isNotEmpty()

    @Test fun tappingTheCardFoldsTheDetailsAndRemembersIt() {
        val h = host()
        val prefs = HostPrefs(context)
        val vm = vm(prefs, h.id)
        compose.setContent { LeitstandTheme(darkTheme = true) { HostListScreen(vm = vm, onOpenKeys = {}, onOpenTerminal = {}) } }
        compose.waitUntil(5_000) { details(h.id) }

        compose.onNodeWithText("studio-mac", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { h.id in vm.hiddenDetails.value }
        compose.waitUntil(5_000) { !details(h.id) }
        compose.waitForIdle()
        assertTrue("no shell opened by the tap", client.connections.isEmpty())
        assertTrue(prefs.detailsHidden(h.id))

        compose.onNodeWithText("studio-mac", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { details(h.id) }
        assertTrue(!prefs.detailsHidden(h.id))
    }

    @Test fun theTerminalButtonOpensTheShell() {
        val h = host()
        val sessions = SessionManager(client, scope, FakeBackendFactory())
        val open = runBlocking { sessions.open(h, io.celox.leitstand.session.testKeyPair()) { true } }
        val opened = mutableListOf<String>()
        val vm = HostsViewModel(repo = repo, keys = keys, sessions = sessions, hostPrefs = HostPrefs(context))
        vm.seedTelemetry(h.id, snapshot)
        compose.setContent { LeitstandTheme(darkTheme = true) { HostListScreen(vm = vm, onOpenKeys = {}, onOpenTerminal = { opened += it }) } }
        compose.waitUntil(5_000) { details(h.id) }
        compose.onNodeWithTag(hostShellTag(h.id)).performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertTrue(opened.single() == open.id)
        assertTrue("details stay as they were", details(h.id))
    }

    @Test fun aFoldedCardStartsFoldedAgain() {
        val h = host()
        val prefs = HostPrefs(context).also { it.setDetailsHidden(h.id, true) }
        val vm = vm(prefs, h.id)
        compose.setContent { LeitstandTheme(darkTheme = true) { HostListScreen(vm = vm, onOpenKeys = {}, onOpenTerminal = {}) } }
        // The list comes from the database: the first frames may still be without it.
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("studio-mac")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        assertTrue(!details(h.id))
    }

    @Test fun forgettingAHostForgetsTheFold() {
        val prefs = HostPrefs(context)
        prefs.setDetailsHidden(7L, true)
        prefs.forget(7L)
        assertTrue(!prefs.detailsHidden(7L))
    }
}
