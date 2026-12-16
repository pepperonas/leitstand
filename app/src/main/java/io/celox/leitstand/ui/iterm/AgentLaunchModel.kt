package io.celox.leitstand.ui.iterm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.celox.leitstand.R
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.LaunchPrefs
import io.celox.leitstand.iterm.DirEntry
import io.celox.leitstand.iterm.DirsResult
import io.celox.leitstand.iterm.LaunchResult
import io.celox.leitstand.iterm.MkdirResult
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The folder list of the agent sheet. */
sealed interface Listing {
    data object Loading : Listing
    data class Loaded(val base: String, val dirs: List<DirEntry>, val truncated: Boolean = false) : Listing
    class Problem(val text: UiText) : Listing
}

/**
 * State and actions of the „Agent starten“ sheet: browse into any sub-folder inside the Mac user's
 * home, go back up, create new folders, or launch an agent directly in the chosen folder.
 */
class AgentLaunchModel(
    val hostId: Long,
    private val prefs: LaunchPrefs,
    private val commands: AgentCommands,
    private val loadDirs: suspend (String) -> DirsResult,
    private val launch: suspend (cwd: String, command: String) -> LaunchResult,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val createDir: suspend (parent: String, name: String) -> MkdirResult = { _, _ -> MkdirResult.HelperTooOld },
) {
    data class State(
        /** The base folder currently being browsed (e.g. `~` or `/Users/alex/projects`). */
        val base: String,
        val listing: Listing = Listing.Loading,
        val recent: List<String> = emptyList(),
        val editingBase: Boolean = false,
        /** The chosen folder; null = folder browser step. */
        val folder: String? = null,
        /** The agent waiting for the user to read the warning. */
        val warningFor: Tool? = null,
        val launching: Boolean = false,
        val error: UiText? = null,
        /** Parent folder when the „Create folder“ dialog is open; null = closed. */
        val creatingIn: String? = null,
        val creatingBusy: Boolean = false,
        val createError: UiText? = null,
    ) {
        val resolvedBase: String
            get() = (listing as? Listing.Loaded)?.base ?: base

        val canNavigateUp: Boolean
            get() = parentFolderOf(resolvedBase) != null
    }

    private val _state = MutableStateFlow(State(base = prefs.baseDir(hostId), recent = prefs.recent(hostId)))
    val state: StateFlow<State> = _state.asStateFlow()

    /** The commands as they will be started (shown under the buttons). */
    val commandsFlow: StateFlow<Map<Tool, String>> = commands.commands

    private val _launched = MutableStateFlow<String?>(null)

    /** Id of a newly started tab, until [consumeLaunched] takes it. */
    val launched: StateFlow<String?> = _launched.asStateFlow()

    private var loadJob: Job? = null
    private var lateJob: Job? = null
    private var warningShownAt = 0L
    private val lock = Any()

    init {
        load(_state.value.base, save = false)
    }

    /** The navigation to the new tab: returns its id once, then null. */
    fun consumeLaunched(): String? = synchronized(lock) { _launched.value.also { _launched.value = null } }

    private var lastOpen: Int? = null

    /**
     * The sheet opens (again) — [token] counts the taps on „Agent starten“, so the same open seen
     * again after rotation changes nothing: back to the folders, fresh list, unless a start runs.
     */
    fun open(token: Int = (lastOpen ?: 0) + 1) {
        if (token == lastOpen) return
        val first = lastOpen == null
        lastOpen = token
        if (first || _state.value.launching) return
        _state.update {
            it.copy(
                folder = null, error = null, warningFor = null, editingBase = false,
                creatingIn = null, creatingBusy = false, createError = null,
                recent = prefs.recent(hostId),
            )
        }
        load(_state.value.base, save = false)
    }

    /** False while a start or folder creation is running: the sheet stays until its answer is there. */
    fun canClose(): Boolean = !_state.value.launching && !_state.value.creatingBusy

    /** The sheet closed: a late answer to a timed-out start is dropped silently. */
    fun closed() {
        lateJob?.cancel()
        lateJob = null
        _state.update { it.copy(warningFor = null, creatingIn = null, creatingBusy = false, createError = null) }
    }

    fun reload() = load(_state.value.base, save = false)

    fun editBase() = _state.update { it.copy(editingBase = true) }

    /** The base is saved only once its folders loaded. */
    fun applyBase(base: String) {
        val b = base.trim().ifEmpty { LaunchPrefs.DEFAULT_BASE }
        _state.update { it.copy(base = b, folder = null, editingBase = false, error = null) }
        load(b, save = true)
    }

    /** Enters [folderPath] in the folder browser so its sub-folders can be picked or created. */
    fun enterDir(folderPath: String) {
        if (_state.value.launching) return
        applyBase(folderPath)
    }

    /** Steps one directory level up toward `~`. */
    fun navigateUp() {
        if (_state.value.launching) return
        val parent = parentFolderOf(_state.value.resolvedBase) ?: return
        _state.update { it.copy(base = parent, folder = null, editingBase = false, error = null) }
        load(parent, save = true, fallbackToHomeOnOutside = true)
    }

    private fun load(base: String, save: Boolean, fallbackToHomeOnOutside: Boolean = false) {
        loadJob?.cancel()
        _state.update { it.copy(listing = Listing.Loading) }
        loadJob = scope.launch {
            val r = loadDirs(base)
            if (fallbackToHomeOnOutside && r is DirsResult.Failed && r.code == "outside_home" && base != LaunchPrefs.DEFAULT_BASE) {
                _state.update { it.copy(base = LaunchPrefs.DEFAULT_BASE) }
                val homeRes = loadDirs(LaunchPrefs.DEFAULT_BASE)
                if (homeRes is DirsResult.Ok && save) prefs.setBaseDir(hostId, LaunchPrefs.DEFAULT_BASE)
                _state.update { if (it.base == LaunchPrefs.DEFAULT_BASE) it.copy(listing = listing(homeRes)) else it }
                return@launch
            }
            if (r is DirsResult.Ok && save) prefs.setBaseDir(hostId, base)
            _state.update { if (it.base == base) it.copy(listing = listing(r)) else it }
        }
    }

    fun pick(folder: String) {
        if (_state.value.launching) return
        _state.update { it.copy(folder = folder, error = null) }
    }

    fun back() {
        if (_state.value.launching) return
        _state.update { it.copy(folder = null, error = null) }
    }

    /** Opens the „Create folder“ dialog inside [parent] (defaults to the currently browsed folder). */
    fun openCreateFolder(parent: String? = null) {
        if (_state.value.launching || _state.value.creatingBusy) return
        val targetParent = parent ?: _state.value.resolvedBase
        _state.update { it.copy(creatingIn = targetParent, creatingBusy = false, createError = null) }
    }

    fun dismissCreateFolder() {
        if (_state.value.creatingBusy) return
        _state.update { it.copy(creatingIn = null, createError = null) }
    }

    /** Creates sub-folder [name] inside [State.creatingIn] and selects it for immediate agent launch. */
    fun createFolder(name: String) {
        val parent = _state.value.creatingIn ?: return
        if (_state.value.creatingBusy) return
        val trimmed = name.trim().trim('/')
        val invalid = trimmed.isEmpty() ||
            name.trim().startsWith("/") ||
            name.trim().startsWith("~") ||
            '\\' in trimmed ||
            trimmed.split('/').any { it.isEmpty() || it == "." || it == ".." || it.startsWith(".") }
        if (invalid) {
            _state.update { it.copy(createError = UiText(R.string.agent_error_invalid_folder_name)) }
            return
        }
        _state.update { it.copy(creatingBusy = true, createError = null) }
        scope.launch {
            when (val res = createDir(parent, trimmed)) {
                is MkdirResult.Ok -> {
                    _state.update {
                        it.copy(
                            creatingIn = null,
                            creatingBusy = false,
                            createError = null,
                            folder = res.path,
                            error = null,
                        )
                    }
                    // Keep the underlying folder list fresh in case the user navigates back.
                    if (_state.value.resolvedBase == parent || _state.value.base == parent) {
                        load(_state.value.base, save = false)
                    }
                }
                MkdirResult.HelperTooOld -> _state.update {
                    it.copy(creatingBusy = false, createError = UiText(R.string.agent_mkdir_too_old, INSTALL_COMMAND))
                }
                MkdirResult.Timeout -> _state.update {
                    it.copy(creatingBusy = false, createError = UiText(R.string.agent_error_timeout))
                }
                is MkdirResult.Failed -> _state.update {
                    it.copy(creatingBusy = false, createError = mkdirFailureText(res.code))
                }
            }
        }
    }

    /**
     * A tool button: the warning first (only for a command that skips the agent's confirmations,
     * once per host), else the start.
     */
    fun choose(tool: Tool) {
        val warn = synchronized(lock) {
            val s = _state.value
            if (s.launching || s.warningFor != null || s.folder == null) return
            val risky = tool != Tool.Shell && AgentCommands.skipsConfirmations(commands.commandFor(tool))
            if (risky && !prefs.warned(hostId)) {
                warningShownAt = clock()
                _state.value = s.copy(warningFor = tool)
                true
            } else false
        }
        if (!warn) start(tool)
    }

    /**
     * „Verstanden, starten“. Ignored for [CONFIRM_GUARD_MS] after the warning appeared (the second
     * tap of a fast double tap on a tool button would land here) and after the first confirm.
     */
    fun confirmWarning() {
        val tool = synchronized(lock) {
            val t = _state.value.warningFor ?: return
            if (clock() - warningShownAt < CONFIRM_GUARD_MS) return
            _state.update { it.copy(warningFor = null) }
            t
        }
        prefs.setWarned(hostId)
        start(tool)
    }

    fun dismissWarning() = _state.update { it.copy(warningFor = null) }

    private fun start(tool: Tool) {
        val cwd = synchronized(lock) {
            val s = _state.value
            val f = s.folder ?: return
            if (s.launching) return
            _state.value = s.copy(launching = true, error = null)
            f
        }
        lateJob?.cancel()
        scope.launch {
            val r = launch(cwd, commands.commandFor(tool))
            when (r) {
                is LaunchResult.Ok -> started(cwd, r.tabId)
                is LaunchResult.Timeout -> {
                    _state.update { it.copy(launching = false, error = UiText(R.string.agent_launch_unclear)) }
                    lateJob = scope.launch { r.lateTabId.await()?.let { started(cwd, it) } }
                }
                else -> {
                    if (r is LaunchResult.Failed && r.code == "no_such_dir") prefs.removeRecent(hostId, cwd)
                    _state.update { it.copy(launching = false, error = launchError(r), recent = prefs.recent(hostId)) }
                }
            }
        }
    }

    private fun started(cwd: String, tabId: String) {
        prefs.addRecent(hostId, cwd)
        _state.update { it.copy(launching = false, error = null, recent = prefs.recent(hostId)) }
        _launched.value = tabId
    }

    companion object {
        const val CONFIRM_GUARD_MS = 300L

        /** Returns the parent directory of [path] if it is deeper than `~` / `/Users/<user>`, else null. */
        internal fun parentFolderOf(path: String): String? {
            val p = path.trim().trimEnd('/')
            if (p.isEmpty() || p == "~" || p == "/") return null
            if (p.startsWith("~/")) {
                val idx = p.lastIndexOf('/')
                return if (idx <= 1) "~" else p.substring(0, idx)
            }
            if (p.startsWith("/")) {
                val segs = p.split('/').filter { it.isNotEmpty() }
                // /Users/<user> or /home/<user> is the home root itself (2 segments).
                val minHomeDepth = if (segs.firstOrNull() in setOf("Users", "home")) 2 else 1
                if (segs.size <= minHomeDepth) return null
                return "/" + segs.dropLast(1).joinToString("/")
            }
            return null
        }

        internal fun failureText(code: String): UiText = when (code) {
            "no_such_dir" -> UiText(R.string.agent_error_no_such_dir)
            "outside_home" -> UiText(R.string.agent_error_outside_home)
            "bad_request" -> UiText(R.string.agent_error_bad_request)
            "internal" -> UiText(R.string.agent_error_internal)
            else -> UiText(R.string.agent_error_unavailable)
        }

        internal fun mkdirFailureText(code: String): UiText = when (code) {
            "already_exists" -> UiText(R.string.agent_error_already_exists)
            "bad_request" -> UiText(R.string.agent_error_invalid_folder_name)
            else -> failureText(code)
        }

        private val tooOld get() = UiText(R.string.agent_helper_too_old, INSTALL_COMMAND)

        internal fun listing(r: DirsResult): Listing = when (r) {
            is DirsResult.Ok -> Listing.Loaded(r.base, r.dirs, r.truncated)
            DirsResult.HelperTooOld -> Listing.Problem(tooOld)
            is DirsResult.Failed -> Listing.Problem(failureText(r.code))
            DirsResult.Timeout -> Listing.Problem(UiText(R.string.agent_error_timeout))
        }

        internal fun launchError(r: LaunchResult): UiText? = when (r) {
            is LaunchResult.Ok -> null
            LaunchResult.HelperTooOld -> tooOld
            is LaunchResult.Failed -> failureText(r.code)
            is LaunchResult.Timeout -> UiText(R.string.agent_launch_unclear)
        }
    }
}

/** Keeps the [AgentLaunchModel] of one host across rotation; the launch runs in [viewModelScope]. */
class AgentLaunchViewModel(
    hostId: Long,
    prefs: LaunchPrefs,
    commands: AgentCommands,
    loadDirs: suspend (String) -> DirsResult,
    launch: suspend (String, String) -> LaunchResult,
    createDir: suspend (String, String) -> MkdirResult = { _, _ -> MkdirResult.HelperTooOld },
) : ViewModel() {
    val model = AgentLaunchModel(hostId, prefs, commands, loadDirs, launch, viewModelScope, createDir = createDir)
}
