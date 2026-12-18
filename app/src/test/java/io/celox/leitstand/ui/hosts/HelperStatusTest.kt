package io.celox.leitstand.ui.hosts

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.BuildConfig
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.data.SshKeyEntity
import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.HelperState
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.keys.FakeKeyVault
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import io.celox.leitstand.session.FakeSshClient
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.ui.theme.LeitstandTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The helper's version on the host card and in the edit sheet, and the update button. */
@RunWith(AndroidJUnit4::class)
class HelperStatusTest {
    @get:Rule val compose = createComposeRule()

    private val expected = BuildConfig.EXPECTED_HELPER

    // --- the parts on their own ---------------------------------------------------------------

    private fun banner(info: HelperInfo?, update: HelperUpdate = HelperUpdate.Idle, onUpdate: () -> Unit = {}) =
        compose.setContent { LeitstandTheme(darkTheme = true) { HelperBanner(7L, info, update, onUpdate) } }

    @Test fun outdatedWithUpdateShowsTheButton() {
        var taps = 0
        banner(HelperInfo(HelperState.Outdated, "0.7.0", canUpdate = true)) { taps++ }
        compose.onNodeWithText("Helper 0.7.0 · update to $expected").assertExists()
        compose.onNodeWithTag(HELPER_UPDATE_TAG).performClick()
        assertEquals(1, taps)
        compose.onNodeWithTag(HELPER_COMMAND_TAG).assertDoesNotExist()
    }

