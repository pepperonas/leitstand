package io.celox.leitstand.iterm

import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.ImageSink
import io.celox.leitstand.images.ImageUploader
import io.celox.leitstand.images.RemoteImage
import io.celox.leitstand.ledger.LedgerAnswer
import io.celox.leitstand.ssh.CommandChannel
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ssh.toSshError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

sealed interface BridgeState {
    /** Connecting over SSH, starting the helper, or waiting for its first tab list. */
    data object Connecting : BridgeState

    /** Tabs sorted: `waiting` first, then by window and tab index. Updates live. */
    data class Ready(val tabs: List<ItermTab>) : BridgeState

    /**
     * Final: the bridge never leaves this state and never reconnects by itself. The UI owns retry /
     * reconnect (close this bridge, open a new one). [cause] is the connection error, if any (for
     * display via the connect error texts; never contains screen contents). [message] is the
     * helper's own explanation from its `error` line, if it sent one (English, no screen contents).
     */
    data class Unavailable(
        val reason: UnavailableReason,
        val cause: Throwable? = null,
        val message: String? = null,
    ) : BridgeState {
        /**
         * The terminal runs but does not answer in time: a computer under heavy load, above all with its screen
         * locked. Nothing to install or restart. A timed-out authentication is not meant: it can wait for a permission.
         */
        val busy: Boolean
            get() = reason == UnavailableReason.ItermNotRunning && message != null &&
                (message == ItermBridge.NO_LIST_IN_TIME || "TimeoutError" in message || "RPC timed out" in message)
    }
}

/** One element of [ItermBridge.watch]: a screen, or — always last — why the watch ended. */
sealed interface WatchUpdate {
    data class Screen(val frame: Frame) : WatchUpdate
    data class Ended(val reason: WatchEnd) : WatchUpdate
}

enum class WatchEnd {
    /** The tab was closed on the Mac (`tab_gone`) or does not exist (`no_such_tab`). */
    TabGone,

    /** [ItermBridge.close] was called. */
    Closed,

    /** The bridge went [BridgeState.Unavailable]; see [ItermBridge.state] for the reason. */
    Unavailable,
}

/** Answer of [ItermBridge.dirs]. */
sealed interface DirsResult {
    /** [truncated]: the helper cut the list at its limit (500). */
    data class Ok(val base: String, val dirs: List<DirEntry>, val truncated: Boolean = false) : DirsResult
    /** The helper does not offer `dirs` (no cap in its hello): it needs an update. */
    data object HelperTooOld : DirsResult
    /** The helper's error [code], or [ItermBridge.CODE_UNAVAILABLE] when the bridge is not running. */
    data class Failed(val code: String) : DirsResult
    data object Timeout : DirsResult
}

/** Answer of [ItermBridge.launch]. */
sealed interface LaunchResult {
    /** [tabId]: the session id of the new tab. */
    data class Ok(val tabId: String) : LaunchResult
    data object HelperTooOld : LaunchResult
    data class Failed(val code: String) : LaunchResult

    /**
     * No answer in time; the agent may still have started. [lateTabId] completes with the tab id
     * if the `launched` reply arrives within the grace period, else (error, bridge ended, grace
     * over) with null.
     */
    class Timeout(val lateTabId: Deferred<String?>) : LaunchResult
}

/** Answer of [ItermBridge.mkdir]. */
sealed interface MkdirResult {
    /** [path]: the resolved path of the created folder on the Mac. */
    data class Ok(val path: String) : MkdirResult
    /** The helper does not offer `mkdir` yet: update `mac/install.sh`. */
    data object HelperTooOld : MkdirResult
    data class Failed(val code: String) : MkdirResult
    data object Timeout : MkdirResult
}

/** Answer of [ItermBridge.rename] and [ItermBridge.closeTab]. */
sealed interface TabManageResult {
    data object Ok : TabManageResult
    /** The helper does not offer `rename` / `close` yet: update `mac/install.sh`. */
    data object HelperTooOld : TabManageResult
    /** [code]: `no_such_tab` (gone meanwhile), `bad_request`, `internal`, or [ItermBridge.CODE_UNAVAILABLE]. */
    data class Failed(val code: String) : TabManageResult
    data object Timeout : TabManageResult
}

/** Answer of [ItermBridge.image]. */
sealed interface ImageResult {
    /** [path]: a copy of the picture on the computer. */
    data class Ok(val path: String) : ImageResult
    data object HelperTooOld : ImageResult
    /** [code]: `no_log`, `no_image`, `no_such_tab`, `internal`, `timeout` or [ItermBridge.CODE_UNAVAILABLE]. */
    data class Failed(val code: String) : ImageResult
}

/** Answer of [ItermBridge.recap]. */
sealed interface RecapResult {
    data class Ok(val recap: Recap) : RecapResult
    data object HelperTooOld : RecapResult
    /** [code]: `no_cli`, `recap_failed`, `recap_busy`, `no_such_tab`, `internal` or [ItermBridge.CODE_UNAVAILABLE]. */
    data class Failed(val code: String) : RecapResult
    data object Timeout : RecapResult
}

/** Answer of [ItermBridge.recall]. */
sealed interface RecallResult {
    /** [failed]: tabs that could not be opened (their folder is gone); they stay in the list. */
    data class Ok(val opened: Int, val failed: Int) : RecallResult
    /** [code]: `recall_busy`, `internal`, `timeout` or [ItermBridge.CODE_UNAVAILABLE]. */
    data class Failed(val code: String) : RecallResult
}

enum class UnavailableReason {
    /** `leitstand-iterm` is not installed or not executable on the host (shell exit 127 / 126). */
    NotInstalled,

