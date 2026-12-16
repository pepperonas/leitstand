package io.celox.leitstand.files

import io.celox.leitstand.ssh.RemoteEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileKindTest {
    @Test fun knownExtensionsPickTheirViewer() {
        assertEquals(FileKind.IMAGE, FileKinds.byName("Shot.PNG"))
        assertEquals(FileKind.IMAGE, FileKinds.byName("a.jpeg"))
        assertEquals(FileKind.PDF, FileKinds.byName("Rechnung.pdf"))
        assertEquals(FileKind.MARKDOWN, FileKinds.byName("README.md"))
        assertEquals(FileKind.TEXT, FileKinds.byName("build.gradle.kts"))
        assertEquals(FileKind.TEXT, FileKinds.byName(".gitignore"))
        assertEquals(FileKind.TEXT, FileKinds.byName(".env"))
        assertEquals(FileKind.TEXT, FileKinds.byName("Makefile"))
        assertEquals(FileKind.OTHER, FileKinds.byName("archive.zip"))
        assertEquals(FileKind.OTHER, FileKinds.byName("noextension"))
    }

    @Test fun sniffTellsTextFromBinary() {
        assertEquals(FileKind.TEXT, FileKinds.sniff("hello\nwelt ä".toByteArray()))
        assertEquals(FileKind.OTHER, FileKinds.sniff(byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0x00)))
        assertEquals(FileKind.OTHER, FileKinds.sniff(byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x41)))
        // A multi-byte character cut off at the end of the sample is still text.
        val umlaut = "aä".toByteArray()
        assertEquals(FileKind.TEXT, FileKinds.sniff(umlaut.copyOf(umlaut.size - 1)))
    }

    @Test fun sizeLimitsDecideWhatIsRendered() {
        assertTrue(FileKinds.previewable(FileKind.MARKDOWN, FileKinds.MAX_TEXT_BYTES))
        assertFalse(FileKinds.previewable(FileKind.TEXT, FileKinds.MAX_TEXT_BYTES + 1))
        assertTrue(FileKinds.previewable(FileKind.PDF, FileKinds.MAX_PREVIEW_BYTES))
        assertFalse(FileKinds.previewable(FileKind.IMAGE, FileKinds.MAX_PREVIEW_BYTES + 1))
        assertFalse(FileKinds.previewable(FileKind.OTHER, 1))
    }

    @Test fun sizesReadLikeAFileManager() {
        val de = java.util.Locale.GERMAN
        assertEquals("0 B", FileKinds.formatSize(0, de))
        assertEquals("1023 B", FileKinds.formatSize(1023, de))
        assertEquals("8,2 KB", FileKinds.formatSize(8_412, de))
        assertEquals("1,2 MB", FileKinds.formatSize(1_284_000, de))
        assertEquals("412 KB", FileKinds.formatSize(421_888, de))
        assertEquals("2.0 GB", FileKinds.formatSize(2L shl 30, java.util.Locale.US))
    }

    @Test fun mimeTypes() {
        assertEquals("application/pdf", FileKinds.mimeType("a.PDF"))
        assertEquals("image/jpeg", FileKinds.mimeType("a.jpg"))
        assertEquals("text/markdown", FileKinds.mimeType("a.md"))
        assertEquals("text/plain", FileKinds.mimeType("a.kt"))
        assertEquals("application/octet-stream", FileKinds.mimeType("a.bin"))
    }
}

class RemotePathsTest {
    @Test fun theUploadTemporaryNameIsHiddenNextToTheTargetAndCarriesTheTag() {
        assertEquals("/a/.b.txt.3f9c.leitstand-part", io.celox.leitstand.ssh.SshjFiles.partName("/a/b.txt", "3f9c"))
        assertEquals("/.x.1.leitstand-part", io.celox.leitstand.ssh.SshjFiles.partName("/x", "1"))
    }

