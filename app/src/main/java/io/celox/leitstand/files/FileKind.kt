package io.celox.leitstand.files

/** How the viewer shows a file. */
enum class FileKind { IMAGE, PDF, MARKDOWN, TEXT, OTHER }

object FileKinds {
    /** Larger files are not previewed; they can still be shared or saved. */
    const val MAX_PREVIEW_BYTES = 50L * 1024 * 1024

    /** Text and Markdown larger than this are not rendered (a phone would lay out megabytes of text). */
    const val MAX_TEXT_BYTES = 2L * 1024 * 1024

    private val IMAGE = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif")
    private val MARKDOWN = setOf("md", "markdown", "mdown", "mkd")
    private val TEXT = setOf(
        "txt", "log", "csv", "tsv", "json", "jsonl", "yaml", "yml", "toml", "ini", "conf", "cfg", "env",
        "xml", "html", "htm", "css", "scss", "js", "mjs", "cjs", "ts", "tsx", "jsx", "kt", "kts", "java",
        "py", "rb", "go", "rs", "c", "h", "cc", "cpp", "hpp", "m", "swift", "sh", "bash", "zsh", "fish",
        "sql", "gradle", "properties", "lock", "gitignore", "dockerfile", "makefile", "svg", "tex", "rst",
        "php", "lua", "pl", "r", "dart", "vue", "svelte", "astro", "service", "timer", "plist",
    )
    private val TEXT_NAMES = setOf("makefile", "dockerfile", "license", "readme", "changelog", "authors", "procfile")

    /** The kind by name alone; a name without a known extension is [FileKind.OTHER] until [sniff] says otherwise. */
    fun byName(name: String): FileKind {
        val lower = name.lowercase()
        // ".gitignore" and ".env" are named by what follows the dot; "a.tar.gz" by its last part.
        val ext = lower.substringAfterLast('.', "")
        return when {
            ext in IMAGE -> FileKind.IMAGE
            ext == "pdf" -> FileKind.PDF
            ext in MARKDOWN -> FileKind.MARKDOWN
            ext in TEXT || lower in TEXT_NAMES -> FileKind.TEXT
            else -> FileKind.OTHER
        }
    }

    /**
     * [FileKind.TEXT] when [head] (the first bytes of an unknown file) looks like UTF-8 text: no NUL
     * byte and valid UTF-8, a cut-off sequence at the very end allowed.
     */
    fun sniff(head: ByteArray): FileKind {
        if (head.isEmpty()) return FileKind.TEXT
        if (head.any { it == 0.toByte() }) return FileKind.OTHER
        return if (isUtf8(head)) FileKind.TEXT else FileKind.OTHER
    }

    /** Whether a file of [size] bytes and [kind] is shown in the app (otherwise: info card with share/save). */
    fun previewable(kind: FileKind, size: Long): Boolean = when (kind) {
        FileKind.OTHER -> false
        FileKind.TEXT, FileKind.MARKDOWN -> size <= MAX_TEXT_BYTES
        FileKind.IMAGE, FileKind.PDF -> size <= MAX_PREVIEW_BYTES
    }

    /** MIME type for sharing and saving; `application/octet-stream` when unknown. */
    fun mimeType(name: String): String {
        val ext = name.lowercase().substringAfterLast('.', "")
        return when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "svg" -> "image/svg+xml"
            "pdf" -> "application/pdf"
            "md", "markdown", "mdown", "mkd" -> "text/markdown"
            "html", "htm" -> "text/html"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "zip" -> "application/zip"
            "mp4" -> "video/mp4"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> if (byName(name) == FileKind.TEXT) "text/plain" else "application/octet-stream"
        }
    }

    /** "512 B", "8,2 KB", "1,2 MB", "3,4 GB" (1024-based, decimals in [locale]). */
    fun formatSize(bytes: Long, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var v = bytes.toDouble() / 1024
        var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        val pattern = if (v >= 100) "%.0f %s" else "%.1f %s"
        return String.format(locale, pattern, v, units[i])
    }

    private fun isUtf8(b: ByteArray): Boolean {
        var i = 0
        while (i < b.size) {
            val c = b[i].toInt() and 0xFF
            val extra = when {
                c < 0x80 -> 0
                c in 0xC2..0xDF -> 1
                c in 0xE0..0xEF -> 2
                c in 0xF0..0xF4 -> 3
                else -> return false
            }
            if (i + extra >= b.size) return true // cut off at the end of the sample
            for (k in 1..extra) if ((b[i + k].toInt() and 0xC0) != 0x80) return false
            i += extra + 1
        }
        return true
    }
}
