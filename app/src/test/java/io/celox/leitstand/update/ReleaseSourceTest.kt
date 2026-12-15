package io.celox.leitstand.update

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.URL

class ReleaseSourceTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `the newest version comes from the product page, and nothing else is asked`() {
        val asked = mutableListOf<String>()
        val source = ReleaseSource { url -> asked += url; """{"version":"v1.2.0","name":"leitstand-v1.2.0.apk"}""" }
        assertEquals("v1.2.0", source.latestVersion())
        assertEquals(listOf(ReleaseSource.SITE_URL), asked)
    }

    @Test
    fun `GitHub answers when the page does not`() {
        val asked = mutableListOf<String>()
        val source = ReleaseSource { url ->
            asked += url
            if (url == ReleaseSource.SITE_URL) "<html>502</html>" else """{"tag_name":"v1.3.0"}"""
        }
        assertEquals("v1.3.0", source.latestVersion())
        assertEquals(listOf(ReleaseSource.SITE_URL, ReleaseSource.GITHUB_URL), asked)
    }

    @Test
    fun `a version that is not SemVer counts as no answer`() {
        val source = ReleaseSource { url -> if (url == ReleaseSource.SITE_URL) """{"version":"latest"}""" else """{"tag_name":"v1.3.0"}""" }
        assertEquals("v1.3.0", source.latestVersion())
        assertNull(ReleaseSource { """{"version":"1.2","tag_name":"v1.2"}""" }.latestVersion())
        assertNull(ReleaseSource { """{"version":12,"tag_name":12}""" }.latestVersion())
    }

    @Test
    fun `no usable answer yields null`() {
        assertNull(ReleaseSource { null }.latestVersion())
        assertNull(ReleaseSource { "<html>502</html>" }.latestVersion())
        assertNull(ReleaseSource { """{"tag_name":"","version":""}""" }.latestVersion())
        assertNull(ReleaseSource { """{"message":"API rate limit exceeded"}""" }.latestVersion())
    }

    @Test
    fun `all endpoints belong to this app`() {
        assertEquals("https://leitstand.celox.io/latest.json", ReleaseSource.SITE_URL)
        assertEquals("https://api.github.com/repos/pepperonas/leitstand/releases/latest", ReleaseSource.GITHUB_URL)
        assertEquals("https://leitstand.celox.io/download", ReleaseSource.DOWNLOAD_URL)
    }

    @Test
    fun `a huge body is cut off instead of read into memory`() {
        val big = ByteArray(5 * 1024 * 1024) { 'a'.code.toByte() }
        assertEquals(ReleaseSource.MAX_BODY, ReleaseSource.readCapped(ByteArrayInputStream(big), ReleaseSource.MAX_BODY).size)
        // Cut JSON does not parse: no version.
        assertNull(ReleaseSource { """{"version":"v1.2.0","pad":"${"x".repeat(ReleaseSource.MAX_BODY)}"}""".take(ReleaseSource.MAX_BODY) }.latestApk())
    }

    // --- against a local HTTP server ---------------------------------------------------------

    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { start() }
    private val requests = mutableListOf<Map<String, String>>()

    @After fun stop() = server.stop(0)

    private fun serve(path: String, status: Int = 200, honourRange: Boolean = true, body: () -> ByteArray) {
        server.createContext(path) { ex ->
            synchronized(requests) {
                requests += ex.requestHeaders.mapKeys { it.key.lowercase() }.mapValues { it.value.joinToString(",") }
            }
            var bytes = body()
            var code = status
            val range = ex.requestHeaders.getFirst("Range")
            if (honourRange && range != null && code == 200) {
                val from = range.removePrefix("bytes=").removeSuffix("-").toInt()
                bytes = bytes.copyOfRange(from, bytes.size)
                code = 206
            }
            ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            ex.responseBody.use { if (bytes.isNotEmpty()) it.write(bytes) }
        }
    }

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"
    private val content = ByteArray(200_000) { (it % 251).toByte() }
    private fun apk(path: String, size: Long = content.size.toLong()) = ApkRelease("v1.2.0", "leitstand-v1.2.0.apk", url(path), size, "0".repeat(64))

    /** The real check refuses 127.0.0.1, so the local server tests allow it (and only it). */
    private fun local(open: (File, Boolean) -> OutputStream = ::FileOutputStream) =
        ReleaseSource(allowFinalUrl = { it.host == "127.0.0.1" }, openOutput = open)

    @Test
    fun `downloads end only on this app's hosts and GitHub's asset hosts, over https`() {
        fun ok(u: String) = ReleaseSource.isAllowedDownloadUrl(URL(u))
        assertTrue(ok("https://leitstand.celox.io/files/leitstand-v1.2.0.apk"))
        assertTrue(ok("https://github.com/pepperonas/leitstand/releases/download/v1.2.0/leitstand-v1.2.0.apk"))
        assertTrue(ok("https://release-assets.githubusercontent.com/github-production-release-asset/1/abc?sig=x"))
        assertTrue(ok("https://objects.githubusercontent.com/github-production-release-asset-2e65be/1/abc"))
        assertFalse(ok("http://leitstand.celox.io/files/leitstand-v1.2.0.apk"))
        assertFalse(ok("https://evil.example/leitstand-v1.2.0.apk"))
        assertFalse(ok("https://leitstand.celox.io.evil.example/x"))
        assertFalse(ok("https://githubusercontent.com/x"))
        assertFalse(ok("https://raw.githubusercontent.com/x"))
    }

    @Test
    fun `a redirect to a host that is not allowed fails, and the file is deleted`() {
        server.createContext("/f") { ex ->
            ex.responseHeaders.add("Location", url("/elsewhere"))
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        serve("/elsewhere") { content }
        val target = File(tmp.root, "a.apk").apply { writeBytes(content.copyOf(10)) }
        val source = ReleaseSource(allowFinalUrl = { it.path == "/f" })
        val e = runCatching { source.download(apk("/f"), target) { _, _ -> } }.exceptionOrNull()
        assertTrue(e is IOException)
        assertFalse(target.exists())
        // The same redirect to an allowed place works.
        val allowed = ReleaseSource(allowFinalUrl = { it.path == "/elsewhere" })
        allowed.download(apk("/f"), target) { _, _ -> }
        assertArrayEquals(content, target.readBytes())
    }

    @Test
    fun `a range the server cannot satisfy deletes the part, so the next try starts clean`() {
        server.createContext("/f") { ex -> ex.sendResponseHeaders(416, -1); ex.close() }
        val target = File(tmp.root, "a.apk").apply { writeBytes(content.copyOf(10)) }
        assertTrue(runCatching { local().download(apk("/f"), target) { _, _ -> } }.exceptionOrNull() is IOException)
        assertFalse(target.exists())
    }

    @Test
    fun `when the disk is full the part is deleted`() {
        serve("/f") { content }
        val target = File(tmp.root, "a.apk")
        val full = { file: File, append: Boolean ->
            object : FileOutputStream(file, append) {
                var written = 0
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (written + len > 100_000) throw IOException("ENOSPC (No space left on device)")
                    written += len
                    super.write(b, off, len)
                }
            }
        }
        assertTrue(runCatching { local(full).download(apk("/f"), target) { _, _ -> } }.exceptionOrNull() is IOException)
        assertFalse(target.exists())
    }

    @Test
    fun `a huge answer to a GET is cut at the cap`() {
        serve("/big") { ByteArray(3 * ReleaseSource.MAX_BODY) { 'a'.code.toByte() } }
        assertEquals(ReleaseSource.MAX_BODY, ReleaseSource.httpGet(url("/big"))!!.length)
    }

    @Test
    fun `a GET says who asks and nothing else`() {
        serve("/latest.json") { """{"version":"v1.2.0"}""".toByteArray() }
        assertEquals("""{"version":"v1.2.0"}""", ReleaseSource.httpGet(url("/latest.json")))
        val h = requests.single()
        assertEquals("Leitstand", h["user-agent"])
        val expected = setOf("user-agent", "accept", "host", "connection")
        assertTrue("unexpected request headers: ${h.keys}", h.keys.all { it in expected })
    }

    @Test
    fun `a GET that is not 200 is no answer`() {
        serve("/missing", status = 404) { "nope".toByteArray() }
        assertNull(ReleaseSource.httpGet(url("/missing")))
    }

    @Test
    fun `a download writes the announced bytes`() {
        serve("/f") { content }
        val target = File(tmp.root, "a.apk")
        var last = 0L
        local().download(apk("/f"), target) { have, _ -> last = have }
        assertArrayEquals(content, target.readBytes())
        assertEquals(content.size.toLong(), last)
        assertEquals("Leitstand", requests.single()["user-agent"])
    }

    @Test
    fun `an interrupted download resumes where it stopped`() {
        serve("/f") { content }
        val target = File(tmp.root, "a.apk").apply { writeBytes(content.copyOf(50_000)) }
        local().download(apk("/f"), target) { _, _ -> }
        assertArrayEquals(content, target.readBytes())
        assertEquals("bytes=50000-", requests.single()["range"])
    }

    @Test
    fun `a server that ignores the range sends everything, and the file starts over`() {
        serve("/f", honourRange = false) { content }
        val target = File(tmp.root, "a.apk").apply { writeBytes(ByteArray(50_000) { 7 }) }
        local().download(apk("/f"), target) { _, _ -> }
        assertArrayEquals(content, target.readBytes())
    }

    @Test
    fun `shorter than announced fails and keeps the part for the next try`() {
        serve("/f") { content.copyOf(100_000) }
        val target = File(tmp.root, "a.apk")
        val e = runCatching { local().download(apk("/f"), target) { _, _ -> } }.exceptionOrNull()
        assertTrue(e is IOException)
        assertEquals(100_000L, target.length())
    }

    @Test
    fun `longer than announced fails and the file is deleted`() {
        serve("/f") { content }
        val target = File(tmp.root, "a.apk")
        val e = runCatching { local().download(apk("/f", size = 1_000), target) { _, _ -> } }.exceptionOrNull()
        assertTrue(e is IOException)
        assertFalse(target.exists())
    }

    @Test
    fun `an error status fails without writing`() {
        serve("/f", status = 500) { "oops".toByteArray() }
        val target = File(tmp.root, "a.apk")
        assertTrue(runCatching { local().download(apk("/f"), target) { _, _ -> } }.exceptionOrNull() is IOException)
        assertFalse(target.exists() && target.length() > 0)
    }
}
