package io.celox.leitstand.session

import io.celox.leitstand.ssh.CommandChannel
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.ExecResult
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.RemoteFileError
import io.celox.leitstand.ssh.RemoteFiles
import io.celox.leitstand.ssh.ShellChannel
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.Target
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.concurrent.CopyOnWriteArrayList

/** A shell whose remote side the test drives: [remote] writes output, [sent] records input. */
class FakeShellChannel : ShellChannel {
    val remote = PipedOutputStream()
    private val pipe = PipedInputStream(remote, 64 * 1024)
    @Volatile private var failure: IOException? = null
    /** The pipe; once [remoteFail] was called, its end turns into the given IOException. */
    override val output: InputStream = object : InputStream() {
        override fun read(): Int = pipe.read().also { if (it < 0) failure?.let { e -> throw e } }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            pipe.read(b, off, len).also { if (it < 0) failure?.let { e -> throw e } }
    }
    private val sentBuf = ByteArrayOutputStream()
    val sent: ByteArray get() = synchronized(sentBuf) { sentBuf.toByteArray() }
    override val input: OutputStream = object : OutputStream() {
        override fun write(b: Int) = synchronized(sentBuf) { sentBuf.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) = synchronized(sentBuf) { sentBuf.write(b, off, len) }
    }
    val resizes = CopyOnWriteArrayList<Pair<Int, Int>>()
    override fun resize(cols: Int, rows: Int) { resizes += cols to rows }

    private val closedSignal = CompletableDeferred<Unit>()
    override val closed: Flow<Unit> = flow { closedSignal.await(); emit(Unit) }
    @Volatile var isClosed = false
        private set

    /** The remote side ends the shell (exit / connection lost). */
    fun remoteClose() {
        runCatching { remote.close() }
        closedSignal.complete(Unit)
    }

    /** The connection breaks (read error) instead of a clean exit. */
    fun remoteFail(message: String) {
        failure = IOException(message)
        runCatching { remote.close() }
    }

    /** Thread that ran [close]; must never be the main thread (sshj writes CHANNEL_CLOSE there). */
    @Volatile var closedOnThread: Thread? = null
        private set

    override fun close() {
        closedOnThread = Thread.currentThread()
        isClosed = true
        remoteClose()
    }
}

/** A command channel the test drives: [remoteOutput] feeds stdout, [remoteExit] ends it with an exit code (null = connection lost). */
class FakeCommandChannel(
    /**
     * Opt-in: writes to [stdin] block like sshj's `ChannelOutputStream` waiting for window space
     * (synchronized, holding the stream). Closing the channel does NOT release them — only a thread
     * interrupt does ([java.io.InterruptedIOException]).
     */
    private val blockWrites: Boolean = false,
    /**
     * Opt-in: writes block until this latch is released and ignore interrupts — like a plain socket
     * write on a full TCP send buffer, which neither closing the channel nor an interrupt wakes.
     */
    private val stuckWrites: java.util.concurrent.CountDownLatch? = null,
) : CommandChannel {
    /** Counted down when a write enters [stuckWrites]' wait. */
    val writeStuck = java.util.concurrent.CountDownLatch(1)
    val remote = PipedOutputStream()
    private val pipe = PipedInputStream(remote, 64 * 1024)
    override val stdout: InputStream get() = pipe
    private val sentBuf = ByteArrayOutputStream()
    val sent: ByteArray get() = synchronized(sentBuf) { sentBuf.toByteArray() }
    override val stdin: OutputStream = object : OutputStream() {
        private fun gate() {
            stuckWrites?.let { latch ->
                writeStuck.countDown()
                var interrupted = false
                while (true) {
                    try { latch.await(); break } catch (e: InterruptedException) { interrupted = true }
                }
                if (interrupted) Thread.currentThread().interrupt()
            }
            if (!blockWrites) return
            try { Thread.sleep(Long.MAX_VALUE) } catch (e: InterruptedException) {
                throw java.io.InterruptedIOException("write interrupted")
            }
        }
        override fun write(b: Int) { gate(); synchronized(sentBuf) { sentBuf.write(b) } }
        override fun write(b: ByteArray, off: Int, len: Int) { gate(); synchronized(sentBuf) { sentBuf.write(b, off, len) } }
    }
    /** True once [endInput] was called (stdin EOF without closing the channel). */
    @Volatile var inputEnded = false
        private set
    /** Runs when stdin EOF arrives: the test's "remote" answers from here. */
    @Volatile var onEndInput: (() -> Unit)? = null
    override fun endInput() { inputEnded = true; onEndInput?.invoke() }
    @Volatile var stderr = ""
    override fun stderrTail() = stderr
    private val exit = CompletableDeferred<Int?>()
    override val closed: Flow<Int?> = flow { emit(exit.await()) }
    @Volatile var isClosed = false
        private set
    fun remoteExit(code: Int?) { runCatching { remote.close() }; exit.complete(code) }
    /** Thread that ran [close]; the uploader must never close on the caller's thread. */
    @Volatile var closedOnThread: Thread? = null
        private set
    override fun close() { closedOnThread = Thread.currentThread(); isClosed = true; exit.complete(null) }
}

