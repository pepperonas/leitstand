package io.celox.leitstand.ssh

import com.hierynomus.sshj.key.KeyAlgorithms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.Factory
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.keyprovider.KeyPairWrapper
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.security.PublicKey
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import com.hierynomus.sshj.key.KeyAlgorithm as SshjKeyAlgorithm

/**
 * [SshClient] on sshj 0.41.2. Requires the full BouncyCastle provider at position 1
 * (`installBouncyCastle()`), which `LeitstandApp.onCreate` does.
 *
 * Timeouts: the TCP connect is bounded by [CONNECT_TIMEOUT_MS], so a machine that is off is reported
 * soon. A machine that answers gets [HANDSHAKE_TIMEOUT_MS] for the rest: on a Mac under heavy load the
 * firewall alone held the first line of sshd back for up to 19 s. The time the user spends on the
 * host-key prompt does not count — a watchdog closes the socket once connect and handshake, minus
 * prompt time, exceed [HANDSHAKE_TIMEOUT_MS].
 * (sshj's own kex wait uses the transport timeout, which is raised to [HOST_KEY_PROMPT_MAX_MS]
 * during connect and lowered to [HANDSHAKE_TIMEOUT_MS] once the handshake is done.)
 */
class SshjClient internal constructor(
    private val trust: HostKeyTrust,
    private val promptMaxMs: Long,
    private val handshakeMaxMs: Long = HANDSHAKE_TIMEOUT_MS.toLong(),
) : SshClient {
    constructor(trust: HostKeyTrust) : this(trust, HOST_KEY_PROMPT_MAX_MS.toLong())


    override suspend fun connect(target: Target, onHostKey: suspend (HostKeyDecision) -> Boolean): Connection =
        withContext(Dispatchers.IO) {
            val preferred = trust.preferredHostKeyTypes(target.hostname, target.port)
            val config = DefaultConfig().apply {
                keepAliveProvider = KeepAliveProvider.KEEP_ALIVE
                timeoutMs = HANDSHAKE_TIMEOUT_MS
                // Offer the key types we already trust first, so a host with an old trusted RSA key
                // and a newer ed25519 key negotiates the trusted one instead of an OtherKeyType.
                keyAlgorithms = orderHostKeyAlgorithms(keyAlgorithms, preferred)
            }
            val client = SSHClient(config)
            client.connectTimeout = CONNECT_TIMEOUT_MS
            // sshj's kex wait must outlast the prompt bound, so the verifier always answers first.
            client.transport.timeoutMs = (promptMaxMs + HANDSHAKE_TIMEOUT_MS).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            client.connection.keepAlive.keepAliveInterval = KEEPALIVE_INTERVAL_S

            val verifier = PolicyVerifier(trust, onHostKey, promptMaxMs)
            client.addHostKeyVerifier(verifier)

            // die() — not disconnect(): disconnect() marks the transport closed without failing the
            // pending key exchange, so connect() would sit in sshj's kex wait. die() errors every
            // pending event; closing the socket unblocks a read; cancelling the prompt frees sshj's
            // reader thread from the verifier.
            fun kill(why: String) {
                verifier.cancelPrompt()
                runCatching { client.transport.die(SocketTimeoutException(why)) }
                runCatching { client.socket?.close() }
                runCatching { client.disconnect() }
            }

            val timedOut = AtomicBoolean(false)
            val finished = AtomicBoolean(false)
            try {
                coroutineScope {
                    // Guard for the whole connect + auth: handshake watchdog, and on cancellation of
                    // the caller it kills the client so the blocking sshj call returns promptly.
                    val guard = launch {
                        try {
                            val start = System.nanoTime()
                            while (!verifier.handshakeDone.get()) {
                                delay(WATCHDOG_TICK_MS)
                                val ownMs = (System.nanoTime() - start) / 1_000_000 - verifier.promptMs.get()
                                if (!verifier.prompting.get() && ownMs > handshakeMaxMs) {
                                    timedOut.set(true)
                                    kill("SSH handshake timed out")
                                    return@launch
                                }
                            }
                            awaitCancellation()
                        } finally {
                            if (!finished.get()) kill("connect cancelled")
                        }
                    }
                    try {
                        client.connect(target.hostname, target.port)
                        verifier.handshakeDone.set(true)
                        client.transport.timeoutMs = HANDSHAKE_TIMEOUT_MS
                        client.authPublickey(target.username, KeyPairWrapper(target.keyPair))
                        finished.set(true)
                    } finally {
                        guard.cancel()
                    }
                }
                SshjConnection(client)
            } catch (e: Throwable) {
                runCatching { client.disconnect() }
                currentCoroutineContext().ensureActive() // cancelled → CancellationException
                if (e is CancellationException) throw e
                verifier.rejected.get()?.let { throw SshError.HostKeyRejected(it) }
                if (timedOut.get()) throw SshError.Slow(e)
                throw e.toSshError(target.hostname)
            }
        }

    /**
     * sshj calls [verify] synchronously on its transport reader thread and waits for the answer;
     * the policy and the prompt are suspend functions. Bridging with [runBlocking] is safe here:
     * the thread is sshj's own (never the main thread), it is blocked anyway until the host key is
     * decided — no packet can be processed before that — and nothing else is scheduled on it, so
     * blocking it cannot deadlock the event loop that [onHostKey] needs to show the prompt.
     * The prompt is bounded by [promptMaxMs] (no answer = not accepted) and is cancelled by
     * [cancelPrompt] when the connect is abandoned, so the reader thread is never left blocked.
     */
    private class PolicyVerifier(
        private val trust: HostKeyTrust,
        private val onHostKey: suspend (HostKeyDecision) -> Boolean,
        private val promptMaxMs: Long,
    ) : HostKeyVerifier {
        val rejected = AtomicReference<HostKeyDecision?>(null)
        val prompting = AtomicBoolean(false)
        val promptMs = AtomicLong(0)
        val handshakeDone = AtomicBoolean(false)
        private val abandoned = AtomicBoolean(false)
        private val running = AtomicReference<Job?>(null)

        fun cancelPrompt() {
            abandoned.set(true)
            running.get()?.cancel()
        }

        override fun verify(hostname: String, port: Int, key: PublicKey): Boolean = try {
            runBlocking {
                running.set(coroutineContext.job)
                if (abandoned.get()) return@runBlocking false
                decide(hostname, port, key)
            }
        } catch (e: CancellationException) {
            false
        } finally {
            running.set(null)
        }

        private suspend fun decide(hostname: String, port: Int, key: PublicKey): Boolean {
            val blob = Buffer.PlainBuffer().putPublicKey(key).compactData
            val keyType = KeyType.fromKey(key).toString()
            val decision = try {
                trust.check(hostname, port, keyType, blob)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return false
            }
            return when (decision) {
                HostKeyDecision.Trusted -> true
                is HostKeyDecision.Unknown -> {
                    if (!prompt(decision)) {
                        rejected.set(decision)
                        return false
                    }
                    val ok = try {
                        trust.accept(hostname, port, keyType, blob); true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        false
                    }
                    if (!ok) rejected.set(decision)
                    ok
                }
                is HostKeyDecision.Mismatch, is HostKeyDecision.OtherKeyType -> {
                    // Shown so the user sees both fingerprints; never trusted from here.
                    rejected.set(decision)
                    prompt(decision)
                    false
                }
            }
        }

        /** `false` for no, an exception, or no answer within [promptMaxMs]. */
        private suspend fun prompt(decision: HostKeyDecision): Boolean {
            val start = System.nanoTime()
            prompting.set(true)
            try {
                return withTimeoutOrNull(promptMaxMs) {
                    try {
                        onHostKey(decision)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        false
                    }
                } ?: false
            } finally {
                promptMs.addAndGet((System.nanoTime() - start) / 1_000_000)
                prompting.set(false)
            }
        }

        // Ordering is done on the config before connecting (orderHostKeyAlgorithms).
        override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val HANDSHAKE_TIMEOUT_MS = 40_000
        const val KEEPALIVE_INTERVAL_S = 15
        const val PTY_TERM = "xterm-256color"
        const val LANG = "C.UTF-8"

        /** Upper bound for the user to answer the host-key prompt; no answer = rejected. */
        const val HOST_KEY_PROMPT_MAX_MS = 5 * 60_000
        private const val WATCHDOG_TICK_MS = 100L

        /**
         * Moves the host-key algorithms whose key type is in [preferredKeyTypes] (OpenSSH names
         * such as `ssh-rsa`, `ssh-ed25519`) to the front, keeping the configured order inside
         * both groups — so `rsa-sha2-512` stays ahead of legacy `ssh-rsa`.
         */
        fun orderHostKeyAlgorithms(
            algorithms: List<Factory.Named<SshjKeyAlgorithm>>,
            preferredKeyTypes: List<String>,
        ): List<Factory.Named<SshjKeyAlgorithm>> {
            val types = preferredKeyTypes.map(KeyType::fromString).toSet() - KeyType.UNKNOWN
            if (types.isEmpty()) return algorithms
            val (first, rest) = algorithms.partition { (it as? KeyAlgorithms.Factory)?.keyType in types }
            return first + rest
        }
    }
}

