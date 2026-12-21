package io.celox.leitstand.ui.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.celox.leitstand.AppContainer
import io.celox.leitstand.files.FileCache
import io.celox.leitstand.files.FileKind
import io.celox.leitstand.files.FileKinds
import io.celox.leitstand.files.FilesOpener
import io.celox.leitstand.files.OpenedFiles
import io.celox.leitstand.files.RemotePaths
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.RemoteEntry
import io.celox.leitstand.ui.connect.HostKeyPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import io.celox.leitstand.R
import io.celox.leitstand.ssh.RemoteFileError
import io.celox.leitstand.ui.UiText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** The folder on screen. */
sealed interface DirState {
    data object Loading : DirState
    data class Ready(val entries: List<RemoteEntry>) : DirState
    data class Failed(val error: Throwable) : DirState
}

/** The file open in the viewer. */
sealed interface ViewerState {
    val entry: RemoteEntry

    data class Loading(override val entry: RemoteEntry, val bytes: Long) : ViewerState
    /** [kind] is what the renderer uses ([FileKind.OTHER] for an info card). */
    data class Ready(override val entry: RemoteEntry, val file: File, val kind: FileKind) : ViewerState
    /** Too large or of a kind the app does not render: share and save still work (they fetch). */
    data class NoPreview(override val entry: RemoteEntry, val kind: FileKind) : ViewerState
    data class Failed(override val entry: RemoteEntry, val error: Throwable) : ViewerState
}

/** A one-off message of the browser: a text, or how many files an upload put into the folder. */
sealed interface FilesMessage {
    data class Text(val text: UiText) : FilesMessage
    data class Uploaded(val count: Int) : FilesMessage
}

/** A file picked on the phone for upload; [open] is called once, on an IO thread. */
class LocalPick(val name: String, val size: Long?, val open: () -> InputStream)

/** How picked files whose names already exist in the folder are handled. */
enum class ConflictChoice { KeepBoth, Replace, Skip }

/** Picks waiting for a [ConflictChoice]; [names] are those already in the folder. */
data class UploadConflict(val dir: String, val picks: List<LocalPick>, val names: List<String>)

/** Upload [index] (1-based) of [count] into the open folder: [name], [sent] of [size] bytes. */
data class BrowserUpload(val index: Int, val count: Int, val name: String, val sent: Long, val size: Long?)

data class FilesUi(
    val hostLabel: String = "",
    val home: String? = null,
    val path: String? = null,
    val dir: DirState = DirState.Loading,
    val showHidden: Boolean = false,
    /** The connection itself failed; nothing else can work until [FilesViewModel.retry]. */
    val connectError: Throwable? = null,
    val viewer: ViewerState? = null,
    /** A share or save is fetching this file. */
    val exporting: RemoteEntry? = null,
    val conflict: UploadConflict? = null,
    val upload: BrowserUpload? = null,
)

/**
 * Browser over SFTP: lists, views and uploads into the open folder (never deletes or renames). One
 * connection for the screen's lifetime, a folder listing, and a viewer that fetches the opened file
 * into [FileCache]. Closes the connection off the main thread.
 */
