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
) : RemoteFiles {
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

    override fun close() {
        closedOnThread = Thread.currentThread()
        closed = true
    }
}
