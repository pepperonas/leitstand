package io.celox.leitstand.session

import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.images.ImageUploader
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.netlog.ConnectionLog
import io.celox.leitstand.netlog.LogCode
import io.celox.leitstand.netlog.LogKind
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.Target
import io.celox.leitstand.ssh.toSshError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.security.KeyPair
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import java.util.UUID

/**
 * All open terminal sessions of the process. Owned by `AppContainer` with a process-lifetime
 * [scope], so sessions outlive activities and ViewModels.
 */
class SessionManager(
    private val client: SshClient,
    private val scope: CoroutineScope,
    private val backends: TerminalBackendFactory = TermlibBackendFactory,
    /** Runs the emulator release on the main thread (at once if already there). */
    private val releaseOnMain: (Runnable) -> Unit = ::runOnMain,
    private val uploader: ImageUploader = ImageUploader(),
    private val log: ConnectionLog? = null,
) {
    private val _sessions = MutableStateFlow<List<TerminalSession>>(emptyList())

    /** Open and remotely-closed sessions; a session leaves the list only through [close]. */
    val sessions: StateFlow<List<TerminalSession>> = _sessions.asStateFlow()

    /**
     * Connects, opens a shell (or attaches to `tmux` when [tmux] is true, falling back to a login
     * shell if `tmux` is not installed on the remote host) and registers the session.
     * @throws io.celox.leitstand.ssh.SshError on any connection failure.
     */
    suspend fun open(
        host: HostEntity,
        key: KeyPair,
        tmux: Boolean = false,
        onHostKey: suspend (HostKeyDecision) -> Boolean,
    ): TerminalSession {
        val connection = client.connect(Target(host.hostname, host.port, host.username, key), onHostKey)
        val shell = try {
            connection.openShell(TerminalSession.DEFAULT_COLS, TerminalSession.DEFAULT_ROWS, if (tmux) TMUX_COMMAND else null)
        } catch (e: Throwable) {
            closeOffMain(connection)
            throw if (e is kotlinx.coroutines.CancellationException) e else e.toSshError(host.hostname)
        }
        val session = try {
            TerminalSession(
                id = UUID.randomUUID().toString(),
                hostId = host.id,
                title = host.label.ifBlank { host.hostname },
                channel = shell,
                connection = connection,
                scope = scope,
                backendFactory = backends,
                releaseOnMain = releaseOnMain,
                uploader = uploader,
            )
        } catch (e: Throwable) {
            closeOffMain(shell, connection)
            throw e
        }
        _sessions.update { it + session }
        if (log != null) scope.launch {
            val end = session.state.first { it is TerminalSession.State.Closed } as TerminalSession.State.Closed
            end.error?.let { log.problem(LogKind.Lost, host.hostname, LogCode.of(it), LogCode.detail(it)) }
        }
        return session
    }

    fun get(id: String): TerminalSession? = _sessions.value.firstOrNull { it.id == id }

    /** The newest open SSH connection of [hostId], if an interactive session is running. */
    internal fun activeConnection(hostId: Long): io.celox.leitstand.ssh.Connection? =
        _sessions.value.asReversed().firstNotNullOfOrNull { s ->
            if (s.hostId == hostId) s.activeConnection() else null
        }

    /**
     * Closes the session and removes it; no-op for an unknown id. Safe on the main thread: the
     * list and state change at once, the network close runs on IO (see [TerminalSession.close]).
     * The native emulator is freed on the main thread once no screen renders it any more.
     */
    fun close(id: String) {
        var removed: TerminalSession? = null
        _sessions.update { list -> list.filterNot { (it.id == id).also { m -> if (m) removed = it } } }
        val s = removed ?: return
        s.close()
        s.detach()
    }

    /** Closes every session of [hostId] (open or ended) — before the host itself is deleted. */
    fun closeHost(hostId: Long) {
        _sessions.value.filter { it.hostId == hostId }.forEach { close(it.id) }
    }

    /** Closed sessions of [hostId] — dismissed before a new connect so none stays hidden. */
    fun closeEnded(hostId: Long) {
        _sessions.value.filter { it.hostId == hostId && it.state.value is TerminalSession.State.Closed }
            .forEach { close(it.id) }
    }

    /** Closes every listed session (used by the foreground service's „Disconnect all“ action). */
    fun closeAll() {
        _sessions.value.map { it.id }.forEach(::close)
    }

    companion object {
        const val TMUX_COMMAND =
            "sh -c 'PATH=\"\$PATH:/opt/homebrew/bin:/usr/local/bin\"; " +
                "if command -v tmux >/dev/null 2>&1; then exec tmux new-session -A -s leitstand; " +
                "else exec \"\${SHELL:-/bin/sh}\" -l; fi'"
    }
}

/** sshj writes CHANNEL_CLOSE / DISCONNECT on the closing thread — never the caller's (main). */
private suspend fun closeOffMain(vararg c: java.io.Closeable) =
    withContext(NonCancellable + Dispatchers.IO) { c.forEach { runCatching { it.close() } } }

private fun runOnMain(r: Runnable) {
    val main = Looper.getMainLooper()
    if (Looper.myLooper() == main) r.run() else Handler(main).post(r)
}
