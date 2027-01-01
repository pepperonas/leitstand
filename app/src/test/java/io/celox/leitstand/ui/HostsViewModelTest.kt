package io.celox.leitstand.ui

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.data.SshKeyEntity
import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.ImagePrepareError
import io.celox.leitstand.images.PendingShare
import io.celox.leitstand.images.PreparedAttachment
import io.celox.leitstand.keys.FakeKeyVault
import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeSshClient
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.session.TerminalSession
import io.celox.leitstand.session.testKeyPair
import io.celox.leitstand.ui.hosts.HostsViewModel
import io.celox.leitstand.ui.keys.KeysViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class HostsViewModelTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), LeitstandDatabase::class.java,
    ).allowMainThreadQueries().build()
    private val repo = HostRepository(db)
    private val keys = KeyFactory(FakeKeyVault())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = FakeSshClient()
    private val sessions = SessionManager(client, scope, FakeBackendFactory())

    @After fun tearDown() {
        scope.cancel()
        db.close()
    }

    /** Runs the main looper (viewModelScope) until [cond] holds. */
    private fun idleUntil(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!cond()) {
            if (System.currentTimeMillis() > until) fail("timed out waiting for $what")
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test fun pendingShareCountIsExposedAndDiscardEmptiesIt() {
        val discarded = mutableListOf<String>()
        val share = PendingShare(
            prepare = { u -> PreparedAttachment(u.lastPathSegment!!, java.io.File("/nonexistent"), UploadName.Jpg, 1, null) },
            discardImage = { discarded += it.id },
            scope = scope,
        )
        val vm = HostsViewModel(repo, keys, sessions, pendingShare = share)
        assertEquals(0, vm.shareCount.value)
        share.offer(listOf(android.net.Uri.parse("content://p/a"), android.net.Uri.parse("content://p/b")))
        idleUntil("count") { vm.shareCount.value == 2 }
        vm.discardShare()
        idleUntil("empty") { vm.shareCount.value == 0 }
        assertEquals(listOf("a", "b"), discarded)
    }

    @Test fun aRefusedShareIsReportedOnceAndMessagesGoOutPerCause() {
        val share = PendingShare(
            prepare = { throw ImagePrepareError.NotAnImage() }, discardImage = {}, scope = scope,
        )
        val vm = HostsViewModel(repo, keys, sessions, pendingShare = share)
        val got = mutableListOf<UiText>()
        val c = scope.launch { vm.messages.collect { got += it } }
        share.offer(listOf(android.net.Uri.parse("content://p/a"), android.net.Uri.parse("content://p/b")))
        idleUntil("report") { vm.shareReport.value != null }
        vm.consumeReport()
        idleUntil("message") { got.isNotEmpty() }
        assertEquals(listOf(io.celox.leitstand.R.string.image_rejected_not_image), got.map { it.id })
        assertEquals(null, vm.shareReport.value)
        vm.consumeReport() // a second screen finds nothing left
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, got.size)
        assertEquals(0, vm.shareCount.value)
        c.cancel()
    }

    @Test fun deletingHostClosesItsSessions() {
        val keyId = runBlocking {
            repo.saveKey(SshKeyEntity(name = "k", type = "ssh-ed25519", publicKey = "ssh-ed25519 AAAA k",
                encryptedPrivateKey = byteArrayOf(1), iv = byteArrayOf(2), requiresUserAuth = false, createdAt = 1L))
        }
        val hostId = runBlocking { repo.save(HostEntity(label = "mac", hostname = "mac.local", username = "m", keyId = keyId)) }
        val other = runBlocking { repo.save(HostEntity(label = "pi", hostname = "pi.local", username = "m", keyId = keyId)) }
        val host = runBlocking { repo.hosts.first().single { it.id == hostId } }
        val doomed = runBlocking { sessions.open(host, testKeyPair()) { true } }
        val doomedConn = client.connections.last()
        val kept = runBlocking { sessions.open(host.copy(id = other), testKeyPair()) { true } }

        val forgotten = mutableListOf<Long>()
        val vm = HostsViewModel(repo, keys, sessions, forgetBridgeHost = { forgotten += it })
        vm.delete(host)
        assertEquals(listOf(hostId), forgotten)

        assertEquals(listOf(kept), sessions.sessions.value)
        assertEquals(TerminalSession.State.Closed(null), doomed.state.value)
        assertEquals(TerminalSession.State.Open, kept.state.value)
        idleUntil("host deleted") { runBlocking { repo.hosts.first().none { it.id == hostId } } }
        val until = System.currentTimeMillis() + 5_000
        while (!doomedConn.isClosed && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue(doomedConn.isClosed)
        assertFalse(client.connections.first { it !== doomedConn }.isClosed)
    }

    /** What is meant for the new address (the computer's password) must never go over a connection to the old one. */
    @Test fun aChangedAddressLeavesNoWayToTheOldComputer() {
        val keyId = runBlocking {
            repo.saveKey(SshKeyEntity(name = "k", type = "ssh-ed25519", publicKey = "ssh-ed25519 AAAA k",
                encryptedPrivateKey = byteArrayOf(1), iv = byteArrayOf(2), requiresUserAuth = false, createdAt = 1L))
        }
        val id = runBlocking { repo.save(HostEntity(label = "mac", hostname = "old.local", username = "m", keyId = keyId)) }
        val host = runBlocking { repo.hosts.first().single() }
        val terminal = runBlocking { sessions.open(host, testKeyPair()) { true } }
        val ways = java.util.concurrent.CopyOnWriteArrayList<Pair<String, FakeConnection>>()
        val registry = BridgeRegistry({ h, _ ->
            ItermBridge(h.id, { FakeConnection(FakeShellChannel(), commandFactory = { FakeCommandChannel() }).also { ways += h.hostname to it } }, scope)
        })
        val vm = HostsViewModel(repo, keys, sessions, {}, registry, MutableStateFlow(setOf(id)))
        val seen = scope.launch {
            vm.rows.collect { rows ->
                // From the moment the new address can be seen, the old way is closed.
                if (rows?.singleOrNull()?.host?.hostname == "new.local")
                    assertTrue(ways.filter { it.first == "old.local" }.all { it.second.isClosed || vm.bridge(id)?.activeConnection() !== it.second })
            }
        }
        idleUntil("rows") { vm.rows.value?.size == 1 }
        vm.onScreenVisible()
        idleUntil("bridge") { vm.bridge(id)?.activeConnection() != null }
        vm.startEdit(host)
        vm.updateEdit(vm.editing.value!!.copy(hostname = "new.local"))
        assertTrue(vm.saveEdit()!!.ok)
        idleUntil("new bridge") { ways.any { it.first == "new.local" } && ways.first().second.isClosed }
        val run = scope.launch { vm.control(host.copy(hostname = "new.local")).run() }
        idleUntil("control") { ways.any { w -> w.second.commands.any { "--control" in it } } }
        assertTrue(ways.filter { w -> w.second.commands.any { "--control" in it } }.all { it.first == "new.local" })
        assertTrue(client.connections.none { c -> c.commands.any { "--control" in it } })     // nor over the open terminal
        assertEquals(TerminalSession.State.Open, terminal.state.value)                          // which stays as it is
        run.cancel(); seen.cancel(); registry.closeAll()
    }

    @Test fun findItermTabsShowsTheGroupAndDeleteEndsTheBridge() {
        val keyId = runBlocking {
            repo.saveKey(SshKeyEntity(name = "k", type = "ssh-ed25519", publicKey = "ssh-ed25519 AAAA k",
                encryptedPrivateKey = byteArrayOf(1), iv = byteArrayOf(2), requiresUserAuth = false, createdAt = 1L))
        }
        val hostId = runBlocking { repo.save(HostEntity(label = "mac", hostname = "mac.local", username = "m", keyId = keyId)) }
        val other = runBlocking { repo.save(HostEntity(label = "pi", hostname = "pi.local", username = "m", keyId = keyId)) }
        val host = runBlocking { repo.hosts.first().single { it.id == hostId } }
        val cmd = FakeCommandChannel()
        val opened = mutableListOf<Long>()
        val registry = BridgeRegistry({ h, _ ->
            opened += h.id
            ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = cmd) }, scope)
        })
        val remembered = MutableStateFlow(setOf(other)) // „pi“ answered before; „mac“ is new
        val vm = HostsViewModel(repo, keys, sessions, {}, registry, remembered)
        val groups = mutableListOf<Map<Long, BridgeState?>>()
        val collector = scope.launch { vm.bridgeGroups.collect { groups += it } }

        // Remembered hosts get their group at once, and a bridge when the screen shows.
        idleUntil("pi group") { groups.lastOrNull()?.keys == setOf(other) }
        vm.onScreenVisible()
        idleUntil("pi bridge") { opened == listOf(other) }

        vm.findItermTabs(host)
        idleUntil("mac group") { groups.last().keys == setOf(other, hostId) }
        assertEquals(listOf(other, hostId), opened)
        assertTrue(registry.bridge(hostId) != null)

        vm.delete(host)
        assertEquals(null, registry.bridge(hostId))
        idleUntil("mac group gone") { groups.last().keys == setOf(other) }
        collector.cancel()
    }

    @Test fun aComputerWhoseTerminalDoesNotAnswerIsTriedAgainWhileTheListIsOpen() {
        val keyId = runBlocking {
            repo.saveKey(SshKeyEntity(name = "k", type = "ssh-ed25519", publicKey = "ssh-ed25519 AAAA k",
                encryptedPrivateKey = byteArrayOf(1), iv = byteArrayOf(2), requiresUserAuth = false, createdAt = 1L))
        }
        val hostId = runBlocking { repo.save(HostEntity(label = "mac", hostname = "mac.local", username = "m", keyId = keyId)) }
        val channels = mutableListOf<FakeCommandChannel>()
        var now = 1_000_000L
        val registry = BridgeRegistry({ h, _ ->
            val cmd = FakeCommandChannel().also { channels += it }
            ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = cmd) }, scope)
        }, clock = { now })
        val vm = HostsViewModel(repo, keys, sessions, {}, registry, MutableStateFlow(setOf(hostId)))
        fun pass(ms: Long) { now += ms; shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)) }
        fun failLast() {
            idleUntil("bridge") { channels.isNotEmpty() && registry.bridge(hostId) != null }
            channels.last().remote.write(("""{"op":"error","code":"iterm_unavailable","message":"cannot reach the iTerm2 Python API: TimeoutError: "}""" + "\n").toByteArray())
            channels.last().remote.flush()
            channels.last().remoteExit(3)
            idleUntil("failed") { registry.bridge(hostId)?.state?.value is BridgeState.Unavailable }
        }
        vm.onScreenVisible()
        failLast()
        repeat(4) { pass(HostsViewModel.RETRY_LOOK_MS); shadowOf(Looper.getMainLooper()).idle() }
        idleUntil("tried again") { channels.size == 2 }
        failLast()
        // Nobody looks: the computer is left alone.
        vm.onScreenHidden()
        repeat(20) { pass(HostsViewModel.RETRY_LOOK_MS) }
        assertEquals(2, channels.size)
    }

    @Test fun aComputerThatCanBeControlledIsRememberedUntilItsHelperCannot() {
        val prefs = io.celox.leitstand.data.HostPrefs(ApplicationProvider.getApplicationContext())
        val host = HostEntity(id = 7, label = "mac", hostname = "mac.local", username = "m", keyId = null)
        fun model(caps: String?): HostsViewModel {
            val cmd = FakeCommandChannel()
            val registry = BridgeRegistry({ h, _ -> ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = cmd) }, scope) })
            registry.ensure(host)
            if (caps != null) { cmd.remote.write(("""{"op":"hello","version":1,"iterm":"3","caps":[$caps]}""" + "\n").toByteArray()); cmd.remote.flush() }
            return HostsViewModel(repo, keys, sessions, {}, registry, hostPrefs = prefs)
        }
        val first = model(""""dirs","control"""")
        idleUntil("button") { first.controllable.value == setOf(7L) }
        // The next start, iTerm2 silent: no hello, the button is there all the same.
        assertEquals(setOf(7L), model(null).controllable.value)
        val old = model(""""dirs"""")
        idleUntil("no button") { old.controllable.value.isEmpty() }
        assertEquals(emptySet<Long>(), prefs.controllable())
        prefs.setControllable(7, true)
        prefs.forget(7)
        assertEquals(emptySet<Long>(), prefs.controllable())
    }

    @Test fun generatedKeysNeverRequireUnlock() {
        // Without BiometricPrompt an auth-bound key would be unusable (see CLAUDE.md „Offen“).
        val vm = KeysViewModel(repo, keys)
        vm.generate("phone")
        idleUntil("key saved") { runBlocking { repo.keys.first().isNotEmpty() } }
        assertFalse(runBlocking { repo.keys.first().single() }.requiresUserAuth)
    }
}
