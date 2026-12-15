package io.celox.leitstand.ui.hosts

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import io.celox.leitstand.ui.iterm.TAB_CLOSE_CONFIRM_TAG
import io.celox.leitstand.ui.iterm.TAB_MENU_CLOSE_TAG
import io.celox.leitstand.ui.iterm.TAB_MENU_RENAME_TAG
import io.celox.leitstand.ui.iterm.TAB_RENAME_CONFIRM_TAG
import io.celox.leitstand.ui.iterm.TAB_RENAME_FIELD_TAG
import io.celox.leitstand.ui.iterm.itermTabTag
import io.celox.leitstand.ui.theme.LeitstandTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Long press on a tab in the host list renames / closes the iTerm2 session through the helper. */
@RunWith(AndroidJUnit4::class)
// Default screen size: at w393dp-h852dp under LeitstandTheme, Robolectric loops forever measuring
// any OutlinedTextField in an AlertDialog (reproduced with a bare dialog, none of this feature's code).
class HostListTabManageTest {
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

    private fun sent(op: String): List<JSONObject> =
        String(helpers.last().sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }
            .filter { it.getString("op") == op }

    private fun start(caps: String) {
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
        helper.remote.write("""{"op":"hello","version":1,"iterm":"3.7.4","caps":[$caps]}""".toByteArray() + '\n'.code.toByte())
        helper.remote.write(
            """{"op":"tabs","tabs":[{"id":"S1","window":0,"tab":0,"title":"claude work","cwd":null,"tool":"claude","status":"done","cols":80,"rows":24}]}"""
                .toByteArray() + '\n'.code.toByte(),
        )
        helper.remote.flush()
        val vm = HostsViewModel(
            repo = repo,
            keys = KeyFactory(FakeKeyVault()),
            sessions = SessionManager(FakeSshClient(), scope, FakeBackendFactory()),
            bridgeRegistry = registry,
            bridgeHostIds = MutableStateFlow(setOf(hostId)),
        )
        compose.setContent { LeitstandTheme(darkTheme = true) { HostListScreen(vm = vm, onOpenKeys = {}, onOpenTerminal = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(itermTabTag("S1"))).fetchSemanticsNodes().isNotEmpty() }
    }

    /** The helper's caps reach the screen a moment after its tab list. */
    private fun awaitActions() = compose.waitUntil(5_000) {
        compose.onAllNodes(hasTestTag(itermTabTag("S1"))).fetchSemanticsNodes().singleOrNull()
            ?.config?.getOrElseNullable(SemanticsActions.CustomActions) { null }?.isNotEmpty() == true
    }

    @Test
    fun longPressRenamesTheSessionOnTheMac() {
        start(""""dirs","launch","mkdir","rename","close"""")
        awaitActions()
        compose.onNodeWithTag(itermTabTag("S1")).performTouchInput { longClick() }
        compose.onNodeWithTag(TAB_MENU_RENAME_TAG).performClick()
        compose.onNodeWithTag(TAB_RENAME_FIELD_TAG).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Build")) }
        compose.onNodeWithTag(TAB_RENAME_CONFIRM_TAG).performClick()
        compose.waitUntil(5_000) { sent("rename").isNotEmpty() }
        val r = sent("rename").single()
        check(r.getString("id") == "S1" && r.getString("name") == "Build") { r.toString() }
    }

    @Test
    fun longPressClosesTheSessionOnTheMac() {
        start(""""rename","close"""")
        awaitActions()
        compose.onNodeWithTag(itermTabTag("S1")).performTouchInput { longClick() }
        compose.onNodeWithTag(TAB_MENU_CLOSE_TAG).performClick()
        compose.onNodeWithTag(TAB_CLOSE_CONFIRM_TAG).performClick()
        compose.waitUntil(5_000) { sent("close").isNotEmpty() }
        check(sent("close").single().getString("id") == "S1")
    }

    @Test
    fun anOldHelperOffersNoMenu() {
        start(""""dirs","launch"""")
        compose.onNodeWithTag(itermTabTag("S1")).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_MENU_RENAME_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_MENU_CLOSE_TAG).assertDoesNotExist()
    }
}
