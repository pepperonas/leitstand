package io.celox.leitstand.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateInstallerTest {

    @get:Rule val tmp = TemporaryFolder()

    private val content = "the new apk".toByteArray()
    private val goodSha get() = File(tmp.root, "probe").apply { writeBytes(content) }.let(UpdateInstaller::sha256)

    private class FakeGateway(var allowed: Boolean = true, var throws: Boolean = false) : InstallGateway {
        val installed: MutableList<File> = java.util.concurrent.CopyOnWriteArrayList()
        val installThreads: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        /** Completed by every [install] (after it recorded its thread). */
        val installCalled = kotlinx.coroutines.CompletableDeferred<Unit>()
        /** Runs between creating the session and committing it (the copy). */
        var duringCopy: (Int) -> Unit = {}
        var nextSession = 1
        /** The session whose confirmation is pending, if any. */
        var pendingFor: Int? = null
        var pending: Boolean
            get() = pendingFor != null
            set(v) { pendingFor = if (v) nextSession - 1 else null }
        var launches = 0
        val abandoned: MutableList<Int> = java.util.concurrent.CopyOnWriteArrayList()
        val abandons get() = abandoned.size
        val finished: MutableList<Int> = java.util.concurrent.CopyOnWriteArrayList()
        val finishes get() = finished.size
        val committed: MutableList<Int> = java.util.concurrent.CopyOnWriteArrayList()
        override fun canInstallPackages() = allowed
        override fun install(apk: File, onSession: (Int) -> Unit, cancelled: () -> Boolean): Int {
            installThreads += Thread.currentThread().name.substringBefore(" @") // coroutine debug suffix
            try {
                if (throws) throw IllegalStateException("no")
                val id = nextSession++
                onSession(id)
                duringCopy(id)
                if (id in abandoned) throw InstallAbandonedException()
                if (cancelled()) { abandoned += id; throw InstallAbandonedException() }
                installed += apk
                committed += id
                return id
            } finally {
                installCalled.complete(Unit)
            }
        }
        override fun confirmPending(session: Int) = pendingFor == session
        override fun launchConfirm(session: Int): Boolean { launches++; return pendingFor == session }
        override fun abandon(session: Int) { abandoned += session; if (pendingFor == session) pendingFor = null }
        override fun finished(session: Int) { finished += session; if (pendingFor == session) pendingFor = null }
    }

    private inner class FakeSource(
        var apk: ApkRelease? = null,
        var bytes: ByteArray = content,
        var fail: Boolean = false,
    ) : ApkSource {
        var downloads = 0
        override fun latestApk() = apk
        override fun download(apk: ApkRelease, target: File, onProgress: (Long, Long) -> Unit) {
            downloads++
            if (fail) { target.writeBytes(bytes.copyOf(3)); throw IOException("connection lost") }
            target.writeBytes(bytes)
            onProgress(bytes.size.toLong(), bytes.size.toLong())
        }
    }

    private fun release(version: String = "v1.1.0", sha: String = goodSha) =
        ApkRelease(version, "leitstand-$version.apk", "https://leitstand.celox.io/files/leitstand-$version.apk", content.size.toLong(), sha)

    private fun installer(source: ApkSource, gateway: InstallGateway): UpdateInstaller {
        val dispatcher = UnconfinedTestDispatcher()
        return UpdateInstaller(source, gateway, File(tmp.root, "update"), TestScope(dispatcher), dispatcher)
    }

    @Test
    fun `a verified file is handed to Android`() {
        val gateway = FakeGateway()
        val i = installer(FakeSource(release()), gateway)
        i.start("1.0.0")
        assertEquals(InstallState.Installing, i.state.value)
        assertEquals(listOf("leitstand-v1.1.0.apk"), gateway.installed.map { it.name })
        assertTrue(gateway.installed.single().readBytes().contentEquals(content))
    }

    @Test
    fun `a file that does not match its checksum is deleted, never installed`() {
        val gateway = FakeGateway()
        val i = installer(FakeSource(release(sha = "0".repeat(64))), gateway)
        i.start("1.0.0")
        assertEquals(InstallState.Failed(UpdateFailure.CHECKSUM), i.state.value)
        assertTrue(gateway.installed.isEmpty())
        assertFalse(File(tmp.root, "update/leitstand-v1.1.0.apk").exists())
    }

    @Test
    fun `nothing newer means nothing is downloaded`() {
        val source = FakeSource(release("v1.0.0"))
        val i = installer(source, FakeGateway())
        i.start("1.0.0")
        assertEquals(InstallState.Failed(UpdateFailure.NO_RELEASE), i.state.value)
        assertEquals(0, source.downloads)

        val none = installer(FakeSource(null), FakeGateway())
        none.start("1.0.0")
        assertEquals(InstallState.Failed(UpdateFailure.NO_RELEASE), none.state.value)
    }

    @Test
    fun `without the install permission it waits, and goes on once it is granted`() {
        val gateway = FakeGateway(allowed = false)
        val i = installer(FakeSource(release()), gateway)
        i.start("1.0.0")
        assertEquals(InstallState.NeedsPermission, i.state.value)
        assertTrue(gateway.installed.isEmpty())

        i.onPermissionMaybeGranted()                       // came back without granting
        assertEquals(InstallState.NeedsPermission, i.state.value)

        gateway.allowed = true
        i.onPermissionMaybeGranted()
        assertEquals(InstallState.Installing, i.state.value)
        assertEquals(1, gateway.installed.size)
    }

    @Test
    fun `a broken download is a network failure and keeps the partial file`() {
        val source = FakeSource(release(), fail = true)
        val i = installer(source, FakeGateway())
        i.start("1.0.0")
        assertEquals(InstallState.Failed(UpdateFailure.NETWORK), i.state.value)
        assertTrue(File(tmp.root, "update/leitstand-v1.1.0.apk").exists())

        source.fail = false                                 // the next attempt works
        i.start("1.0.0")
        assertEquals(InstallState.Installing, i.state.value)
    }

    @Test
    fun `an installer that refuses is a failure, a cancelled dialog is not`() {
        val refuses = installer(FakeSource(release()), FakeGateway(throws = true))
        refuses.start("1.0.0")
        assertEquals(InstallState.Failed(UpdateFailure.INSTALL), refuses.state.value)

        val i = installer(FakeSource(release()), FakeGateway())
        i.start("1.0.0")
        i.onInstallResult(1, InstallOutcome.CANCELLED)
        assertEquals(InstallState.Idle, i.state.value)
        i.start("1.0.0")
        i.onInstallResult(2, InstallOutcome.FAILED)
        assertEquals(InstallState.Failed(UpdateFailure.INSTALL), i.state.value)
        i.dismissFailure()
        assertEquals(InstallState.Idle, i.state.value)
    }

    @Test
    fun `a second tap while it is running starts nothing`() {
        val source = FakeSource(release())
        val i = installer(source, FakeGateway())
        i.start("1.0.0")
        i.start("1.0.0")
        assertEquals(1, source.downloads)
    }

    @Test
    fun `the cache holds one file - older downloads are removed`() {
        val dir = File(tmp.root, "update").apply { mkdirs() }
        File(dir, "leitstand-v1.0.5.apk").writeText("old")
        installer(FakeSource(release()), FakeGateway()).start("1.0.0")
        assertEquals(listOf("leitstand-v1.1.0.apk"), dir.list()!!.toList())
    }

    @Test
    fun `a file that failed its checksum is fetched again on the next try`() {
        val source = FakeSource(release(), bytes = "tampered".toByteArray())
        val gateway = FakeGateway()
        val i = installer(source, gateway)
        i.start("1.0.0")
        assertEquals(InstallState.Failed(UpdateFailure.CHECKSUM), i.state.value)

        source.bytes = content
        i.start("1.0.0")
        assertEquals(InstallState.Installing, i.state.value)
        assertEquals(2, source.downloads)
        assertEquals(1, gateway.installed.size)
    }

    @Test
    fun `a pre-release or unparsable version is never downloaded`() {
        for (version in listOf("v2.0.0-rc.1", "latest", "v2.0")) {
            val source = FakeSource(release(version))
            val i = installer(source, FakeGateway())
            i.start("1.0.0")
            assertEquals(version, InstallState.Failed(UpdateFailure.NO_RELEASE), i.state.value)
            assertEquals(version, 0, source.downloads)
        }
    }

    @Test
    fun `a new process starts idle, whatever the last one left in the cache`() {
        // Process death mid-download or while Android's installer was open: the state lives only
        // in memory, so the next start shows the offer again, never a stuck "Installing".
        val dir = File(tmp.root, "update").apply { mkdirs() }
        File(dir, "leitstand-v1.1.0.apk").writeBytes(content.copyOf(3))
        val gateway = FakeGateway()
        val i = installer(FakeSource(release()), gateway)
        assertEquals(InstallState.Idle, i.state.value)
        i.onPermissionMaybeGranted()                        // nothing verified in this process
        assertEquals(InstallState.Idle, i.state.value)
        assertTrue(gateway.installed.isEmpty())
        i.start("1.0.0")                                    // a normal update from there
        assertEquals(InstallState.Installing, i.state.value)
    }

    @Test
    fun `copying the file into Android's installer never runs on the caller's thread`() {
        val io = Executors.newSingleThreadExecutor { Thread(it, "update-io") }.asCoroutineDispatcher()
        // Stands in for Main.immediate (the process scope): the installer's own coroutines run here.
        val main = Executors.newSingleThreadExecutor { Thread(it, "fake-main") }.asCoroutineDispatcher()
        try {
            fun installerOn(gateway: FakeGateway) =
                UpdateInstaller(FakeSource(release()), gateway, File(tmp.root, "update"), CoroutineScope(main), io)

            val direct = FakeGateway()
            val a = installerOn(direct)
            a.start("1.0.0")
            runBlocking { withTimeout(5_000) { direct.installCalled.await() } }
            assertEquals(listOf("update-io"), direct.installThreads.toList())

            // The way back from "Install unknown apps": called from the UI on resume.
            val later = FakeGateway(allowed = false)
            val b = installerOn(later)
            b.start("1.0.0")
            runBlocking { withTimeout(5_000) { b.state.first { it == InstallState.NeedsPermission } } }
            later.allowed = true
            b.onUiResumed()
            runBlocking { withTimeout(5_000) { later.installCalled.await() } }
            assertEquals(listOf("update-io"), later.installThreads.toList())
        } finally {
            io.close()
            main.close()
        }
    }

    @Test
    fun `a confirmation Android did not show is shown again when the app comes back`() {
        val gateway = FakeGateway()
        val i = installer(FakeSource(release()), gateway)
        i.start("1.0.0")
        gateway.pending = true
        i.onConfirmPending(1)                              // the receiver tried to start it
        assertEquals(1, gateway.launches)

        // Blocked in the background: the app comes back without having been covered by it.
        i.onUiResumed()
        assertEquals(2, gateway.launches)
        assertEquals(InstallState.Installing, i.state.value)

        // Shown this time (it covered the app); coming back must not show a stale one again.
        i.onUiPaused()
        i.onUiResumed()
        assertEquals(2, gateway.launches)

        // Nothing pending: nothing to show.
        gateway.pending = false
        val other = installer(FakeSource(release()), FakeGateway())
        other.onUiResumed()
        assertEquals(InstallState.Idle, other.state.value)
    }

    @Test
    fun `installing can be cancelled - the session is abandoned and the card goes back to the offer`() {
        val gateway = FakeGateway()
        val i = installer(FakeSource(release()), gateway)
        i.cancelInstall()                                  // nothing running: nothing happens
        assertEquals(0, gateway.abandons)

        i.start("1.0.0")
        gateway.pending = true
        i.cancelInstall()
        assertEquals(listOf(1), gateway.abandoned.toList())
        assertEquals(InstallState.Idle, i.state.value)
        // A late "aborted" from Android changes nothing.
        i.onInstallResult(1, InstallOutcome.CANCELLED)
        assertEquals(InstallState.Idle, i.state.value)
    }

    @Test
    fun `every final result clears what the gateway keeps`() {
        val gateway = FakeGateway()
        val i = installer(FakeSource(release()), gateway)
        i.start("1.0.0")
        gateway.pending = true
        i.onInstallResult(1, InstallOutcome.FAILED)
        assertEquals(listOf(1), gateway.finished.toList())
        assertFalse(gateway.pending)
    }

    @Test
    fun `cancel during the copy is honoured - the session is abandoned and never committed`() {
        val gateway = FakeGateway()
        val i = installer(FakeSource(release()), gateway)
        gateway.duringCopy = { i.cancelInstall() }        // the user taps Cancel while the file is copied
        i.start("1.0.0")
        assertEquals(InstallState.Idle, i.state.value)
        assertEquals(setOf(1), gateway.abandoned.toSet())
        assertTrue(gateway.committed.isEmpty())
        i.onConfirmPending(1)                              // nothing to show for it
        assertEquals(0, gateway.launches)
    }

    @Test
    fun `cancel before the session exists still abandons it`() {
        val gateway = FakeGateway()
        lateinit var i: UpdateInstaller
        // Cancel lands after the state says Installing but before Android handed out a session.
        val wrapped = object : InstallGateway by gateway {
            override fun install(apk: File, onSession: (Int) -> Unit, cancelled: () -> Boolean): Int {
                i.cancelInstall()
                return gateway.install(apk, onSession, cancelled)
            }
        }
        i = installer(FakeSource(release()), wrapped)
        i.start("1.0.0")
        assertEquals(InstallState.Idle, i.state.value)
        assertEquals(setOf(1), gateway.abandoned.toSet())
        assertTrue(gateway.committed.isEmpty())
    }

    @Test
    fun `cancel then install again - the old session's abandon and late result leave the new one alone`() {
        val gateway = FakeGateway()
        val i = installer(FakeSource(release()), gateway)
        i.start("1.0.0")                                   // session 1
        gateway.pending = true
        i.cancelInstall()
        assertEquals(listOf(1), gateway.abandoned.toList())
        i.start("1.0.0")                                   // session 2
        assertEquals(InstallState.Installing, i.state.value)
        gateway.pending = true
        // Android reports the end of the old session late.
        i.onInstallResult(1, InstallOutcome.CANCELLED)
        assertEquals(InstallState.Installing, i.state.value)
        assertTrue(gateway.confirmPending(2))
        assertEquals(listOf(1), gateway.abandoned.toList())
        // A late confirmation of the old session is not shown.
        i.onConfirmPending(1)
        assertEquals(0, gateway.launches)
        i.onConfirmPending(2)
        assertEquals(1, gateway.launches)
        i.onInstallResult(2, InstallOutcome.FAILED)
        assertEquals(InstallState.Failed(UpdateFailure.INSTALL), i.state.value)
    }

    @Test
    fun `resume - what is already there is not fetched again`() {
        assertNull(ResumePlan.of(existing = 0, size = 100).rangeFrom)
        assertEquals(40L, ResumePlan.of(existing = 40, size = 100).rangeFrom)
        assertTrue(ResumePlan.of(existing = 100, size = 100).complete)
        // Longer than announced cannot be this file: start over.
        assertTrue(ResumePlan.of(existing = 140, size = 100).restart)
        assertNull(ResumePlan.of(existing = 140, size = 100).rangeFrom)
    }
}
