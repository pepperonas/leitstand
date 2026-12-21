package io.celox.leitstand.session

import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.ImageSink
import io.celox.leitstand.images.ImageUploader
import io.celox.leitstand.images.RemoteImage
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.ShellChannel
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ssh.toSshError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * One open shell and the terminal buffer showing it. Lives in [SessionManager] (process scope),
 * never in a ViewModel, so rotating the phone or leaving the screen keeps the shell running.
 *
 * Threads: a reader coroutine (IO) copies channel output into the [TerminalBackend]; a single
 * writer coroutine (IO) sends input in order — the emulator calls [write] on the main thread,
 * and a socket write there would be a NetworkOnMainThreadException. Closing the channel and the
 * connection writes too (sshj sends CHANNEL_CLOSE / DISCONNECT on the calling thread), so it
 * always runs on an IO thread, whoever closes.
 */
class TerminalSession(
    val id: String,
    val hostId: Long,
    val title: String,
    private val channel: ShellChannel,
    private val connection: Connection? = null,
    private val scope: CoroutineScope,
    backendFactory: TerminalBackendFactory = TermlibBackendFactory,
    initialCols: Int = DEFAULT_COLS,
    initialRows: Int = DEFAULT_ROWS,
    /** Runs the emulator release on the main thread (termlib's emulator is bound to it). */
    private val releaseOnMain: (Runnable) -> Unit = { it.run() },
    private val uploader: ImageUploader = ImageUploader(),
) : ImageSink {
    sealed interface State {
        /** Reserved for reconnect (Phase 3); a new session starts in [Open] because it already has a shell. */
        data object Connecting : State
        data object Open : State

        /**
         * The shell is gone. [error] is null for a clean end (remote shell exited, or the user
         * closed it); otherwise why the connection broke. The UI localises it (connectErrorText).
         */
        data class Closed(val error: SshError?) : State
    }

    private val _state = MutableStateFlow<State>(State.Open)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _ctrlLatched = MutableStateFlow(false)
    /** One-shot Ctrl modifier for the soft keyboard and the extra-keys bar in `TerminalScreen`. */
    val ctrlLatched: StateFlow<Boolean> = _ctrlLatched.asStateFlow()

    /** Parent of the reader/writer coroutines; a child of the manager's scope. */
    private val job = SupervisorJob(scope.coroutineContext[Job])

    private val outgoing = Channel<Op>(Channel.UNLIMITED)
    private val transportClosing = AtomicBoolean(false)

    // Emulator lifetime: freed once the manager dropped the session AND no screen renders it.
    private val holdLock = Any()
    private var holds = 0
    private var detached = false
    private var released = false
    private val lastSize = AtomicReference(initialCols to initialRows)

    private val backend: TerminalBackend =
        backendFactory.create(initialCols, initialRows, onKeyboardInput = ::onKeyboardBytes, onResize = ::resize)

    private val pasteTracker = BracketedPasteTracker()

    /** True while the program in the shell has bracketed paste (mode 2004) switched on. */
    val bracketedPaste: Boolean get() = pasteTracker.enabled

    /** termlib's emulator for the `Terminal` composable; null with a test backend. */
    val emulator get() = backend.emulator

    init {
        val ctx = job + Dispatchers.IO
        val reader = scope.launch(ctx) { readLoop() }
        scope.launch(ctx) { writeLoop() }
        scope.launch(ctx) {
            channel.closed.first()
            // Let trailing output bytes and any read exception arrive before reporting clean exit.
            kotlinx.coroutines.withTimeoutOrNull(1_000) { reader.join() }
            markClosed(null, byUser = false)
        }
    }

    /** Toggles the one-shot Ctrl latch used by the extra-keys bar. */
    fun toggleCtrl() {
        if (_state.value is State.Closed) return
        _ctrlLatched.value = !_ctrlLatched.value
    }

    /** Sends an encoded key from the extra-keys bar, consuming the Ctrl latch if active. */
    fun sendKey(keyCode: Int, shift: Boolean = false) {
        if (_state.value is State.Closed) return
        val ctrl = _ctrlLatched.value.also { if (it) _ctrlLatched.value = false }
        KeyEncoder.forKey(keyCode, ctrl = ctrl, alt = false, shift = shift)?.let(::write)
    }

    private fun onKeyboardBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (!_ctrlLatched.value) {
            write(bytes)
            return
        }
        _ctrlLatched.value = false
        write(applyCtrlLatch(bytes))
    }

    /** Sends [bytes] to the shell. Never blocks; ignored after close. */
    fun write(bytes: ByteArray) {
        if (_state.value is State.Closed) return
        outgoing.trySend(Op.Data(bytes.copyOf()))
    }

    /** The session's open SSH connection while active; null once closed or in pure-fake tests. */
    internal fun activeConnection(): Connection? =
        connection?.takeIf { _state.value !is State.Closed && it.isConnected }

    /** Uploads over a second exec channel of this session's connection; the shell is not touched. */
    override suspend fun uploadImage(file: File, ext: UploadName, onProgress: (Long, Long) -> Unit): RemoteImage {
        val conn = activeConnection()
            ?: throw SshError.Disconnected("not connected")
        return uploader.upload(conn, file, ext, onProgress)
    }

    /** Sends an SSH window-change when the size really changed. */
    fun resize(cols: Int, rows: Int) {
        if (cols <= 0 || rows <= 0 || _state.value is State.Closed) return
        val new = cols to rows
        if (lastSize.getAndSet(new) == new) return
        outgoing.trySend(Op.Resize(cols, rows))
    }

    /**
     * Closes the shell and the connection; the state becomes `Closed(null)` at once (unless it
     * already was closed remotely), the network part follows on an IO thread. The terminal buffer
     * stays alive — see [detach]. Idempotent; safe to call on the main thread.
     */
    fun close() {
        markClosed(null, byUser = true)
    }

    /**
     * A screen starts rendering [emulator] (main thread). Paired with [dropTerminal]; while any
     * hold exists the native emulator stays alive, also after [SessionManager.close].
     */
    fun holdTerminal() = synchronized(holdLock) { if (!released) holds++ }

    /** The screen stopped rendering [emulator]; frees it if the session is already removed. */
    fun dropTerminal() = releaseIfDue { if (holds > 0) holds-- }

    /**
     * [SessionManager] removed the session: frees the emulator now, or when the last screen
     * holding it goes away. Until then the last frame stays readable, also after a remote close.
     */
    internal fun detach() = releaseIfDue { detached = true }

    private inline fun releaseIfDue(change: () -> Unit) {
        val due = synchronized(holdLock) {
            change()
            (detached && holds == 0 && !released).also { if (it) released = true }
        }
        if (due) releaseOnMain(Runnable { backend.close() })
    }

    private suspend fun readLoop() {
        val buf = ByteArray(8192)
        try {
            while (true) {
                val n = channel.output.read(buf)
                if (n < 0) break
                if (n > 0) {
                    pasteTracker.feed(buf, n)
                    backend.feed(buf, n)
                }
            }
            markClosed(null, byUser = false)
        } catch (e: Exception) {
            markClosed(e.toSshError(), byUser = false)
        }
    }

    private suspend fun writeLoop() {
        try {
            for (op in outgoing) when (op) {
                is Op.Data -> channel.input.write(op.bytes)
                is Op.Resize -> channel.resize(op.cols, op.rows)
            }
        } catch (e: Exception) {
            markClosed(e.toSshError(), byUser = false)
        }
    }

    /** First caller sets the state; channel and connection close either way (once, off-thread). */
    private fun markClosed(error: SshError?, byUser: Boolean) {
        while (true) {
            val prev = _state.value
            if (prev is State.Closed) {
                if (!byUser) return
                break
            }
            if (_state.compareAndSet(prev, State.Closed(error))) break
        }
        outgoing.close()
        closeTransport()
        if (byUser) job.cancel()
    }

    /**
     * Closes channel and connection on an IO thread — never on the caller's: a user close comes
     * from the main thread, where sshj's CHANNEL_CLOSE/DISCONNECT write would throw
     * NetworkOnMainThreadException (swallowed) and leave socket, reader and remote shell up.
     * ATOMIC: runs even if the scope is already cancelled.
     */
    private fun closeTransport() {
        if (!transportClosing.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            runCatching { channel.close() }
            runCatching { connection?.close() }
        }
    }

    /** Resizes travel through the writer queue so they keep their order relative to typed input. */
    private sealed interface Op {
        class Data(val bytes: ByteArray) : Op
        data class Resize(val cols: Int, val rows: Int) : Op
    }

    override fun toString() = "TerminalSession($id, host=$hostId)"

    companion object {
        const val DEFAULT_COLS = 80
        const val DEFAULT_ROWS = 24

        /** Turns the leading ASCII key byte (e.g. 'c', 'b', 'd', '[', ' ') into its Ctrl byte. */
        internal fun applyCtrlLatch(bytes: ByteArray): ByteArray {
            if (bytes.isEmpty()) return bytes
            val b = bytes[0].toInt() and 0xff
            val ctrl: Int? = when (b) {
                ' '.code -> 0x00
                in 'a'.code..'z'.code -> (b - 'a'.code + 1)
                in 'A'.code..'Z'.code -> (b - 'A'.code + 1)
                in '@'.code..'_'.code -> (b and 0x1f)
                '?'.code -> 0x7f
                else -> null
            }
            if (ctrl == null) return bytes
            return bytes.copyOf().also { it[0] = ctrl.toByte() }
        }
    }
}
