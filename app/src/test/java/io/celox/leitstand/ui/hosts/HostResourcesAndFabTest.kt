package io.celox.leitstand.ui.hosts

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.LaunchPrefs
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.data.SshKeyEntity
import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.keys.FakeKeyVault
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import io.celox.leitstand.session.FakeSshClient
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.ssh.HostResourceSnapshot
import io.celox.leitstand.ssh.HostResources
import io.celox.leitstand.ssh.TopProcess
import io.celox.leitstand.ui.settings.SETTINGS_ADD_HOST_TAG
import io.celox.leitstand.ui.settings.SettingsScreen
import io.celox.leitstand.ui.theme.LeitstandTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w393dp-h852dp")
class HostResourcesAndFabTest {
    @get:Rule val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = Room.inMemoryDatabaseBuilder(context, LeitstandDatabase::class.java).allowMainThreadQueries().build()
    private val repo = HostRepository(db)
    private val helpers = mutableListOf<FakeCommandChannel>()
    private val registry = BridgeRegistry({ h, _ ->
        val helper = FakeCommandChannel().also { helpers += it }
        ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = helper) }, io)
    })

    @After
    fun tearDown() {
        registry.closeAll()
        helpers.forEach { runCatching { it.remote.close() } }
        scope.cancel()
        io.cancel()
        db.close()
    }

    /** The card's button, the sheet, a tap that reaches the computer, and the pencil that moved into the sheet. */
    @Test
    fun theCardsControlButtonReachesTheComputer() {
        val keyId = runBlocking {
            repo.saveKey(SshKeyEntity(name = "k", type = "ssh-ed25519", publicKey = "ssh-ed25519 AAAA k",
                encryptedPrivateKey = byteArrayOf(1), iv = byteArrayOf(2), requiresUserAuth = false, createdAt = 1L))
        }
        val host = HostEntity(label = "studio-mac", hostname = "mac.local", username = "dev", keyId = keyId)
        val id = runBlocking { repo.save(host) }
        val bridge = FakeCommandChannel()
        val side = FakeCommandChannel()
        val opened = mutableListOf<String>()
        val reg = BridgeRegistry({ h, _ ->
            ItermBridge(h.id, { FakeConnection(FakeShellChannel(), commandFactory = { c -> opened += c; if ("--control" in c) side else bridge }) }, io)
        })
        fun FakeCommandChannel.say(line: String) { remote.write((line + "\n").toByteArray()); remote.flush() }
        reg.ensure(host.copy(id = id))
        bridge.say("""{"op":"hello","version":1,"iterm":"3.7.4","caps":["control"]}""")
        bridge.say("""{"op":"tabs","tabs":[]}""")
        val vm = HostsViewModel(repo = repo, keys = KeyFactory(FakeKeyVault()),
            sessions = SessionManager(FakeSshClient(), scope, FakeBackendFactory()),
            bridgeRegistry = reg, bridgeHostIds = MutableStateFlow(setOf(id)))
        compose.setContent {
            LeitstandTheme(darkTheme = true) { HostListScreen(vm = vm, onOpenKeys = {}, onOpenTerminal = {}, onOpenFiles = {}) }
        }
        fun shown(tag: String) = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        // (the main looper runs only while the rule is idling)
        fun wait(what: () -> Boolean) = compose.waitUntil(5_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); what() }
        compose.waitUntil(5_000) { shown(hostControlTag(id)) }
        compose.onNodeWithContentDescription("Edit studio-mac").assertDoesNotExist()
        compose.onNodeWithTag(hostControlTag(id)).performClick()
        wait { opened.any { "--control" in it } }
        side.say("""{"op":"control","done":0,"volume":40,"muted":false,"locked":false,"display":true}""")
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("40%")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(CONTROL_LOCK_TAG).performClick()
        wait { "\"lock\"" in String(side.sent) }
        compose.onNodeWithTag(CONTROL_EDIT_TAG).performClick()
        wait { side.isClosed && !shown(CONTROL_EDIT_TAG) }
        assertEquals(id, vm.editing.value?.id)
        reg.closeAll()
        listOf(bridge, side).forEach { runCatching { it.remote.close() } }
    }

    @Test
    fun fabStartsAgentAndTopMenuOpensAddHostAndTelemetryExpands() {
        val keyId = runBlocking {
            repo.saveKey(
                SshKeyEntity(
                    name = "k", type = "ssh-ed25519", publicKey = "ssh-ed25519 AAAA k",
                    encryptedPrivateKey = byteArrayOf(1), iv = byteArrayOf(2), requiresUserAuth = false, createdAt = 1L,
                ),
            )
        }
        val host = HostEntity(label = "studio-mac", hostname = "mac.local", username = "dev", keyId = keyId)
        val hostId = runBlocking { repo.save(host) }
        registry.ensure(host.copy(id = hostId))
        val helper = helpers.last()
        helper.remote.write("""{"op":"hello","version":1,"iterm":"3.7.4","caps":["dirs","launch"]}""".toByteArray() + '\n'.code.toByte())
        helper.remote.write("""{"op":"tabs","tabs":[]}""".toByteArray() + '\n'.code.toByte())
        helper.remote.flush()

        val vm = HostsViewModel(
            repo = repo,
            keys = KeyFactory(FakeKeyVault()),
            sessions = SessionManager(FakeSshClient(), scope, FakeBackendFactory()),
            bridgeRegistry = registry,
            bridgeHostIds = MutableStateFlow(setOf(hostId)),
            launchPrefs = LaunchPrefs(context),
            agentCommands = AgentCommands(context),
        )
        vm.seedTelemetry(
            hostId,
            HostResourceSnapshot(
                os = "Darwin", arch = "arm64", cores = 10, cpuPercent = 28f,
                ramUsedBytes = 18L shl 30, ramTotalBytes = 32L shl 30,
                diskUsedBytes = 210L shl 30, diskTotalBytes = 500L shl 30,
                loadAvg = Triple(2.4f, 2.1f, 1.8f), uptimeSeconds = 90_000L,
                topProcesses = listOf(TopProcess("claude", 18.5f), TopProcess("codex", 6.2f)),
            ),
            cpuHistory = listOf(14f, 22f, 35f, 28f),
        )

        var openedFiles: Long? = null
        var ledger = 0
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                HostListScreen(vm = vm, onOpenKeys = {}, onOpenTerminal = {}, onOpenFiles = { openedFiles = it }, onOpenLedger = { ledger++ })
            }
        }

        compose.onNode(androidx.compose.ui.test.hasContentDescription("History")).performClick()
        assertEquals(1, ledger)

        // 1. Compact live telemetry strip is visible; tapping expands the graphical telemetry deck.
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag(hostTelemetryStripTag(hostId))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(hostTelemetryStripTag(hostId)).performClick()
        compose.onNodeWithTag(hostTelemetryDeckTag(hostId)).assertIsDisplayed()
        compose.onNodeWithText("10 cores").assertIsDisplayed()
        compose.onNodeWithText("Top processes").assertIsDisplayed()

        // The folder icon on the host card opens that host's files.
        compose.onNodeWithTag(hostFilesTag(hostId)).performClick()
        assertEquals(hostId, openedFiles)

        // 2. The top bar holds only the settings: keys and "add host" live there.
        compose.onNodeWithContentDescription("Settings").assertIsDisplayed()
        compose.onNodeWithContentDescription("Keys").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").assertDoesNotExist()

        // 3. FAB is "Start agent" and opens the AgentLaunchSheet.
        compose.onNodeWithTag(START_AGENT_FAB_TAG).performClick()
        compose.onNodeWithText("Search folders").assertIsDisplayed()
    }

    @Test
    fun chartOpensDetailedLiveStats() {
        val snap = HostResourceSnapshot(
            os = "Darwin", arch = "arm64", cores = 10, cpuPercent = 30f,
            ramUsedBytes = 10L shl 30, ramTotalBytes = 16L shl 30,
            diskUsedBytes = 449L shl 30, diskTotalBytes = 460L shl 30,
            loadAvg = null, uptimeSeconds = null, topProcesses = emptyList(),
        )
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                HostResourcesSection(1, "Mac", HostResources.advance(null, snap), true, {})
            }
        }
        compose.onNodeWithText("Live details", substring = true).performClick()
        compose.onNodeWithText("Memory and storage").assertIsDisplayed()
        compose.onNodeWithText("11.0 GB remaining").assertExists()
    }

    @Test
    fun settingsScreenOffersAddHostButton() {
        var added = 0
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                SettingsScreen(onBack = {}, onAddHost = { added++ })
            }
        }
        compose.onNodeWithTag(SETTINGS_ADD_HOST_TAG).performClick()
        assertEquals(1, added)
    }
}
