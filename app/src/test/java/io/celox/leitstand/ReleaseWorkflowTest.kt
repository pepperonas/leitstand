package io.celox.leitstand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A release tag is `v` + versionName and strict SemVer — otherwise tag, app version and changelog
 * drift apart and the in-app update compares the wrong numbers. scripts/check-version-tag.sh is the
 * guard; the release workflow must run it before anything is built.
 */
class ReleaseWorkflowTest {

    @get:Rule val tmp = TemporaryFolder()

    private val root = File("..").takeIf { File(it, "CHANGELOG.md").exists() } ?: File(".")
    private val workflow = File(root, ".github/workflows/release.yml").readText()

    private fun check(tag: String, gradleFile: File? = null): Pair<Int, String> {
        val cmd = listOf("bash", "scripts/check-version-tag.sh", tag) + listOfNotNull(gradleFile?.absolutePath)
        val p = ProcessBuilder(cmd).directory(root).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    private fun gradleWith(versionName: String) = tmp.newFile().apply {
        writeText("android {\n    defaultConfig {\n        versionCode = 9\n        versionName = \"$versionName\"\n    }\n}\n")
    }

    @Test
    fun `the tag of the running version passes`() {
        val (code, out) = check("v${BuildConfig.VERSION_NAME}")
        assertEquals(out, 0, code)
    }

    @Test
    fun `a tag that is not v plus versionName fails`() {
        for (tag in listOf(BuildConfig.VERSION_NAME, "v9.9.9", "v${BuildConfig.VERSION_NAME}+b1", "v${BuildConfig.VERSION_NAME}-rc.1", "")) {
            assertNotEquals("tag '$tag' passed", 0, check(tag).first)
        }
    }

    @Test
    fun `pre-releases pass, invalid SemVer fails even when tag and versionName agree`() {
        assertEquals(0, check("v1.0.0-rc.1", gradleWith("1.0.0-rc.1")).first)
        for (bad in listOf("01.0.0", "1.0", "1.0.0-", "1.0.0-01", "1.0.0+build", "1.0.0.0")) {
            assertNotEquals("versionName '$bad' passed", 0, check("v$bad", gradleWith(bad)).first)
        }
    }

    @Test
    fun `the release workflow runs the guard before tests and build`() {
        val steps = Regex("""^\s+- name: (.+)$""", RegexOption.MULTILINE).findAll(workflow).map { it.groupValues[1].trim() }.toList()
        val guard = steps.indexOf("Tag must equal versionName")
        assertTrue("no guard step in release.yml: $steps", guard >= 0)
        assertTrue(guard > steps.indexOf("Resolve version"))
        assertTrue(guard < steps.indexOf("Unit tests"))
        assertTrue(guard < steps.indexOf("Build signed release APK"))
        assertTrue(workflow.contains("scripts/check-version-tag.sh \"\${{ steps.ver.outputs.name }}\""))
    }

    /** The helper ships with every release, summed in SHA256SUMS.txt: the app updates it from there. */
    @Test
    fun `the release publishes the helper wheel with its checksum`() {
        // "./mac", never "mac": pip reads a bare name as a package on PyPI (there is one called "mac").
        assertTrue(workflow.contains("pip wheel ./mac --no-deps -w dist"))
        assertTrue(!Regex("""pip wheel mac\b""").containsMatchIn(workflow))
        assertTrue(Regex("""sha256sum[^\n]*leitstand_iterm-\*-py3-none-any\.whl[^\n]*SHA256SUMS\.txt""").containsMatchIn(workflow))
        val files = workflow.substringAfter("files: |")
        assertTrue(files.contains("leitstand_iterm-*-py3-none-any.whl"))
        assertTrue(files.contains("SHA256SUMS.txt"))
        // The app tells people to fetch the installer from the newest release.
        assertTrue(files.contains("install.sh"))
        assertTrue(io.celox.leitstand.ui.iterm.INSTALL_COMMAND.contains("/releases/latest/download/install.sh"))
        assertTrue(files.contains("install.ps1"))
        assertTrue(io.celox.leitstand.ui.iterm.WINDOWS_INSTALL_COMMAND.contains("/releases/latest/download/install.ps1"))
        // PowerShell 5.1 reads a piped script without a byte order mark: anything else would arrive garbled.
        assertTrue(File(root, "mac/install.ps1").readBytes().all { it in 0..126 })
    }
}