private class SshjConnection(private val client: SSHClient) : Connection {
    override val isConnected: Boolean get() = client.isConnected && client.isAuthenticated
    // "OpenSSH_for_Windows_9.5"
    override val isWindows: Boolean = client.transport.serverVersion.orEmpty().contains("for_Windows")

    override suspend fun exec(command: String, timeoutMs: Long): ExecResult = withContext(Dispatchers.IO) {
        val session = wrap { client.startSession() }
        val cmd = try {
            wrap { session.exec(command) }
        } catch (e: Throwable) {
            closeInBackground(session)
            throw e
        }
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) closeInBackground(session)
        }
        try {
            awaitExec(
                cmd.inputStream, cmd.errorStream, timeoutMs,
                join = { ms -> cmd.join(ms, TimeUnit.MILLISECONDS) },
                exitStatus = { cmd.exitStatus },
                abort = { closeInBackground(session) },
                onJoinFailure = { e ->
                    if (client.isConnected) SshError.Timeout(e) else e.toSshError(client.remoteHostname)
                },
            ).also { currentCoroutineContext().ensureActive() }
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            cancelHandle.dispose()
            closeInBackground(session)
        }
    }

    /** sshj's close() waits for the server's CLOSE (up to the connection timeout); never on our path. */
    private fun closeInBackground(session: Session) {
        Thread({ runCatching { session.close() } }, "leitstand-exec-close").apply { isDaemon = true }.start()
    }

    override suspend fun openShell(cols: Int, rows: Int, command: String?): ShellChannel = withContext(Dispatchers.IO) {
        val session = wrap { client.startSession() }
        try {
            // A request, not a guarantee: sshd may refuse it (AcceptEnv). The PTY output is UTF-8
            // either way; the effective result is what the tests check.
            runCatching { session.setEnvVar("LANG", SshjClient.LANG) }
            wrap { session.allocatePTY(SshjClient.PTY_TERM, cols, rows, 0, 0, emptyMap()) }
            val channel = if (command == null) wrap { session.startShell() }
            else wrap { session.exec(command) } as Session.Shell
            SshjShell(session, channel, client.remoteHostname)
        } catch (e: Throwable) {
            runCatching { session.close() }
            throw e
        }
    }

    override suspend fun openCommand(command: String): CommandChannel = withContext(Dispatchers.IO) {
        val session = wrap { client.startSession() }
        try {
            runCatching { session.setEnvVar("LANG", SshjClient.LANG) }
            SshjCommand(session, wrap { session.exec(command) })
        } catch (e: Throwable) {
            runCatching { session.close() }
            throw e
        }
    }

    override suspend fun openFiles(): RemoteFiles = withContext(Dispatchers.IO) {
        val sftp = try {
            client.newSFTPClient()
        } catch (e: net.schmizz.sshj.connection.ConnectionException) {
            // sshd answers the subsystem request with failure when it has no sftp server.
            if (client.isConnected) throw RemoteFileError.Unsupported() else throw e.toSshError(client.remoteHostname)
        } catch (e: Exception) {
            throw e.toSshError(client.remoteHostname)
        }
        SshjFiles(sftp, client.remoteHostname)
    }

    private inline fun <T> wrap(block: () -> T): T =
        try { block() } catch (e: SshError) { throw e } catch (e: Exception) { throw e.toSshError(client.remoteHostname) }

    override fun close() {
        runCatching { client.disconnect() }
    }
}