    /** A Windows computer that `install.ps1` has not set up: cmd or PowerShell answered, or WSL without the helper. */
    WindowsNotSetUp,

    /**
     * The helper runs but cannot reach iTerm2: iTerm2 not running, its Python API switched off, the
     * helper daemon (LaunchAgent) not running, or no tab list within [ItermBridge.READY_TIMEOUT_MS].
     */
    ItermNotRunning,

    /** The host cannot be reached, or the connection was lost. */
    Unreachable,

    /** Anything else: authentication, refused host key, protocol mismatch, unexpected exit. */
    Failed,
}

/**
 * Client for `leitstand-iterm serve` on one host: starts it over an SSH command channel (no PTY)
 * and turns its JSON lines into [state] and per-tab [watch] flows.
 *
 * Starts connecting at once. All network work runs on [io]; every method is safe on the main
 * thread. Screen contents are never logged.
 */
class ItermBridge(
    val hostId: Long,
    private val connect: suspend () -> Connection,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Called on every state change (any thread, keep it cheap). */
    private val onState: (BridgeState) -> Unit = {},
    /** Called with every new reading of the AI tools' limits (any thread). */
    private val onUsage: (List<ProviderUsage>) -> Unit = {},
    /** Whether the app is in front; the helper and the limits run fast then, slowly otherwise. */
    private val live: StateFlow<Boolean> = MutableStateFlow(true),
    /** How often the limits are read while the app is in front, and while it is not. */
    private val usageLiveMs: Long = USAGE_LIVE_MS,
    private val usageIdleMs: Long = USAGE_IDLE_MS,
    /** Without a tab list this long after the helper started, the bridge gives up. */
    private val readyTimeoutMs: Long = READY_TIMEOUT_MS,
    private val uploader: ImageUploader = ImageUploader(),
) : ImageSink {
    private val _state = MutableStateFlow<BridgeState>(BridgeState.Connecting)
    val state: StateFlow<BridgeState> = _state.asStateFlow()

    private val _caps = MutableStateFlow<Set<String>>(emptySet())

    /** What the helper offers beyond the first v1 set (from its hello); empty until then. */
    val caps: StateFlow<Set<String>> = _caps.asStateFlow()

    private val _usage = MutableStateFlow<List<ProviderUsage>?>(null)

    /** The AI tools' limits on this machine; null until read (or the helper cannot tell). */
    val usage: StateFlow<List<ProviderUsage>?> = _usage.asStateFlow()
    val displayUsage = kotlinx.coroutines.flow.combine(usage, state, ::withTabWarnings)

    /** Reads the limits now; false if the helper did not answer. */
    suspend fun refreshUsage(timeoutMs: Long = USAGE_TIMEOUT_MS): Boolean {
        val r = request(CAP_USAGE, timeoutMs) { BridgeRequest.Usage(it) }
        val e = (r as? Reply.Answer)?.event as? BridgeEvent.Usage ?: return false
        _usage.value = e.providers
        onUsage(e.providers)
        return true
    }

    /** What the agents on this computer used, as far as it changed after [since]. */
    suspend fun ledger(since: Long, timeoutMs: Long = LEDGER_TIMEOUT_MS): LedgerAnswer = when (val r = request(CAP_LEDGER, timeoutMs) { BridgeRequest.Ledger(since, it) }) {
        Reply.TooOld -> LedgerAnswer.TooOld
        is Reply.Answer -> (r.event as? BridgeEvent.Ledger)?.let { LedgerAnswer.Page(it.page) } ?: LedgerAnswer.None
        else -> LedgerAnswer.None
    }

    private val _lost = MutableStateFlow(LostTabs())

    /** Tabs that were open before iTerm2 ended and can be opened again. */
    val lost: StateFlow<LostTabs> = _lost.asStateFlow()

    private val _helper = MutableStateFlow<String?>(null)

    /** The helper's version from its hello; null before it or from a helper too old to say. */
    val helper: StateFlow<String?> = _helper.asStateFlow()

    /** Installs the helper of release [tag] on the machine (see [UpdateResult]). */
    suspend fun update(tag: String = releaseTag(), timeoutMs: Long = UPDATE_TIMEOUT_MS): UpdateResult =
        when (val r = request(CAP_UPDATE, timeoutMs) { BridgeRequest.Update(tag, it) }) {
            Reply.TooOld -> UpdateResult.TooOld
            Reply.NotRunning -> UpdateResult.Failed(null)
            is Reply.TimedOut -> UpdateResult.Failed(null)
            is Reply.Answer -> when (val e = r.event) {
                is BridgeEvent.Updated -> UpdateResult.Done(e.version)
                is BridgeEvent.Error -> UpdateResult.Failed(e.message)
                null -> UpdateResult.Dropped
                else -> UpdateResult.Failed(null)
            }
        }

    private val _backend = MutableStateFlow(Backend.Iterm2)

    /** iTerm2 or tmux, from the helper's hello (iTerm2 until then and for older helpers). */
    val backend: StateFlow<Backend> = _backend.asStateFlow()

    private val _restores = MutableStateFlow(0)

    /**
     * Counts `restored` messages: the helper gave resized windows their size back — on [restore],
     * or by itself after its idle limit (the phone was silent, e.g. off the network). Whoever keeps
     * a window resized must resize again when this ticks.
     */
    val restores: StateFlow<Int> = _restores.asStateFlow()

    /** Parent of all of the bridge's own coroutines; cancelled when the bridge is over. */
    internal val job = SupervisorJob(scope.coroutineContext[Job])
    private val work = CoroutineScope(scope.coroutineContext + job + io)

    private val lock = Any()
    private var closed = false
    private var connection: Connection? = null
    private var channel: CommandChannel? = null
    private var helloSeen = false
    /** The helper's message of its `iterm_unavailable` error, once one arrived. */
    private var itermUnavailable: String? = null
    private val watchers = HashMap<String, Watcher>()
    /** Active wire watcher per tab id; guarded by [lock] and written under [writeMutex]. */
    private val watchedOnWire = HashMap<String, Watcher>()
    /** Pending [history] calls by tab id; completed with null when the bridge ends. */
    private val historyWaiters = HashMap<String, CompletableDeferred<List<List<Run>>?>>()
    /** Pending `dirs`/`launch` by request id; completed with null when the bridge ends. */
    private val replyWaiters = HashMap<String, CompletableDeferred<BridgeEvent?>>()
    private var nextReq = 0L
    private val writeMutex = Mutex()

    private class Watcher {
        var refs = 0
        // Latest frame wins: a slow collector never backs up the reader. The extra slot keeps the
        // last frame when End follows it before the collector caught up.
        val events = MutableSharedFlow<WatchUpdate>(replay = 1, extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }

    init {
        work.launch { run() }
    }

    /**
     * Screens of tab [id]: the current one first, then every change (the helper sends at most 10
     * per second and never re-sends an unchanged screen; a slow collector gets the latest). The last
     * element is always [WatchUpdate.Ended] with the reason, then the flow completes. Several
     * collectors of one id share one subscription; the last one to stop unwatches.
     */
    fun watch(id: String): Flow<WatchUpdate> = flow {
        val (w, shouldSync) = synchronized(lock) {
            when {
                closed -> null
                _state.value is BridgeState.Unavailable -> null
                else -> {
                    val existing = watchers[id]
                    val w = existing ?: Watcher().also { watchers[id] = it }
                    w.refs++
                    w to (existing == null && helloSeen)
                }
            }
        } ?: run {
            emit(WatchUpdate.Ended(if (_state.value is BridgeState.Unavailable) WatchEnd.Unavailable else WatchEnd.Closed))
            return@flow
        }
        try {
            if (shouldSync) syncWatch(id)
            w.events.transformWhile { emit(it); it is WatchUpdate.Screen }.collect { emit(it) }
        } finally {
            val unwatch = synchronized(lock) {
                w.refs--
                if (w.refs == 0 && watchers[id] === w) {
                    watchers.remove(id)
                    !closed && helloSeen
                } else false
            }
            if (unwatch) work.launch { syncWatch(id) }
        }
    }

    /**
     * Uploads over a second exec channel of the bridge's own connection. Neither [lock] nor
     * [writeMutex] is held while it runs, so keystrokes to the helper keep flowing. A connection
     * the bridge already closed is gone from the field; then this throws like a lost connection.
     */
    /** The bridge's open SSH connection while running; null before connect or after [close]. */
    internal fun activeConnection(): Connection? =
        synchronized(lock) { if (closed) null else connection }?.takeIf { it.isConnected }

    override suspend fun uploadImage(file: File, ext: UploadName, onProgress: (Long, Long) -> Unit): RemoteImage {
        val conn = activeConnection()
            ?: throw SshError.Disconnected("not connected")
        return uploader.upload(conn, file, ext, onProgress)
    }

    /** Types [text] into tab [id] as if typed. False if the bridge is not running. */
    suspend fun send(id: String, text: String): Boolean = write(BridgeRequest.Send(id, text))

    /** Sets tab [id]'s window to [cols]×[rows]; the helper restores it on [restore], EOF or exit. */
    suspend fun resize(id: String, cols: Int, rows: Int): Boolean = write(BridgeRequest.Resize(id, cols, rows))

    /** Gives every window the bridge resized its original size back. */
    suspend fun restore(): Boolean = write(BridgeRequest.Restore)

    /**
     * The last [lines] lines of tab [id]'s scrollback, the visible screen included (oldest first).
     * Null on timeout ([timeoutMs] covers the write and the reply), a failed write, an error with
     * this tab id (`no_such_tab`, and also `internal` — e.g. a failed screen stream of the same tab
     * fails a pending load) or `tab_gone` for that tab, or when the bridge ends.
     * One request per tab at a time: a second call while one is pending returns null at once and
     * writes nothing. Cancelling the call removes its waiter; a late reply is then ignored.
     * The protocol has no request id: a late reply to a timed-out request can resolve a retry for
     * the same tab (same tab, slightly older lines).
     */
    suspend fun history(id: String, lines: Int = HISTORY_LINES, timeoutMs: Long = HISTORY_TIMEOUT_MS): List<List<Run>>? {
        val waiter = CompletableDeferred<List<List<Run>>?>()
        val added = synchronized(lock) {
            when {
                closed || _state.value is BridgeState.Unavailable || id in historyWaiters -> false
                else -> { historyWaiters[id] = waiter; true }
            }
        }
        if (!added) return null
        try {
            // One deadline for both: a write waiting behind a stuck one must not outlast it.
            return withTimeoutOrNull(timeoutMs) {
                if (write(BridgeRequest.History(id, lines))) waiter.await() else null
            }
        } finally {
            synchronized(lock) { if (historyWaiters[id] === waiter) historyWaiters.remove(id) }
        }
    }

    /**
     * Direct sub-folders of [base] on the Mac (`~` allowed), inside the user's home. Replies are
     * matched by request id, so it may overlap with other calls.
     */
    suspend fun dirs(base: String, timeoutMs: Long = DIRS_TIMEOUT_MS): DirsResult =
        when (val r = request(CAP_DIRS, timeoutMs) { BridgeRequest.Dirs(base, it) }) {
            Reply.TooOld -> DirsResult.HelperTooOld
            Reply.NotRunning -> DirsResult.Failed(CODE_UNAVAILABLE)
            is Reply.TimedOut -> DirsResult.Timeout
            is Reply.Answer -> when (val e = r.event) {
                is BridgeEvent.Dirs -> DirsResult.Ok(e.base, e.dirs, e.truncated)
                is BridgeEvent.Error -> DirsResult.Failed(e.code)
                else -> DirsResult.Failed(CODE_UNAVAILABLE)
            }
        }

    /**
     * Opens a NEW tab on the Mac, changes into [cwd] and types [command] (empty: only the shell).
     * [LaunchResult.Ok] carries the new tab's id.
     */
    suspend fun launch(
        cwd: String,
        command: String,
        timeoutMs: Long = LAUNCH_TIMEOUT_MS,
        graceMs: Long = LAUNCH_GRACE_MS,
    ): LaunchResult =
        when (val r = request(CAP_LAUNCH, timeoutMs, graceMs) { BridgeRequest.Launch(cwd, command, it) }) {
            Reply.TooOld -> LaunchResult.HelperTooOld
            Reply.NotRunning -> LaunchResult.Failed(CODE_UNAVAILABLE)
            is Reply.TimedOut -> LaunchResult.Timeout(lateTabId(r.late))
            is Reply.Answer -> when (val e = r.event) {
                is BridgeEvent.Launched -> LaunchResult.Ok(e.id)
                is BridgeEvent.Error -> LaunchResult.Failed(e.code)
                else -> LaunchResult.Failed(CODE_UNAVAILABLE)
            }
        }

    /**
     * Creates a new visible folder [name] inside [parent] on the Mac (within the user's home).
     */
    suspend fun mkdir(parent: String, name: String, timeoutMs: Long = DIRS_TIMEOUT_MS): MkdirResult =
        when (val r = request(CAP_MKDIR, timeoutMs) { BridgeRequest.Mkdir(parent, name, it) }) {
            Reply.TooOld -> MkdirResult.HelperTooOld
            Reply.NotRunning -> MkdirResult.Failed(CODE_UNAVAILABLE)
            is Reply.TimedOut -> MkdirResult.Timeout
            is Reply.Answer -> when (val e = r.event) {
                is BridgeEvent.Mkdir -> MkdirResult.Ok(e.path)
                is BridgeEvent.Error -> MkdirResult.Failed(e.code)
                else -> MkdirResult.Failed(CODE_UNAVAILABLE)
            }
        }

    /**
     * Renames session [id] in iTerm2 to [name] (cleaned with [TabName.clean]; an empty result is
     * refused without asking). The new title comes back through the normal tab list.
     */
    suspend fun rename(id: String, name: String, timeoutMs: Long = MANAGE_TIMEOUT_MS): TabManageResult {
        val clean = TabName.clean(name)
        if (clean.isEmpty()) return TabManageResult.Failed(CODE_BAD_REQUEST)
        return manageResult(request(CAP_RENAME, timeoutMs) { BridgeRequest.Rename(id, clean, it) })
    }

    /** Closes session [id] in iTerm2 (a running program ends); it then leaves the tab list. */
    suspend fun closeTab(id: String, timeoutMs: Long = MANAGE_TIMEOUT_MS): TabManageResult =
        manageResult(request(CAP_CLOSE, timeoutMs) { BridgeRequest.Close(id, it) })

    /** Moves the tab of session [id] right before or after the tab of [to], in iTerm2 itself. */
    suspend fun moveTab(id: String, to: String, before: Boolean, timeoutMs: Long = MANAGE_TIMEOUT_MS): TabManageResult =
        manageResult(request(CAP_MOVE, timeoutMs) { BridgeRequest.Move(id, to, before, it) })

    /** Sets the tab colour of session [id] (0xRRGGBB), or removes it (null), in iTerm2 itself. */
    suspend fun setTabColor(id: String, color: Int?, timeoutMs: Long = MANAGE_TIMEOUT_MS): TabManageResult =
        manageResult(request(CAP_COLOR, timeoutMs) { BridgeRequest.SetColor(id, color, it) })

    /** Fire: the helper asks session [id] once an hour whether everything is done, until [on] is false. */
    suspend fun setKeep(id: String, on: Boolean, timeoutMs: Long = MANAGE_TIMEOUT_MS): TabManageResult =
        manageResult(request(CAP_KEEP, timeoutMs) { BridgeRequest.Keep(id, on, java.util.Locale.getDefault().language, it) })

    /** Has an AI CLI on the host summarise session [id] and suggest the next prompt; takes 10 to 30 s. */
    suspend fun recap(id: String, tools: List<Tool>, timeoutMs: Long = RECAP_TIMEOUT_MS): RecapResult =
        when (val r = request(CAP_RECAP, timeoutMs) { BridgeRequest.Recap(id, java.util.Locale.getDefault().language, tools, it) }) {
            Reply.TooOld -> RecapResult.HelperTooOld
            Reply.NotRunning -> RecapResult.Failed(CODE_UNAVAILABLE)
            is Reply.TimedOut -> RecapResult.Timeout
            is Reply.Answer -> when (val e = r.event) {
                is BridgeEvent.Recapped -> RecapResult.Ok(e.recap)
                is BridgeEvent.Error -> RecapResult.Failed(e.code)
                else -> RecapResult.Failed(CODE_UNAVAILABLE)
            }
        }

    /** Has the helper copy the picture behind `[Image #number]` of session [id] out of its log. */
    suspend fun image(id: String, number: Int, timeoutMs: Long = IMAGE_TIMEOUT_MS): ImageResult =
        when (val r = request(CAP_IMAGE, timeoutMs) { BridgeRequest.Image(id, number, it) }) {
            Reply.TooOld -> ImageResult.HelperTooOld
            Reply.NotRunning -> ImageResult.Failed(CODE_UNAVAILABLE)
            is Reply.TimedOut -> ImageResult.Failed("timeout")
            is Reply.Answer -> when (val e = r.event) {
                is BridgeEvent.Image -> ImageResult.Ok(e.path)
                is BridgeEvent.Error -> ImageResult.Failed(e.code)
                else -> ImageResult.Failed(CODE_UNAVAILABLE)
            }
        }

    /** Opens the lost tabs [ids] again; one after another, so many take a while. */
    suspend fun recall(ids: List<String>, timeoutMs: Long = RECALL_BASE_MS + ids.size * RECALL_EACH_MS): RecallResult =
        when (val r = request(CAP_RECALL, timeoutMs) { BridgeRequest.Recall(ids, it) }) {
            Reply.TooOld, Reply.NotRunning -> RecallResult.Failed(CODE_UNAVAILABLE)
            is Reply.TimedOut -> RecallResult.Failed("timeout")
            is Reply.Answer -> when (val e = r.event) {
                is BridgeEvent.Recalled -> RecallResult.Ok(e.opened, e.failed)
                is BridgeEvent.Error -> RecallResult.Failed(e.code)
                else -> RecallResult.Failed(CODE_UNAVAILABLE)
            }
        }

    /** Stops offering the lost tabs. */
    suspend fun forgetLost(timeoutMs: Long = MANAGE_TIMEOUT_MS): TabManageResult =
        manageResult(request(CAP_RECALL, timeoutMs) { BridgeRequest.Forget(it) })

    private fun manageResult(r: Reply): TabManageResult = when (r) {
        Reply.TooOld -> TabManageResult.HelperTooOld
        Reply.NotRunning -> TabManageResult.Failed(CODE_UNAVAILABLE)
        is Reply.TimedOut -> TabManageResult.Timeout
        is Reply.Answer -> when (val e = r.event) {
            is BridgeEvent.Renamed, is BridgeEvent.Closed, is BridgeEvent.Moved, is BridgeEvent.Colored,
            is BridgeEvent.Kept, is BridgeEvent.Forgotten -> TabManageResult.Ok
            is BridgeEvent.Error -> TabManageResult.Failed(e.code)
            else -> TabManageResult.Failed(CODE_UNAVAILABLE)
        }
    }

    /** The tab id of a late `launched` reply; null for an error, the bridge ending or no reply. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun lateTabId(late: Deferred<BridgeEvent?>): Deferred<String?> {
        val id = CompletableDeferred<String?>()
        late.invokeOnCompletion { cause ->
            id.complete(if (cause == null) (late.getCompleted() as? BridgeEvent.Launched)?.id else null)
        }
        return id
    }

    private sealed interface Reply {
        data object TooOld : Reply
        data object NotRunning : Reply
        /** [late]: the reply if it still comes within the grace period, else null. */
        class TimedOut(val late: Deferred<BridgeEvent?>) : Reply
        /** [event]: the reply (Dirs, Launched or Error), or null when the bridge ended meanwhile. */
        data class Answer(val event: BridgeEvent?) : Reply
    }

    private suspend fun request(cap: String, timeoutMs: Long, graceMs: Long = 0, make: (String) -> BridgeRequest): Reply {
        val waiter = CompletableDeferred<BridgeEvent?>()
        val req = synchronized(lock) {
            when {
                closed || _state.value is BridgeState.Unavailable || !helloSeen -> return Reply.NotRunning
                cap !in _caps.value -> return Reply.TooOld
                else -> "r${++nextReq}".also { replyWaiters[it] = waiter }
            }
        }
        var keepWaiter = false
        try {
            var wrote = true
            // One deadline for both: a write waiting behind a stuck one must not outlast it.
            val event = withTimeoutOrNull(timeoutMs) {
                wrote = write(make(req))
                if (wrote) waiter.await() else null
            }
            return when {
                !wrote -> Reply.NotRunning
                event != null -> Reply.Answer(event)
                waiter.isCompleted -> Reply.Answer(null) // the bridge ended meanwhile
                else -> {
                    // Keep the request id a while: a late reply still says which tab started.
                    keepWaiter = graceMs > 0
                    val late = CompletableDeferred<BridgeEvent?>()
                    if (keepWaiter) {
                        // ATOMIC: runs (and its finally completes `late`) even if the bridge ends first.
                        work.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
                            try {
                                late.complete(withTimeoutOrNull(graceMs) { waiter.await() })
                            } finally {
                                late.complete(null)
                                synchronized(lock) { if (replyWaiters[req] === waiter) replyWaiters.remove(req) }
                            }
                        }
                    } else {
                        late.complete(null)
                    }
                    Reply.TimedOut(late)
                }
            }
        } finally {
            if (!keepWaiter) synchronized(lock) { if (replyWaiters[req] === waiter) replyWaiters.remove(req) }
        }
    }

    /** Sign of life for the helper's idle restore (see mac/README.md). */
    suspend fun ping(): Boolean = write(BridgeRequest.Ping)

    /**
     * Ends the bridge: stdin EOF first (the helper restores window sizes), then the channel and the
     * connection — all off the caller's thread. Watch flows complete.
     */
    fun close() {
        val (ch, conn) = synchronized(lock) {
            if (closed) return
            closed = true
            (channel to connection).also { channel = null; connection = null }
        }
        endWatchers(if (_state.value is BridgeState.Unavailable) WatchEnd.Unavailable else WatchEnd.Closed)
        endHistories()
        if (ch == null && conn == null) {
            // Still connecting (or connect failed): cancel the connect. SshjClient tears its socket
            // down on cancellation; should a connection still come back, run() closes it.
            job.cancel()
            return
        }
        scope.launch(NonCancellable + io) {
            try {
                if (ch != null) {
                    runCatching { ch.close() }
                    withTimeoutOrNull(CommandChannel.CLOSE_GRACE_MS + 1_000) { ch.closed.first() }
                }
                conn?.let { runCatching { it.close() } }
            } finally {
                job.cancel()
            }
        }
    }

    /**
     * Aligns the wire subscription of tab [id] with [watchers] under [writeMutex], so a late
     * `Unwatch` from a finished collector can never overtake a fresh `Watch` for the same tab.
     */
    private suspend fun syncWatch(id: String, forceRewatch: Boolean = false) = withContext(io) {
        writeMutex.withLock {
            val (req, ch, targetWatcher) = synchronized(lock) {
                if (closed || !helloSeen || _state.value is BridgeState.Unavailable) return@withLock
                val ch = channel ?: return@withLock
                val current = watchers[id]
                val onWire = watchedOnWire[id]
                val next = when {
                    current != null && (forceRewatch || onWire !== current) -> BridgeRequest.Watch(id)
                    current == null && onWire != null -> BridgeRequest.Unwatch(id)
                    else -> null
                }
                Triple(next, ch, current)
            }
            if (req == null) return@withLock
            val bytes = BridgeProtocol.encode(req).toByteArray(Charsets.UTF_8)
            val ok = try {
                ch.stdin.write(bytes)
                true
            } catch (_: IOException) {
                false
            }
            if (ok) {
                synchronized(lock) {
                    when (req) {
                        is BridgeRequest.Watch -> {
                            if (targetWatcher != null && watchers[id] === targetWatcher) {
                                watchedOnWire[id] = targetWatcher
                            }
                        }
                        is BridgeRequest.Unwatch -> if (watchers[id] == null) watchedOnWire.remove(id)
                        else -> Unit
                    }
                }
            }
        }
    }

    private suspend fun write(req: BridgeRequest): Boolean = withContext(io) {
        val bytes = BridgeProtocol.encode(req).toByteArray(Charsets.UTF_8)
        writeMutex.withLock {
            val ch = synchronized(lock) { if (closed) null else channel } ?: return@withLock false
            try {
                ch.stdin.write(bytes)
                true
            } catch (e: IOException) {
                false
            }
        }
    }

    private suspend fun run() {
        try {
            runSession()
        } finally {
            // The bridge is over (ended, failed or closed): nothing of it may outlive this.
            job.cancel()
        }
    }

    private suspend fun runSession() {
        val conn = try {
            connect()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Keep the original as cause: the connect error texts recognise e.g. a locked key.
            val err = e.toSshError()
            fail(if (err.isNetworkLoss()) UnavailableReason.Unreachable else UnavailableReason.Failed, e)
            return
        }
        if (synchronized(lock) { closed }) { withContext(NonCancellable) { runCatching { conn.close() } }; return }
        val ch = try {
            conn.openCommand(COMMAND)
        } catch (e: CancellationException) {
            runCatching { conn.close() }
            throw e
        } catch (e: Throwable) {
            runCatching { conn.close() }
            val err = e.toSshError()
            fail(if (err.isNetworkLoss()) UnavailableReason.Unreachable else UnavailableReason.Failed, e)
            return
        }
        val lateClose = synchronized(lock) {
            if (closed) true else { channel = ch; connection = conn; false }
        }
        if (lateClose) {
            withContext(NonCancellable) {
                runCatching { ch.close() }
                withTimeoutOrNull(CommandChannel.CLOSE_GRACE_MS + 1_000) { ch.closed.first() }
                runCatching { conn.close() }
            }
            return
        }
        // A helper (or daemon) that hangs would leave the bridge in Connecting for ever.
        val readyTimer = work.launch {
            delay(readyTimeoutMs)
            if (_state.value is BridgeState.Connecting) fail(UnavailableReason.ItermNotRunning, null, NO_LIST_IN_TIME.takeIf { synchronized(lock) { helloSeen } })
        }
        val reader = work.launch {
            try {
                runInterruptible { readLines(ch.stdout) { handle(BridgeProtocol.parse(it)) } }
            } catch (e: IOException) {
                // Connection lost; the exit status (null) decides the state.
            }
        }
        val exit = ch.closed.first()
        // Let the last lines (e.g. iterm_unavailable) arrive before deciding why it ended.
        withTimeoutOrNull(1_000) { reader.join() }
        reader.cancel()
        readyTimer.cancel()
        if (synchronized(lock) { closed }) return
        val reason = when {
            synchronized(lock) { itermUnavailable != null } || exit == EXIT_ITERM_UNAVAILABLE -> UnavailableReason.ItermNotRunning
            // The shell's "not found" (127) / "not executable" (126); the helper never uses these.
            exit == 127 || exit == 126 -> if (conn.isWindows) UnavailableReason.WindowsNotSetUp else UnavailableReason.NotInstalled
            exit == null -> UnavailableReason.Unreachable
            // cmd and PowerShell end with 1 when they cannot make sense of the command.
            conn.isWindows && !synchronized(lock) { helloSeen } -> UnavailableReason.WindowsNotSetUp
            else -> UnavailableReason.Failed
        }
        fail(reason, null, synchronized(lock) { itermUnavailable })
    }

    private fun handle(e: BridgeEvent) {
        when (e) {
            is BridgeEvent.Hello -> {
                if (e.version != BridgeProtocol.VERSION) {
                    fail(UnavailableReason.Failed, null)
                    return
                }
                _caps.value = e.caps
                _backend.value = e.backend
                _helper.value = e.helper
                val (firstHello, ids) = synchronized(lock) {
                    val first = !helloSeen
                    helloSeen = true
                    first to watchers.keys.toList()
                }
                if (!firstHello) return
                work.launch {
                    write(BridgeRequest.List)
                    ids.forEach { syncWatch(it) }
                }
                // The helper polls tabs fast while the app is in front and slowly behind it.
                if (CAP_PACE in e.caps) work.launch {
                    live.collect { write(BridgeRequest.Pace(it)) }
                }
                // The limits change slowly: often enough in front, seldom behind; fresh on return.
                if (CAP_USAGE in e.caps) work.launch {
                    while (true) {
                        refreshUsage()
                        if (live.value) {
                            delay(usageLiveMs)
                        } else {
                            withTimeoutOrNull(usageIdleMs) { live.first { it } }
                        }
                    }
                }
            }
            is BridgeEvent.Tabs -> {
                val next = BridgeState.Ready(sorted(e.tabs))
                val set = synchronized(lock) {
                    (!closed && _state.value !is BridgeState.Unavailable).also { if (it) _state.value = next }
                }
                if (set) onState(next)
            }
            is BridgeEvent.FrameEvent -> synchronized(lock) { watchers[e.frame.id] }?.events?.tryEmit(WatchUpdate.Screen(e.frame))
            is BridgeEvent.History -> resolveHistory(e.id, e.lines)
            is BridgeEvent.TabGone -> {
                endWatcher(e.id, WatchEnd.TabGone)
                resolveHistory(e.id, null)
            }
            is BridgeEvent.Dirs -> e.req?.let { resolveReply(it, e) }
            is BridgeEvent.Launched -> resolveReply(e.req, e)
            is BridgeEvent.Mkdir -> resolveReply(e.req, e)
            is BridgeEvent.Renamed -> resolveReply(e.req, e)
            is BridgeEvent.Closed -> resolveReply(e.req, e)
            is BridgeEvent.Moved -> resolveReply(e.req, e)
            is BridgeEvent.Colored -> resolveReply(e.req, e)
            is BridgeEvent.Kept -> resolveReply(e.req, e)
            is BridgeEvent.Lost -> _lost.value = e.lost
            is BridgeEvent.Recalled -> resolveReply(e.req, e)
            is BridgeEvent.Forgotten -> resolveReply(e.req, e)
            is BridgeEvent.Usage -> resolveReply(e.req, e)
            is BridgeEvent.Image -> resolveReply(e.req, e)
            is BridgeEvent.Ledger -> resolveReply(e.req, e)
            is BridgeEvent.Recapped -> resolveReply(e.req, e)
            is BridgeEvent.Updated -> resolveReply(e.req, e)
            // A reply to a dirs/launch request concerns only that request.
            is BridgeEvent.Error -> if (e.req != null) {
                resolveReply(e.req, e)
            } else {
                when (e.code) {
                    "no_such_tab" -> e.id?.let {
                        endWatcher(it, WatchEnd.TabGone)
                        resolveHistory(it, null)
                    }
                    // The helper drops a watch whose screen stream failed and reports `internal` with
                    // the id (a failed send looks the same). Re-watching is harmless either way: it
                    // restarts the stream, or ends with no_such_tab if the tab is gone.
                    // Delayed, so a stream that fails at once cannot turn into a tight loop.
                    "internal" -> e.id?.let { id ->
                        resolveHistory(id, null)
                        work.launch {
                            delay(REWATCH_DELAY_MS)
                            if (synchronized(lock) { id in watchers && !closed }) syncWatch(id, forceRewatch = true)
                        }
                    }
                    "iterm_unavailable" -> {
                        val msg = e.message.ifBlank { null }
                        synchronized(lock) { itermUnavailable = msg ?: "" }
                        fail(UnavailableReason.ItermNotRunning, null, msg)
                    }
                }
            }
            BridgeEvent.Restored -> _restores.update { it + 1 }
            is BridgeEvent.Sent, is BridgeEvent.Resized,
            BridgeEvent.Pong, is BridgeEvent.Unknown -> Unit
        }
    }

    /** Moves to [BridgeState.Unavailable] once, ends all watches and releases the transport. */
    private fun fail(reason: UnavailableReason, cause: Throwable?, message: String? = null) {
        val next = BridgeState.Unavailable(reason, cause, message?.ifBlank { null })
        synchronized(lock) {
            if (closed || _state.value is BridgeState.Unavailable) return
            _state.value = next
        }
        onState(next)
        close()
    }

    private fun endWatcher(id: String, why: WatchEnd) {
        val w = synchronized(lock) {
            watchedOnWire.remove(id)
            watchers.remove(id)
        } ?: return
        w.events.tryEmit(WatchUpdate.Ended(why))
    }

    private fun resolveHistory(id: String, lines: List<List<Run>>?) {
        synchronized(lock) { historyWaiters.remove(id) }?.complete(lines)
    }

    private fun endHistories() {
        val all = synchronized(lock) { historyWaiters.values.toList().also { historyWaiters.clear() } }
        all.forEach { it.complete(null) }
        val replies = synchronized(lock) { replyWaiters.values.toList().also { replyWaiters.clear() } }
        replies.forEach { it.complete(null) }
    }

    /** A reply whose request is no longer waited for (timed out, cancelled) is dropped. */
    private fun resolveReply(req: String, e: BridgeEvent) {
        synchronized(lock) { replyWaiters.remove(req) }?.complete(e)
    }

    private fun endWatchers(why: WatchEnd) {
        val all = synchronized(lock) {
            watchedOnWire.clear()
            watchers.values.toList().also { watchers.clear() }
        }
        all.forEach { it.events.tryEmit(WatchUpdate.Ended(why)) }
    }

    private fun SshError.isNetworkLoss(): Boolean =
        this is SshError.Unreachable || this is SshError.Timeout || this is SshError.Disconnected

    companion object {
        /** Started through the user's login shell by sshd's exec. */
        const val COMMAND = "\"\$HOME/.local/bin/leitstand-iterm\" serve"
        const val EXIT_ITERM_UNAVAILABLE = 3
        /** Our own message: the helper answered, but no tab list came within [READY_TIMEOUT_MS]. */
        const val NO_LIST_IN_TIME = "no tab list in time"
        const val REWATCH_DELAY_MS = 500L
        /** Lines a [history] call asks for (the helper allows up to 2000). */
        const val HISTORY_LINES = 1000

        /** A [history] call without a reply this long returns null. */
        const val HISTORY_TIMEOUT_MS = 5_000L

        const val CAP_DIRS = "dirs"
        const val CAP_LAUNCH = "launch"
        const val CAP_MKDIR = "mkdir"
        const val CAP_RENAME = "rename"
        const val CAP_CLOSE = "close"
        const val CAP_MOVE = "move"
        const val CAP_COLOR = "color"
        const val CAP_KEEP = "keep"
        /** Screen, lock and sound, on a channel of their own: [ComputerControl]. */
        const val CAP_CONTROL = "control"
        const val CAP_RECALL = "recall"
        const val RECALL_BASE_MS = 15_000L
        const val RECALL_EACH_MS = 5_000L
        const val CAP_USAGE = "usage"
        const val CAP_RECAP = "recap"
        const val CAP_IMAGE = "image"
        const val CAP_LEDGER = "ledger"
        const val IMAGE_TIMEOUT_MS = 30_000L
        /** Longer than the helper needs when all three CLIs run into its 90 s limit. */
        const val RECAP_TIMEOUT_MS = 290_000L
        const val CAP_UPDATE = "update"
        /** Download and pip install can take a while on a slow line. */
        const val UPDATE_TIMEOUT_MS = 180_000L

        /** This app's GitHub release, whose helper the update installs. */
        fun releaseTag(): String = "v" + io.celox.leitstand.BuildConfig.VERSION_NAME
        const val USAGE_LIVE_MS = 30_000L
        const val USAGE_IDLE_MS = 5 * 60_000L
        const val CAP_PACE = "pace"
        /** Claude's endpoint and `agy usage` may take a while (the helper allows 10 s and 20 s). */
        const val USAGE_TIMEOUT_MS = 40_000L
        private const val LEDGER_TIMEOUT_MS = 30_000L

        /** A name that is empty once cleaned ([TabName.clean]); never sent. */
        const val CODE_BAD_REQUEST = "bad_request"

        /** Renaming or closing is one iTerm2 call. */
        const val MANAGE_TIMEOUT_MS = 10_000L

        /** [DirsResult.Failed] / [LaunchResult.Failed] code when the bridge is not running or ended. */
        const val CODE_UNAVAILABLE = "unavailable"

        /** Listing may touch a slow disk. */
        const val DIRS_TIMEOUT_MS = 10_000L

        /** iTerm2 has to open a tab (or a window) first. */
        const val LAUNCH_TIMEOUT_MS = 15_000L

        /** After a launch timeout, a late `launched` reply still counts this long. */
        const val LAUNCH_GRACE_MS = 60_000L

        /** The daemon waits up to 12 s for iTerm2 and then reports; this is the backstop. */
        const val READY_TIMEOUT_MS = 20_000L

        /** A line longer than this is skipped (a full 1000×1000 frame stays well below it). */
        const val MAX_LINE_BYTES = 8 * 1024 * 1024

        /** iTerm2's own order: window by window, tab by tab (moved tabs show where they are). */
        val TAB_ORDER: Comparator<ItermTab> = compareBy<ItermTab> { it.window }.thenBy { it.tab }

        fun sorted(tabs: List<ItermTab>): List<ItermTab> = tabs.sortedWith(TAB_ORDER)

        /** Splits [input] at '\n' and decodes each line as UTF-8 (multi-byte chars never split). Blocking. */
        internal fun readLines(input: InputStream, onLine: (String) -> Unit) {
            val buf = ByteArray(16 * 1024)
            val line = ByteArrayOutputStream()
            var skipping = false
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                var start = 0
                for (i in 0 until n) {
                    if (buf[i] != '\n'.code.toByte()) continue
                    if (!skipping) {
                        line.write(buf, start, i - start)
                        onLine(line.toString(Charsets.UTF_8.name()))
                    }
                    line.reset()
                    skipping = false
                    start = i + 1
                }
                if (!skipping) {
                    line.write(buf, start, n - start)
                    if (line.size() > MAX_LINE_BYTES) { line.reset(); skipping = true }
                }
            }
        }
    }
}


internal fun withTabWarnings(usage: List<ProviderUsage>?, state: BridgeState): List<ProviderUsage>? {
    if (state !is BridgeState.Ready || state.tabs.none { it.tool == Tool.Claude && it.hint == "subscription" }) return usage
    val current = usage.orEmpty()
    val row = current.firstOrNull { it.tool == Tool.Claude } ?: ProviderUsage(Tool.Claude, UsageState.Unavailable)
    return current.filterNot { it.tool == Tool.Claude } + row.copy(subscriptionWarning = true)
}
