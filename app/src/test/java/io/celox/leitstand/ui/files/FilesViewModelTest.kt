package io.celox.leitstand.ui.files

import android.os.Looper
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.files.FakeRemoteFiles
import io.celox.leitstand.files.FileCache
import io.celox.leitstand.files.FileKind
import io.celox.leitstand.files.FilesOpener
import io.celox.leitstand.files.OpenedFiles
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.RemoteEntry
import io.celox.leitstand.ssh.RemoteFileError
import io.celox.leitstand.ssh.SshError
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import androidx.lifecycle.viewmodel.initializer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class FilesViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val home = "/Users/alex"
    private fun dir(name: String) = RemoteEntry(name, "$home/$name", isDir = true, size = 0, mtime = 0)
    private fun file(name: String, size: Long, parent: String = home) = RemoteEntry(name, "$parent/$name", false, size, 0)

    private val readme = "# Projekt\n\nText".toByteArray()
    private val fake = FakeRemoteFiles(
        contents = mapOf(
            "$home/p/README.md" to readme,
            "$home/p/notes" to "plain text".toByteArray(),
            "$home/p/blob" to byteArrayOf(0x50, 0x4b, 0, 1),
        ),
        dirs = mapOf(
            home to listOf(file("zeta.txt", 3), dir("p"), dir(".config"), file("Alpha.md", 4)),
            "$home/p" to listOf(file("README.md", readme.size.toLong(), "$home/p"), file("notes", 10, "$home/p"), file("blob", 4, "$home/p")),
            "/" to listOf(dir("Users")),
        ),
        denied = setOf("$home/secret"),
    )
    private val host = HostEntity(id = 1, label = "studio", hostname = "mac.local", port = 22, username = "alex", keyId = 1)

    private fun vm(opener: FilesOpener = FilesOpener { _, _ -> OpenedFiles(host, fake, null) }) =
        FilesViewModel(1, opener, FileCache(tmp.newFolder("remote-files")))

    private fun idleUntil(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!cond()) {
            if (System.currentTimeMillis() > until) fail("timed out waiting for $what")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            Thread.sleep(2)
        }
    }

    @Test fun opensInHomeWithFoldersFirstAndHiddenFilesOff() {
        val vm = vm()
        idleUntil("listing") { vm.ui.value.dir is DirState.Ready }
        assertEquals(home, vm.ui.value.path)
        assertEquals("studio", vm.ui.value.hostLabel)
        val entries = (vm.ui.value.dir as DirState.Ready).entries
        assertEquals(listOf(".config", "p", "Alpha.md", "zeta.txt"), entries.map { it.name })
        assertEquals(listOf("p", "Alpha.md", "zeta.txt"), FilesViewModel.visible(entries, false).map { it.name })
    }

    @Test fun navigatesIntoAndUpAndStopsAtTheRoot() {
        val vm = vm()
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        vm.open(dir("p"))
        idleUntil("p") { vm.ui.value.path == "$home/p" && vm.ui.value.dir is DirState.Ready }
        assertTrue(vm.up())
        idleUntil("back home") { vm.ui.value.path == home && vm.ui.value.dir is DirState.Ready }
        vm.navigate("/")
        idleUntil("root") { vm.ui.value.path == "/" && vm.ui.value.dir is DirState.Ready }
        assertFalse(vm.up())
    }

    @Test fun aFolderWithoutAccessShowsTheReason() {
        val vm = vm()
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        vm.navigate("$home/secret")
        idleUntil("error") { vm.ui.value.dir is DirState.Failed }
        assertTrue((vm.ui.value.dir as DirState.Failed).error is RemoteFileError.NoAccess)
    }

    @Test fun aFailedConnectionStillNamesTheHost() {
        val vm = vm(object : FilesOpener {
            override suspend fun open(hostId: Long, onHostKey: suspend (String, io.celox.leitstand.ssh.HostKeyDecision) -> Boolean): OpenedFiles =
                throw SshError.Slow()
            override suspend fun label(hostId: Long) = "studio"
        })
        idleUntil("connect error") { vm.ui.value.connectError != null }
        assertEquals("studio", vm.ui.value.hostLabel)
    }

    @Test fun aFailedConnectionIsReportedAndRetryConnectsAgain() {
        var attempts = 0
        val vm = vm(FilesOpener { _, _ ->
            attempts++
            if (attempts == 1) throw SshError.Unreachable("mac.local")
            OpenedFiles(host, fake, null)
        })
        idleUntil("connect error") { vm.ui.value.connectError != null }
        assertTrue(vm.ui.value.connectError is SshError.Unreachable)
        vm.retry()
        idleUntil("listing") { vm.ui.value.dir is DirState.Ready }
        assertNull(vm.ui.value.connectError)
        assertEquals(2, attempts)
    }

    @Test fun viewerFetchesAndPicksTheRendererByNameOrContent() {
        val vm = vm()
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        vm.view(file("README.md", readme.size.toLong(), "$home/p"))
        idleUntil("markdown") { vm.ui.value.viewer is ViewerState.Ready }
        val md = vm.ui.value.viewer as ViewerState.Ready
        assertEquals(FileKind.MARKDOWN, md.kind)
        assertEquals("# Projekt\n\nText", md.file.readText())

        vm.view(file("notes", 10, "$home/p"))
        idleUntil("text") { (vm.ui.value.viewer as? ViewerState.Ready)?.entry?.name == "notes" }
        assertEquals(FileKind.TEXT, (vm.ui.value.viewer as ViewerState.Ready).kind)

        vm.view(file("blob", 4, "$home/p"))
        idleUntil("binary") { vm.ui.value.viewer is ViewerState.NoPreview }
        vm.closeViewer()
        assertNull(vm.ui.value.viewer)
    }

    @Test fun tooLargeFilesAreNotFetchedForPreview() {
        val vm = vm()
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        vm.view(file("huge.md", 10L * 1024 * 1024))
        assertTrue(vm.ui.value.viewer is ViewerState.NoPreview)
        assertEquals(0, fake.downloads.get())
    }

    @Test fun localCopyFetchesForSharing() = runBlocking {
        val vm = vm()
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        val copy = vm.localCopy(file("README.md", readme.size.toLong(), "$home/p"))
        assertEquals("README.md", copy?.name)
        assertNull(vm.ui.value.exporting)
    }

    @Test fun anUnknownHostKeyIsAskedAndDeclinedOnDismiss() {
        val vm = vm(FilesOpener { _, ask ->
            if (!ask("mac.local:22", HostKeyDecision.Unknown("ssh-ed25519", "SHA256:x"))) throw SshError.HostKeyRejected(HostKeyDecision.Trusted)
            OpenedFiles(host, fake, null)
        })
        idleUntil("prompt") { vm.prompt.value != null }
        assertEquals("mac.local:22", vm.prompt.value!!.where)
        vm.dismissPrompt()
        idleUntil("rejected") { vm.ui.value.connectError != null }
    }

    @Test fun clearingTheViewModelClosesTheFilesOffTheMainThread() {
        val store = androidx.lifecycle.ViewModelStore()
        val cache = FileCache(tmp.newFolder("remote-files"))
        val factory = androidx.lifecycle.viewmodel.viewModelFactory {
            initializer { FilesViewModel(1, { _, _ -> OpenedFiles(host, fake, null) }, cache) }
        }
        val vm = androidx.lifecycle.ViewModelProvider.create(store, factory)[FilesViewModel::class]
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        store.clear()
        idleUntil("closed") { fake.closed }
        assertTrue(fake.closedOnThread !== Looper.getMainLooper().thread)
    }

    private fun pick(name: String, text: String = name) = LocalPick(name, text.length.toLong()) { text.byteInputStream() }

    private fun readyVm(): FilesViewModel = vm().also { v -> idleUntil("home") { v.ui.value.dir is DirState.Ready } }

    @Test fun uploadsNewFilesStraightIntoTheOpenFolderAndRefreshes() {
        val vm = readyVm()
        val listedBefore = fake.listed.size
        vm.upload(listOf(pick("neu.pdf", "pdf-bytes")))
        idleUntil("upload") { fake.uploaded.containsKey("$home/neu.pdf") && vm.ui.value.upload == null }
        assertEquals("pdf-bytes", String(fake.uploaded.getValue("$home/neu.pdf").first))
        assertFalse(fake.uploaded.getValue("$home/neu.pdf").second)
        assertNull(vm.ui.value.conflict)
        idleUntil("refresh") { fake.listed.size > listedBefore }
    }

    @Test fun anExistingNameWaitsForAChoice() {
        val vm = readyVm()
        vm.upload(listOf(pick("zeta.txt"), pick("frisch.txt")))
        idleUntil("conflict") { vm.ui.value.conflict != null }
        assertEquals(listOf("zeta.txt"), vm.ui.value.conflict!!.names)
        assertTrue(fake.uploaded.isEmpty())
    }

    @Test fun keepBothNumbersTheClashingFile() {
        val vm = readyVm()
        vm.upload(listOf(pick("zeta.txt", "neu")))
        idleUntil("conflict") { vm.ui.value.conflict != null }
        vm.resolveConflict(ConflictChoice.KeepBoth)
        idleUntil("upload") { fake.uploaded.containsKey("$home/zeta (1).txt") }
        assertFalse(fake.uploaded.containsKey("$home/zeta.txt"))
    }

    @Test fun replaceOverwritesOnlyWhenChosen() {
        val vm = readyVm()
        vm.upload(listOf(pick("zeta.txt", "neu")))
        idleUntil("conflict") { vm.ui.value.conflict != null }
        vm.resolveConflict(ConflictChoice.Replace)
        idleUntil("upload") { fake.uploaded.containsKey("$home/zeta.txt") }
        assertTrue(fake.uploaded.getValue("$home/zeta.txt").second)
    }

    @Test fun skipUploadsOnlyTheNewOnes() {
        val vm = readyVm()
        vm.upload(listOf(pick("zeta.txt"), pick("frisch.txt")))
        idleUntil("conflict") { vm.ui.value.conflict != null }
        vm.resolveConflict(ConflictChoice.Skip)
        idleUntil("upload") { fake.uploaded.containsKey("$home/frisch.txt") && vm.ui.value.upload == null }
        assertEquals(setOf("$home/frisch.txt"), fake.uploaded.keys)
    }

    @Test fun dismissingTheConflictUploadsNothing() {
        val vm = readyVm()
        vm.upload(listOf(pick("zeta.txt"), pick("frisch.txt")))
        idleUntil("conflict") { vm.ui.value.conflict != null }
        vm.resolveConflict(null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        assertTrue(fake.uploaded.isEmpty())
        assertNull(vm.ui.value.conflict)
    }

    @Test fun cancellingAnUploadLeavesNoTemporaryFile() {
        val hang = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = FakeRemoteFiles(dirs = mapOf(home to emptyList()), uploadHang = hang)
        val vm = FilesViewModel(1, { _, _ -> OpenedFiles(host, slow, null) }, FileCache(tmp.newFolder("rf2")))
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        vm.upload(listOf(pick("gross.bin")))
        idleUntil("started") { slow.uploadStarted }
        assertTrue(vm.ui.value.upload != null)
        vm.cancelUpload()
        idleUntil("cancelled") { vm.ui.value.upload == null }
        idleUntil("part removed") { slow.parts.isEmpty() }
        assertTrue(slow.uploaded.isEmpty())
    }

    @Test fun aRefusedWriteSaysSoAndStops() {
        val ro = FakeRemoteFiles(dirs = mapOf(home to emptyList()), readOnly = setOf("$home/a.txt"))
        val vm = FilesViewModel(1, { _, _ -> OpenedFiles(host, ro, null) }, FileCache(tmp.newFolder("rf3")))
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        val messages = mutableListOf<FilesMessage>()
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).launch { vm.messages.collect { messages += it } }
        vm.upload(listOf(pick("a.txt"), pick("b.txt")))
        idleUntil("message") { messages.isNotEmpty() && vm.ui.value.upload == null }
        assertEquals(io.celox.leitstand.R.string.files_upload_no_access, (messages.first() as FilesMessage.Text).text.id)
        assertFalse(ro.uploaded.containsKey("$home/b.txt"))
        job.cancel()
    }

    @Test fun planNumbersDuplicatesAmongThePicksToo() {
        val plan = FilesViewModel.plan(listOf(pick("a.txt"), pick("a.txt")), emptySet(), ConflictChoice.Replace)
        assertEquals(listOf("a.txt" to false, "a (1).txt" to false), plan.map { it.second })
        val replace = FilesViewModel.plan(listOf(pick("a.txt"), pick("a.txt")), setOf("a.txt"), ConflictChoice.Replace)
        assertEquals(listOf("a.txt" to true, "a (1).txt" to false), replace.map { it.second })
    }

    // A device such as /dev/zero reports size 0 and never ends: it must not be read at all.
    @Test fun specialFilesAreNeverDownloaded() {
        val vm = vm()
        idleUntil("listing") { vm.ui.value.dir is DirState.Ready }
        val zero = RemoteEntry("zero", "/dev/zero", isDir = false, size = 0, mtime = 0, isSpecial = true)
        vm.view(zero)
        assertTrue(vm.ui.value.viewer is ViewerState.NoPreview)
        kotlinx.coroutines.runBlocking {
            assertNull(vm.localCopy(zero))
        }
        assertEquals(0, fake.downloads.get())
    }

    @Test fun sortsByNameAndDateAscendingAndDescendingKeepingFoldersFirst() {
        val entries = listOf(
            RemoteEntry("beta.txt", "$home/beta.txt", isDir = false, size = 10, mtime = 300),
            RemoteEntry("docs", "$home/docs", isDir = true, size = 0, mtime = 100),
            RemoteEntry("alpha.txt", "$home/alpha.txt", isDir = false, size = 20, mtime = 100),
            RemoteEntry("apps", "$home/apps", isDir = true, size = 0, mtime = 500),
            RemoteEntry("gamma.txt", "$home/gamma.txt", isDir = false, size = 30, mtime = 200),
        )
        assertEquals(
            listOf("apps", "docs", "alpha.txt", "beta.txt", "gamma.txt"),
            FilesViewModel.sortEntries(entries, FileSort.NAME_ASC).map { it.name },
        )
        assertEquals(
            listOf("docs", "apps", "gamma.txt", "beta.txt", "alpha.txt"),
            FilesViewModel.sortEntries(entries, FileSort.NAME_DESC).map { it.name },
        )
        assertEquals(
            listOf("apps", "docs", "beta.txt", "gamma.txt", "alpha.txt"),
            FilesViewModel.sortEntries(entries, FileSort.DATE_DESC).map { it.name },
        )
        assertEquals(
            listOf("docs", "apps", "alpha.txt", "gamma.txt", "beta.txt"),
            FilesViewModel.sortEntries(entries, FileSort.DATE_ASC).map { it.name },
        )

        val datedFake = FakeRemoteFiles(
            dirs = mapOf(
                home to entries,
                "$home/docs" to listOf(
                    RemoteEntry("old.md", "$home/docs/old.md", false, 5, 50),
                    RemoteEntry("fresh.md", "$home/docs/fresh.md", false, 5, 900),
                ),
            ),
        )
        val vm = FilesViewModel(1, { _, _ -> OpenedFiles(host, datedFake, null) }, FileCache(tmp.newFolder("rf-sort")))
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        vm.setSort(FileSort.DATE_DESC)
        assertEquals(
            listOf("apps", "docs", "beta.txt", "gamma.txt", "alpha.txt"),
            (vm.ui.value.dir as DirState.Ready).entries.map { it.name },
        )
        // Chosen sort persists across directory navigation.
        vm.navigate("$home/docs")
        idleUntil("docs") { vm.ui.value.path == "$home/docs" && vm.ui.value.dir is DirState.Ready }
        assertEquals(FileSort.DATE_DESC, vm.ui.value.sort)
        assertEquals(listOf("fresh.md", "old.md"), (vm.ui.value.dir as DirState.Ready).entries.map { it.name })
    }

    @Test fun filtersCurrentFolderAndSearchesSubfoldersSkippingIgnoredAndDeniedDirs() {
        val tree = FakeRemoteFiles(
            dirs = mapOf(
                home to listOf(
                    RemoteEntry("src", "$home/src", isDir = true, size = 0, mtime = 200),
                    RemoteEntry("node_modules", "$home/node_modules", isDir = true, size = 0, mtime = 200),
                    RemoteEntry(".hidden_dir", "$home/.hidden_dir", isDir = true, size = 0, mtime = 200),
                    RemoteEntry("secret", "$home/secret", isDir = true, size = 0, mtime = 200),
                    RemoteEntry("link_out", "$home/link_out", isDir = true, size = 0, mtime = 200, isLink = true),
                    RemoteEntry("Report_2026.pdf", "$home/Report_2026.pdf", isDir = false, size = 100, mtime = 400),
                    RemoteEntry("notes.txt", "$home/notes.txt", isDir = false, size = 10, mtime = 100),
                ),
                "$home/src" to listOf(
                    RemoteEntry("sub", "$home/src/sub", isDir = true, size = 0, mtime = 300),
                    RemoteEntry("annual_report.md", "$home/src/annual_report.md", isDir = false, size = 42, mtime = 500),
                ),
                "$home/src/sub" to listOf(
                    RemoteEntry("report_final.kt", "$home/src/sub/report_final.kt", isDir = false, size = 80, mtime = 350),
                ),
                "$home/node_modules" to listOf(
                    RemoteEntry("report_ignored.js", "$home/node_modules/report_ignored.js", isDir = false, size = 12, mtime = 600),
                ),
                "$home/.hidden_dir" to listOf(
                    RemoteEntry("report_hidden.txt", "$home/.hidden_dir/report_hidden.txt", isDir = false, size = 12, mtime = 600),
                ),
                "$home/link_out" to listOf(
                    RemoteEntry("report_symlink.txt", "$home/link_out/report_symlink.txt", isDir = false, size = 12, mtime = 600),
                ),
            ),
            denied = setOf("$home/secret"),
        )
        val vm = FilesViewModel(1, { _, _ -> OpenedFiles(host, tree, null) }, FileCache(tmp.newFolder("rf-search")))
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }

        vm.openSearch()
        vm.setSearchQuery("report 2026")
        val entries = (vm.ui.value.dir as DirState.Ready).entries
        assertEquals(
            listOf("Report_2026.pdf"),
            FilesViewModel.visible(entries, showHidden = false, query = vm.ui.value.searchQuery, sort = vm.ui.value.sort).map { it.name },
        )

        vm.setSearchQuery("report")
        vm.setSort(FileSort.DATE_DESC)
        vm.searchSubfolders()
        idleUntil("subfolder search") { !vm.ui.value.searchingSubfolders && vm.ui.value.subfolderMatches != null }

        val merged = FilesViewModel.visible(
            entries = (vm.ui.value.dir as DirState.Ready).entries,
            showHidden = vm.ui.value.showHidden,
            query = vm.ui.value.searchQuery,
            sort = vm.ui.value.sort,
            subfolderMatches = vm.ui.value.subfolderMatches,
        )
        assertEquals(
            listOf("annual_report.md", "Report_2026.pdf", "report_final.kt"),
            merged.map { it.name },
        )

        // Refreshing the same folder preserves search mode & query; navigating away clears search.
        vm.refresh()
        idleUntil("refreshed") { vm.ui.value.dir is DirState.Ready }
        assertTrue(vm.ui.value.searching)
        assertEquals("report", vm.ui.value.searchQuery)

        vm.navigate("$home/src")
        idleUntil("src") { vm.ui.value.path == "$home/src" && vm.ui.value.dir is DirState.Ready }
        assertFalse(vm.ui.value.searching)
        assertEquals("", vm.ui.value.searchQuery)
        assertNull(vm.ui.value.subfolderMatches)
    }

    private val shots = "/tmp/s/falke"
    private val withShots = FakeRemoteFiles(
        contents = listOf("a.jpg", "b.jpg", "c.jpg", "log.txt").associate { "$shots/$it" to "x".toByteArray() },
        dirs = mapOf(
            shots to listOf("a.jpg", "b.jpg", "c.jpg", "log.txt").map { file(it, 1, shots) },
            home to listOf(file("one.png", 1), file("two.txt", 1)),
        ),
    )
    private fun opened(vararg paths: String, opener: FilesOpener = FilesOpener { _, _ -> OpenedFiles(host, withShots, null) }) =
        FilesViewModel(1, opener, FileCache(tmp.newFolder()), paths.toList())

    @Test fun aFolderFromASessionShowsItsPicturesAsAGrid() {
        val vm = opened(shots)
        idleUntil("listing") { vm.ui.value.dir is DirState.Ready }
        val ui = vm.ui.value
        assertEquals(shots, ui.path)
        assertEquals(shots, ui.start)
        assertNull(ui.viewer)
        assertTrue(FilesViewModel.asGrid(ui, (ui.dir as DirState.Ready).entries))
        vm.setGrid(false)
        assertFalse(FilesViewModel.asGrid(vm.ui.value, (ui.dir as DirState.Ready).entries))
    }

    /** The file browser itself keeps its list. */
    @Test fun browsingStaysAList() {
        val vm = vm(FilesOpener { _, _ -> OpenedFiles(host, withShots, null) })
        idleUntil("home") { vm.ui.value.dir is DirState.Ready }
        assertNull(vm.ui.value.start)
        assertFalse(FilesViewModel.asGrid(vm.ui.value, (vm.ui.value.dir as DirState.Ready).entries))
    }

    @Test fun aPictureFromASessionOpensAndStepsThroughItsFolder() {
        val vm = opened("$shots/b.jpg")
        idleUntil("picture") { vm.ui.value.viewer is ViewerState.Ready && vm.ui.value.dir is DirState.Ready }
        assertTrue(vm.ui.value.direct)
        vm.step(1)
        idleUntil("next") { (vm.ui.value.viewer as? ViewerState.Ready)?.entry?.name == "c.jpg" }
        vm.step(1) // the last one; log.txt is no picture
        assertEquals("c.jpg", vm.ui.value.viewer?.entry?.name)
        vm.step(-1)
        idleUntil("back") { (vm.ui.value.viewer as? ViewerState.Ready)?.entry?.name == "b.jpg" }
        assertTrue(vm.ui.value.direct)
    }

    @Test fun theFirstPathThatExistsIsOpenedAndHomeIsFilledIn() {
        val vm = opened("$shots/bXy.jpg", "$shots/b.jpg")
        idleUntil("fallback") { vm.ui.value.viewer is ViewerState.Ready }
        assertEquals("$shots/b.jpg", vm.ui.value.viewer?.entry?.path)
        val tilde = opened("~/")
        idleUntil("home") { tilde.ui.value.dir is DirState.Ready }
        assertEquals(home, tilde.ui.value.path)
    }

    @Test fun aPathThatIsGoneSaysSo() {
        val vm = opened("$shots/weg.jpg")
        idleUntil("error") { vm.ui.value.viewer is ViewerState.Failed }
        assertTrue((vm.ui.value.viewer as ViewerState.Failed).error is RemoteFileError.NotFound)
        assertTrue(vm.ui.value.direct)
    }

    @Test fun aRetryAfterAFailedConnectionStillOpensThePath() {
        var attempts = 0
        val vm = opened(shots, opener = FilesOpener { _, _ ->
            if (attempts++ == 0) throw SshError.Unreachable("mac.local")
            OpenedFiles(host, withShots, null)
        })
        idleUntil("connect error") { vm.ui.value.connectError != null }
        vm.retry()
        idleUntil("listing") { vm.ui.value.dir is DirState.Ready }
        assertEquals(shots, vm.ui.value.path)
    }

    @Test fun onlyPicturesOfASensibleSizeGetAPreview() {
        val vm = opened(shots)
        idleUntil("listing") { vm.ui.value.dir is DirState.Ready }
        val before = withShots.downloads.get()
        runBlocking {
            assertNull(vm.thumbnail(file("huge.jpg", 50L * 1024 * 1024, shots)))
            assertNull(vm.thumbnail(file("log.txt", 1, shots)))
        }
        assertEquals(before, withShots.downloads.get())
    }
}
