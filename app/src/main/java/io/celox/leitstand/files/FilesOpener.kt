package io.celox.leitstand.files

import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.iterm.NoKeyException
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.RemoteFiles
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.Target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.Closeable

/** An SFTP session and the connection that carries it; [close] ends both, off the calling thread. */
class OpenedFiles(val host: HostEntity, val files: RemoteFiles, private val conn: Connection?) : Closeable {
    override fun close() {
        // Both closes write to the network (sshj): never on the main thread.
        Thread({
            runCatching { files.close() }
            runCatching { conn?.close() }
        }, "leitstand-files-close").apply { isDaemon = true }.start()
    }
}

fun interface FilesOpener {
    /**
     * Connects to the host [hostId] and opens SFTP. [onHostKey] gets `hostname:port` with the
     * decision. Throws SshError, RemoteFileError or [NoKeyException].
     */
    suspend fun open(hostId: Long, onHostKey: suspend (where: String, HostKeyDecision) -> Boolean): OpenedFiles

    /** What the host is called, known before (and without) a connection; empty when unknown. */
    suspend fun label(hostId: Long): String = ""
}

/** The app's [FilesOpener]: its own SSH connection, like the telemetry probe. */
class SshFilesOpener(
    private val repo: HostRepository,
    private val keys: KeyFactory,
    private val client: SshClient,
) : FilesOpener {
    override suspend fun label(hostId: Long): String =
        repo.hosts.first().firstOrNull { it.id == hostId }?.let { h -> h.label.ifBlank { h.hostname } }.orEmpty()

    override suspend fun open(hostId: Long, onHostKey: suspend (String, HostKeyDecision) -> Boolean): OpenedFiles {
        val host = repo.hosts.first().firstOrNull { it.id == hostId } ?: throw NoSuchElementException("host $hostId")
        val keyEntity = host.keyId?.let { id -> repo.keys.first().firstOrNull { it.id == id } } ?: throw NoKeyException()
        val pair = withContext(Dispatchers.Default) { keys.loadKeyPair(keyEntity) }
        val where = "${host.hostname}:${host.port}"
        val conn = client.connect(Target(host.hostname, host.port, host.username, pair)) { onHostKey(where, it) }
        val files = try {
            conn.openFiles()
        } catch (e: Throwable) {
            withContext(Dispatchers.IO) { runCatching { conn.close() } }
            throw e
        }
        return OpenedFiles(host, files, conn)
    }
}
