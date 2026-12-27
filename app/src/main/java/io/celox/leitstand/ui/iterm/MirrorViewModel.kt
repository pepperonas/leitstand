package io.celox.leitstand.ui.iterm

import androidx.lifecycle.ViewModel
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.celox.leitstand.AppContainer
import io.celox.leitstand.R
import io.celox.leitstand.ui.UiText
import androidx.lifecycle.viewModelScope
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.AgentContextEngine
import io.celox.leitstand.iterm.Interaction
import io.celox.leitstand.iterm.PromptDrafts
import io.celox.leitstand.iterm.PromptExcerpt
import io.celox.leitstand.iterm.PromptOptimizeContext
import io.celox.leitstand.iterm.PromptOptimizeResult
import io.celox.leitstand.iterm.PromptOptimizer
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.Frame
import io.celox.leitstand.iterm.FrameAnsi
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.TabManageResult
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Run
import io.celox.leitstand.iterm.ImageResult
import io.celox.leitstand.iterm.SessionRef
import io.celox.leitstand.iterm.SessionRefs
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.images.ImagePolicy
import io.celox.leitstand.images.ImageSink
import io.celox.leitstand.images.PendingShare
import io.celox.leitstand.images.PreparedAttachment
import io.celox.leitstand.images.UploadProgress
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ui.images.imageErrorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import android.net.Uri
import io.celox.leitstand.iterm.WatchEnd
import io.celox.leitstand.iterm.WatchUpdate
import io.celox.leitstand.session.TerminalBackend
import io.celox.leitstand.session.TerminalBackendFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The emulator one mirrored frame size is drawn into. Freed once the view model let go of it
 * ([detach]) AND no `Terminal` composable renders it any more ([holdTerminal]/[dropTerminal]),
 * the same pattern as [io.celox.leitstand.session.TerminalSession]. Main thread only.
 */
class MirrorTerminal internal constructor(
    private val backend: TerminalBackend,
    val cols: Int,
    val rows: Int,
) {
    private var holds = 0
    private var detached = false
    private var released = false

    val emulator get() = backend.emulator

    fun feed(bytes: ByteArray) { if (!released) backend.feed(bytes, bytes.size) }
    fun holdTerminal() { if (!released) holds++ }
    fun dropTerminal() { if (holds > 0) holds--; releaseIfDue() }
    internal fun detach() { detached = true; releaseIfDue() }

    private fun releaseIfDue() {
        if (detached && holds == 0 && !released) {
            released = true
            backend.close()
        }
    }
}

sealed interface MirrorStatus {
    data object Connecting : MirrorStatus
    data object Live : MirrorStatus
    /** The tab was closed on the Mac (or never existed). */
    data object TabGone : MirrorStatus
    /** The bridge ended; [state] says why (null: closed, e.g. the app went to the background). */
    data class Disconnected(val state: BridgeState.Unavailable?) : MirrorStatus
}

/** The tab's scrollback, shown frozen instead of the live picture. */
sealed interface MirrorHistory {
    /** The live picture. */
    data object Off : MirrorHistory

    /** Requested; the live picture stays until the lines arrive. */
    data object Loading : MirrorHistory

    /**
     * [lines]: oldest first, the visible screen included, trailing blank lines dropped.
     * [newBelow]: a newer screen arrived since. [agentWaiting]: the tab's agent waits for an answer.
     */
    data class Shown(val lines: List<List<Run>>, val newBelow: Boolean, val agentWaiting: Boolean) : MirrorHistory
}

data class OptimizedPromptEvent(
    val token: Int,
    val optimized: String,
    val original: String,
)

data class MirrorUi(
    val status: MirrorStatus = MirrorStatus.Connecting,
    val title: String? = null,
    val tool: Tool? = null,
    val phoneFormat: Boolean = false,
    /** For connect error texts. */
    val hostname: String? = null,
    /** Open tabs of this host (waiting ones first), for switching without leaving the mirror. */
    val tabs: List<ItermTab> = emptyList(),
    /** Requests the helper offers beyond v1 (`rename`, `close` …); empty while not connected. */
    val caps: Set<String> = emptySet(),
    /** The AI tools' usage limits on this host; null until the helper read them. */
    val usage: List<io.celox.leitstand.iterm.ProviderUsage>? = null,
)