class FilesViewModel(
    val hostId: Long,
    private val opener: FilesOpener,
    private val cache: FileCache,
) : ViewModel() {
    private val _ui = MutableStateFlow(FilesUi())
    val ui: StateFlow<FilesUi> = _ui.asStateFlow()

    private val _prompt = MutableStateFlow<HostKeyPrompt?>(null)
    val prompt: StateFlow<HostKeyPrompt?> = _prompt.asStateFlow()

    private val _messages = Channel<FilesMessage>(Channel.BUFFERED)
    /** One-off messages (uploaded, failed) for a snackbar. */
    val messages: Flow<FilesMessage> = _messages.receiveAsFlow()
    private var uploadJob: Job? = null

    private val openLock = Mutex()
    private val hostKeyMutex = Mutex()
    @Volatile private var opened: OpenedFiles? = null
    private var listJob: Job? = null
    private var viewJob: Job? = null

    init {
        start(null)
    }

    /** Opens the connection and lists [path] (home when null). */
    private fun start(path: String?) {
        _ui.update { it.copy(connectError = null, dir = DirState.Loading) }
        listJob?.cancel()
        listJob = viewModelScope.launch {
            val o = try {
                files()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.update { it.copy(connectError = e) }
                return@launch
            }
            val home = runCatching { o.files.home() }.getOrNull()
            _ui.update { it.copy(hostLabel = o.host.label.ifBlank { o.host.hostname }, home = home) }
            list(path ?: home ?: "/")
        }
    }

    private suspend fun files(): OpenedFiles = openLock.withLock {
        opened ?: opener.open(hostId, ::askHostKey).also { opened = it }
    }

    fun retry() {
        opened?.close()
        opened = null
        start(_ui.value.path)
    }

    fun open(entry: RemoteEntry) {
        if (entry.isDir) navigate(entry.path) else view(entry)
    }

    fun navigate(path: String) {
        listJob?.cancel()
        listJob = viewModelScope.launch { list(RemotePaths.normalize(path)) }
    }

    /** One folder up; false when already at the root (the screen then leaves). */
    fun up(): Boolean {
        val parent = _ui.value.path?.let(RemotePaths::parent) ?: return false
        navigate(parent)
        return true
    }

    fun refresh() {
        _ui.value.path?.let(::navigate)
    }

    fun toggleHidden() = _ui.update { it.copy(showHidden = !it.showHidden) }

    private suspend fun list(path: String) {
        _ui.update { it.copy(path = path, dir = DirState.Loading) }
        try {
            val entries = files().files.list(path)
            _ui.update { if (it.path == path) it.copy(dir = DirState.Ready(sortEntries(entries))) else it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _ui.update { if (it.path == path) it.copy(dir = DirState.Failed(e)) else it }
        }
    }

    /** Opens [entry] in the viewer; fetches it unless it is too large or not rendered. */
    fun view(entry: RemoteEntry) {
        viewJob?.cancel()
        val byName = FileKinds.byName(entry.name)
        if (entry.isSpecial) {
            _ui.update { it.copy(viewer = ViewerState.NoPreview(entry, FileKind.OTHER)) }
            return
        }
        if (byName != FileKind.OTHER && !FileKinds.previewable(byName, entry.size)) {
            _ui.update { it.copy(viewer = ViewerState.NoPreview(entry, byName)) }
            return
        }
        if (byName == FileKind.OTHER && entry.size > FileKinds.MAX_TEXT_BYTES) {
            _ui.update { it.copy(viewer = ViewerState.NoPreview(entry, FileKind.OTHER)) }
            return
        }
        _ui.update { it.copy(viewer = ViewerState.Loading(entry, 0)) }
        viewJob = viewModelScope.launch {
            try {
                val file = cache.fetch(hostId, entry, files().files) { n ->
                    _ui.update { u -> if ((u.viewer as? ViewerState.Loading)?.entry == entry) u.copy(viewer = ViewerState.Loading(entry, n)) else u }
                }
                val kind = if (byName == FileKind.OTHER) withContext(Dispatchers.IO) { FileKinds.sniff(head(file)) } else byName
                _ui.update { if (it.viewer?.entry == entry) it.copy(viewer = viewerFor(entry, file, kind)) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.update { if (it.viewer?.entry == entry) it.copy(viewer = ViewerState.Failed(entry, e)) else it }
            }
        }
    }

    private fun viewerFor(entry: RemoteEntry, file: File, kind: FileKind): ViewerState =
        if (kind == FileKind.OTHER) ViewerState.NoPreview(entry, kind) else ViewerState.Ready(entry, file, kind)

    /** Opens the file at [path] (a link inside a Markdown file); folders open in the browser. */
    fun openPath(path: String) {
        viewModelScope.launch {
            val entry = try {
                files().files.stat(path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.update { it.copy(viewer = ViewerState.Failed(RemoteEntry(RemotePaths.name(path), path, false, 0, 0), e)) }
                return@launch
            }
            if (entry.isDir) {
                closeViewer()
                navigate(entry.path)
            } else {
                view(entry)
            }
        }
    }

    /** Retries a failed viewer open: re-stats unmeasured relative link paths before opening. */
    fun retryViewer(failed: ViewerState.Failed) {
        if (failed.entry.size == 0L && failed.entry.mtime == 0L) openPath(failed.entry.path)
        else view(failed.entry)
    }

    fun closeViewer() {
        viewJob?.cancel()
        _ui.update { it.copy(viewer = null) }
    }

    /**
     * The local copy of [entry] for sharing or saving, fetched now if needed (also files that are
     * not previewed). Null when fetching failed; the error then shows in the viewer.
     */
    suspend fun localCopy(entry: RemoteEntry): File? {
        if (entry.isSpecial) return null
        cache.cached(hostId, entry)?.let { return it }
        _ui.update { it.copy(exporting = entry) }
        return try {
            cache.fetch(hostId, entry, files().files)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _ui.update { it.copy(viewer = ViewerState.Failed(entry, e)) }
            null
        } finally {
            _ui.update { it.copy(exporting = null) }
        }
    }

    /** An image referenced by a Markdown file: fetched into the cache, null on any failure. */
    suspend fun fetchImage(path: String): File? = try {
        val o = files()
        val entry = o.files.stat(path)
        if (entry.isDir || entry.isSpecial || entry.size > FileKinds.MAX_PREVIEW_BYTES) null else cache.fetch(hostId, entry, o.files)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    /**
     * Uploads [picks] into the open folder. Names that already exist there wait for
     * [resolveConflict]; the rest go straight away. Ignored while an upload runs.
     */
    fun upload(picks: List<LocalPick>) {
        val dir = _ui.value.path ?: return
        if (picks.isEmpty() || _ui.value.upload != null || _ui.value.conflict != null) return
        val taken = (_ui.value.dir as? DirState.Ready)?.entries?.map { it.name }?.toSet().orEmpty()
        val clashing = picks.map { it.name }.filter { it in taken }.distinct()
        if (clashing.isEmpty()) {
            start(dir, plan(picks, taken, ConflictChoice.KeepBoth))
        } else {
            _ui.update { it.copy(conflict = UploadConflict(dir, picks, clashing)) }
        }
    }

    /** The answer to the conflict dialog; null cancels the whole upload. */
    fun resolveConflict(choice: ConflictChoice?) {
        val c = _ui.value.conflict ?: return
        _ui.update { it.copy(conflict = null) }
        if (choice == null) return
        val taken = (_ui.value.dir as? DirState.Ready)?.entries?.map { it.name }?.toSet().orEmpty() + c.names
        start(c.dir, plan(c.picks, taken, choice))
    }

    fun cancelUpload() {
        uploadJob?.cancel()
    }

    private fun start(dir: String, targets: List<Pair<LocalPick, Pair<String, Boolean>>>) {
        if (targets.isEmpty()) return
        uploadJob = viewModelScope.launch {
            var done = 0
            try {
                val remote = files().files
                for ((i, t) in targets.withIndex()) {
                    val (pick, target) = t
                    val (name, replace) = target
                    _ui.update { it.copy(upload = BrowserUpload(i + 1, targets.size, name, 0, pick.size)) }
                    try {
                        withContext(Dispatchers.IO) {
                            pick.open().use { input ->
                                remote.upload(RemotePaths.child(dir, name), input, replace) { n ->
                                    _ui.update { u -> u.upload?.let { u.copy(upload = it.copy(sent = n)) } ?: u }
                                }
                            }
                        }
                        done++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        _messages.trySend(FilesMessage.Text(uploadErrorText(name, e)))
                        break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _messages.trySend(FilesMessage.Text(uploadErrorText(targets.first().second.first, e)))
            } finally {
                _ui.update { it.copy(upload = null) }
                if (done > 0) _messages.trySend(FilesMessage.Uploaded(done))
                if (_ui.value.path == dir) refresh()
            }
        }
    }

    private fun uploadErrorText(name: String, e: Throwable): UiText =
        if (e is RemoteFileError.NoAccess) UiText(R.string.files_upload_no_access)
        else UiText(R.string.files_upload_failed, name, e.message ?: e.javaClass.simpleName)

    private suspend fun askHostKey(where: String, decision: HostKeyDecision): Boolean {
        return when (decision) {
            is HostKeyDecision.Unknown -> hostKeyMutex.withLock {
                val answer = CompletableDeferred<Boolean>()
                val confirm = HostKeyPrompt.Confirm(where, decision, answer)
                _prompt.value = confirm
                try { answer.await() } finally { if (_prompt.value === confirm) _prompt.value = null }
            }
            HostKeyDecision.Trusted -> true
            else -> {
                (_prompt.value as? HostKeyPrompt.Confirm)?.answer?.complete(false)
                _prompt.value = HostKeyPrompt.Refused(where, decision)
                false
            }
        }
    }

    fun answerPrompt(trust: Boolean) {
        (_prompt.value as? HostKeyPrompt.Confirm)?.answer?.complete(trust)
    }

    fun dismissPrompt() {
        (_prompt.value as? HostKeyPrompt.Confirm)?.answer?.complete(false)
        _prompt.value = null
    }

    override fun onCleared() {
        _messages.close()
        (_prompt.value as? HostKeyPrompt.Confirm)?.answer?.complete(false)
        opened?.close()
        opened = null
    }

    companion object {
        const val ARG_HOST = "hostId"

        /** Folders first, then files; each by name, ignoring case. */
        fun sortEntries(entries: List<RemoteEntry>): List<RemoteEntry> =
            entries.sortedWith(compareBy<RemoteEntry> { !it.isDir }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

        /**
         * Target name and replace flag per pick. [ConflictChoice.Skip] drops picks whose name is in
         * [taken]; [ConflictChoice.KeepBoth] numbers them; [ConflictChoice.Replace] overwrites. Two
         * picks with the same name never land on one target: the later one is numbered.
         */
        fun plan(picks: List<LocalPick>, taken: Set<String>, choice: ConflictChoice): List<Pair<LocalPick, Pair<String, Boolean>>> {
            val used = taken.toMutableSet()
            val planned = mutableSetOf<String>()
            val out = mutableListOf<Pair<LocalPick, Pair<String, Boolean>>>()
            for (p in picks) {
                val clash = p.name in taken
                when {
                    clash && choice == ConflictChoice.Skip -> continue
                    clash && choice == ConflictChoice.Replace && p.name !in planned -> {
                        planned += p.name
                        out += p to (p.name to true)
                    }
                    else -> {
                        val name = RemotePaths.keepBothName(p.name, used + planned)
                        planned += name
                        out += p to (name to false)
                    }
                }
            }
            return out
        }

        fun visible(entries: List<RemoteEntry>, showHidden: Boolean): List<RemoteEntry> =
            if (showHidden) entries else entries.filterNot { it.name.startsWith(".") }

        private fun head(file: File): ByteArray = file.inputStream().use { input ->
            val buf = ByteArray(4096)
            val n = input.read(buf)
            if (n <= 0) ByteArray(0) else buf.copyOf(n)
        }

        fun factory(c: AppContainer) = viewModelFactory {
            initializer {
                val args = createSavedStateHandle()
                FilesViewModel(requireNotNull(args.get<Long>(ARG_HOST)), c.filesOpener, c.fileCache)
            }
        }
    }
}
