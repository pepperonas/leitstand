package io.celox.leitstand.ui.files

import android.graphics.Bitmap
import android.util.LruCache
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

/** Field used to sort folder entries (folders always stay grouped above files). */
enum class FileSortField { Name, Date }

/** Sort order in the file browser: by [Name] or [Date], [ascending] or descending. */
data class FileSort(
    val field: FileSortField = FileSortField.Name,
    val ascending: Boolean = true,
) {
    companion object {
        val NAME_ASC = FileSort(FileSortField.Name, ascending = true)
        val NAME_DESC = FileSort(FileSortField.Name, ascending = false)
        val DATE_DESC = FileSort(FileSortField.Date, ascending = false)
        val DATE_ASC = FileSort(FileSortField.Date, ascending = true)
        val ALL = listOf(NAME_ASC, NAME_DESC, DATE_DESC, DATE_ASC)
    }
}

/** Upload [index] (1-based) of [count] into the open folder: [name], [sent] of [size] bytes. */
data class BrowserUpload(val index: Int, val count: Int, val name: String, val sent: Long, val size: Long?)

data class FilesUi(
    val hostLabel: String = "",
    val home: String? = null,
    val path: String? = null,
    val dir: DirState = DirState.Loading,
    val showHidden: Boolean = false,
    val sort: FileSort = FileSort.NAME_ASC,
    val searching: Boolean = false,
    val searchQuery: String = "",
    /** Null until the user triggers a recursive subfolder search for the current [searchQuery]. */
    val subfolderMatches: List<RemoteEntry>? = null,
    val searchingSubfolders: Boolean = false,
    /** The connection itself failed; nothing else can work until [FilesViewModel.retry]. */
    val connectError: Throwable? = null,
    val viewer: ViewerState? = null,
    /** A share or save is fetching this file. */
    val exporting: RemoteEntry? = null,
    val conflict: UploadConflict? = null,
    val upload: BrowserUpload? = null,
    /** Opened from a session at this folder: back from here returns to the session. */
    val start: String? = null,
    /** The viewer was opened from a session: closing it returns to the session. */
    val direct: Boolean = false,
    /** Pictures as a grid; null: decided per folder ([FilesViewModel.asGrid]). */
    val grid: Boolean? = null,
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
    /** What a session pointed at: paths to try in this order (absolute or `~/…`). Empty: the home folder. */
    private val open: List<String> = emptyList(),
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
    private var searchJob: Job? = null

    /** True until [open] was looked up: a retry after a failed connection starts there again. */
    private var pendingOpen = open.isNotEmpty()
    private val thumbs = LruCache<String, Bitmap>(THUMBS_KEPT)
    private val thumbSlots = Semaphore(THUMBS_AT_ONCE)

    init {
        start(null)
    }

    /** Opens the connection and lists [path] (home when null). */
    private fun start(path: String?) {
        _ui.update { it.copy(connectError = null, dir = DirState.Loading) }
        listJob?.cancel()
        listJob = viewModelScope.launch {
            // Before connecting: a failed connection names the host too.
            opener.label(hostId).takeIf { it.isNotEmpty() }?.let { label -> _ui.update { it.copy(hostLabel = label) } }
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
            if (pendingOpen) openTargets(o, home) else list(path ?: home ?: "/")
        }
    }

    /** Opens the first of [open] that exists; a file with its folder behind it, for the pictures next to it. */
    private suspend fun openTargets(o: OpenedFiles, home: String?) {
        val paths = open.map { if (it.startsWith("~/")) RemotePaths.child(home ?: "/", it.drop(2)) else RemotePaths.normalize(it) }
        var error: Throwable? = null
        for (path in paths) {
            val entry = try {
                o.files.stat(path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RemoteFileError) {
                error = error ?: e
                continue
            } catch (e: Throwable) {
                _ui.update { it.copy(connectError = e) }
                return
            }
            pendingOpen = false
            val folder = if (entry.isDir) path else RemotePaths.parent(path) ?: "/"
            _ui.update { it.copy(start = folder, direct = !entry.isDir) }
            if (!entry.isDir) view(entry)
            list(folder)
            return
        }
        pendingOpen = false
        val path = paths.first()
        _ui.update {
            it.copy(
                direct = true, start = RemotePaths.parent(path) ?: "/", path = RemotePaths.parent(path) ?: "/",
                viewer = ViewerState.Failed(RemoteEntry(RemotePaths.name(path), path, false, 0, 0), error ?: RemoteFileError.NotFound(path)),
            )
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
        val normalized = RemotePaths.normalize(path)
        if (normalized != _ui.value.path) {
            searchJob?.cancel()
            _ui.update {
                it.copy(
                    searching = false,
                    searchQuery = "",
                    subfolderMatches = null,
                    searchingSubfolders = false,
                )
            }
        }
        reloadPath(normalized)
    }

    /** One folder up; false when already at the root (the screen then leaves). */
    fun up(): Boolean {
        val parent = _ui.value.path?.let(RemotePaths::parent) ?: return false
        navigate(parent)
        return true
    }

    fun refresh() {
        val current = _ui.value.path ?: return
        searchJob?.cancel()
        _ui.update { it.copy(subfolderMatches = null, searchingSubfolders = false) }
        reloadPath(current)
    }

    private fun reloadPath(normalized: String) {
        listJob?.cancel()
        listJob = viewModelScope.launch { list(normalized) }
    }

    fun toggleHidden() {
        searchJob?.cancel()
        _ui.update {
            it.copy(
                showHidden = !it.showHidden,
                subfolderMatches = null,
                searchingSubfolders = false,
            )
        }
    }

    fun setGrid(on: Boolean) {
        _ui.update { it.copy(grid = on) }
    }

    /**
     * A small picture of the image [entry], or null when it cannot be shown. It fetches the whole
     * file (SFTP has no previews), so large ones are left out; the viewer then has it at once.
     */
    suspend fun thumbnail(entry: RemoteEntry): Bitmap? {
        if (entry.isDir || entry.isSpecial || entry.size > MAX_THUMB_BYTES || FileKinds.byName(entry.name) != FileKind.IMAGE) return null
        val key = "${entry.path}\u0000${entry.size}\u0000${entry.mtime}"
        thumbs.get(key)?.let { return it }
        return try {
            thumbSlots.withPermit {
                val file = cache.fetch(hostId, entry, files().files)
                withContext(Dispatchers.IO) { decodeSampled(file, THUMB_SIDE) }
            }?.also { thumbs.put(key, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /** Shows the picture [step] places after the open one, in the folder's order. */
    fun step(step: Int) {
        val current = _ui.value.viewer?.entry ?: return
        val all = pictures(_ui.value)
        val at = all.indexOfFirst { it.path == current.path }
        if (at >= 0) all.getOrNull(at + step)?.let(::view)
    }

    fun setSort(sort: FileSort) {
        _ui.update { cur ->
            val sortedDir = (cur.dir as? DirState.Ready)?.let { DirState.Ready(sortEntries(it.entries, sort)) } ?: cur.dir
            val sortedSub = cur.subfolderMatches?.let { sortEntries(it, sort) }
            cur.copy(sort = sort, dir = sortedDir, subfolderMatches = sortedSub)
        }
    }

    fun openSearch() {
        _ui.update { it.copy(searching = true) }
    }

    fun closeSearch() {
        searchJob?.cancel()
        _ui.update {
            it.copy(
                searching = false,
                searchQuery = "",
                subfolderMatches = null,
                searchingSubfolders = false,
            )
        }
    }

    fun setSearchQuery(query: String) {
        if (query == _ui.value.searchQuery) return
        searchJob?.cancel()
        _ui.update { it.copy(searchQuery = query, subfolderMatches = null, searchingSubfolders = false) }
    }

    /**
     * Searches subfolders beneath the currently open directory over SFTP (breadth-first, bounded in
     * depth and folder count, skipping symlinks and heavy build/VCS trees).
     */
    fun searchSubfolders() {
        val rootPath = _ui.value.path ?: return
        val query = _ui.value.searchQuery.trim()
        val ready = _ui.value.dir as? DirState.Ready ?: return
        if (query.isEmpty()) return
        searchJob?.cancel()
        val showHidden = _ui.value.showHidden
        _ui.update { it.copy(searchingSubfolders = true, subfolderMatches = emptyList()) }
        searchJob = viewModelScope.launch {
            val found = ArrayList<RemoteEntry>()
            val queue = ArrayDeque<Pair<String, Int>>()
            for (e in ready.entries) {
                if (shouldTraverseSubfolder(e, showHidden)) queue.addLast(e.path to 1)
            }
            var visitedDirs = 0
            try {
                val remote = files().files
                while (queue.isNotEmpty() && visitedDirs < MAX_SEARCH_DIRS && found.size < MAX_SEARCH_RESULTS) {
                    val (dirPath, depth) = queue.removeFirst()
                    visitedDirs++
                    val children = try {
                        remote.list(dirPath)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: RemoteFileError) {
                        continue
                    }
                    for (child in children) {
                        if (!showHidden && child.name.startsWith(".")) continue
                        if (matchesQuery(child.name, query) && found.size < MAX_SEARCH_RESULTS) {
                            found += child
                        }
                        if (depth < MAX_SEARCH_DEPTH && shouldTraverseSubfolder(child, showHidden)) {
                            queue.addLast(child.path to (depth + 1))
                        }
                    }
                }
                _ui.update { cur ->
                    if (cur.path == rootPath && cur.searchQuery.trim() == query) {
                        cur.copy(subfolderMatches = sortEntries(found, cur.sort), searchingSubfolders = false)
                    } else cur
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                _ui.update { cur ->
                    if (cur.path == rootPath && cur.searchQuery.trim() == query) {
                        cur.copy(subfolderMatches = sortEntries(found, cur.sort), searchingSubfolders = false)
                    } else cur
                }
            }
        }
    }

    private suspend fun list(path: String) {
        _ui.update { it.copy(path = path, dir = DirState.Loading) }
        try {
            val entries = files().files.list(path)
            _ui.update { if (it.path == path) it.copy(dir = DirState.Ready(sortEntries(entries, it.sort))) else it }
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
        _ui.update { it.copy(viewer = null, direct = false) }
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
        /** Paths to open, one per line ([open]). */
        const val ARG_OPEN = "open"
        private const val THUMBS_KEPT = 48
        private const val THUMBS_AT_ONCE = 3
        private const val THUMB_SIDE = 240
        private const val MAX_THUMB_BYTES = 12L * 1024 * 1024

        /** The pictures of the open folder, as listed. */
        fun pictures(ui: FilesUi): List<RemoteEntry> =
            visible((ui.dir as? DirState.Ready)?.entries.orEmpty(), ui.showHidden, ui.searchQuery, ui.sort, ui.subfolderMatches).filter(::isPicture)

        fun isPicture(e: RemoteEntry): Boolean = !e.isDir && FileKinds.byName(e.name) == FileKind.IMAGE

        /** Grid or list: as chosen, else a grid only for a folder of pictures a session pointed at. */
        fun asGrid(ui: FilesUi, entries: List<RemoteEntry>): Boolean {
            val pictures = entries.count(::isPicture)
            if (pictures == 0) return false
            return ui.grid ?: (ui.start != null && pictures * 2 >= entries.count { !it.isDir })
        }

        private const val MAX_SEARCH_DEPTH = 5
        private const val MAX_SEARCH_DIRS = 200
        private const val MAX_SEARCH_RESULTS = 400
        private val SKIP_SEARCH_DIRS = setOf(
            ".git", "node_modules", ".gradle", "build", "__pycache__", ".venv", "venv", ".Trash",
        )

        private fun shouldTraverseSubfolder(entry: RemoteEntry, showHidden: Boolean): Boolean =
            entry.isDir && !entry.isLink &&
                (showHidden || !entry.name.startsWith(".")) &&
                entry.name !in SKIP_SEARCH_DIRS

        internal fun matchesQuery(name: String, query: String): Boolean {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return true
            val terms = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
            return terms.all { term -> name.contains(term, ignoreCase = true) }
        }

        /** Folders first, then files; ordered by [sort] (name or modification date, ascending or descending). */
        fun sortEntries(entries: List<RemoteEntry>, sort: FileSort = FileSort.NAME_ASC): List<RemoteEntry> {
            val byNameAsc = compareBy<RemoteEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.name }
            val comparator = when (sort.field) {
                FileSortField.Name -> if (sort.ascending) {
                    compareBy<RemoteEntry> { !it.isDir }.then(byNameAsc)
                } else {
                    compareBy<RemoteEntry> { !it.isDir }
                        .thenByDescending(String.CASE_INSENSITIVE_ORDER) { it.name }
                        .thenByDescending { it.name }
                }
                FileSortField.Date -> if (sort.ascending) {
                    compareBy<RemoteEntry> { !it.isDir }.thenBy { it.mtime }.then(byNameAsc)
                } else {
                    compareBy<RemoteEntry> { !it.isDir }.thenByDescending { it.mtime }.then(byNameAsc)
                }
            }
            return entries.sortedWith(comparator)
        }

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

        fun visible(
            entries: List<RemoteEntry>,
            showHidden: Boolean,
            query: String = "",
            sort: FileSort = FileSort.NAME_ASC,
            subfolderMatches: List<RemoteEntry>? = null,
        ): List<RemoteEntry> {
            val direct = entries.asSequence()
                .filter { showHidden || !it.name.startsWith(".") }
                .filter { matchesQuery(it.name, query) }
                .toList()
            val combined = if (subfolderMatches.isNullOrEmpty() || query.isBlank()) {
                direct
            } else {
                val seen = HashSet<String>(direct.size + subfolderMatches.size)
                val merged = ArrayList<RemoteEntry>(direct.size + subfolderMatches.size)
                for (e in direct) if (seen.add(e.path)) merged += e
                for (e in subfolderMatches) {
                    if ((showHidden || !e.name.startsWith(".")) && matchesQuery(e.name, query) && seen.add(e.path)) {
                        merged += e
                    }
                }
                merged
            }
            return sortEntries(combined, sort)
        }

        private fun head(file: File): ByteArray = file.inputStream().use { input ->
            val buf = ByteArray(4096)
            val n = input.read(buf)
            if (n <= 0) ByteArray(0) else buf.copyOf(n)
        }

        fun factory(c: AppContainer) = viewModelFactory {
            initializer {
                val args = createSavedStateHandle()
                FilesViewModel(
                    requireNotNull(args.get<Long>(ARG_HOST)), c.filesOpener, c.fileCache,
                    args.get<String>(ARG_OPEN)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty(),
                )
            }
        }
    }
}
