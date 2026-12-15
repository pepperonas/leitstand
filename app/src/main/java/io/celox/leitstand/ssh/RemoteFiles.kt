package io.celox.leitstand.ssh

import java.io.Closeable
import java.io.OutputStream

/** One entry of a remote directory. [path] is absolute; [isDir] follows a symlink to its target. */
data class RemoteEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    /** Seconds since the epoch, 0 when unknown. */
    val mtime: Long,
    val isLink: Boolean = false,
)

/** Read-only file access on the remote machine (SFTP). Every call runs on an IO thread. */
interface RemoteFiles : Closeable {
    /** The login directory, absolute (what SFTP's `realpath(".")` returns). */
    suspend fun home(): String

    /** The entries of [path], without `.` and `..`. Throws [RemoteFileError] or [SshError]. */
    suspend fun list(path: String): List<RemoteEntry>

    suspend fun stat(path: String): RemoteEntry

    /**
     * Copies [path] into [out] in blocks; [onProgress] gets the bytes written so far. Cancellable:
     * cancelling closes the remote file and returns without waiting on a stalled socket.
     */
    suspend fun download(path: String, out: OutputStream, onProgress: (Long) -> Unit = {})
}

/** File-level failures, apart from the connection errors in [SshError]. */
sealed class RemoteFileError(message: String) : Exception(message) {
    class NotFound(val path: String) : RemoteFileError("not found")
    class NoAccess(val path: String) : RemoteFileError("no access")
    /** The server has no SFTP subsystem (sshd without `Subsystem sftp`). */
    class Unsupported : RemoteFileError("sftp unavailable")
    class Other(val reason: String) : RemoteFileError(reason)
}