    @Test fun olderHelperShowsTheCommandInstead() {
        banner(HelperInfo(HelperState.Outdated, null, canUpdate = false))
        compose.onNodeWithTag(HELPER_UPDATE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(HELPER_COMMAND_TAG).assertExists()
        compose.onNodeWithText("git pull && mac/install.sh", substring = true).assertExists()
    }

    @Test fun currentShowsNothingOnTheCard() {
        banner(HelperInfo(HelperState.Current, expected, canUpdate = true))
        compose.onNodeWithTag(helperBannerTag(7L)).assertDoesNotExist()
    }

    @Test fun runningAndFailed() {
        var update by androidx.compose.runtime.mutableStateOf<HelperUpdate>(HelperUpdate.Running)
        compose.setContent {
            LeitstandTheme(darkTheme = true) { HelperBanner(7L, HelperInfo(HelperState.Outdated, "0.7.0", true), update) {} }
        }
        compose.onNodeWithTag(HELPER_UPDATE_TAG).assertIsNotEnabled()
        compose.onNodeWithText("Updating …").assertExists()
        update = HelperUpdate.Failed("checksum does not match")
        compose.onNodeWithText("Update failed: checksum does not match").assertExists()
        compose.onNodeWithTag(HELPER_UPDATE_TAG).assertExists()
    }

    @Test fun statusRowAlwaysSaysSomething() {
        var info by androidx.compose.runtime.mutableStateOf<HelperInfo?>(HelperInfo(HelperState.Current, expected, true))
        compose.setContent { LeitstandTheme(darkTheme = true) { HelperStatusRow(info, HelperUpdate.Idle) {} } }
        compose.onNodeWithText("Helper $expected · up to date").assertExists()
        info = null
        compose.onNodeWithText("Helper: not connected").assertExists()
    }

    // --- the whole way, through the host list ----------------------------------------------

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = Room.inMemoryDatabaseBuilder(context, LeitstandDatabase::class.java).allowMainThreadQueries().build()
    private val repo = HostRepository(db)
    private val helpers = java.util.Collections.synchronizedList(mutableListOf<FakeCommandChannel>())
    private val registry = BridgeRegistry({ h, _ ->
        val helper = FakeCommandChannel().also { helpers += it }
        ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = helper) }, io)
    })

    private var activeVm: HostsViewModel? = null

    @After
    fun tearDown() {
        activeVm?.viewModelScope?.cancel()
        registry.closeAll()
        helpers.forEach { runCatching { it.remote.close() } }
        scope.cancel()
        io.cancel()
        db.close()
    }

    private fun tick() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))

    private fun FakeCommandChannel.say(line: String) {
        remote.write((line + "\n").toByteArray()); remote.flush()
    }

    private fun FakeCommandChannel.sent(op: String): List<JSONObject> =
        String(sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }.filter { it.getString("op") == op }

    private class Setup(val vm: HostsViewModel, val host: HostEntity, val first: FakeCommandChannel)

    /** A host whose helper 0.7.0 can update itself; the update button tapped and answered. */
    private fun tappedUpdate(): Setup {
        val keyId = runBlocking {
            repo.saveKey(SshKeyEntity(name = "k", type = "ssh-ed25519", publicKey = "ssh-ed25519 AAAA k",
                encryptedPrivateKey = byteArrayOf(1), iv = byteArrayOf(2), requiresUserAuth = false, createdAt = 1L))
        }
        val draft = HostEntity(label = "studio-mac", hostname = "mac.local", username = "dev", keyId = keyId)
        val host = draft.copy(id = runBlocking { repo.save(draft) })
        registry.ensure(host)
        val first = helpers.last()
        first.say("""{"op":"hello","version":1,"iterm":"3.7.4","helper":"0.7.0","caps":["update"]}""")
        first.say("""{"op":"tabs","tabs":[]}""")
        val vm = HostsViewModel(
            repo = repo, keys = KeyFactory(FakeKeyVault()),
            sessions = SessionManager(FakeSshClient(), scope, FakeBackendFactory()),
            bridgeRegistry = registry, bridgeHostIds = MutableStateFlow(setOf(host.id)),
        )
        activeVm = vm
        compose.setContent { LeitstandTheme(darkTheme = true) { HostListScreen(vm = vm, onOpenKeys = {}, onOpenTerminal = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(HELPER_UPDATE_TAG)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(HELPER_UPDATE_TAG).performClick()
        compose.waitUntil(5_000) { first.sent("update").isNotEmpty() }
        val req = first.sent("update").single()
        assertEquals(ItermBridge.releaseTag(), req.getString("tag"))
        first.say("""{"op":"updated","req":"${req.getString("req")}","version":"$expected"}""")
        first.remoteExit(0) // the daemon ends and launchd starts the new one
        return Setup(vm, host, first)
    }

    private fun FakeCommandChannel.ready(version: String) {
        say("""{"op":"hello","version":1,"iterm":"3.7.4","helper":"$version","caps":["update"]}""")
        say("""{"op":"tabs","tabs":[]}""")
    }

    /** Outdated helper → tap → `update` → `updated`, daemon restarts → new bridge with the new version. */
    @Test fun updateFromTheHostCard() {
        val s = tappedUpdate()
        // The app waits for the daemon's restart; Robolectric's main clock only moves when told.
        compose.waitUntil(15_000) { tick(); helpers.size >= 2 }
        helpers.last().ready(expected)
        compose.waitUntil(15_000) { tick(); compose.onAllNodes(hasTestTag(helperBannerTag(s.host.id))).fetchSemanticsNodes().isEmpty() }
        assertEquals(HelperState.Current, s.vm.bridgeHelpers.value[s.host.id]?.state)
    }

    /** The old daemon may still answer once before it exits: only the new version ends the wait. */
    @Test fun theOldHelperAnsweringIsNotSuccess() {
        val s = tappedUpdate()
        compose.waitUntil(15_000) { tick(); helpers.size >= 2 }
        helpers.last().ready("0.7.0")
        compose.waitUntil(15_000) { tick(); helpers.size >= 3 }
        assertEquals(HelperUpdate.Running, s.vm.helperUpdates.value[s.host.id])
        helpers.last().ready(expected)
        compose.waitUntil(15_000) { tick(); s.vm.helperUpdates.value[s.host.id] == null }
    }

    /** A host deleted during the update does not get its bridge back. */
    @Test fun deletingTheHostStopsTheUpdate() {
        val s = tappedUpdate()
        // Wait for Room to publish the deletion before closing the in-memory database.
        compose.waitUntil(5_000) { s.vm.rows.value?.size == 1 }
        s.vm.delete(s.host)
        compose.waitUntil(5_000) { tick(); runBlocking { repo.hosts.first().isEmpty() } }
        repeat(60) { tick() } // well past every reconnect attempt
        compose.waitForIdle()
        assertEquals(null, registry.bridge(s.host.id))
        assertEquals(1, helpers.size)
        assertEquals(null, s.vm.helperUpdates.value[s.host.id])
    }

    /** A failure from before does not linger once the helper is current (e.g. installed by hand). */
    @Test fun aStaleFailureIsHiddenWhenCurrent() {
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Column {
                    HelperBanner(7L, HelperInfo(HelperState.Current, expected, true), HelperUpdate.Failed("x")) {}
                    HelperStatusRow(HelperInfo(HelperState.Current, expected, true), HelperUpdate.Failed("x")) {}
                }
            }
        }
        compose.onNodeWithTag(helperBannerTag(7L)).assertDoesNotExist()
        compose.onNodeWithText("Update failed: x").assertDoesNotExist()
        compose.onNodeWithTag(HELPER_UPDATE_TAG).assertDoesNotExist()
    }
}
