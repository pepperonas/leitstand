package io.celox.leitstand.images

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/**
 * What an upload is called on the remote machine after the generated prefix: an optional readable
 * [stem] from the original file name and the [suffix]. Both are restricted to characters that are
 * safe inside the upload script, so a name picked on the phone never reaches a shell unchecked.
 */
data class UploadName(val suffix: String, val stem: String? = null) {
    init {
        require(SUFFIX.matches(suffix)) { "Bad suffix" }
        require(stem == null || STEM.matches(stem)) { "Bad stem" }
    }

    companion object {
        val SUFFIX = Regex("^[a-z0-9]{1,10}$")
        val STEM = Regex("^[a-z0-9_-]{1,40}$")
        val Jpg = UploadName("jpg")
        val Png = UploadName("png")

        private val umlauts = mapOf('ä' to "ae", 'ö' to "oe", 'ü' to "ue", 'ß' to "ss")

        /** Readable, script-safe name for a picked file; [fallbackSuffix] when it has no usable extension. */
        fun forDisplayName(name: String?, fallbackSuffix: String = "bin"): UploadName {
            val base = name.orEmpty().substringAfterLast('/').trim()
            val dot = base.lastIndexOf('.')
            val rawExt = if (dot > 0) base.substring(dot + 1) else ""
            val rawStem = if (dot > 0) base.substring(0, dot) else base
            val ext = rawExt.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(10)
            return UploadName(ext.ifEmpty { fallbackSuffix }, slug(rawStem))
        }

        private fun slug(text: String): String? {
            val lowered = buildString { text.lowercase().forEach { c -> append(umlauts[c] ?: c.toString()) } }
            val mapped = lowered.map { c -> if (c in 'a'..'z' || c in '0'..'9' || c == '_') c else '-' }.joinToString("")
            val collapsed = mapped.replace(Regex("-+"), "-").trim('-', '_').take(40).trim('-', '_')
            return collapsed.takeIf { STEM.matches(it) }
        }
    }
}

data class RemoteImage(val path: String, val bytes: Long)

/** Pure helpers for putting an image on the remote machine: names, upload command, answer, escaping. */
object RemoteImages {
    /** Under `$HOME` on the remote machine. */
    const val DIR = ".leitstand/uploads"
    /** Where earlier versions put images; cleaned up with the same age limit. */
    const val LEGACY_DIR = ".leitstand/images"
    const val KEEP_DAYS = 7

    val NAME = Regex("^leitstand-\\d{8}-\\d{6}-[a-z0-9]{4}(-[a-z0-9_-]{1,40})?\\.[a-z0-9]{1,10}$")

    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

    fun fileName(now: LocalDateTime, random: Random, ext: UploadName): String {
        val tag = String(CharArray(4) { ALPHABET[random.nextInt(ALPHABET.length)] })
        val stem = ext.stem?.let { "-$it" }.orEmpty()
        return "leitstand-${now.format(stamp)}-$tag$stem.${ext.suffix}"
    }

    /**
     * POSIX sh script reading the image from stdin, wrapped in `sh -c '…'` so the user's login shell
     * (fish, csh) never parses it; the validated [fileName] and the number [bytes] are its only
     * variable parts.
     */
    fun command(fileName: String, bytes: Long): String {
        require(NAME.matches(fileName)) { "Not a generated upload name" }
        require(bytes >= 0) { "Negative byte count" }
        val script = listOf(
            "umask 077; d=\"\$HOME/$DIR\"; mkdir -p \"\$d\" && chmod 700 \"\$d\" || exit 1",
            "find \"\$d\" -maxdepth 1 -type f -name 'leitstand-*' -mtime +$KEEP_DAYS -exec rm -f {} + 2>/dev/null",
            "[ -d \"\$HOME/$LEGACY_DIR\" ] && find \"\$HOME/$LEGACY_DIR\" -maxdepth 1 -type f -name 'leitstand-*' -mtime +$KEEP_DAYS -exec rm -f {} + 2>/dev/null",
            "t=\"\$d/leitstand-tmp-\$\$\"",
            // cat also ends with 0 on an early EOF (channel closed, connection lost): only a temp
            // file with exactly [bytes] bytes gets the final name.
            "cat > \"\$t\" && [ \"\$(wc -c <\"\$t\" | tr -d ' ')\" = $bytes ] && mv \"\$t\" \"\$d/$fileName\" || { rm -f \"\$t\"; exit 1; }",
            "printf '%s\\n%s\\n' \"\$d/$fileName\" \"\$(wc -c < \"\$d/$fileName\" | tr -d ' ')\"",
        ).joinToString("; ") // one line: csh/tcsh refuse a newline inside single quotes
        return "sh -c '" + script.replace("'", "'\\''") + "'"
    }

    /**
     * Reads the script's answer from the LAST two non-empty lines (a login shell may print noise
     * before it): absolute path of a generated name, then the byte count.
     */
    fun parseResult(stdout: String): RemoteImage? {
        val lines = stdout.split("\n").filter { it.isNotEmpty() }.takeLast(2)
        if (lines.size != 2) return null
        val path = lines[0]
        if (!path.startsWith("/") || !NAME.matches(path.substringAfterLast('/'))) return null
        val bytes = lines[1].takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toLongOrNull()
            ?: return null
        return RemoteImage(path, bytes)
    }

    /** Backslash before every character outside `[A-Za-z0-9/._~+-]`, so the shell of an agent prompt reads one word. */
    fun escapePath(path: String): String = buildString {
        var i = 0
        while (i < path.length) {
            val cp = path.codePointAt(i)
            val safe = cp < 128 && cp.toChar().let { c -> c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "/._~+-" }
            if (!safe) append('\\')
            appendCodePoint(cp)
            i += Character.charCount(cp)
        }
    }
}