class FakeConnection(
    val shell: FakeShellChannel,
    private val failOpenShell: Boolean = false,
    val command: FakeCommandChannel = FakeCommandChannel(),
    private val failOpenCommand: Boolean = false,
    /** When set, every [openCommand] gets the channel this returns (it may throw, e.g. an SshError). */
    private val commandFactory: ((String) -> FakeCommandChannel)? = null,
    /** What [openFiles] returns; null means the server has no SFTP. */
    private val files: RemoteFiles? = null,
) : Connection {
    /** Every command passed to [openCommand], in order. */
    val commands = CopyOnWriteArrayList<String>()
    /** Optional command passed to [openShell] (e.g. tmux attach); null for a plain login shell. */
    @Volatile var shellCommand: String? = null
    @Volatile var shellSize: Pair<Int, Int>? = null
    @Volatile var isClosed = false
    /** Thread that ran [close]; must never be the main thread (sshj writes DISCONNECT there). */
    @Volatile var closedOnThread: Thread? = null
        private set
    override suspend fun exec(command: String, timeoutMs: Long) = ExecResult(0, "", "")
    override suspend fun openShell(cols: Int, rows: Int, command: String?): ShellChannel {
        shellCommand = command
        shellSize = cols to rows
        if (failOpenShell) throw IOException("shell request refused")
        return shell
    }
    override suspend fun openCommand(command: String): CommandChannel {
        commands += command
        if (failOpenCommand) throw IOException("exec request refused")
        return commandFactory?.invoke(command) ?: this.command
    }
    override suspend fun openFiles(): RemoteFiles = files ?: throw RemoteFileError.Unsupported()
    override val isConnected get() = !isClosed
    override fun close() { closedOnThread = Thread.currentThread(); isClosed = true }
}

class FakeSshClient : SshClient {
    val connections = CopyOnWriteArrayList<FakeConnection>()
    var decision: HostKeyDecision? = null
    /** The next connections fail to open a shell (after the connection itself succeeded). */
    @Volatile var failOpenShell = false
    /** The next connects throw these, one each, before any works again. */
    val failures = java.util.concurrent.ConcurrentLinkedQueue<Exception>()
    /** Every connect attempt, also the failed ones. */
    val attempts = java.util.concurrent.atomic.AtomicInteger()
    /** When set, a connect waits for it before it goes on. */
    @Volatile var gate: CompletableDeferred<Unit>? = null
    override suspend fun connect(target: Target, onHostKey: suspend (HostKeyDecision) -> Boolean): Connection {
        attempts.incrementAndGet()
        gate?.await()
        failures.poll()?.let { throw it }
        decision?.let { if (!onHostKey(it)) throw io.celox.leitstand.ssh.SshError.HostKeyRejected(it) }
        return FakeConnection(FakeShellChannel(), failOpenShell).also { connections += it }
    }
    val lastShell: FakeShellChannel get() = connections.last().shell
}

/** Records what the session feeds into the terminal; [type] plays a key typed into the view. */
class FakeBackendFactory : TerminalBackendFactory {
    val created = CopyOnWriteArrayList<FakeBackend>()
    override fun create(cols: Int, rows: Int, onKeyboardInput: (ByteArray) -> Unit, onResize: (Int, Int) -> Unit) =
        FakeBackend(onKeyboardInput).also { created += it }
}

class FakeBackend(private val onKeyboardInput: (ByteArray) -> Unit) : TerminalBackend {
    private val fedBuf = ByteArrayOutputStream()
    val fed: ByteArray get() = synchronized(fedBuf) { fedBuf.toByteArray() }
    @Volatile var isClosed = false
    @Volatile var closedOnThread: Thread? = null
    override val emulator = null
    override fun feed(bytes: ByteArray, len: Int) = synchronized(fedBuf) {
        check(!isClosed) { "fed after close" }
        fedBuf.write(bytes, 0, len)
    }
    override fun close() { closedOnThread = Thread.currentThread(); isClosed = true }
    fun type(bytes: ByteArray) = onKeyboardInput(bytes)
}

fun testKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
