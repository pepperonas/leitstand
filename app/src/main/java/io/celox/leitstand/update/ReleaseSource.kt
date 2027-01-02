package io.celox.leitstand.update

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Where the newest published version comes from. Faked in tests. */
fun interface LatestVersionSource {
    /** The newest release tag, e.g. "v1.10.0", or null when no source answered with a SemVer version. */
    fun latestVersion(): String?
}

/** Where the installable file comes from. Faked in tests. */
interface ApkSource {
    /** The newest release file, or null when no source described one that can be verified. */
    fun latestApk(): ApkRelease?

    /** Writes [apk] to [target], resuming a partial file. Throws on any network or storage error. */
    fun download(apk: ApkRelease, target: File, onProgress: (have: Long, total: Long) -> Unit)
}

/**
 * Asks the product page first (its latest.json is mirrored from GitHub every 15 minutes, with no
 * API rate limit) and GitHub's public API only when the page is unreachable or answers garbage.
 * [fetch] returns the response body or null; the default is a plain GET with no identifiers — no
 * install id, no device data, nothing but the request itself.
 */
class ReleaseSource(
    /** Where a download may end up after redirects ([isAllowedDownloadUrl]); tests use a local server. */
    private val allowFinalUrl: (URL) -> Boolean = ::isAllowedDownloadUrl,
    private val openOutput: (File, Boolean) -> OutputStream = ::FileOutputStream,
    /** Last, so tests can pass it as a trailing lambda. */
    private val fetch: (String) -> String? = ::httpGet,
) : LatestVersionSource, ApkSource {

    override fun latestVersion(): String? =
        fetch(SITE_URL)?.let(::versionFromSite)
            ?: fetch(GITHUB_URL)?.let(::versionFromGithub)

    override fun latestApk(): ApkRelease? =
        fetch(SITE_URL)?.let(ApkReleaseParser::fromSite)
            ?: fetch(GITHUB_URL)?.let(ApkReleaseParser::fromGithub)

    override fun download(apk: ApkRelease, target: File, onProgress: (Long, Long) -> Unit) {
        val plan = ResumePlan.of(target.length(), apk.size)
        if (plan.complete) return onProgress(apk.size, apk.size)
        if (plan.restart) target.delete()
        var longer = false
        val conn = (URL(apk.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            plan.rangeFrom?.let { setRequestProperty("Range", "bytes=$it-") }
        }
        var discard = false
        try {
            val code = conn.responseCode
            // Redirects are followed (GitHub sends assets to its CDN); where they end must still be ours.
            if (!allowFinalUrl(conn.url)) { discard = true; throw IOException("redirected to ${conn.url.host}") }
            // The part does not fit what the server has: start clean next time.
            if (code == HTTP_RANGE_NOT_SATISFIABLE) { discard = true; throw IOException("HTTP 416") }
            val resumed = code == HttpURLConnection.HTTP_PARTIAL
            if (!resumed && code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            var have = if (resumed) plan.rangeFrom ?: 0L else 0L
            conn.inputStream.use { input ->
                openOutput(target, resumed).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        have += n
                        // More than announced is not this file; the checksum would refuse it anyway.
                        if (have > apk.size) { longer = true; throw IOException("longer than announced") }
                        try {
                            out.write(buf, 0, n)
                        } catch (e: IOException) {
                            // Storage, not network (typically no space left): a part would only fill the disk.
                            discard = true
                            throw e
                        }
                        onProgress(have, apk.size)
                    }
                }
            }
            if (have != apk.size) throw IOException("incomplete")
        } finally {
            conn.disconnect()
            // Not this file: a resume from it could only produce garbage. Deleted, the next try starts clean.
            if (longer || discard) target.delete()
        }
    }

    companion object {
        const val SITE_URL = "https://leitstand.celox.io/latest.json"
        const val GITHUB_URL = "https://api.github.com/repos/pepperonas/leitstand/releases/latest"
        const val DOWNLOAD_URL = "https://leitstand.celox.io/download"

        private const val HTTP_RANGE_NOT_SATISFIABLE = 416

        /**
         * Hosts a download may finally come from, over https: the product page, GitHub, and the two
         * hosts GitHub redirects release assets to (release-assets.githubusercontent.com today,
         * objects.githubusercontent.com before; checked 2026-12-15 with curl on a Pegel release).
         */
        private val DOWNLOAD_HOSTS = setOf(
            "leitstand.celox.io", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com",
        )

        fun isAllowedDownloadUrl(url: URL): Boolean = url.protocol == "https" && url.host.lowercase() in DOWNLOAD_HOSTS

        /** The only thing a request says about its sender. No install id, no device data. */
        const val USER_AGENT = "Leitstand"

        private const val TIMEOUT_MS = 10_000

        /** A `latest.json` is a few hundred bytes; anything bigger is cut off, never read into memory. */
        const val MAX_BODY = 64 * 1024

        fun versionFromSite(body: String): String? = versionField(body, "version")

        fun versionFromGithub(body: String): String? = versionField(body, "tag_name")

        /** Only a SemVer string counts as an answer; anything else lets the next source try. */
        private fun versionField(body: String, name: String): String? = try {
            (JSONObject(body).opt(name) as? String)?.takeIf { SemVer.parse(it) != null }
        } catch (_: Exception) {
            null
        }

        fun httpGet(url: String, max: Int = MAX_BODY): String? {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
                conn.inputStream.use { String(readCapped(it, max), Charsets.UTF_8) }
            } catch (_: Exception) {
                null
            } finally {
                conn?.disconnect()
            }
        }

        internal fun readCapped(input: InputStream, max: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (out.size() < max) {
                val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}

/** What to do with a file that may already be partly there. */
data class ResumePlan(val rangeFrom: Long?, val complete: Boolean, val restart: Boolean) {
    companion object {
        fun of(existing: Long, size: Long): ResumePlan = when {
            existing == size -> ResumePlan(null, complete = true, restart = false)
            existing > size -> ResumePlan(null, complete = false, restart = true)
            existing > 0 -> ResumePlan(existing, complete = false, restart = false)
            else -> ResumePlan(null, complete = false, restart = false)
        }
    }
}
