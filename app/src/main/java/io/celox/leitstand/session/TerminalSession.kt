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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * How a broken session tries to come back: before attempt n it waits [waitsMs]`[n]` (the last value
 * repeats). [giveUpMs] after the break the session ends. A connection that broke within [stableMs]
 * goes on counting where it was, so one that dies at once is not reopened in a tight loop.
 */
class RetryPlan(
    private val waitsMs: List<Long> = listOf(300, 2_000, 4_000, 8_000, 15_000, 30_000),
    val giveUpMs: Long = 10 * 60_000L,
    val stableMs: Long = 30_000L,
) {
    fun waitMs(attempt: Int): Long = waitsMs[attempt.coerceIn(waitsMs.indices)]
}

/**
 * One open shell and the terminal buffer showing it. Lives in [SessionManager] (process scope),
 * never in a ViewModel, so rotating the phone or leaving the screen keeps the shell running.
 *
 * Threads: a reader coroutine (IO) copies channel output into the [TerminalBackend]; a single
 * writer coroutine (IO) sends input in order — the emulator calls [write] on the main thread,
 * and a socket write there would be a NetworkOnMainThreadException. Closing the channel and the
 * connection writes too (sshj sends CHANNEL_CLOSE / DISCONNECT on the calling thread), so it
 * always runs on an IO thread, whoever closes.
 *
 * When the connection breaks (not when the shell ends) and [reopen] is given, the session becomes
 * [State.Connecting] and opens a new shell into the same terminal; with tmux that is the old one.
 */
