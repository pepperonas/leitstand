package io.celox.leitstand

import io.celox.leitstand.update.SemVer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The release workflow takes its notes from CHANGELOG.md (scripts/release-notes.sh). A version
 * without a section would publish an empty release page — so the build fails first, here. The
 * German changelog tells the same story, version for version and section for section.
 */
class ChangelogTest {

    private val root = File("..").takeIf { File(it, "CHANGELOG.md").exists() } ?: File(".")
    private val changelog = File(root, "CHANGELOG.md").readText()
    private val german = File(root, "CHANGELOG.de.md").readText()

    private fun versions() =
        Regex("""^## \[([^\]]+)]""", RegexOption.MULTILINE).findAll(changelog).map { it.groupValues[1] }.toList()

    /** Strict SemVer 2.0.0 without build metadata: the tag is `v` + versionName, and tags carry none. */
    @Test
    fun versionNameIsSemVer() {
        val v = SemVer.parse(BuildConfig.VERSION_NAME)
        assertNotNull("versionName '${BuildConfig.VERSION_NAME}' is not SemVer 2.0.0", v)
        assertTrue("versionName must not carry build metadata", v!!.build.isEmpty())
        assertTrue("no leading v in versionName", BuildConfig.VERSION_NAME.first().isDigit())
    }

    @Test
    fun versionNameHasChangelogEntry() {
        val heading = "## [${BuildConfig.VERSION_NAME}] - "
        assertTrue("CHANGELOG.md has no section '$heading'", changelog.lines().any { it.startsWith(heading) })
    }

    @Test
    fun newestSectionIsTheRunningVersion() {
        assertEquals(BuildConfig.VERSION_NAME, versions().firstOrNull())
    }

    @Test
    fun everySectionIsDated() {
        val headings = changelog.lines().filter { it.startsWith("## [") }
        assertTrue(headings.isNotEmpty())
        headings.forEach {
            val m = Regex("""^## \[([^\]]+)] - \d{4}-\d{2}-\d{2}$""").matchEntire(it)
            assertNotNull("undated: $it", m)
            val v = SemVer.parse(m!!.groupValues[1])
            assertTrue("not SemVer without build metadata: $it", v != null && v.build.isEmpty())
        }
    }

    @Test
    fun releaseNotesScriptFindsTheRunningVersion() {
        val process = ProcessBuilder("bash", "scripts/release-notes.sh", "v${BuildConfig.VERSION_NAME}")
            .directory(root).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        assertEquals(out, 0, process.waitFor())
        assertTrue(out.isNotBlank())
    }

    @Test
    fun bothChangelogsListTheSameVersionsOnTheSameDates() {
        val headings = { t: String -> t.lines().filter { it.startsWith("## [") } }
        assertTrue(headings(changelog).isNotEmpty())
        assertEquals(headings(changelog), headings(german))
    }

    /** Same number of `###` groups and of entries per version: a line added to one only is caught. */
    @Test
    fun bothChangelogsHaveTheSameShapePerVersion() {
        fun shape(t: String) = t.split(Regex("(?m)^## \\[")).drop(1).map { v ->
            Regex("(?m)^### ").findAll(v).count() to Regex("(?m)^- ").findAll(v).count()
        }
        assertEquals(shape(changelog), shape(german))
    }
}
