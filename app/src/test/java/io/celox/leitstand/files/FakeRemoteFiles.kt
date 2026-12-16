package io.celox.leitstand.files

import io.celox.leitstand.ssh.RemoteEntry
import io.celox.leitstand.ssh.RemoteFileError
import io.celox.leitstand.ssh.RemoteFiles
import kotlinx.coroutines.CompletableDeferred
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger

/** In-memory [RemoteFiles]: [contents] by absolute path, [dirs] lists by directory path. */
class FakeRemoteFiles(
    private val contents: Map<String, ByteArray> = emptyMap(),
    private val dirs: Map<String, List<RemoteEntry>> = emptyMap(),
    private val home: String = "/Users/alex",
    /** Throws an IOException after writing this many bytes. */
    private val failAfter: Int? = null,
    /** When set, [download] writes one byte and then waits on it. */
    private val hang: CompletableDeferred<Unit>? = null,
    /** Paths whose listing is refused. */
    private val denied: Set<String> = emptySet(),
    /** Upload targets that fail with [RemoteFileError.NoAccess]. */
    private val readOnly: Set<String> = emptySet(),
    /** When set, [upload] waits on it after reading the input. */
    private val uploadHang: CompletableDeferred<Unit>? = null,
) : RemoteFiles {
    /** Finished uploads: path to (bytes, replace). */
    val uploaded = java.util.concurrent.ConcurrentHashMap<String, Pair<ByteArray, Boolean>>()
    /** Temporary names left behind: an upload that ends in any way removes its own. */
    val parts: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    @Volatile var uploadStarted = false
    val downloads = AtomicInteger()
    val listed = mutableListOf<String>()
    @Volatile var started = false
    @Volatile var closed = false
    @Volatile var closedOnThread: Thread? = null

    override suspend fun home() = home

    override suspend fun list(path: String): List<RemoteEntry> {
        listed += path
        if (path in denied) throw RemoteFileError.NoAccess(path)
        return dirs[path] ?: throw RemoteFileError.NotFound(path)
    }

    override suspend fun stat(path: String): RemoteEntry {
        dirs[path]?.let { return RemoteEntry(path.substringAfterLast('/'), path, true, 0, 0) }
        val bytes = contents[path] ?: throw RemoteFileError.NotFound(path)
        return RemoteEntry(path.substringAfterLast('/'), path, false, bytes.size.toLong(), 0)
    }

    override suspend fun download(path: String, out: OutputStream, onProgress: (Long) -> Unit) {
        downloads.incrementAndGet()
        started = true
        if (hang != null) {
            out.write(1)
            hang.await()
        }
        failAfter?.let {
            out.write(ByteArray(it))
            throw IOException("connection lost")
        }
        val bytes = contents[path] ?: throw RemoteFileError.NotFound(path)
        out.write(bytes)
        onProgress(bytes.size.toLong())
    }

    override suspend fun upload(path: String, input: java.io.InputStream, replace: Boolean, onProgress: (Long) -> Unit) {
        val part = "$path.part"
        parts += part
        try {
            if (path in readOnly) throw RemoteFileError.NoAccess(path)
            val bytes = input.readBytes()
            uploadStarted = true
            onProgress(bytes.size.toLong())
            uploadHang?.await()
            uploaded[path] = bytes to replace
        } finally {
            parts -= part
        }
    }

    override fun close() {
        closedOnThread = Thread.currentThread()
        closed = true
    }
}
