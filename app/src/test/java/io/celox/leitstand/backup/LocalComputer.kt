package io.celox.leitstand.backup

import io.celox.leitstand.ssh.CommandChannel
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.ExecResult
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.RemoteEntry
import io.celox.leitstand.ssh.RemoteFileError
import io.celox.leitstand.ssh.RemoteFiles
import io.celox.leitstand.ssh.ShellChannel
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.Target
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** A "computer" that really runs the commands, in a shell with [home] as its home folder. */
class LocalComputer(val home: File) : SshClient {
    val targets = mutableListOf<String>()
    var failure: Exception? = null
    /** As if the host key were new: nobody may say yes on the user's behalf. */
    var unknownKey = false

    override suspend fun connect(target: Target, onHostKey: suspend (HostKeyDecision) -> Boolean): Connection {
        targets += target.hostname
        failure?.let { throw it }
        if (unknownKey) HostKeyDecision.Unknown("ssh-ed25519", "SHA256:x").let { if (!onHostKey(it)) throw io.celox.leitstand.ssh.SshError.HostKeyRejected(it) }
        return object : Connection {
            override suspend fun exec(command: String, timeoutMs: Long): ExecResult = error("not used")
            override suspend fun openShell(cols: Int, rows: Int, command: String?): ShellChannel = error("not used")
            override suspend fun openCommand(command: String): CommandChannel = Running(ProcessBuilder("/bin/sh", "-c", command).apply { environment()["HOME"] = home.path }.start())
            override suspend fun openFiles(): RemoteFiles = Folder()
            override val isConnected = true
            override fun close() {}
        }
    }

    private class Running(private val p: Process) : CommandChannel {
        override val stdout: InputStream = p.inputStream
        override val stdin: OutputStream = p.outputStream
        override fun stderrTail() = ""
        override val closed: Flow<Int?> = flow { emit(p.waitFor()) }
        override fun endInput() = p.outputStream.close()
        override fun close() { p.destroy() }
    }

    private inner class Folder : RemoteFiles {
        private fun entry(f: File) = RemoteEntry(f.name, f.path, f.isDirectory, f.length(), f.lastModified() / 1000)
        override suspend fun home() = this@LocalComputer.home.path
        override suspend fun list(path: String) = File(path).listFiles()?.map(::entry) ?: throw RemoteFileError.NotFound(path)
        override suspend fun stat(path: String) = entry(File(path))
        override suspend fun download(path: String, out: OutputStream, onProgress: (Long) -> Unit) { File(path).inputStream().use { it.copyTo(out) } }
        override suspend fun upload(path: String, input: InputStream, replace: Boolean, onProgress: (Long) -> Unit) = error("not used")
        override fun close() {}
    }
}
