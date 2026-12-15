package io.celox.leitstand.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the About card claims — author, licence, links, where the money goes — pinned in one place. */
class AboutLinksTest {

    @Test
    fun `author, sites, repository and licence`() {
        assertEquals("Martin Pfeffer", AboutLinks.AUTHOR)
        assertEquals("https://celox.io", AboutLinks.WEBSITE_URL)
        assertEquals("celox.io", AboutLinks.WEBSITE_LABEL)
        assertEquals("https://leitstand.celox.io", AboutLinks.PRODUCT_URL)
        assertEquals("leitstand.celox.io", AboutLinks.PRODUCT_LABEL)
        assertEquals("https://github.com/pepperonas/leitstand", AboutLinks.REPO_URL)
        assertEquals("MIT License", AboutLinks.LICENSE_NAME)
        assertEquals("https://github.com/pepperonas/leitstand/blob/main/LICENSE", AboutLinks.LICENSE_URL)
        assertEquals("https://github.com/pepperonas/leitstand/blob/main/CHANGELOG.md", AboutLinks.CHANGELOG_URL)
    }

    @Test
    fun `the donation link names this app and asks for euros`() {
        val url = AboutLinks.donateUrl()
        assertTrue(url.startsWith("https://www.paypal.com/donate/?business=martin.pfeffer@celox.io&"))
        assertTrue(url.contains("currency_code=EUR"))
        assertTrue(url.endsWith("item_name=Leitstand"))
    }

    @Test
    fun `the licence the app names is the licence in the repository`() {
        val license = (File("../LICENSE").takeIf { it.exists() } ?: File("LICENSE")).readText()
        assertEquals(AboutLinks.LICENSE_NAME, license.lines().first())
        assertTrue(license.contains("Copyright (c) 2026 ${AboutLinks.AUTHOR}"))
    }

    @Test
    fun `the open-source notices name what the app ships, with the licence each states`() {
        val byName = AboutLinks.OPEN_SOURCE.associate { it.name to it.license }
        assertEquals("Apache-2.0", byName["termlib"])
        assertEquals("Apache-2.0", byName["sshj"])
        assertEquals("Bouncy Castle Licence (MIT-style)", byName["Bouncy Castle"])
        assertEquals("BSD-2-Clause", byName["commonmark-java"])
        assertEquals("MIT", byName["SLF4J"])
        assertEquals("Apache-2.0", byName["AndroidX, Jetpack Compose"])
        assertEquals("Apache-2.0", byName["Kotlin, kotlinx.coroutines"])
        assertEquals("MIT", byName["libvterm"])
        assertEquals("Apache-2.0", byName["Material Components for Android"])
        AboutLinks.OPEN_SOURCE.forEach { assertTrue(it.url, it.url.startsWith("https://")) }
    }

    /** MIT and the Bouncy Castle licence require the notice itself to ship: bundled, with each copyright line. */
    @Test
    fun `MIT-style components carry their notice text in the app`() {
        val assets = File("src/main/assets").takeIf { it.exists() } ?: File("app/src/main/assets")
        val copyright = mapOf(
            "libvterm" to "Copyright (c) 2008 Paul Evans <leonerd@leonerd.org.uk>",
            "Bouncy Castle" to "Copyright (c) 2000-2023 The Legion of the Bouncy Castle Inc. (https://www.bouncycastle.org)",
            "SLF4J" to "Copyright (c) 2004-2023 QOS.ch",
        )
        val mitStyle = AboutLinks.OPEN_SOURCE.filter { "MIT" in it.license }
        assertEquals(copyright.keys, mitStyle.map { it.name }.toSet())
        for (n in mitStyle) {
            val asset = n.noticeAsset ?: error("${n.name} has no bundled notice")
            val text = File(assets, asset).readText()
            assertTrue("${n.name}: copyright line", text.contains(copyright.getValue(n.name)))
            assertTrue("${n.name}: permission notice", text.replace(Regex("\\s+"), " ").contains("Permission is hereby granted, free of charge"))
        }
    }

    @Test
    fun `the German licence line says MIT-Lizenz`() {
        val res = File("src/main/res").takeIf { it.exists() } ?: File("app/src/main/res")
        val de = File(res, "values-de/strings.xml").readText()
        assertTrue(Regex("""name="about_license">[^<]*unter der MIT-Lizenz""").containsMatchIn(de))
    }
}
