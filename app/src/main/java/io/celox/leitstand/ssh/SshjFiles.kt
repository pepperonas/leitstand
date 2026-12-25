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
import java.io.InputStream
import java.util.EnumSet
import net.schmizz.sshj.sftp.OpenMode
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/** [RemoteFiles] on sshj's [SFTPClient]. The only write is [upload], into a temporary name first. */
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
        // Read no more than the file held when it was opened: a device like /dev/zero reports 0 and
        // never ends, a growing log would otherwise keep the download going.
        val limit = try { io { file.length() } } catch (e: Throwable) { closeInBackground { file.close() }; throw e }
        // The read loop runs on its own thread: a read on a stalled socket wakes on nothing, so a
        // cancelled download returns at once and the thread ends with the answer (or its timeout).
        // Only this thread closes the file, once, after its last read: sshj sends every close(),
        // and the server gives a freed handle to the next file or folder that is opened. A second
        // close, or a late read, would hit that one.
        val cancelled = AtomicBoolean(false)
        val done = CompletableDeferred<Unit>()
        val worker = Thread({
            try {
                file.ReadAheadRemoteFileInputStream(READ_AHEAD).use { input ->
                    val buf = ByteArray(BLOCK)
                    var total = 0L
                    while (!cancelled.get() && total < limit) {
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), limit - total).toInt())
                        if (n < 0) break
                        if (cancelled.get()) break
                        out.write(buf, 0, n)
                        total += n
                        onProgress(total)
                    }
                }
                runCatching { file.close() }
                done.complete(Unit)
            } catch (e: Throwable) {
                runCatching { file.close() }
                done.completeExceptionally(e)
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
            cancelled.set(true)
        }
    }

    override suspend fun upload(path: String, input: InputStream, replace: Boolean, onProgress: (Long) -> Unit) {
        // A fresh, unguessable temporary name opened with EXCL: in a folder others can write to,
        // a link planted under the name fails the open instead of redirecting the write.
        val (part, file) = io { openPart(path) }
        val cancelled = AtomicBoolean(false)
        val done = CompletableDeferred<Unit>()
        // Same reasoning as download, for the thread and for the single close: a late write through
        // a reused handle would even land in the next upload's file.
        val worker = Thread({
            var open = true
            try {
                file.RemoteFileOutputStream(0, OUTSTANDING).use { out ->
                    val buf = ByteArray(BLOCK)
                    var total = 0L
                    while (!cancelled.get()) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                        onProgress(total)
                    }
                }
                open = false
                file.close()
                if (cancelled.get()) throw IOException("cancelled")
                if (replace && exists(path)) sftp.rm(path)
                sftp.rename(part, path)
                done.complete(Unit)
            } catch (e: Throwable) {
                if (open) runCatching { file.close() }
                runCatching { sftp.rm(part) }
                done.completeExceptionally(e)
            }
        }, "leitstand-sftp-write").apply { isDaemon = true }
        worker.start()
        try {
            try {
                done.await()
            } catch (e: IOException) {
                throw map(e)
            }
        } finally {
            cancelled.set(true) // the thread then removes the temporary file
        }
    }

    /** Creates a new temporary file next to [path]; a name that is taken gets a new random one. */
    private fun openPart(path: String): Pair<String, RemoteFile> {
        repeat(PART_ATTEMPTS - 1) {
            val name = partName(path, randomTag())
            try {
                return name to sftp.open(name, EXCLUSIVE)
            } catch (e: SFTPException) {
                // Servers answer a taken name with FILE_ALREADY_EXISTS or, under SFTP v3, FAILURE.
                val taken = e.statusCode == Response.StatusCode.FILE_ALREADY_EXISTS ||
                    (e.statusCode == Response.StatusCode.FAILURE && runCatching { sftp.lstat(name) }.isSuccess)
                if (!taken) throw e
            }
        }
        val name = partName(path, randomTag())
        return name to sftp.open(name, EXCLUSIVE)
    }

    private fun exists(path: String): Boolean = try {
        sftp.stat(path)
        true
    } catch (e: SFTPException) {
        if (e.statusCode == Response.StatusCode.NO_SUCH_FILE) false else throw e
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
        isSpecial = attrs.type != FileMode.Type.REGULAR && attrs.type != FileMode.Type.DIRECTORY &&
            attrs.type != FileMode.Type.SYMLINK && attrs.type != FileMode.Type.UNKNOWN,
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
        private const val OUTSTANDING = 16

        private const val PART_ATTEMPTS = 5
        private val EXCLUSIVE = EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.EXCL)
        private val random = java.security.SecureRandom()

        private fun randomTag(): String = ByteArray(6).also(random::nextBytes).joinToString("") { "%02x".format(it) }

        /** Hidden temporary name next to [path] while an upload runs; [tag] makes it unguessable. */
        fun partName(path: String, tag: String): String {
            val dir = path.substringBeforeLast('/', "")
            val name = path.substringAfterLast('/')
            return "$dir/.$name.$tag.leitstand-part"
        }

        /** sshj's close() writes to the network and may wait for the server: never on the caller's thread. */
        fun closeInBackground(block: () -> Unit) {
            Thread({ runCatching { block() } }, "leitstand-sftp-close").apply { isDaemon = true }.start()
        }
    }
}