/**
 * Mirrors iTerm2 tab [tabId] of host [hostId]: frames go through [FrameAnsi] into an emulator of
 * the frame's size (a new one when the size changes); keyboard, agent keys and prompts go back
 * through [ItermBridge.send]. Phone formatting only changes the local viewport.
 *
 * The bridge comes from [registry]; when it is replaced (retry, app back from the background) the
 * view re-watches the new one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MirrorViewModel(
    val hostId: Long,
    val tabId: String,
    private val registry: BridgeRegistry,
    private val hostLookup: suspend (Long) -> HostEntity?,
    private val backends: TerminalBackendFactory,
    /** Copies a picked image into the cache and makes it sendable (the production one is `ImagePreparer.prepare`). */
    private val prepare: suspend (Uri) -> PreparedAttachment,
    /** Deletes a prepared image's file (`ImagePreparer.discard`). */
    private val discard: (PreparedAttachment) -> Unit,
    /** Pause between the pasted image block and its Enter; see [PROMPT_SUBMIT_DELAY_MS]. */
    private val submitDelayMs: Long = PROMPT_SUBMIT_DELAY_MS,
    private val render: CoroutineDispatcher = Dispatchers.Default,
    /** Images shared from other apps: this view model, the one opened by the user's tap, takes them once. */
    private val pendingShare: PendingShare? = null,
    initialPhoneFormat: Boolean = false,
    /** Copies a picked file or recording unchanged (`ImagePreparer.prepareFile`). */
    private val prepareFile: suspend (Uri) -> PreparedAttachment = prepare,
    /** Rewrites a draft prompt with full session + workspace context over SSH. */
    private val optimizeRunner: (suspend (ItermBridge, PromptOptimizeContext) -> PromptOptimizeResult)? = null,
    /** Process-wide unsent prompt draft store per `(hostId, tabId)`. */
    private val promptDrafts: PromptDrafts = PromptDrafts(),
) : ViewModel() {

    /** Saved unsent draft for this session when opening or returning to the mirror view. */
    val initialDraft: String = promptDrafts.get(hostId, tabId)

    /** Persists the current unsent prompt draft in memory for `(hostId, tabId)`. */
    fun updateDraft(text: String) {
        promptDrafts.set(hostId, tabId, text)
    }

    /** Declared before the init blocks that start collecting: the first frame may arrive at once. */
    private var shareOffered = false

    private val _ui = MutableStateFlow(MirrorUi(phoneFormat = initialPhoneFormat))
    val ui: StateFlow<MirrorUi> = _ui.asStateFlow()

    private val _terminal = MutableStateFlow<MirrorTerminal?>(null)
    val terminal: StateFlow<MirrorTerminal?> = _terminal.asStateFlow()

    private val _history = MutableStateFlow<MirrorHistory>(MirrorHistory.Off)
    /** Scrollback state; opened by [openHistory], closed by [closeHistory] and by every input. */
    val history: StateFlow<MirrorHistory> = _history.asStateFlow()
    private var historyJob: Job? = null
    /** iTerm2 or tmux, for a title before the tab's own one is known. */
    fun backendNow(): io.celox.leitstand.iterm.Backend =
        registry.bridge(hostId)?.backend?.value ?: io.celox.leitstand.iterm.Backend.Iterm2

    /** Whether the tab's agent waits, from the bridge's tab list. Main thread. */
    private var tabWaiting = false

    private val _cursor = MutableStateFlow(0 to 0)
    /** Cursor (column to row) of the last frame: a view wider than the screen pans to it. */
    val cursor: StateFlow<Pair<Int, Int>> = _cursor.asStateFlow()

    private val _frame = MutableStateFlow<Frame?>(null)

    /** The newest screen of the tab, for the wrapped phone view ([ReflowView]). */
    val frame: StateFlow<Frame?> = _frame.asStateFlow()

    private val _suggestedPrompt = MutableStateFlow<String?>(null)
    /** Ghost / suggested prompt visible on the terminal's input line, if any (copied into [PromptEditor] on `Tab`). */
    val suggestedPrompt: StateFlow<String?> = _suggestedPrompt.asStateFlow()

    private var lastFrame: Frame? = null
    private val _interaction = MutableStateFlow(Interaction.Normal)
    val interaction = _interaction.asStateFlow()
    private val epoch = androidx.compose.runtime.mutableLongStateOf(0L)
    private var generation: Long
        get() = epoch.longValue
        set(value) { epoch.longValue = value }
    private val _issue = MutableStateFlow<Int?>(null)
    val issue = _issue.asStateFlow()

    private fun updateInteraction(frame: Frame) {
        val tail = PromptExcerpt.plain(frame.lines.takeLast(28)).joinToString(" ") { it.trim() }
        _issue.value = when {
            _ui.value.tool == Tool.Claude && claudeSubscriptionBlocked(tail) -> R.string.issue_subscription
            _ui.value.tool == Tool.Agy && tail.contains("quota limit reached", true) &&
                tail.contains("Switch model", true) && tail.contains("Navigate", true) -> R.string.issue_model
            else -> null
        }
        val next = AgentContextEngine.detect(_ui.value.tool, PromptExcerpt.plain(frame.lines.takeLast(24)), tabWaiting)
        if (next != _interaction.value) generation++
        _interaction.value = next
    }

    fun controlGeneration() = generation
    suspend fun control(text: String, expected: Long): Boolean {
        if (_ui.value.status != MirrorStatus.Live || _history.value != MirrorHistory.Off ||
            expected != generation || _sending.value || _upload.value != null || text.isEmpty()) return false
        val result = CompletableDeferred<Boolean>()
        if (input.trySend(Typed(text, result, generation = expected)).isFailure) return false
        return result.await()
    }
    private val bridge = registry.bridges.map { it[hostId] }.distinctUntilChanged()

    /**
     * One queue item. With [submit] the item is two writes ([text], then after [submitDelayMs]
     * [submit]) that nothing else may split; [enter] says whether the second one went out.
     */
    private class Typed(
        val text: String,
        val result: CompletableDeferred<Boolean>?,
        val submit: String? = null,
        /** true: Enter went out, false: it did not, null: abandoned (view model gone). */
        val enter: CompletableDeferred<Boolean?>? = null,
        val generation: Long? = null,
    ) {
        /** Releases whoever waits for this item. */
        fun abandon() { result?.complete(false); enter?.complete(null) }
    }

    // Typed in order, one write at a time.
    private val input = Channel<Typed>(Channel.UNLIMITED)
    private val keyboard = Utf8Stream()

    private val _messages = Channel<UiText>(Channel.BUFFERED)
    /** Snackbar texts (input that could not be sent). */
    val messages: Flow<UiText> = _messages.receiveAsFlow()

    private val _leave = Channel<Unit>(Channel.CONFLATED)
    /** The mirrored tab was closed from here: the screen goes back to the host list. */
    val leave: Flow<Unit> = _leave.receiveAsFlow()

    init {
        viewModelScope.launch { hostLookup(hostId)?.let { h -> _ui.update { it.copy(hostname = h.hostname) } } }
        viewModelScope.launch { bridge.collectLatest { b -> follow(b) } }
        viewModelScope.launch {
            var current: Typed? = null
            try {
                for (t in input) {
                    current = t
                    if (t.generation != null && (t.generation != generation || _ui.value.status != MirrorStatus.Live ||
                            _history.value != MirrorHistory.Off)) {
                        t.abandon()
                        continue
                    }
                    val ok = registry.bridge(hostId)?.send(tabId, t.text) ?: false
                    t.result?.complete(ok)
                    if (!ok) _messages.trySend(UiText(R.string.mirror_send_failed))
                    if (ok && t.submit != null) {
                        delay(submitDelayMs)
                        t.enter?.complete(registry.bridge(hostId)?.send(tabId, t.submit) ?: false)
                    }
                    current = null
                }
            } finally {
                // Nobody may wait forever on an item this loop will never write.
                current?.abandon()
                drainInput()
            }
        }
    }

    private fun drainInput() {
        while (true) (input.tryReceive().getOrNull() ?: break).abandon()
    }

    private suspend fun follow(b: ItermBridge?) {
        generation++
        lastFrame = null
        _issue.value = null
        _interaction.value = Interaction.Normal
        if (b == null) {
            _ui.update {
                if (it.status == MirrorStatus.TabGone) it.copy(tabs = emptyList(), caps = emptySet())
                else it.copy(status = MirrorStatus.Disconnected(null), tabs = emptyList(), caps = emptySet())
            }
            return
        }
        _ui.update { it.copy(status = MirrorStatus.Connecting) }
        coroutineScope {
            val caps = launch { b.caps.collect { c -> _ui.update { it.copy(caps = c) } } }
            val usage = launch { b.displayUsage.collect { u -> _ui.update { it.copy(usage = u) } } }
            val titles = launch {
                b.state.collect { st ->
                    if (st is BridgeState.Ready) {
                        val sorted = ItermBridge.sorted(st.tabs)
                        promptDrafts.retainTabs(hostId, sorted.map { it.id }.toSet())
                        val mine = sorted.firstOrNull { it.id == tabId }
                        if (mine != null && mine.tool != _ui.value.tool) generation++
                        _ui.update {
                            it.copy(
                                title = if (mine != null) mine.title.ifBlank { null } else it.title,
                                tool = mine?.tool ?: it.tool,
                                tabs = sorted,
                            )
                        }
                        if (mine != null) {
                            tabWaiting = mine.status == Status.Waiting
                            _history.update { h -> if (h is MirrorHistory.Shown) h.copy(agentWaiting = tabWaiting) else h }
                            lastFrame?.let { f -> updateInteraction(f); _suggestedPrompt.value = PromptSuggestion.extract(f, _ui.value.tool, tabWaiting) }
                        }
                    }
                }
            }
            b.watch(tabId).collect { u ->
                when (u) {
                    is WatchUpdate.Screen -> {
                        show(u.frame)
                        _history.update { h -> if (h is MirrorHistory.Shown) h.copy(newBelow = true) else h }
                        if (_ui.value.status != MirrorStatus.Live) _ui.update { it.copy(status = MirrorStatus.Live) }
                        offerShareOnce()
                    }
                    is WatchUpdate.Ended -> {
                        generation++
                        _ui.update { it.copy(status = endStatus(u.reason, b)) }
                    }
                }
            }
            titles.cancel()
            caps.cancel()
            usage.cancel()
        }
    }

    /** Sets the tab colour of session [id] (0xRRGGBB) or removes it; the list brings it back. */
    fun colorTab(id: String, color: Int?) {
        viewModelScope.launch {
            val r = registry.bridge(hostId)?.setTabColor(id, color) ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            tabManageFailure(r, R.string.tab_color_failed)?.let { _messages.trySend(it) }
        }
    }

    /** Fire (the hourly question) on or off for session [id]; the list brings the mark back. */
    fun keepTab(id: String, on: Boolean) {
        viewModelScope.launch {
            val r = registry.bridge(hostId)?.setKeep(id, on) ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            tabManageFailure(r, R.string.tab_keep_failed)?.let { _messages.trySend(it) }
        }
    }

    /** Renames iTerm2 session [id] (this tab or another of the host); the title returns via the tab list. */
    fun renameTab(id: String, name: String) {
        viewModelScope.launch {
            val r = registry.bridge(hostId)?.rename(id, name) ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            tabManageFailure(r, rename = true)?.let { _messages.trySend(it) }
        }
    }

    /** Closes iTerm2 session [id]; closing the mirrored tab itself leaves the mirror. */
    fun closeTab(id: String) {
        viewModelScope.launch {
            val r = registry.bridge(hostId)?.closeTab(id) ?: TabManageResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            tabManageFailure(r, rename = false)?.let { _messages.trySend(it) }
            if (r == TabManageResult.Ok) {
                promptDrafts.clear(hostId, id)
                if (id == tabId) _leave.trySend(Unit)
            }
        }
    }

    private fun endStatus(reason: WatchEnd, b: ItermBridge): MirrorStatus = when (reason) {
        WatchEnd.TabGone -> {
            promptDrafts.clear(hostId, tabId)
            MirrorStatus.TabGone
        }
        WatchEnd.Unavailable -> MirrorStatus.Disconnected(b.state.value as? BridgeState.Unavailable)
        WatchEnd.Closed -> MirrorStatus.Disconnected(null)
    }

    private suspend fun show(frame: Frame) {
        var t = _terminal.value
        val resized = t == null || t.cols != frame.cols || t.rows != frame.rows
        val prev = if (resized) null else lastFrame
        val bytes = withContext(render) { FrameAnsi.render(frame, prev) }
        val target = if (resized) {
            t?.detach()
            MirrorTerminal(
                backends.create(frame.cols, frame.rows, onKeyboardInput = ::typed, onResize = { _, _ -> }),
                frame.cols, frame.rows,
            ).also { _terminal.value = it }
        } else checkNotNull(t)
        target.feed(bytes)
        lastFrame = frame
        _frame.value = frame
        updateInteraction(frame)
        _cursor.value = frame.cursorX to frame.cursorY
        _suggestedPrompt.value = PromptSuggestion.extract(frame, _ui.value.tool, tabWaiting)
    }

    /**
     * Loads the tab's last [ItermBridge.HISTORY_LINES] lines and shows them frozen. Only from
     * [MirrorHistory.Off] and while the mirror is live; a failed load stays live with a message.
     */
    fun openHistory() {
        if (_history.value != MirrorHistory.Off || _ui.value.status != MirrorStatus.Live) return
        val b = registry.bridge(hostId) ?: return
        _history.value = MirrorHistory.Loading
        historyJob = viewModelScope.launch {
            val lines = b.history(tabId)?.dropLastWhile { line -> line.all { it.text.isBlank() } }?.ifEmpty { null }
            // Closed meanwhile: this job was cancelled, nothing may reopen.
            if (_history.value != MirrorHistory.Loading) return@launch
            if (lines == null) {
                _history.value = MirrorHistory.Off
                _messages.trySend(UiText(R.string.history_load_failed))
            } else {
                _history.value = MirrorHistory.Shown(lines, newBelow = false, agentWaiting = tabWaiting)
            }
        }
    }

    /** Back to the live picture from any state; a load still running is cancelled. */
    fun closeHistory() {
        historyJob?.cancel()
        historyJob = null
        _history.value = MirrorHistory.Off
    }

    /** Keyboard bytes may split a UTF-8 character; the stream keeps the partial bytes. */
    private fun typed(bytes: ByteArray) = type(keyboard.decode(bytes))

    /** Types [text] into the tab (agent keys, keyboard); a failure shows a snackbar. */
    fun type(text: String) {
        closeHistory()
        if (text.isNotEmpty()) input.trySend(Typed(if (text == ENTER) enterKeys() else text, null))
    }

    /**
     * Enter alone does nothing while Claude Code shows a suggested prompt (since 2.1.136): → takes it
     * over first, and both work in one write. Only for Claude: in a shell Enter must never run a
     * suggestion. On typed text → at the end changes nothing.
     */
    private fun enterKeys(): String =
        if (_ui.value.tool == Tool.Claude && _suggestedPrompt.value != null) ACCEPT_SUGGESTION + ENTER else ENTER

    /** Like [type], but says whether it reached the helper (the prompt field keeps its text otherwise). */
    suspend fun send(text: String): Boolean {
        closeHistory()
        if (text.isEmpty()) return true
        val result = CompletableDeferred<Boolean>()
        if (input.trySend(Typed(text, result)).isFailure) return false
        return result.await()
    }

    private val _attachments = MutableStateFlow<List<PreparedAttachment>>(emptyList())
    val attachments: StateFlow<List<PreparedAttachment>> = _attachments.asStateFlow()

    private val _upload = MutableStateFlow<UploadProgress?>(null)
    /** Non-null while images are uploading. */
    val upload: StateFlow<UploadProgress?> = _upload.asStateFlow()

    private val _preparing = MutableStateFlow(false)
    /** True while picked images are being prepared (including calls queued behind a running one). */
    val preparing: StateFlow<Boolean> = _preparing.asStateFlow()
    private var pendingPrepares = 0

    private val prepareLock = Mutex()
    private var uploadJob: Job? = null
    /** Picked images whose preparation failed so far; a send compares it with its own snapshot. */
    private var failedPrepares = 0

    private val _sending = MutableStateFlow(false)
    /** True for the whole of a send (waiting for prepares, uploads, both writes); main thread. */
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    private val _sentCount = MutableStateFlow(0)
    /**
     * Grows by one whenever a prompt went out (the prompt field then empties). The field compares
     * it with the value it last saw, so a send that ends while the screen is recreated still clears it.
     */
    val sentCount: StateFlow<Int> = _sentCount.asStateFlow()

    /** Prepares [uris] one after another, in picking order; a second call queues behind a running one. */
    fun addImages(uris: List<Uri>) = add(uris, prepare)

    /** Like [addImages] for files of any type and voice recordings: sent unchanged. */
    fun addFiles(uris: List<Uri>) = add(uris, prepareFile)

    private fun add(uris: List<Uri>, prepare: suspend (Uri) -> PreparedAttachment) {
        if (uris.isEmpty()) return
        pendingPrepares++
        _preparing.value = true
        viewModelScope.launch {
            try {
                prepareLock.withLock {
                    val causes = LinkedHashMap<Int, UiText>()
                    val room = (ImagePolicy.MAX_ATTACHMENTS - _attachments.value.size).coerceAtLeast(0)
                    if (uris.size > room) causes[R.string.image_limit_reached] = UiText(R.string.image_limit_reached)
                    for (u in uris.take(room)) {
                        try {
                            if (accept(listOf(prepare(u))) > 0) causes[R.string.image_limit_reached] = UiText(R.string.image_limit_reached)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            failedPrepares++
                            imageErrorText(e).let { causes.putIfAbsent(it.id, it) }
                        }
                    }
                    causes.values.forEach { _messages.trySend(it) }
                }
            } finally {
                if (--pendingPrepares == 0) _preparing.value = false
            }
        }
    }

    /** Images prepared elsewhere (shared into the app); same limit as [addImages]. */
    fun addPrepared(images: List<PreparedAttachment>) {
        if (accept(images) > 0) _messages.trySend(UiText(R.string.image_limit_reached))
    }

    /** Adds up to the limit, discards the rest; returns how many were discarded. */
    private fun accept(images: List<PreparedAttachment>): Int {
        val room = (ImagePolicy.MAX_ATTACHMENTS - _attachments.value.size).coerceAtLeast(0)
        _attachments.update { it + images.take(room) }
        images.drop(room).forEach(discard)
        return (images.size - room).coerceAtLeast(0)
    }

    fun removeImage(id: String) {
        if (_sending.value) return
        val gone = _attachments.value.firstOrNull { it.id == id } ?: return
        _attachments.update { list -> list.filter { it.id != id } }
        discard(gone)
    }

    /** Removes only what was uploaded; images added after the snapshot stay for the next prompt. */
    private fun discardSent(sent: List<PreparedAttachment>) {
        val ids = sent.map { it.id }.toSet()
        _attachments.update { list -> list.filter { it.id !in ids } }
        sent.forEach(discard)
    }

    private fun clearAttachments() {
        val all = _attachments.value
        _attachments.value = emptyList()
        all.forEach(discard)
    }

    /**
     * The Send button: runs the send in [viewModelScope], so leaving or recreating the screen
     * (rotation) neither cancels the upload nor loses the result. Ignored while a send runs.
     */
    fun submit(text: String) {
        closeHistory()
        if (_sending.value) return
        _sending.value = true
        val failedBefore = failedPrepares
        viewModelScope.launch { runSend(text, failedBefore) }
    }

    /**
     * Sends the prompt field's [text] with the attached images: uploads them in order, then writes
     * the paste block and, after a short pause, Enter. True only when the prompt reached the helper
     * (then [sentCount] grows). A failed or cancelled upload sends nothing and keeps text and images;
     * so does an image whose preparation was still running at Send and then failed.
     */
    suspend fun sendPrompt(text: String): Boolean {
        closeHistory()
        if (_sending.value) return false
        _sending.value = true
        return runSend(text, failedPrepares)
    }

    private suspend fun runSend(text: String, failedBefore: Int): Boolean = try {
        sendNow(text, failedBefore).also { sent ->
            if (sent) {
                promptDrafts.clear(hostId, tabId)
                _sentCount.update { n -> n + 1 }
            }
        }
    } finally {
        _sending.value = false
    }

    private suspend fun sendNow(text: String, failedBefore: Int): Boolean {
        // Prepares that are already running finish first: an image picked before Send belongs here.
        // Read under the lock, before a prepare queued behind this send can run.
        val (images, lost) = prepareLock.withLock { _attachments.value to (failedPrepares != failedBefore) }
        // An image the user saw being added did not make it: the prompt must not go without it
        // (the rejection message is already on its way).
        if (lost) return false
        if (images.isEmpty()) return promptPayload(text)?.let { send(it) } ?: true
        val bridge = registry.bridge(hostId)
        if (bridge == null) {
            _messages.trySend(imageErrorText(SshError.Disconnected("not connected")))
            return false
        }
        val paths = uploadAll(bridge, images) ?: return false
        val prompt = imagePromptPayload(text, paths) ?: return false
        val written = CompletableDeferred<Boolean>()
        val enter = CompletableDeferred<Boolean?>()
        if (input.trySend(Typed(prompt.block, written, prompt.submit, enter)).isFailure) return false
        if (!written.await()) return false
        // The prompt sits in the agent's input box now: a retry would paste it twice.
        when (enter.await()) {
            null -> return false // the view is gone
            false -> _messages.trySend(UiText(R.string.image_prompt_enter_failed))
            true -> {}
        }
        discardSent(images)
        return true
    }

    private sealed interface Uploaded {
        class Done(val paths: List<String>) : Uploaded
        class Failed(val error: Throwable) : Uploaded
        data object Cancelled : Uploaded
    }

    /** Remote paths in list order, or null after a failure (message sent) or a cancel (none). */
    private suspend fun uploadAll(sink: ImageSink, images: List<PreparedAttachment>): List<String>? {
        val outcome = CompletableDeferred<Uploaded>()
        val live = AtomicBoolean(true)
        // In viewModelScope, so [cancelUpload] and a cleared view model reach it.
        val job = viewModelScope.launch {
            try {
                val paths = images.mapIndexed { i, img ->
                    _upload.value = UploadProgress(i + 1, images.size, 0, img.bytes)
                    sink.uploadImage(img.file, img.ext) { sent, total ->
                        if (live.get()) _upload.value = UploadProgress(i + 1, images.size, sent, total)
                    }.path
                }
                outcome.complete(Uploaded.Done(paths))
            } catch (e: CancellationException) {
                outcome.complete(Uploaded.Cancelled)
                throw e
            } catch (e: Throwable) {
                outcome.complete(Uploaded.Failed(e))
            } finally {
                live.set(false)
                _upload.value = null
            }
        }
        job.invokeOnCompletion { outcome.complete(Uploaded.Cancelled) }
        uploadJob = job
        try {
            return when (val r = outcome.await()) {
                is Uploaded.Done -> r.paths
                is Uploaded.Failed -> { _messages.trySend(imageErrorText(r.error)); null }
                Uploaded.Cancelled -> null
            }
        } catch (e: CancellationException) {
            job.cancel()
            throw e
        } finally {
            live.set(false)
            _upload.value = null
            uploadJob = null
        }
    }

    /** Stops a running upload; nothing is sent, text and images stay. */
    fun cancelUpload() {
        uploadJob?.cancel()
    }

    private val _optimizing = MutableStateFlow(false)
    /** True while an AI prompt optimization request is running over SSH. */
    val optimizing: StateFlow<Boolean> = _optimizing.asStateFlow()

    private val _optimizedPrompt = MutableStateFlow<OptimizedPromptEvent?>(null)
    /** Emits each completed optimization with a monotonic [OptimizedPromptEvent.token] (survives rotation). */
    val optimizedPrompt: StateFlow<OptimizedPromptEvent?> = _optimizedPrompt.asStateFlow()

    private var optimizeJob: Job? = null
    private var optimizeSeq = 0

    /**
     * Rewrites [draft] into an optimal prompt using the full live session history, tab metadata,
     * queued attachments, and workspace git context via an authenticated remote AI CLI.
     */
    fun optimizePrompt(draft: String) {
        if (draft.isBlank() || _optimizing.value || _sending.value || _upload.value != null) return
        if (_ui.value.status != MirrorStatus.Live) return
        val b = registry.bridge(hostId)
        if (b == null) {
            _messages.trySend(UiText(R.string.prompt_optimize_failed))
            return
        }
        _optimizing.value = true
        lateinit var job: Job
        job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val rawLines = b.history(tabId, PromptOptimizer.HISTORY_LINES, PromptOptimizer.HISTORY_TIMEOUT_MS)
                    ?: lastFrame?.lines.orEmpty()
                val mine = _ui.value.tabs.firstOrNull { it.id == tabId }
                val ctx = PromptOptimizeContext(
                    draft = draft,
                    tool = mine?.tool ?: _ui.value.tool,
                    tabTitle = mine?.title?.ifBlank { null } ?: _ui.value.title,
                    cwd = mine?.cwd,
                    sessionLines = PromptExcerpt.plain(rawLines),
                    attachments = _attachments.value.map { "${it.kind.name}: ${it.label}" },
                    usage = _ui.value.usage,
                )
                val result = if (optimizeRunner != null) {
                    optimizeRunner.invoke(b, ctx)
                } else {
                    val conn = b.activeConnection()
                    if (conn == null) PromptOptimizeResult.Failed()
                    else PromptOptimizer.optimize(conn, ctx)
                }
                when (result) {
                    is PromptOptimizeResult.Ok -> {
                        _optimizedPrompt.value = OptimizedPromptEvent(++optimizeSeq, result.prompt, draft)
                    }
                    PromptOptimizeResult.NoCliAvailable -> {
                        _messages.trySend(UiText(R.string.prompt_optimize_no_cli))
                    }
                    PromptOptimizeResult.EmptyResult, is PromptOptimizeResult.Failed -> {
                        _messages.trySend(UiText(R.string.prompt_optimize_failed))
                    }
                }
            } finally {
                if (optimizeJob === job) {
                    _optimizing.value = false
                    optimizeJob = null
                }
            }
        }
        optimizeJob = job
        job.start()
    }

    /** Cancels an in-flight AI prompt optimization; leaves the current draft untouched. */
    fun cancelOptimize() {
        val old = optimizeJob
        optimizeJob = null
        _optimizing.value = false
        old?.cancel()
    }

    private val _recap = MutableStateFlow<RecapState?>(null)
    /** The session's summary; null until it was asked for. Survives closing its sheet. */
    val recap: StateFlow<RecapState?> = _recap.asStateFlow()
    /** What the tab showed when the summary was asked for: unchanged means it still holds. */
    private var recapScreen: List<List<Run>>? = null

    private val _refs = MutableStateFlow<List<SessionRef>?>(null)
    /** What the session's text points at, newest first; null while it is not asked for. */
    val refs: StateFlow<List<SessionRef>?> = _refs.asStateFlow()
    private val _refsLoading = MutableStateFlow(false)
    val refsLoading: StateFlow<Boolean> = _refsLoading.asStateFlow()
    private var refsJob: Job? = null

    /** Lists the screen's paths and links at once, then those of the scrollback. */
    fun loadRefs() {
        refsJob?.cancel()
        val cols = lastFrame?.cols ?: 0
        val cwd = _ui.value.tabs.firstOrNull { it.id == tabId }?.cwd
        val shown = (_history.value as? MirrorHistory.Shown)?.lines
        val pasted = opensPasted(_ui.value)
        _refs.value = SessionRefs.list(shown ?: lastFrame?.lines.orEmpty(), cols, cwd, pasted)
        if (shown != null) return
        _refsLoading.value = true
        refsJob = viewModelScope.launch {
            try {
                val lines = registry.bridge(hostId)?.history(tabId) ?: return@launch
                val all = withContext(Dispatchers.Default) { SessionRefs.list(lines, cols, cwd, pasted) }
                _refs.value = all
            } finally {
                _refsLoading.value = false
            }
        }
    }

    /** Whether `[Image #20]` can be opened: Claude Code keeps those pictures, and the helper must know how. */
    fun opensPasted(ui: MirrorUi): Boolean = ui.tool == Tool.Claude && ItermBridge.CAP_IMAGE in ui.caps

    private val _pastedPath = Channel<String>(Channel.BUFFERED)
    /** Where the picture asked for with [openPasted] lies on the computer. */
    val pastedPath: Flow<String> = _pastedPath.receiveAsFlow()
    private var pastedJob: Job? = null

    fun openPasted(number: Int) {
        if (pastedJob?.isActive == true) return
        pastedJob = viewModelScope.launch {
            when (val r = registry.bridge(hostId)?.image(tabId, number) ?: ImageResult.Failed(ItermBridge.CODE_UNAVAILABLE)) {
                is ImageResult.Ok -> _pastedPath.trySend(r.path)
                ImageResult.HelperTooOld -> _messages.trySend(UiText(R.string.recap_too_old))
                is ImageResult.Failed -> _messages.trySend(
                    if (r.code == ItermBridge.CODE_UNAVAILABLE) UiText(R.string.tab_manage_unavailable) else UiText(R.string.refs_pasted_failed, number),
                )
            }
        }
    }

    fun closeRefs() {
        refsJob?.cancel()
        _refs.value = null
    }

    /** Opens the summary: a new one if there is none yet, the tab went on since, or [again]. */
    fun openRecap(again: Boolean = false) {
        when (_recap.value) {
            RecapState.Loading -> return
            is RecapState.Ready -> if (!again && lastFrame?.lines == recapScreen) return
            is RecapState.Failed, null -> Unit
        }
        _recap.value = RecapState.Loading
        recapScreen = lastFrame?.lines
        viewModelScope.launch {
            val tool = _ui.value.tabs.firstOrNull { it.id == tabId }?.tool ?: _ui.value.tool
            val r = registry.bridge(hostId)?.recap(tabId, PromptOptimizer.toolOrder(tool, _ui.value.usage))
                ?: io.celox.leitstand.iterm.RecapResult.Failed(ItermBridge.CODE_UNAVAILABLE)
            _recap.value = recapState(r)
        }
    }

    fun setPhoneFormat(on: Boolean) {
        _ui.update { it.copy(phoneFormat = on) }
    }

    /** Opens a new bridge if this one ended. [force]: the user asked (retry button). */
    fun reconnect(force: Boolean) {
        val st = registry.bridge(hostId)?.state?.value
        if (st != null && st !is BridgeState.Unavailable) return
        viewModelScope.launch {
            val host = hostLookup(hostId) ?: return@launch
            registry.ensure(host, force)
        }
    }

    override fun onCleared() {
        optimizeJob?.cancel()
        input.close()
        drainInput()
        _messages.close()
        clearAttachments()
        lastFrame = null
        _issue.value = null
        generation++
        _interaction.value = Interaction.Normal
        _terminal.value?.detach()
        _terminal.value = null
    }

    /** Images shared while this screen is open (count of the new share); the screen offers „attach here“. */
    val shareArrived: Flow<Int> = (pendingShare?.images ?: MutableStateFlow(emptyList()))
        .map { it.size }.distinctUntilChanged().drop(1).filter { it > 0 }

    /**
     * Attaches the pending share (into the preview row) once the tab is live; before that it stays
     * pending and, when [say], the user is told the tab is not connected.
     */
    fun takeShare(say: Boolean = true) {
        val share = pendingShare ?: return
        if (_ui.value.status != MirrorStatus.Live) {
            if (say && share.images.value.isNotEmpty()) {
                _messages.trySend(imageErrorText(SshError.Disconnected("not connected")))
            }
            return
        }
        share.take().takeIf { it.isNotEmpty() }?.let(::addPrepared)
    }

    /** The automatic take: only the first time a frame of the tab arrives, whatever the share holds then. */
    private fun offerShareOnce() {
        if (shareOffered) return
        shareOffered = true
        takeShare(say = false)
    }

    companion object {
        private const val ENTER = "\r"
        /** →, which takes Claude Code's suggested prompt into its input. */
        private const val ACCEPT_SUGGESTION = "\u001b[C"

        fun factory(c: AppContainer) = viewModelFactory {
            initializer {
                val args = createSavedStateHandle()
                MirrorViewModel(
                    hostId = requireNotNull(args.get<Long>(ARG_HOST)),
                    tabId = requireNotNull(args.get<String>(ARG_TAB)),
                    registry = c.bridgeRegistry,
                    hostLookup = { id -> c.hosts.hosts.first().firstOrNull { it.id == id } },
                    backends = c.terminalBackends,
                    prepare = c.imagePreparer::prepare,
                    discard = c.imagePreparer::discard,
                    pendingShare = c.pendingShare,
                    initialPhoneFormat = MirrorDisplayPrefs(c.appContext).phoneFormat,
                    prepareFile = c.imagePreparer::prepareFile,
                    promptDrafts = c.promptDrafts,
                )
            }
        }

        const val ARG_HOST = "hostId"
        const val ARG_TAB = "tabId"
    }
}

