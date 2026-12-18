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
import io.celox.leitstand.iterm.PromptExcerpt
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.Frame
import io.celox.leitstand.iterm.FrameAnsi
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.TabManageResult
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Run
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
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
 * through [ItermBridge.send]. „Handy-Format“ resizes the tab to [setViewportCells]; switching it
 * off or leaving the view restores the window (the helper also restores on stdin EOF).
 *
 * The bridge comes from [registry]; when it is replaced (retry, app back from the background) the
 * view re-watches the new one.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MirrorViewModel(
    val hostId: Long,
    val tabId: String,
    private val registry: BridgeRegistry,
    private val hostLookup: suspend (Long) -> HostEntity?,
    private val backends: TerminalBackendFactory,
    /** Outlives the view model: the restore after leaving the view runs here. */
    private val outer: CoroutineScope,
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
) : ViewModel() {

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

    private val _suggestedPrompt = MutableStateFlow<String?>(null)
    /** Ghost / suggested prompt visible on the terminal's input line, if any (copied into [PromptEditor] on `Tab`). */
    val suggestedPrompt: StateFlow<String?> = _suggestedPrompt.asStateFlow()

    /** Cells for „Handy-Format“, measured without the soft keyboard. */
    private val cells = MutableStateFlow<Pair<Int, Int>?>(null)
    private val phone = MutableStateFlow(initialPhoneFormat)
    private var lastFrame: Frame? = null
    private val _interaction = MutableStateFlow(Interaction.Normal)
    val interaction = _interaction.asStateFlow()
    private val epoch = androidx.compose.runtime.mutableLongStateOf(0L)
    private var generation: Long
        get() = epoch.longValue
        set(value) { epoch.longValue = value }
    private fun updateInteraction(frame: Frame) {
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

    /** The current bridge once it has its tab list; null before (a resize then would be lost). */
    private val readyBridge = bridge.flatMapLatest { b ->
        b?.state?.map { if (it is BridgeState.Ready) b else null } ?: flowOf(null)
    }.distinctUntilChanged()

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

    /** The bridge the window was last resized through, and to what (null: not resized). */
    private var applied: Pair<ItermBridge, Pair<Int, Int>?>? = null

    init {
        viewModelScope.launch { hostLookup(hostId)?.let { h -> _ui.update { it.copy(hostname = h.hostname) } } }
        viewModelScope.launch { bridge.collectLatest { b -> follow(b) } }
        viewModelScope.launch {
            // Debounced: rotation and layout passes come in bursts; one resize per settled size.
            // `restored` from the helper (its idle restore after the phone was silent, or the answer
            // to our own restore) means the window is no longer in phone size: forget what was
            // applied, so phone format goes out again.
            val restores = readyBridge.flatMapLatest { b -> b?.restores?.map { b to it } ?: flowOf(null) }
            var seen: Pair<ItermBridge, Int>? = null
            combine(readyBridge, phone, cells.debounce(RESIZE_DEBOUNCE_MS), restores) { b, on, c, r -> Quad(b, on, c, r) }
                .collect { (b, on, c, r) ->
                    if (r != null && seen?.first === r.first && seen?.second != r.second && applied?.first === r.first) applied = null
                    seen = r
                    applyFormat(b, on, c)
                }
        }
        viewModelScope.launch {
            // While the window is in phone size: a sign of life, so the helper keeps it (it
            // restores after 45 s of silence — a phone in airplane mode never sends EOF).
            combine(readyBridge, phone) { b, on -> if (on) b else null }.collectLatest { b ->
                if (b != null) while (true) {
                    delay(PING_INTERVAL_MS)
                    b.ping()
                }
            }
        }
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
            val usage = launch { b.usage.collect { u -> if (u != null) _ui.update { it.copy(usage = u) } } }
            val titles = launch {
                b.state.collect { st ->
                    if (st is BridgeState.Ready) {
                        val sorted = ItermBridge.sorted(st.tabs)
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
            if (r == TabManageResult.Ok && id == tabId) _leave.trySend(Unit)
        }
    }

    private fun endStatus(reason: WatchEnd, b: ItermBridge): MirrorStatus = when (reason) {
        WatchEnd.TabGone -> MirrorStatus.TabGone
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
        if (text.isNotEmpty()) input.trySend(Typed(text, null))
    }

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
        sendNow(text, failedBefore).also { if (it) _sentCount.update { n -> n + 1 } }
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

    /** Cells of the terminal area at the phone's reference font; used by „Handy-Format“. */
    fun setViewportCells(cols: Int, rows: Int, imeVisible: Boolean) {
        val c = cols.coerceIn(MIN_COLS, MAX_COLS) to rows.coerceIn(MIN_ROWS, MAX_ROWS)
        // The soft keyboard only covers part of the screen for a while: it must not shrink the
        // Mac window. Same width with the keyboard open = keep the rows measured without it.
        val known = cells.value
        if (imeVisible && known != null && known.first == c.first) return
        cells.value = c
    }

    fun setPhoneFormat(on: Boolean) {
        phone.value = on
        _ui.update { it.copy(phoneFormat = on) }
    }

    private suspend fun applyFormat(b: ItermBridge?, on: Boolean, c: Pair<Int, Int>?) {
        if (b == null) { applied = null; return }
        val last = applied?.takeIf { it.first === b }
        if (on && c != null) {
            // Recorded only when the request went out, so a lost one is sent again next time.
            if (last?.second != c && b.resize(tabId, c.first, c.second)) applied = b to c
        } else if (!on && last?.second != null) {
            applied = b to null
            b.restore()
        }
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
        // viewModelScope is already cancelled here: the restore runs in [outer], which outlives
        // the view model. Only when this view resized the window; the helper restores on EOF too.
        input.close()
        drainInput()
        _messages.close()
        clearAttachments()
        val b = applied?.takeIf { it.second != null }?.first
        if (b != null) outer.launch { b.restore() }
        lastFrame = null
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
        const val MIN_COLS = 20
        const val MAX_COLS = 400
        const val MIN_ROWS = 8
        const val MAX_ROWS = 200
        const val RESIZE_DEBOUNCE_MS = 400L
        const val PING_INTERVAL_MS = 15_000L

        fun factory(c: AppContainer) = viewModelFactory {
            initializer {
                val args = createSavedStateHandle()
                MirrorViewModel(
                    hostId = requireNotNull(args.get<Long>(ARG_HOST)),
                    tabId = requireNotNull(args.get<String>(ARG_TAB)),
                    registry = c.bridgeRegistry,
                    hostLookup = { id -> c.hosts.hosts.first().firstOrNull { it.id == id } },
                    backends = c.terminalBackends,
                    outer = c.processScope,
                    prepare = c.imagePreparer::prepare,
                    discard = c.imagePreparer::discard,
                    pendingShare = c.pendingShare,
                    initialPhoneFormat = MirrorDisplayPrefs(c.appContext).phoneFormat,
                    prepareFile = c.imagePreparer::prepareFile,
                )
            }
        }

        const val ARG_HOST = "hostId"
        const val ARG_TAB = "tabId"
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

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
