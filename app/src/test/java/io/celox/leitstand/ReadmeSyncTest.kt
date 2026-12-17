package io.celox.leitstand

import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.images.ImagePolicy
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.settings.AboutLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the READMEs and the community files claim must be what the project is. */
class ReadmeSyncTest {

    private val root = File("..").takeIf { File(it, "README.md").exists() } ?: File(".")
    private val readmes = listOf("README.md", "README.de.md").associateWith { File(root, it).readText() }
    private val gradle = File(root, "app/build.gradle.kts").readText()
    private val rootGradle = File(root, "build.gradle.kts").readText()

    /** Every file that goes public as documentation. */
    private val publicDocs = listOf(
        "README.md", "README.de.md", "CHANGELOG.md", "CHANGELOG.de.md", "CONTRIBUTING.md", "SECURITY.md",
        "CODE_OF_CONDUCT.md", "mac/README.md", ".github/FUNDING.yml", ".github/pull_request_template.md",
        "docs/entscheidungen.md", "docs/e2e-checkliste.md",
    ).associateWith { File(root, it).readText() }

    /** The permissions the built APK requests, from the merged manifest (as ManifestTest reads it). */
    private val mergedPermissions: Set<String> by lazy {
        val props = java.util.Properties()
        javaClass.classLoader!!.getResourceAsStream("com/android/tools/test_config.properties")!!.use(props::load)
        val path = props.getProperty("android_merged_manifest")!!
        val xml = (File(path).takeIf { it.exists() } ?: File("app", path)).readText()
        // Not in the debug/release APK: AndroidX's own signature permission and the test-only REORDER_TASKS.
        Regex("""<uses-permission\s+android:name="android\.permission\.([A-Z_]+)"""").findAll(xml)
            .map { it.groupValues[1] }.toSet() - "REORDER_TASKS"
    }

    private fun sections(text: String) = Regex("(?m)^## ").findAll(text).map { it.range.first }.toList()

    private fun section(text: String, vararg titles: String): String {
        val starts = sections(text)
        val i = starts.indexOfFirst { s -> titles.any { text.startsWith("## $it", s) } }
        assertTrue("no section ${titles.toList()}", i >= 0)
        return text.substring(starts[i], starts.getOrElse(i + 1) { text.length })
    }

    @Test
    fun `both READMEs have the same sections in the same order`() {
        val levels = readmes.mapValues { (_, t) -> Regex("(?m)^(#+) ").findAll(t).map { it.groupValues[1] }.toList() }
        assertTrue(levels.getValue("README.md").size >= 12)
        assertEquals(levels["README.md"], levels["README.de.md"])
        val images = readmes.mapValues { (_, t) ->
            Regex("""src="([^"]+)"""").findAll(t).map { it.groupValues[1].replace("/en-", "/xx-").replace("/de-", "/xx-")
                .replace(Regex("""-(en|de)\.(png|webp|jpg)$"""), "-xx.$2") }.toList()
        }
        assertEquals("both READMEs show the same pictures", images["README.md"], images["README.de.md"])
    }

    @Test
    fun `the permissions table lists exactly what the built app requests`() {
        assertTrue(mergedPermissions.contains("INTERNET"))
        for ((name, text) in readmes) {
            val listed = Regex("`([A-Z][A-Z_]+)`").findAll(section(text, "Permissions", "Berechtigungen"))
                .map { it.groupValues[1] }.toSet()
            assertEquals(name, mergedPermissions, listed)
        }
    }

    @Test
    fun `the sdk and kotlin badges match the build`() {
        val min = Regex("""minSdk\s*=\s*(\d+)""").find(gradle)!!.groupValues[1]
        val target = Regex("""targetSdk\s*=\s*(\d+)""").find(gradle)!!.groupValues[1]
        val kotlin = Regex("""kotlin\.plugin\.compose"\)\s*version\s*"([^"]+)"""").find(rootGradle)!!.groupValues[1]
        for ((name, text) in readmes) {
            assertTrue("$name minSdk badge", text.contains("badge/minSdk-$min%20"))
            assertTrue("$name targetSdk badge", text.contains("badge/targetSdk-$target-"))
            assertTrue("$name Kotlin badge", text.contains("badge/Kotlin-$kotlin-"))
        }
    }

    @Test
    fun `the READMEs name the default agent commands the app starts`() {
        for ((name, text) in readmes) {
            for (tool in Tool.entries) {
                for (defaults in listOf(AgentCommands.DEFAULTS, AgentCommands.UNATTENDED)) {
                    val cmd = defaults.getValue(tool)
                    if (cmd.isNotEmpty()) assertTrue("$name lacks `$cmd`", text.contains("`$cmd`"))
                }
            }
        }
    }

    @Test
    fun `the image limits in the READMEs are the app's`() {
        val mb = { b: Long -> "${b / (1024 * 1024)} MB" }
        for ((name, text) in readmes) {
            for (fact in listOf(
                "${ImagePolicy.MAX_ATTACHMENTS}", mb(ImagePolicy.MAX_PNG_BYTES), mb(ImagePolicy.MAX_RESULT_BYTES),
                mb(ImagePolicy.MAX_SOURCE_BYTES), "${ImagePolicy.MAX_EDGE} px", "${ImagePolicy.JPEG_QUALITY}",
            )) assertTrue("$name lacks '$fact'", section(text, "How it works", "So funktioniert es").contains(fact))
        }
    }

    @Test
    fun `the release fingerprint is the same everywhere`() {
        val hex = Regex("""\b[0-9a-f]{64}\b""")
        val inSecurity = hex.findAll(publicDocs.getValue("SECURITY.md")).map { it.value }.toSet()
        assertEquals(1, inSecurity.size)
        for ((name, text) in readmes) assertEquals(name, inSecurity, hex.findAll(text).map { it.value }.toSet())
    }

    @Test
    fun `no Play Store link - Leitstand is distributed as an APK`() {
        for ((name, text) in readmes) assertFalse(name, text.contains("play.google.com"))
    }

    @Test
    fun `the product page and the repository are the ones the app links to`() {
        for ((name, text) in readmes) {
            assertTrue(name, text.contains(AboutLinks.PRODUCT_URL))
            assertTrue(name, text.contains(AboutLinks.REPO_URL))
        }
    }

    /**
     * The repository goes public: nothing private in its documentation. The only address is the
     * one in the donate link; no home folders, no LAN addresses, no host names of the author's
     * machines. (The Tailscale range 100.64.0.0/10 in the setup hint is the public CGNAT range.)
     */
    @Test
    fun `public docs carry no private data`() {
        val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[a-z]{2,}""")
        for ((name, text) in publicDocs) {
            assertFalse("$name: home folder", text.contains("/Users/"))
            // 10.0.2.2 is the emulator's alias for the host machine, not a LAN address.
            assertFalse("$name: LAN address", Regex("""\b(192\.168|10\.\d+|172\.(1[6-9]|2\d|3[01]))\.\d+\.\d+\b""").containsMatchIn(text.replace("10.0.2.2", "")))
            assertFalse("$name: Tailnet address", Regex("""\b100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d+\.\d+\b(?!/)""").containsMatchIn(text))
            // Split so that this file would pass its own scan.
            val forbidden = listOf("rasp" + "i", "mac" + "book", "s2" + "4", "martin" + "paush", "kiez" + "35", "10.7" + "7.", "push." + "celox")
            for (word in forbidden) assertFalse("$name: $word", text.lowercase().contains(word))
            email.findAll(text).forEach { m ->
                if (m.value.endsWith("@example.com")) return@forEach
                assertEquals("$name: e-mail address outside the donate link", AboutLinks.DONATE_EMAIL, m.value)
                assertTrue("$name: ${m.value} outside the donate link", text.substring(maxOf(0, m.range.first - 9), m.range.first) == "business=")
            }
        }
    }

    @Test
    fun `the release workflow refuses an unexpected signing certificate`() {
        val workflow = File(root, ".github/workflows/release.yml").readText()
        assertTrue(workflow.contains("vars.SIGNING_CERT_SHA256"))
        assertTrue(workflow.contains("Unexpected signing certificate"))
        assertTrue(workflow.contains("leitstand-\${{ steps.ver.outputs.name }}.apk"))
    }
}
