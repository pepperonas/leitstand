package io.celox.leitstand.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApkReleaseTest {

    private val sha = "3cc76a91ab3bfb991530d4cf84df9dc277171a134f1db1cfa65a091989c44b46"

    private fun site(
        version: String = "v1.2.0",
        name: String = "leitstand-v1.2.0.apk",
        url: String = "https://leitstand.celox.io/files/leitstand-v1.2.0.apk",
        size: Long = 5_000_000,
        sha256: String = sha,
    ) = """{"version":"$version","published":"2026-11-15T10:00:00Z","name":"$name","url":"$url","size":$size,"sha256":"$sha256","assets":[]}"""

    private fun github(
        digest: String? = "sha256:$sha",
        extra: String = "",
        name: String = "leitstand-v1.2.0.apk",
        tag: String = "v1.2.0",
    ) = """{"tag_name":"$tag"$extra,"assets":[
        {"name":"SHA256SUMS.txt","size":90,"browser_download_url":"https://github.com/pepperonas/leitstand/releases/download/$tag/SHA256SUMS.txt"},
        {"name":"$name","size":5000000,${digest?.let { "\"digest\":\"$it\"," } ?: ""}
         "browser_download_url":"https://github.com/pepperonas/leitstand/releases/download/$tag/$name"}]}"""

    @Test
    fun `the product page describes the installable file`() {
        assertEquals(
            ApkRelease("v1.2.0", "leitstand-v1.2.0.apk", "https://leitstand.celox.io/files/leitstand-v1.2.0.apk", 5_000_000, sha),
            ApkReleaseParser.fromSite(site()),
        )
    }

    @Test
    fun `a checksum in upper case is accepted and normalised`() {
        assertEquals(sha, ApkReleaseParser.fromSite(site(sha256 = sha.uppercase()))?.sha256)
    }

    @Test
    fun `only this app's file from this app's hosts is installable`() {
        assertNull("foreign host", ApkReleaseParser.fromSite(site(url = "https://evil.example/files/leitstand-v1.2.0.apk")))
        assertNull("look-alike host", ApkReleaseParser.fromSite(site(url = "https://leitstand.celox.io.evil.example/files/leitstand-v1.2.0.apk")))
        assertNull("user info trick", ApkReleaseParser.fromSite(site(url = "https://leitstand.celox.io@evil.example/files/leitstand-v1.2.0.apk")))
        assertNull("plain http", ApkReleaseParser.fromSite(site(url = "http://leitstand.celox.io/files/leitstand-v1.2.0.apk")))
        assertNull("another app", ApkReleaseParser.fromSite(site(name = "pegel-v1.2.0.apk", url = "https://leitstand.celox.io/files/pegel-v1.2.0.apk")))
        assertNull("another file name", ApkReleaseParser.fromSite(site(name = "other.apk", url = "https://leitstand.celox.io/files/other.apk")))
        assertNull("url and name disagree", ApkReleaseParser.fromSite(site(url = "https://leitstand.celox.io/files/leitstand-v9.apk")))
        assertNull("path tricks", ApkReleaseParser.fromSite(site(url = "https://leitstand.celox.io/files/../x/leitstand-v1.2.0.apk")))
        assertNull("encoded path tricks", ApkReleaseParser.fromSite(site(url = "https://leitstand.celox.io/files/%2e%2e/leitstand-v1.2.0.apk")))
        assertNull("query", ApkReleaseParser.fromSite(site(url = "https://leitstand.celox.io/files/x?leitstand-v1.2.0.apk")))
        assertNull("another repository", ApkReleaseParser.fromSite(site(url = "https://github.com/pepperonas/pegel/releases/download/v1.2.0/leitstand-v1.2.0.apk")))
        assertNull("fragment", ApkReleaseParser.fromSite(site(url = "https://leitstand.celox.io/files/leitstand-v1.2.0.apk#x")))
        assertNull("fragment hiding a path", ApkReleaseParser.fromSite(site(url = "https://evil.example/x#https://leitstand.celox.io/files/leitstand-v1.2.0.apk")))
        assertNull("two folders below download/", ApkReleaseParser.fromSite(site(url = "https://github.com/pepperonas/leitstand/releases/download/v1.2.0/x/leitstand-v1.2.0.apk")))
        assertNull("repository name prefix", ApkReleaseParser.fromSite(site(url = "https://github.com/pepperonas/leitstand-evil/releases/download/v1.2.0/leitstand-v1.2.0.apk")))
        assertNull("another owner", ApkReleaseParser.fromSite(site(url = "https://github.com/someone/leitstand/releases/download/v1.2.0/leitstand-v1.2.0.apk")))
    }

    @Test
    fun `nothing to verify against means nothing to install`() {
        assertNull(ApkReleaseParser.fromSite(site(sha256 = "")))
        assertNull(ApkReleaseParser.fromSite(site(sha256 = "abc")))
        assertNull("65 hex", ApkReleaseParser.fromSite(site(sha256 = sha + "a")))
        assertNull("not hex", ApkReleaseParser.fromSite(site(sha256 = "g" + sha.drop(1))))
        assertNull(ApkReleaseParser.fromSite(site(size = 0)))
        assertNull(ApkReleaseParser.fromSite(site(size = -5)))
        assertNull("over 200 MB", ApkReleaseParser.fromSite(site(size = ApkReleaseParser.MAX_SIZE + 1)))
        assertNull("absurd", ApkReleaseParser.fromSite(site(size = Long.MAX_VALUE)))
        assertEquals(ApkReleaseParser.MAX_SIZE, ApkReleaseParser.fromSite(site(size = ApkReleaseParser.MAX_SIZE))?.size)
        assertEquals(200L * 1024 * 1024, ApkReleaseParser.MAX_SIZE)
        assertNull(ApkReleaseParser.fromSite(site(version = "")))
        assertNull(ApkReleaseParser.fromSite("<html>502</html>"))
        assertNull(ApkReleaseParser.fromSite(""))
        assertNull(ApkReleaseParser.fromSite("[]"))
        assertNull(ApkReleaseParser.fromGithub(github(digest = null)))
        assertNull(ApkReleaseParser.fromGithub(github(digest = "md5:abc")))
    }

    @Test
    fun `the version must be stable SemVer and match the file name`() {
        assertNull("not SemVer", ApkReleaseParser.fromSite(site(version = "v1.2", name = "leitstand-v1.2.apk", url = "https://leitstand.celox.io/files/leitstand-v1.2.apk")))
        assertNull("leading zero", ApkReleaseParser.fromSite(site(version = "v01.2.0", name = "leitstand-v01.2.0.apk", url = "https://leitstand.celox.io/files/leitstand-v01.2.0.apk")))
        assertNull(
            "pre-release",
            ApkReleaseParser.fromSite(site(version = "v1.2.0-rc.1", name = "leitstand-v1.2.0-rc.1.apk", url = "https://leitstand.celox.io/files/leitstand-v1.2.0-rc.1.apk")),
        )
        assertNull("name claims another version", ApkReleaseParser.fromSite(site(version = "v9.0.0")))
        assertNull("build metadata", ApkReleaseParser.fromSite(site(version = "v1.2.0+build.5")))
        assertNull("pre-release on GitHub", ApkReleaseParser.fromGithub(github(tag = "v1.3.0-beta.1", name = "leitstand-v1.3.0-beta.1.apk")))
        // Without the leading v the version is the same.
        assertEquals("1.2.0", ApkReleaseParser.fromSite(site(version = "1.2.0"))?.version)
    }

    @Test
    fun `GitHub's release answer works as a fallback`() {
        assertEquals(
            ApkRelease("v1.2.0", "leitstand-v1.2.0.apk", "https://github.com/pepperonas/leitstand/releases/download/v1.2.0/leitstand-v1.2.0.apk", 5_000_000, sha),
            ApkReleaseParser.fromGithub(github()),
        )
    }

    @Test
    fun `drafts and pre-releases are not offered`() {
        assertNull(ApkReleaseParser.fromGithub(github(extra = ""","draft":true""")))
        assertNull(ApkReleaseParser.fromGithub(github(extra = ""","prerelease":true""")))
    }

    @Test
    fun `the page is asked first and GitHub only when it has no answer`() {
        val asked = mutableListOf<String>()
        val both = ReleaseSource { url -> asked += url; if (url == ReleaseSource.SITE_URL) site() else github() }
        assertEquals("https://leitstand.celox.io/files/leitstand-v1.2.0.apk", both.latestApk()?.url)
        assertEquals(listOf(ReleaseSource.SITE_URL), asked)

        asked.clear()
        val pageDown = ReleaseSource { url -> asked += url; if (url == ReleaseSource.SITE_URL) null else github() }
        assertEquals("https://github.com/pepperonas/leitstand/releases/download/v1.2.0/leitstand-v1.2.0.apk", pageDown.latestApk()?.url)
        assertEquals(listOf(ReleaseSource.SITE_URL, ReleaseSource.GITHUB_URL), asked)

        assertNull(ReleaseSource { null }.latestApk())
    }
}