/** Decodes UTF-8 that arrives in pieces: an incomplete trailing sequence waits for the next call. */
internal class Utf8Stream {
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var pending = ByteArray(0)

    fun decode(bytes: ByteArray): String {
        val input = ByteBuffer.wrap(pending + bytes)
        val out = CharBuffer.allocate(input.remaining() + 2)
        decoder.decode(input, out, false)
        pending = ByteArray(input.remaining()).also { input.get(it) }
        out.flip()
        return out.toString()
    }
}

// Terminal wrapping can split words, including the billing URL.
internal fun claudeSubscriptionBlocked(tail: String): Boolean {
    val compact = tail.lowercase().replace('’', '\'').filterNot { it.isWhitespace() }
    val start = compact.lastIndexOf("claudecodecan'tuseyourclaudesubscription")
    if (start < 0) return false
    val error = compact.substring(start)
    val nextPrompt = error.substringAfterLast('❯', "")
    if (nextPrompt.isNotEmpty() && !nextPrompt.startsWith("oncefixed,resendyourmessage") &&
        !nextPrompt.startsWith("bypasspermissions") && !nextPrompt.startsWith("?forshortcuts")) return false
    return "claude.ai/settings/billing" in error || "paymentispastdue" in error ||
        "oncefixed,resendyourmessage" in error
}