    @Test fun keepBothCountsUpPastTakenNumbers() {
        assertEquals("a.pdf", RemotePaths.keepBothName("a.pdf", setOf("b.pdf")))
        assertEquals("a (1).pdf", RemotePaths.keepBothName("a.pdf", setOf("a.pdf")))
        assertEquals("a (2).pdf", RemotePaths.keepBothName("a.pdf", setOf("a.pdf", "a (1).pdf")))
        assertEquals("Makefile (1)", RemotePaths.keepBothName("Makefile", setOf("Makefile")))
        assertEquals(".env (1)", RemotePaths.keepBothName(".env", setOf(".env")))
        assertEquals("x.tar (1).gz", RemotePaths.keepBothName("x.tar.gz", setOf("x.tar.gz")))
    }

    @Test fun safeFileNameNeverLeavesTheFolder() {
        assertEquals("a_b.txt", RemotePaths.safeFileName("a/b.txt"))
        assertEquals("datei", RemotePaths.safeFileName(".."))
        assertEquals("datei", RemotePaths.safeFileName("."))
        assertEquals("datei", RemotePaths.safeFileName("  "))
        assertEquals("datei", RemotePaths.safeFileName(null))
        assertEquals("Übersicht Q3.md", RemotePaths.safeFileName("Übersicht Q3.md"))
        assertEquals("a_b", RemotePaths.safeFileName("a\\b"))
        assertEquals("_rf_x", RemotePaths.safeFileName("-rf\nx"))
        assertEquals("a_b", RemotePaths.safeFileName("a\u001bb"))
    }

    @Test fun normalizeAndParent() {
        assertEquals("/a/b", RemotePaths.normalize("/a//b/./"))
        assertEquals("/a", RemotePaths.normalize("/a/b/.."))
        assertEquals("/", RemotePaths.normalize("/../.."))
        assertEquals("/a", RemotePaths.parent("/a/b"))
        assertEquals("/", RemotePaths.parent("/a"))
        assertNull(RemotePaths.parent("/"))
        assertEquals("/a/b c", RemotePaths.child("/a", "b c"))
    }

    @Test fun breadcrumbStartsAtHomeBelowHome() {
        val c = RemotePaths.crumbs("/Users/alex/claude/leitstand", "/Users/alex")
        assertEquals(listOf("~", "claude", "leitstand"), c.map { it.label })
        assertEquals("/Users/alex/claude", c[1].path)
        assertEquals(listOf("~"), RemotePaths.crumbs("/Users/alex", "/Users/alex").map { it.label })
    }

    @Test fun breadcrumbOutsideHomeStartsAtRoot() {
        val c = RemotePaths.crumbs("/opt/data", "/Users/alex")
        assertEquals(listOf("/", "opt", "data"), c.map { it.label })
        // "/Users/alexander" is not below "/Users/alex".
        assertEquals("/", RemotePaths.crumbs("/Users/alexander", "/Users/alex").first().label)
    }

