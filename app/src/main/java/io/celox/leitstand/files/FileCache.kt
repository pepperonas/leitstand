package io.celox.leitstand.files

import io.celox.leitstand.ssh.RemoteEntry
import io.celox.leitstand.ssh.RemoteFiles
import java.io.File
import java.security.MessageDigest

/**
 * Local copies of remote files, so they can be rendered, shared and saved. A copy lives at
 * `<root>/<hostId>/<key>/<name>`: the real file name, so a share shows it; the key changes with
 * path, size and modification time, so an edited file is fetched again. [root] is the
 * `remote-files` folder in the app's cache, the only folder the FileProvider exposes.
 */
class FileCache(val root: File) {

    fun fileFor(hostId: Long, entry: RemoteEntry): File {
        val key = sha256("${entry.path}\u0000${entry.size}\u0000${entry.mtime}").take(24)
        return File(File(File(root, hostId.toString()), key), safeName(entry.name))
    }

    /** The cached copy of [entry], or null when it has not been fetched (completely) yet. */
    fun cached(hostId: Long, entry: RemoteEntry): File? =
        fileFor(hostId, entry).takeIf { it.isFile && it.length() == entry.size }

    /**
     * Fetches [entry] unless a complete copy is cached. Writes to a `.part` file first, so a
     * cancelled or failed download never looks complete. Cancellable.
     */
    suspend fun fetch(hostId: Long, entry: RemoteEntry, files: RemoteFiles, onProgress: (Long) -> Unit = {}): File {
        cached(hostId, entry)?.let { return it }
        val target = fileFor(hostId, entry)
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        try {
            part.outputStream().use { out -> files.download(entry.path, out, onProgress) }
            if (!part.renameTo(target)) throw java.io.IOException("cannot store ${target.name}")
            return target
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    /** Removes copies last touched before [olderThanMs]; called at app start for earlier processes. */
    fun clearStale(olderThanMs: Long) {
        root.walkBottomUp().forEach { f ->
            if (f == root) return@forEach
            if (f.isFile && f.lastModified() < olderThanMs) f.delete()
            else if (f.isDirectory && f.list().isNullOrEmpty()) f.delete()
        }
    }

    companion object {
        const val DIR = "remote-files"

        /** A name that is safe as one path segment on Android: no separators, no control characters. */
        fun safeName(name: String): String {
            val cleaned = name.map { c -> if (c == '/' || c == '\\' || c.code < 0x20 || c == '\u007f') '_' else c }
                .joinToString("").trim()
            return when (cleaned) {
                "", ".", ".." -> "file"
                else -> cleaned.take(120)
            }
        }

        private fun sha256(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
