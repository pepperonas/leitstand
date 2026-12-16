package io.celox.leitstand.files

/**
 * What a file IS, for its icon in the file browser. Finer than [FileKind] (which says how the viewer
 * shows it): a shell script and a JSON file are both text to the viewer, but look different in a list.
 */
enum class FileType {
    FOLDER, GIT,
    IMAGE, VECTOR, AUDIO, VIDEO, MODEL_3D, FONT,
    PDF, MARKDOWN, TEXT, LOG, DOCUMENT, TABLE, SLIDES, EBOOK, LICENSE, CHANGELOG,
    CODE, SHELL, HTML, CSS, JAVASCRIPT, DATA, BUILD, LOCK, NOTEBOOK,
    ARCHIVE, DISK_IMAGE, ANDROID_PACKAGE, DATABASE, KEY, CALENDAR, CONTACT,
    OTHER,
}

object FileTypes {
    private val BY_EXT: Map<String, FileType> = buildMap {
        fun put(t: FileType, vararg exts: String) = exts.forEach { put(it, t) }
        put(FileType.IMAGE, "png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "tif", "tiff", "ico", "icns", "avif", "raw", "dng", "psd")
        put(FileType.VECTOR, "svg", "ai", "eps", "sketch", "fig", "drawio")
        put(FileType.AUDIO, "mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "aiff", "aif", "mid", "midi", "amr", "3ga", "wma")
        put(FileType.VIDEO, "mp4", "m4v", "mov", "mkv", "webm", "avi", "wmv", "flv", "mpg", "mpeg", "3gp")
        put(FileType.MODEL_3D, "stl", "3mf", "obj", "gltf", "glb", "fbx", "step", "stp", "blend", "gcode")
        put(FileType.FONT, "ttf", "otf", "woff", "woff2", "eot")
        put(FileType.PDF, "pdf")
        put(FileType.MARKDOWN, "md", "markdown", "mdown", "mkd", "mdx")
        put(FileType.TEXT, "txt", "rst", "adoc", "tex", "org")
        put(FileType.LOG, "log", "out", "err")
        put(FileType.DOCUMENT, "doc", "docx", "odt", "rtf", "pages", "dotx")
        put(FileType.TABLE, "csv", "tsv", "xls", "xlsx", "xlsm", "ods", "numbers")
        put(FileType.SLIDES, "ppt", "pptx", "odp", "potx")
        put(FileType.EBOOK, "epub", "mobi", "azw3")
        put(
            FileType.CODE,
            "kt", "kts", "java", "py", "rb", "go", "rs", "c", "h", "cc", "cpp", "hpp", "m", "mm", "swift", "php", "lua",
            "pl", "r", "dart", "scala", "cs", "fs", "ex", "exs", "erl", "hs", "clj", "zig", "nim", "sql", "graphql", "proto",
            "vue", "svelte", "astro",
        )
        put(FileType.SHELL, "sh", "bash", "zsh", "fish", "command", "ps1", "bat", "cmd")
        put(FileType.HTML, "html", "htm", "xhtml")
        put(FileType.CSS, "css", "scss", "sass", "less")
        put(FileType.JAVASCRIPT, "js", "mjs", "cjs", "jsx", "ts", "tsx", "mts", "cts")
        put(FileType.DATA, "json", "jsonl", "json5", "yaml", "yml", "toml", "xml", "plist", "ini", "conf", "cfg", "properties", "service", "timer", "env")
        put(FileType.BUILD, "gradle", "cmake", "mk")
        put(FileType.LOCK, "lock", "lockb")
        put(FileType.NOTEBOOK, "ipynb")
        put(FileType.ARCHIVE, "zip", "tar", "gz", "tgz", "bz2", "xz", "zst", "7z", "rar", "jar", "war", "bundle")
        put(FileType.DISK_IMAGE, "dmg", "iso", "img", "pkg", "msi", "exe", "deb", "rpm", "appimage")
        put(FileType.ANDROID_PACKAGE, "apk", "aab", "apks", "xapk")
        put(FileType.DATABASE, "db", "sqlite", "sqlite3", "realm", "mdb")
        put(FileType.KEY, "pem", "key", "crt", "cer", "der", "p12", "pfx", "jks", "keystore", "pub", "gpg", "asc", "sig", "ppk")
        put(FileType.CALENDAR, "ics", "ical")
        put(FileType.CONTACT, "vcf", "vcard")
    }

    /** Whole names that say more than their extension (lower case). */
    private val BY_NAME: Map<String, FileType> = buildMap {
        fun put(t: FileType, vararg names: String) = names.forEach { put(it, t) }
        put(FileType.BUILD, "makefile", "gnumakefile", "dockerfile", "containerfile", "cmakelists.txt", "justfile", "rakefile",
            "gemfile", "podfile", "procfile", "vagrantfile", "build.gradle", "build.gradle.kts", "settings.gradle",
            "settings.gradle.kts", "package.json", "cargo.toml", "pyproject.toml", "go.mod", "pom.xml",
            "docker-compose.yml", "docker-compose.yaml", "compose.yml", "compose.yaml")
        put(FileType.LOCK, "package-lock.json", "yarn.lock", "pnpm-lock.yaml", "cargo.lock", "gemfile.lock", "poetry.lock",
            "composer.lock", "go.sum", "podfile.lock", "bun.lockb", "uv.lock")
        put(FileType.GIT, ".gitignore", ".gitattributes", ".gitmodules", ".gitkeep", ".git")
        put(FileType.KEY, "id_rsa", "id_ed25519", "id_ecdsa", "id_dsa", "authorized_keys", "known_hosts", ".env", ".netrc", ".htpasswd")
        put(FileType.SHELL, ".bashrc", ".zshrc", ".profile", ".bash_profile", ".zprofile", ".zshenv")
        put(FileType.DATA, ".editorconfig", ".prettierrc", ".eslintrc", ".npmrc", ".nvmrc", ".tool-versions")
    }

    private val LICENSE_NAMES = setOf("license", "licence", "copying", "notice", "unlicense")
    private val CHANGELOG_NAMES = setOf("changelog", "changes", "history", "news", "releases")

    /** The icon type of an entry called [name]; [isDir] for folders. */
    fun of(name: String, isDir: Boolean): FileType {
        val lower = name.lowercase()
        if (isDir) return if (lower == ".git") FileType.GIT else FileType.FOLDER
        BY_NAME[lower]?.let { return it }
        // "LICENSE", "LICENSE.md", "CHANGELOG.de.md", "README.md" are named for what they are, not their format.
        val stem = lower.substringBefore('.')
        if (stem.isNotEmpty() && stem in LICENSE_NAMES) return FileType.LICENSE
        if (stem.isNotEmpty() && stem in CHANGELOG_NAMES) return FileType.CHANGELOG
        if (stem == "readme") return FileType.MARKDOWN
        // ".env.local", ".env.production" carry secrets just like ".env".
        if (lower.startsWith(".env.")) return FileType.KEY
        // Private keys usually have no extension, their public halves end in ".pub" (caught below).
        if (lower.startsWith("id_") && !lower.contains('.')) return FileType.KEY
        if (lower.endsWith(".d.ts")) return FileType.JAVASCRIPT
        // "a.tar.gz" is an archive by its last part; ".zshrc" (handled above) and ".bin" by what follows the dot.
        val ext = lower.substringAfterLast('.', "")
        return BY_EXT[ext] ?: FileType.OTHER
    }
}
