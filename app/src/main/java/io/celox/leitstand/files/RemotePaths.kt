package io.celox.leitstand.files

/** Pure helpers for absolute POSIX paths on the remote machine. */
object RemotePaths {
    /** One step of the breadcrumb: [label] to show, [path] to open. */
    data class Crumb(val label: String, val path: String)

    /** "/a/b/" → "/a/b", "" → "/", collapses "//", resolves "." and "..". Never leaves the root. */
    fun normalize(path: String): String {
        val parts = ArrayDeque<String>()
        for (p in path.split('/')) {
            when (p) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(p)
            }
        }
        return "/" + parts.joinToString("/")
    }

    fun parent(path: String): String? {
        val n = normalize(path)
        if (n == "/") return null
        return n.substringBeforeLast('/').ifEmpty { "/" }
    }

    fun child(dir: String, name: String): String = normalize("$dir/$name")

    fun name(path: String): String = normalize(path).substringAfterLast('/').ifEmpty { "/" }

    /**
     * The breadcrumb of [path]. Below [home] it starts at "~" (the home directory) instead of
     * listing /Users/name.
     */
    fun crumbs(path: String, home: String?): List<Crumb> {
        val n = normalize(path)
        val h = home?.let(::normalize)
        if (h != null && h != "/" && (n == h || n.startsWith("$h/"))) {
            val rest = n.removePrefix(h).trim('/')
            val out = mutableListOf(Crumb("~", h))
            var acc = h
            if (rest.isNotEmpty()) for (part in rest.split('/')) {
                acc = "$acc/$part"
                out += Crumb(part, acc)
            }
            return out
        }
        val out = mutableListOf(Crumb("/", "/"))
        var acc = ""
        for (part in n.split('/').filter { it.isNotEmpty() }) {
            acc = "$acc/$part"
            out += Crumb(part, acc)
        }
        return out
    }

    /**
     * Where a link or image source inside the Markdown file at [docPath] points on the remote
     * machine: null for web links (http, https, mailto, data, …) and in-page anchors. A
     * "#fragment" or "?query" is dropped; percent-escapes are decoded.
     */
    fun resolveRelative(docPath: String, target: String): String? {
        val t = target.trim()
        if (t.isEmpty() || t.startsWith("#")) return null
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(t)) return null
        val clean = decode(t.substringBefore('#').substringBefore('?'))
        if (clean.isEmpty()) return null
        val dir = parent(docPath) ?: "/"
        return if (clean.startsWith("/")) normalize(clean) else child(dir, clean)
    }

    /**
     * Whether a link from a Markdown file may leave the app: only web and mail links. The file is
     * untrusted input — an `intent:`, `content:`, `file:` or custom-scheme link could start other
     * apps or reach their data, so those are dropped.
     */
    fun isSafeExternalLink(link: String): Boolean {
        val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(link.trim())?.groupValues?.get(1)?.lowercase() ?: return false
        return scheme in setOf("http", "https", "mailto")
    }

    /**
     * A picked file's name made safe as one path element: no `/`, `\\` or control characters, no
     * leading `-` (a command on the Mac would read it as an option), never empty, `.` or `..`.
     */
    fun safeFileName(name: String?): String {
        val n = name.orEmpty().trim()
            .map { if (it == '/' || it == '\\' || it < ' ' || it == '\u007f' || it in '\u0080'..'\u009f') '_' else it }
            .joinToString("").let { if (it.startsWith("-")) "_" + it.drop(1) else it }
        return if (n.isEmpty() || n == "." || n == "..") "datei" else n
    }

    /**
     * The „keep both“ name for [name] when it is in [taken]: `bericht (1).pdf`, `(2)`, …; a name
     * without extension (or a dot file like `.env`) gets the number at the end: `Makefile (1)`.
     */
    fun keepBothName(name: String, taken: Set<String>): String {
        if (name !in taken) return name
        val dot = name.lastIndexOf('.')
        val (stem, ext) = if (dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
        var i = 1
        while (true) {
            val candidate = "$stem ($i)$ext"
            if (candidate !in taken) return candidate
            i++
        }
    }

    private fun decode(s: String): String {
        if ('%' !in s) return s
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) { bytes.write(v); i += 3; continue }
            }
            bytes.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return bytes.toString(Charsets.UTF_8.name())
    }
}
