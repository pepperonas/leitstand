package io.celox.leitstand.ssh

import java.io.Closeable
import java.security.KeyPair

/** Opens authenticated SSH connections. All failures surface as [SshError]. */
interface SshClient {
    /**
     * Connects, verifies the host key and authenticates with [Target.keyPair].
     * [onHostKey] is called for every decision other than [HostKeyDecision.Trusted]: for
     * [HostKeyDecision.Unknown] `true` trusts the key; for [HostKeyDecision.Mismatch] and
     * [HostKeyDecision.OtherKeyType] it is only shown and the connection fails with
     * [SshError.HostKeyRejected] whatever it returns.
     */
    suspend fun connect(target: Target, onHostKey: suspend (HostKeyDecision) -> Boolean): Connection
}

data class Target(val hostname: String, val port: Int, val username: String, val keyPair: KeyPair) {
    override fun toString() = "Target($username@$hostname:$port)" // never print the key
}

interface Connection : Closeable {
    /** Runs [command] without a PTY. Throws [SshError.Timeout] after [timeoutMs]. */
    suspend fun exec(command: String, timeoutMs: Long = 10_000): ExecResult

    /**
     * Interactive shell (or [command] when non-null, e.g. `tmux new-session -A`) with an
     * `xterm-256color` PTY of [cols]×[rows] and `LANG=C.UTF-8` requested.
     */
    suspend fun openShell(cols: Int, rows: Int, command: String? = null): ShellChannel

    /**
     * Starts [command] without a PTY and returns its streams (`LANG=C.UTF-8` requested).
     * [CommandChannel.close] closes stdin first (EOF for the remote command), then the channel.
     */
    suspend fun openCommand(command: String): CommandChannel

    /** Read-only SFTP access over this connection; close it when done (on an IO thread). */
    suspend fun openFiles(): RemoteFiles

    val isConnected: Boolean

    /** Windows' own SSH server answers (also when the login ends up in WSL behind it). */
    val isWindows: Boolean get() = false
}

/** [exitCode] is null when the command ended by a signal or the server sent no status. */
data class ExecResult(val exitCode: Int?, val stdout: String, val stderr: String)
