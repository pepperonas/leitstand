package io.celox.leitstand.ui.changes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.celox.leitstand.AppContainer
import io.celox.leitstand.changes.Commit
import io.celox.leitstand.changes.DiffFile
import io.celox.leitstand.changes.GitChanges
import io.celox.leitstand.changes.GitResult
import io.celox.leitstand.ssh.Connection
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One commit opened from the list: its files once loaded, or that loading failed. */
data class CommitView(val commit: Commit, val files: List<DiffFile>? = null, val failed: Boolean = false)

data class ChangesUi(
    val loading: Boolean = true,
    val result: GitResult? = null,
    /** The last load failed (no connection, timeout); a [result] from before stays visible. */
    val failed: Boolean = false,
    val expanded: Set<String> = emptySet(),
    val commit: CommitView? = null,
)

/**
 * „Änderungen“ of the folder a mirrored agent works in: uncommitted changes, new files, recent
 * commits. Runs git read-only over the mirror's own SSH connection ([connection]).
 */
class ChangesViewModel(
    val hostId: Long,
    val cwd: String,
    private val connection: suspend () -> Connection?,
) : ViewModel() {
    private val _ui = MutableStateFlow(ChangesUi())
    val ui: StateFlow<ChangesUi> = _ui.asStateFlow()
    private var loadJob: Job? = null

    init { refresh() }

    fun refresh() {
        loadJob?.cancel()
        _ui.update { it.copy(loading = true, failed = false) }
        loadJob = viewModelScope.launch {
            val r = runCatching {
                val c = connection() ?: error("no connection")
                val out = c.exec(GitChanges.reportCommand(cwd), GitChanges.TIMEOUT_MS)
                GitChanges.parseReport(out.exitCode, out.stdout)
            }
            _ui.update { u -> r.fold({ u.copy(loading = false, result = it) }, { u.copy(loading = false, failed = true) }) }
        }
    }

    fun toggle(key: String) = _ui.update { u -> u.copy(expanded = if (key in u.expanded) u.expanded - key else u.expanded + key) }

    fun openCommit(commit: Commit) {
        _ui.update { it.copy(commit = CommitView(commit)) }
        viewModelScope.launch {
            val files = runCatching {
                val cmd = GitChanges.commitCommand(cwd, commit.sha) ?: error("bad sha")
                val c = connection() ?: error("no connection")
                val out = c.exec(cmd, GitChanges.TIMEOUT_MS)
                check(out.exitCode != GitChanges.UNSAFE_EXIT) { "unsafe repository config" }
                GitChanges.parseDiff(out.stdout)
            }
            _ui.update { u ->
                if (u.commit?.commit != commit) u
                else u.copy(commit = files.fold({ CommitView(commit, it) }, { CommitView(commit, failed = true) }))
            }
        }
    }

    fun closeCommit() = _ui.update { it.copy(commit = null) }

    companion object {
        const val ARG_HOST = "hostId"
        const val ARG_CWD = "cwd"

        fun factory(c: AppContainer) = viewModelFactory {
            initializer {
                val args = createSavedStateHandle()
                val hostId = requireNotNull(args.get<Long>(ARG_HOST))
                ChangesViewModel(hostId, requireNotNull(args.get<String>(ARG_CWD))) {
                    c.bridgeRegistry.bridge(hostId)?.activeConnection()
                }
            }
        }
    }
}