class TerminalSession(
    val id: String,
    val hostId: Long,
    val title: String,
    channel: ShellChannel,
    connection: Connection? = null,
    private val scope: CoroutineScope,
    backendFactory: TerminalBackendFactory = TermlibBackendFactory,
    initialCols: Int = DEFAULT_COLS,
    initialRows: Int = DEFAULT_ROWS,
    /** Runs the emulator release on the main thread (termlib's emulator is bound to it). */
    private val releaseOnMain: (Runnable) -> Unit = { it.run() },
    private val uploader: ImageUploader = ImageUploader(),
    /** Connects again and opens a shell of this size (columns, rows); null: a broken session just ends. */
    private val reopen: (suspend (Int, Int) -> Pair<ShellChannel, Connection>)? = null,
    private val retry: RetryPlan = RetryPlan(),
    /** Every break of a running connection, whether the session comes back or not. */
    private val onLost: (SshError) -> Unit = {},
) : ImageSink {
    sealed interface State {
        /** The connection broke and is being opened again. A new session starts in [Open]: it already has a shell. */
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

    /** One connection of the session; input queued for a broken one is dropped with it. */
    private class Link(val channel: ShellChannel, val connection: Connection?) {
        val outgoing = Channel<Op>(Channel.UNLIMITED)
        val ended = AtomicBoolean(false)
        val transportClosing = AtomicBoolean(false)
        val since = System.nanoTime()
    }

    @Volatile private var link = Link(channel, connection)
    /** Ends the wait before the next attempt. */
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val userClosed = AtomicBoolean(false)
    /** Attempts since the last connection that held; touched by one retry loop at a time. */
    @Volatile private var attempt = 0
    @Volatile private var brokenSince = 0L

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

    init { run(link, again = false) }

    private fun run(link: Link, again: Boolean) {
        val ctx = job + Dispatchers.IO
        val reader = scope.launch(ctx) { readLoop(link, again) }
        scope.launch(ctx) { writeLoop(link) }
        scope.launch(ctx) {
            link.channel.closed.first()
            // Let trailing output bytes and any read exception arrive before reporting clean exit.
            withTimeoutOrNull(1_000) { reader.join() }
            linkEnded(link, null)
        }
    }

    /** Toggles the one-shot Ctrl latch used by the extra-keys bar. */
    fun toggleCtrl() {
        if (_state.value !is State.Open) return
        _ctrlLatched.value = !_ctrlLatched.value
    }

    /** Sends an encoded key from the extra-keys bar, consuming the Ctrl latch if active. */
    fun sendKey(keyCode: Int, shift: Boolean = false) {
        if (_state.value !is State.Open) return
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

    /** Sends [bytes] to the shell. Never blocks; ignored unless open: nothing typed while away arrives later. */
    fun write(bytes: ByteArray) {
        val link = link // before the state: a new link is set before the state says Open
        if (_state.value !is State.Open) return
        link.outgoing.trySend(Op.Data(bytes.copyOf()))
    }

    /** The session's open SSH connection while active; null once closed or in pure-fake tests. */
    internal fun activeConnection(): Connection? =
        link.connection?.takeIf { _state.value is State.Open && it.isConnected }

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
        link.outgoing.trySend(Op.Resize(cols, rows))
    }

    /**
     * Closes the shell and the connection; the state becomes `Closed(null)` at once (unless it
     * already was closed remotely), the network part follows on an IO thread. The terminal buffer
     * stays alive — see [detach]. Idempotent; safe to call on the main thread.
     */
    fun close() {
        userClosed.set(true)
        _state.update { if (it is State.Closed) it else State.Closed(null) }
        wake.trySend(Unit)
        closeTransport(link)
        job.cancel()
    }

    /** Whether [reconnect] can bring the ended session back: its connection broke, the shell did not end. */
    val canReconnect: Boolean
        get() = reopen != null && !userClosed.get() && (_state.value as? State.Closed)?.error != null

    /** The user asks for another try after the session gave up. */
    fun reconnect() {
        val prev = _state.value
        if (!canReconnect || !_state.compareAndSet(prev, State.Connecting)) return
        attempt = 0
        brokenSince = System.nanoTime()
        startRetrying((prev as State.Closed).error!!)
    }

    /**
     * The network changed or the app came to the front: a session waiting for its next attempt tries at
     * once, and one that gave up because of the network starts again.
     */
    fun retryNow() {
        when (val s = _state.value) {
            State.Connecting -> wake.trySend(Unit)
            is State.Closed -> if (s.error?.let(::mayPass) == true) reconnect()
            State.Open -> Unit
        }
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

    private suspend fun readLoop(link: Link, again: Boolean) {
        val buf = ByteArray(8192)
        try {
            if (again) show(RESET_SCREEN, RESET_SCREEN.size)
            while (true) {
                val n = link.channel.output.read(buf)
                if (n < 0) break
                if (n > 0) show(buf, n)
            }
            linkEnded(link, null)
        } catch (e: Exception) {
            linkEnded(link, e.toSshError())
        }
    }

    private fun show(bytes: ByteArray, len: Int) {
        pasteTracker.feed(bytes, len)
        backend.feed(bytes, len)
    }

    private suspend fun writeLoop(link: Link) {
        try {
            for (op in link.outgoing) when (op) {
                is Op.Data -> link.channel.input.write(op.bytes)
                is Op.Resize -> link.channel.resize(op.cols, op.rows)
            }
        } catch (e: Exception) {
            linkEnded(link, e.toSshError())
        }
    }

    /** [link] is gone: null for the end of the shell, else why it broke. The first report counts. */
    private fun linkEnded(link: Link, error: SshError?) {
        if (!link.ended.compareAndSet(false, true)) return
        val back = error != null && reopen != null && mayPass(error)
        val next = if (back) State.Connecting else State.Closed(error)
        val wasOpen = _state.compareAndSet(State.Open, next)
        link.outgoing.close()
        closeTransport(link)
        if (!wasOpen) return // closed by the user
        if (error != null) onLost(error)
        _ctrlLatched.value = false
        if (!back) return
        val now = System.nanoTime()
        if (brokenSince == 0L || now - link.since > retry.stableMs * 1_000_000) {
            attempt = 0
            brokenSince = now
        }
        startRetrying(error!!)
    }

    /**
     * Runs in [scope], not in [job]: a user's close must not cancel a connect half way (its connection
     * would leak). The loop sees the changed state and closes what it has just opened.
     */
    private fun startRetrying(first: SshError) {
        while (wake.tryReceive().isSuccess) Unit
        scope.launch(Dispatchers.IO) {
            var error = first
            while (_state.value is State.Connecting) {
                withTimeoutOrNull(retry.waitMs(attempt++)) { wake.receive() }
                if (_state.value !is State.Connecting) return@launch
                val (cols, rows) = lastSize.get()
                try {
                    val (channel, connection) = reopen!!(cols, rows)
                    val new = Link(channel, connection)
                    link = new
                    if (!_state.compareAndSet(State.Connecting, State.Open)) return@launch closeTransport(new)
                    run(new, again = true)
                    val size = lastSize.get()
                    if (size != cols to rows) new.outgoing.trySend(Op.Resize(size.first, size.second))
                    return@launch
                } catch (e: Exception) {
                    error = e.toSshError()
                    val late = System.nanoTime() - brokenSince >= retry.giveUpMs * 1_000_000
                    if (late || !mayPass(error)) _state.compareAndSet(State.Connecting, State.Closed(error))
                }
            }
        }
    }

    /**
     * Closes channel and connection on an IO thread — never on the caller's: a user close comes
     * from the main thread, where sshj's CHANNEL_CLOSE/DISCONNECT write would throw
     * NetworkOnMainThreadException (swallowed) and leave socket, reader and remote shell up.
     * ATOMIC: runs even if the scope is already cancelled.
     */
    private fun closeTransport(link: Link) {
        link.outgoing.close()
        if (!link.transportClosing.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            runCatching { link.channel.close() }
            runCatching { link.connection?.close() }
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

        /**
         * Before the first output of a new shell: what the old program switched on goes off (second
         * screen, cursor keys, mouse, bracketed paste, colours, scroll area), and the new shell starts
         * below what is on the screen. Not `ESC c`, which would clear it, and not mode 1049, which
         * would put the cursor to an old place.
         */
        internal val RESET_SCREEN =
            "\u001b[?1047l\u001b[!p\u001b[?1;1000;1002;1003;1006;2004l\u001b[?25h\u001b[0m\u001b[999;1H\r\n".toByteArray()

        /** Trouble of the network may pass; a refused key or a changed host key does not. */
        internal fun mayPass(e: SshError) =
            e is SshError.Disconnected || e is SshError.Timeout || e is SshError.Unreachable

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
