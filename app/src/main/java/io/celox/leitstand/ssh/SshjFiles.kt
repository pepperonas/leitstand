package io.celox.leitstand.ssh

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.RemoteFile
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/** [RemoteFiles] on sshj's [SFTPClient]. Read-only: nothing here writes to the remote side. */
internal class SshjFiles(private val sftp: SFTPClient, private val host: String?) : RemoteFiles {

    override suspend fun home(): String = io { sftp.canonicalize(".") }

    override suspend fun list(path: String): List<RemoteEntry> = io {
        sftp.ls(path).filter { it.name != "." && it.name != ".." }.map { info ->
            val attrs = info.attributes
            val link = attrs.type == FileMode.Type.SYMLINK
            // A symlink to a directory must open like one; a dangling link stays a plain entry.
            val target = if (link) runCatching { sftp.stat(info.path) }.getOrNull() else null
            entry(info.name, info.path, target ?: attrs, link)
        }
    }

    override suspend fun stat(path: String): RemoteEntry = io {
        val name = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }
        entry(name, path, sftp.stat(path), link = false)
    }

    override suspend fun download(path: String, out: OutputStream, onProgress: (Long) -> Unit) {
        val file: RemoteFile = io { sftp.open(path) }
        // The read loop runs on its own thread: a read on a stalled socket wakes on nothing, so a
        // cancelled download returns at once and the thread ends when the file is closed.
        val cancelled = AtomicBoolean(false)
        val done = CompletableDeferred<Unit>()
        val worker = Thread({
            try {
                file.ReadAheadRemoteFileInputStream(READ_AHEAD).use { input ->
                    val buf = ByteArray(BLOCK)
                    var total = 0L
                    while (!cancelled.get()) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (cancelled.get()) break
                        out.write(buf, 0, n)
                        total += n
                        onProgress(total)
                    }
                }
                done.complete(Unit)
            } catch (e: Throwable) {
                done.completeExceptionally(e)
            } finally {
                runCatching { file.close() }
            }
        }, "leitstand-sftp-read").apply { isDaemon = true }
        worker.start()
        try {
            try {
                done.await()
            } catch (e: IOException) {
                throw map(e)
            }
        } finally {
            if (!done.isCompleted) {
                cancelled.set(true)
                closeInBackground { file.close() }
            }
        }
    }

    override fun close() {
        closeInBackground { sftp.close() }
    }

    private fun entry(name: String, path: String, attrs: FileAttributes, link: Boolean) = RemoteEntry(
        name = name,
        path = path,
        isDir = attrs.type == FileMode.Type.DIRECTORY,
        size = attrs.size,
        mtime = attrs.mtime,
        isLink = link,
    )

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try { block() } catch (e: IOException) { throw map(e) }
    }

    private fun map(e: IOException): Exception = when ((e as? SFTPException)?.statusCode) {
        Response.StatusCode.NO_SUCH_FILE, Response.StatusCode.NO_SUCH_PATH -> RemoteFileError.NotFound(e.message.orEmpty())
        Response.StatusCode.PERMISSION_DENIED -> RemoteFileError.NoAccess(e.message.orEmpty())
        Response.StatusCode.OP_UNSUPPORTED -> RemoteFileError.Unsupported()
        null -> e.toSshError(host)
        else -> RemoteFileError.Other(e.message ?: e.javaClass.simpleName)
    }

    companion object {
        private const val BLOCK = 32 * 1024
        private const val READ_AHEAD = 16

        /** sshj's close() writes to the network and may wait for the server: never on the caller's thread. */
        fun closeInBackground(block: () -> Unit) {
            Thread({ runCatching { block() } }, "leitstand-sftp-close").apply { isDaemon = true }.start()
        }
    }
}