    @Test fun onlyWebAndMailLinksMayLeaveTheApp() {
        assertTrue(RemotePaths.isSafeExternalLink("https://example.com/a"))
        assertTrue(RemotePaths.isSafeExternalLink("HTTP://example.com"))
        assertTrue(RemotePaths.isSafeExternalLink("mailto:a@b.c"))
        assertFalse(RemotePaths.isSafeExternalLink("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(RemotePaths.isSafeExternalLink("content://io.celox.leitstand.files/remote/x"))
        assertFalse(RemotePaths.isSafeExternalLink("file:///data/data/io.celox.leitstand/databases/leitstand.db"))
        assertFalse(RemotePaths.isSafeExternalLink("javascript:alert(1)"))
        assertFalse(RemotePaths.isSafeExternalLink("tel:+491234"))
        assertFalse(RemotePaths.isSafeExternalLink("docs/a.md"))
        assertFalse(RemotePaths.isSafeExternalLink("#top"))
    }

    @Test fun relativeLinksInMarkdown() {
        val doc = "/Users/alex/p/docs/guide.md"
        assertEquals("/Users/alex/p/docs/img/a.png", RemotePaths.resolveRelative(doc, "img/a.png"))
        assertEquals("/Users/alex/p/logo.png", RemotePaths.resolveRelative(doc, "../logo.png"))
        assertEquals("/Users/alex/p/docs/other.md", RemotePaths.resolveRelative(doc, "./other.md#setup"))
        assertEquals("/Users/alex/p/docs/a b.png", RemotePaths.resolveRelative(doc, "a%20b.png"))
        assertEquals("/etc/x.png", RemotePaths.resolveRelative(doc, "/etc/x.png"))
        assertNull(RemotePaths.resolveRelative(doc, "https://example.com/a.png"))
        assertNull(RemotePaths.resolveRelative(doc, "mailto:a@b.c"))
        assertNull(RemotePaths.resolveRelative(doc, "#anchor"))
    }
}

class FileCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun entry(size: Long, mtime: Long = 100, name: String = "README.md") =
        RemoteEntry(name, "/Users/alex/p/$name", isDir = false, size = size, mtime = mtime)

    @Test fun fetchStoresUnderTheRealNameAndReusesTheCopy() = runBlocking {
        val cache = FileCache(tmp.newFolder("remote-files"))
        val files = FakeRemoteFiles(mapOf("/Users/alex/p/README.md" to "# Hallo".toByteArray()))
        val e = entry(7)
        val f = cache.fetch(1, e, files)
        assertEquals("README.md", f.name)
        assertEquals("# Hallo", f.readText())
        cache.fetch(1, e, files)
        assertEquals(1, files.downloads.get())
    }

    @Test fun aChangedFileIsFetchedAgain() = runBlocking {
        val cache = FileCache(tmp.newFolder("remote-files"))
        val files = FakeRemoteFiles(mapOf("/Users/alex/p/README.md" to "# Hallo".toByteArray()))
        cache.fetch(1, entry(7, mtime = 100), files)
        cache.fetch(1, entry(7, mtime = 200), files)
        assertEquals(2, files.downloads.get())
    }

    @Test fun aFailedDownloadLeavesNoCompleteLookingCopy() = runBlocking {
        val cache = FileCache(tmp.newFolder("remote-files"))
        val files = FakeRemoteFiles(emptyMap(), failAfter = 3)
        try {
            cache.fetch(1, entry(10), files)
            fail("expected failure")
        } catch (_: java.io.IOException) {
        }
        assertNull(cache.cached(1, entry(10)))
        assertTrue(cache.root.walk().none { it.isFile })
    }

    @Test fun aCancelledDownloadLeavesNothingBehind() = runBlocking {
        val cache = FileCache(tmp.newFolder("remote-files"))
        val gate = CompletableDeferred<Unit>()
        val files = FakeRemoteFiles(emptyMap(), hang = gate)
        val job = async { cache.fetch(1, entry(10), files) }
        while (!files.started) yield()
        job.cancel()
        try { job.await(); fail("expected cancellation") } catch (_: CancellationException) {}
        assertTrue(cache.root.walk().none { it.isFile })
    }

    @Test fun namesAreSafeAsOnePathSegment() {
        assertEquals("a_b", FileCache.safeName("a/b"))
        assertEquals("file", FileCache.safeName(".."))
        assertEquals("file", FileCache.safeName(""))
        assertEquals("x_y", FileCache.safeName("x\u0001y"))
    }

    @Test fun clearStaleRemovesOldCopiesAndEmptyFolders() {
        val root = tmp.newFolder("remote-files")
        val now = System.currentTimeMillis()
        val old = File(root, "1/k1/a.md").apply { parentFile!!.mkdirs(); writeText("a"); setLastModified(1_000) }
        val fresh = File(root, "1/k2/b.md").apply { parentFile!!.mkdirs(); writeText("b"); setLastModified(now + 3_600_000) }
        FileCache(root).clearStale(now)
        assertFalse(old.exists())
        assertFalse(old.parentFile!!.exists())
        assertTrue(fresh.exists())
        assertTrue(root.exists())
    }
}