private class SshjShell(
    private val session: Session,
    private val shell: Session.Shell,
    private val host: String?,
) : ShellChannel {
    private val done = CompletableDeferred<Unit>()

    init {
        // join() blocks until the channel closes (or the transport dies, then it throws).
        Thread({
            runCatching { shell.join() }
            done.complete(Unit)
        }, "leitstand-shell-${shell.id}").apply { isDaemon = true }.start()
    }

    override val output: InputStream get() = shell.inputStream
    override val input: OutputStream = AutoFlushOutputStream(shell.outputStream)

    override fun resize(cols: Int, rows: Int) {
        try {
            shell.changeWindowDimensions(cols, rows, 0, 0)
        } catch (e: Exception) {
            throw e.toSshError(host)
        }
    }

    override val closed: Flow<Unit> = flow {
        done.await()
        emit(Unit)
    }

    override fun close() {
        runCatching { shell.close() }
        runCatching { session.close() }
    }
}

private class SshjCommand(
    private val session: Session,
    private val cmd: Session.Command,
) : CommandChannel {
    private val done = CompletableDeferred<Int?>()
    private val tail = ByteArrayOutputStream()

    init {
        Thread({
            runCatching {
                val buf = ByteArray(4096)
                while (true) {
                    val n = cmd.errorStream.read(buf)
                    if (n < 0) break
                    synchronized(tail) {
                        tail.write(buf, 0, n)
                        if (tail.size() > STDERR_TAIL_BYTES) {
                            val all = tail.toByteArray()
                            tail.reset()
                            tail.write(all, all.size - STDERR_TAIL_BYTES, STDERR_TAIL_BYTES)
                        }
                    }
                }
            }
        }, "leitstand-cmd-err-${cmd.id}").apply { isDaemon = true }.start()
        // join() blocks until the channel closes; it throws when the transport dies -> exit code null.
        Thread({
            val ok = runCatching { cmd.join() }.isSuccess
            done.complete(if (ok) runCatching { cmd.exitStatus }.getOrNull() else null)
        }, "leitstand-cmd-${cmd.id}").apply { isDaemon = true }.start()
    }

    override val stdout: InputStream get() = cmd.inputStream
    override val stdin: OutputStream = AutoFlushOutputStream(cmd.outputStream)
    override fun stderrTail(): String = synchronized(tail) { tail.toString(Charsets.UTF_8.name()) }

    override val closed: Flow<Int?> = flow { emit(done.await()) }

    override fun endInput() {
        cmd.outputStream.close()
    }

    /** All on a daemon thread (sshj's close() blocks on the server): EOF -> bounded wait -> close. */
    override fun close() {
        Thread({
            runCatching { cmd.outputStream.close() }
            runBlocking { withTimeoutOrNull(CommandChannel.CLOSE_GRACE_MS) { done.await() } }
            runCatching { cmd.close() }
            runCatching { session.close() }
        }, "leitstand-cmd-close").apply { isDaemon = true }.start()
    }

    private companion object {
        const val STDERR_TAIL_BYTES = 8 * 1024
    }
}

