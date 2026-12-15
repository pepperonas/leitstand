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
)

/**
 * Read-only browser over SFTP: one connection for the screen's lifetime, a folder listing, and a
 * viewer that fetches the opened file into [FileCache]. Closes the connection off the main thread.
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

    private val openLock = Mutex()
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

    fun closeViewer() {
        viewJob?.cancel()
        _ui.update { it.copy(viewer = null) }
    }

    /**
     * The local copy of [entry] for sharing or saving, fetched now if needed (also files that are
     * not previewed). Null when fetching failed; the error then shows in the viewer.
     */
    suspend fun localCopy(entry: RemoteEntry): File? {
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
        if (entry.isDir || entry.size > FileKinds.MAX_PREVIEW_BYTES) null else cache.fetch(hostId, entry, o.files)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    private suspend fun askHostKey(where: String, decision: HostKeyDecision): Boolean {
        return when (decision) {
            is HostKeyDecision.Unknown -> {
                val answer = CompletableDeferred<Boolean>()
                _prompt.value = HostKeyPrompt.Confirm(where, decision, answer)
                try { answer.await() } finally { if (_prompt.value is HostKeyPrompt.Confirm) _prompt.value = null }
            }
            HostKeyDecision.Trusted -> true
            else -> {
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
        (_prompt.value as? HostKeyPrompt.Confirm)?.answer?.complete(false)
        opened?.close()
        opened = null
    }

    companion object {
        const val ARG_HOST = "hostId"

        /** Folders first, then files; each by name, ignoring case. */
        fun sortEntries(entries: List<RemoteEntry>): List<RemoteEntry> =
            entries.sortedWith(compareBy<RemoteEntry> { !it.isDir }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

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
