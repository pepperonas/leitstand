package io.celox.leitstand.images

import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteImagesTest {
    private val name = "leitstand-20261214-180509-ab12.png"

    @Test fun fileNameHasTimestampRandomAndExtension() {
        val n = RemoteImages.fileName(LocalDateTime.of(2026, 12, 14, 18, 5, 9), Random(1), UploadName.Png)
        assertTrue(n, RemoteImages.NAME.matches(n))
        assertTrue(n.startsWith("leitstand-20261214-180509-"))
        assertTrue(n.endsWith(".png"))
    }

    @Test fun displayNamesBecomeReadableSafeNames() {
        assertEquals(UploadName("pdf", "bericht-q3-final"), UploadName.forDisplayName("Bericht Q3 (final).PDF"))
        assertEquals(UploadName("md", "uebersicht"), UploadName.forDisplayName("Übersicht.md"))
        assertEquals(UploadName("txt", null), UploadName.forDisplayName("!!!.txt"))
        assertEquals(UploadName("bin", "makefile"), UploadName.forDisplayName("Makefile"))
        assertEquals(UploadName("bin", null), UploadName.forDisplayName(null))
        assertEquals(UploadName("sh", "x-rm-rf"), UploadName.forDisplayName("\$(x; rm -rf ~).sh"))
        val long = UploadName.forDisplayName("a".repeat(100) + ".verylongextension")
        assertEquals(40, long.stem!!.length)
        assertEquals("verylongex", long.suffix)
    }

    @Test fun fileNameKeepsTheReadableStem() {
        val n = RemoteImages.fileName(LocalDateTime.of(2026, 12, 16, 10, 15, 0), Random(1), UploadName("pdf", "bericht"))
        assertTrue(n, RemoteImages.NAME.matches(n))
        assertTrue(n, n.matches(Regex("leitstand-20261216-101500-[a-z0-9]{4}-bericht\\.pdf")))
    }

    @Test fun uploadsGoToTheirOwnFolderAndTheOldImageFolderIsCleanedToo() {
        val b = body(RemoteImages.command(name, 1))
        assertTrue(b.contains("\$HOME/.leitstand/uploads"))
        assertTrue(b.contains("find \"\$HOME/.leitstand/images\" -maxdepth 1 -type f -name 'leitstand-*' -mtime +7"))
    }

    @Test fun commandRejectsForeignNames() {
        listOf(
            "x; rm -rf ~.png", "../a.png", "leitstand-20261214-180509-ab1.png",
            "$name\n", "leitstand-20261214-180509-AB12.png", "leitstand-20261214-180509-ab12-a b.gif",
            "leitstand-20261214-180509-ab12.", "leitstand-20261214-180509-ab12-x/y.pdf",
        ).forEach {
            assertThrows(IllegalArgumentException::class.java) { RemoteImages.command(it, 1) }
        }
    }

    private fun body(command: String): String {
        assertTrue(command, command.startsWith("sh -c '") && command.endsWith("'"))
        return command.removePrefix("sh -c '").removeSuffix("'").replace("'\\''", "'")
    }

    @Test fun commandRunsThroughShRegardlessOfLoginShell() {
        val raw = RemoteImages.command(name, 4096)
        val b = body(raw)
        assertTrue(b.startsWith("umask 077;"))
        assertTrue(b.contains("-name 'leitstand-*'"))
        // every single quote of the script is escaped as '\'' inside the outer quotes
        assertEquals("sh -c '" + b.replace("'", "'\\''") + "'", raw)
        assertTrue(b.contains("'"))
    }

    @Test fun commandIsOneLineSoCshAcceptsIt() {
        assertFalse(RemoteImages.command(name, 4096).contains("\n"))
    }

    @Test fun deleteLineIsScopedToTopLevelFiles() {
        val b = body(RemoteImages.command(name, 4096))
        val del = b.substring(b.indexOf("find "), b.indexOf(" 2>/dev/null"))
        assertTrue(del, del.contains("-maxdepth 1"))
        assertTrue(del, del.contains("-type f"))
    }

    @Test fun commandContainsOnlyTheGeneratedName() {
        val c = body(RemoteImages.command(name, 4096))
        assertTrue(c.split(name).size - 1 >= 2)
        var i = c.indexOf(name)
        while (i >= 0) {
            assertEquals("\$d/", c.substring(i - 3, i))
            i = c.indexOf(name, i + 1)
        }
        assertTrue(c.contains("-name 'leitstand-*' -mtime +7"))
        assertTrue(c.contains("umask 077"))
        assertTrue(c.contains("chmod 700"))
    }

    @Test fun commandRejectsANegativeByteCount() {
        assertThrows(IllegalArgumentException::class.java) { RemoteImages.command(name, -1) }
    }

    @Test fun commandChecksTheByteCountBeforeTheFileGetsItsName() {
        val b = body(RemoteImages.command(name, 4096))
        val check = "[ \"\$(wc -c <\"\$t\" | tr -d ' ')\" = 4096 ]"
        assertTrue(b, b.contains(check))
        assertTrue(b, b.indexOf(check) < b.indexOf("mv \"\$t\""))
    }

    /** Runs the generated command with the local `sh` in a temp HOME, feeding [input] as stdin. */
    private fun runLocally(bytes: Long, input: ByteArray): Triple<Int, String, File> {
        assumeTrue(File("/bin/sh").canExecute())
        val home = Files.createTempDirectory("leitstand home ").toFile().also { it.deleteOnExit() }
        val p = ProcessBuilder("/bin/sh", "-c", RemoteImages.command(name, bytes))
            .redirectErrorStream(true)
            .apply { environment()["HOME"] = home.path }
            .start()
        p.outputStream.use { it.write(input) }
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        assertTrue("script did not end", p.waitFor(10, TimeUnit.SECONDS))
        return Triple(p.exitValue(), out, File(home, RemoteImages.DIR))
    }

    @Test fun fullInputGetsTheFinalNameAndIsReported() {
        val data = ByteArray(5000) { it.toByte() }
        val (exit, out, dir) = runLocally(5000, data)
        try {
            assertEquals(out, 0, exit)
            val f = File(dir, name)
            assertTrue(f.isFile)
            assertEquals(5000L, f.length())
            assertEquals(RemoteImage(f.path, 5000), RemoteImages.parseResult(out))
            assertEquals(listOf(name), dir.list()!!.toList())
        } finally { dir.parentFile!!.parentFile!!.deleteRecursively() }
    }

    @Test fun shortInputLeavesNoFileBehind() {
        val (exit, out, dir) = runLocally(5000, ByteArray(1000))
        try {
            assertTrue(out, exit != 0)
            assertEquals(emptyList<String>(), dir.list()!!.toList())
            assertNull(RemoteImages.parseResult(out))
        } finally { dir.parentFile!!.parentFile!!.deleteRecursively() }
    }

    @Test fun parseResultReadsPathAndBytes() {
        val p = "/Users/m/.leitstand/images/$name"
        assertEquals(RemoteImage(p, 12345), RemoteImages.parseResult("$p\n12345\n"))
        assertEquals(RemoteImage(p, 0), RemoteImages.parseResult("$p\n0"))
        assertEquals(RemoteImage(p, 7), RemoteImages.parseResult("Last login: x\nwelcome\n$p\n7\n"))
        assertNull(RemoteImages.parseResult("$p\n7\nbye\n"))
        listOf("", "$p\n", "$p\nabc\n", "$p\n-1\n", "images/$name\n5\n", "/tmp/other.png\n5\n")
            .forEach { assertNull(it, RemoteImages.parseResult(it)) }
    }

    @Test fun escapePathBackslashesSpecials() {
        assertEquals("/Users/Max\\ Muster/a\\(1\\).png", RemoteImages.escapePath("/Users/Max Muster/a(1).png"))
        assertEquals("/a/b_c.d~e+f-g/1", RemoteImages.escapePath("/a/b_c.d~e+f-g/1"))
        assertEquals("a\\\nb", RemoteImages.escapePath("a\nb"))
        assertEquals("/a/\\\uD83D\uDE00.png", RemoteImages.escapePath("/a/\uD83D\uDE00.png"))
    }
}
