package io.celox.leitstand.update

import org.json.JSONObject

/** One installable release file, with the checksum it must match. */
data class ApkRelease(
    val version: String,
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
)

/**
 * Reads the installable file out of the product page's `latest.json` or GitHub's release answer.
 * Pure (string in, value out), and strict: a file is only installable when it is this app's release
 * file for a stable SemVer version, named after that version, from one of this app's two hosts,
 * with a size and a SHA-256 to verify it against.
 */
object ApkReleaseParser {

    /** The app is a few MB; anything announced above this is refused before a byte is fetched. */
    const val MAX_SIZE: Long = 200L * 1024 * 1024

    /** The file name the release workflow produces. Anything else is not the app. */
    private val NAME = Regex("""^leitstand-v[0-9][0-9A-Za-z.\-]*\.apk$""")
    private val SHA256 = Regex("""^[0-9a-f]{64}$""")

    /** The page serves files from one folder; GitHub from one folder per tag. Nothing in between. */
    private val URL = Regex(
        """^(?:https://leitstand\.celox\.io/files/|https://github\.com/pepperonas/leitstand/releases/download/[0-9A-Za-z.+\-]+/)""" +
            """(leitstand-v[0-9][0-9A-Za-z.\-]*\.apk)$"""
    )

    fun fromSite(body: String): ApkRelease? = parse(body) { o ->
        release(o.optString("version"), o.optString("name"), o.optString("url"), o.optLong("size"), o.optString("sha256"))
    }

    /** GitHub computes the SHA-256 itself (`digest: "sha256:…"`); without it there is nothing to verify against. */
    fun fromGithub(body: String): ApkRelease? = parse(body) { o ->
        if (o.optBoolean("draft") || o.optBoolean("prerelease")) return@parse null
        val assets = o.optJSONArray("assets") ?: return@parse null
        val apk = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
            .singleOrNull { NAME.matches(it.optString("name")) } ?: return@parse null
        // No digest, or another algorithm, leaves a string that is not a SHA-256 — and release() refuses it.
        val digest = apk.optString("digest")
        release(
            o.optString("tag_name"), apk.optString("name"), apk.optString("browser_download_url"),
            apk.optLong("size"), digest.removePrefix("sha256:"),
        )
    }

    private inline fun parse(body: String, read: (JSONObject) -> ApkRelease?): ApkRelease? = try {
        read(JSONObject(body))
    } catch (_: Exception) {
        null
    }

    private fun release(version: String, name: String, url: String, size: Long, sha256: String): ApkRelease? {
        val sha = sha256.lowercase()
        val v = SemVer.parse(version) ?: return null
        // Only stable versions are offered, and the file must be the one of exactly this version.
        val ok = !v.isPreRelease && v.build.isEmpty() && name == "leitstand-v${v.display()}.apk" && NAME.matches(name) &&
            size in 1..MAX_SIZE && SHA256.matches(sha) && URL.matchEntire(url)?.groupValues?.get(1) == name && !url.contains("..")
        return if (ok) ApkRelease(version, name, url, size, sha) else null
    }
}