/**
 * Waits for a remote command within [timeoutMs] in total. stdout/stderr are drained on their own
 * daemon threads that nobody joins unboundedly: if the channel stalls (no EOF), [abort] closes it
 * and [SshError.Timeout] is thrown after at most [timeoutMs] plus scheduling slack. A failing
 * [join] (sshj throws on timeout) is mapped by [onJoinFailure].
 */
internal fun awaitExec(
    stdout: InputStream,
    stderr: InputStream,
    timeoutMs: Long,
    join: (Long) -> Unit,
    exitStatus: () -> Int?,
    abort: () -> Unit,
    onJoinFailure: (Exception) -> SshError,
): ExecResult {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000
    fun remainingMs() = ((deadline - System.nanoTime()) / 1_000_000).coerceAtLeast(0)
    val out = Drain(stdout, "stdout")
    val err = Drain(stderr, "stderr")
    try {
        join(timeoutMs)
    } catch (e: Exception) {
        abort()
        throw onJoinFailure(e)
    }
    // EOF normally precedes the channel close, so this is nearly always immediate.
    if (!out.await(remainingMs()) || !err.await(remainingMs())) {
        abort()
        throw SshError.Timeout(java.util.concurrent.TimeoutException("exec output did not end within $timeoutMs ms"))
    }
    return ExecResult(exitStatus(), out.text(), err.text())
}

private class Drain(private val stream: InputStream, name: String) {
    private val buf = ByteArrayOutputStream()
    private val thread = Thread({ runCatching { stream.copyTo(buf) } }, "leitstand-exec-$name")
        .apply { isDaemon = true; start() }

    fun await(ms: Long): Boolean {
        thread.join(ms.coerceAtLeast(1))
        return !thread.isAlive
    }

    fun text(): String = synchronized(buf) { buf.toString(Charsets.UTF_8.name()) }
}

/** Every write is flushed: callers of [ShellChannel.input] never need to call flush(). */
private class AutoFlushOutputStream(private val out: OutputStream) : OutputStream() {
    override fun write(b: Int) { out.write(b); out.flush() }
    override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); out.flush() }
    override fun flush() = out.flush()
    override fun close() = out.close()
}
