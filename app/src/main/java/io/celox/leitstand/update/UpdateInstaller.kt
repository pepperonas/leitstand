package io.celox.leitstand.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Where an in-app update stands. */
sealed interface InstallState {
    data object Idle : InstallState
    /** [progress] 0..1, or null while the size is unknown. */
    data class Downloading(val progress: Float?) : InstallState
    data object Verifying : InstallState
    /** Verified and waiting for "Install unknown apps". */
    data object NeedsPermission : InstallState
    /** Handed to Android; its confirmation dialog is the next thing the user sees. */
    data object Installing : InstallState
    data class Failed(val reason: UpdateFailure) : InstallState
}

enum class UpdateFailure { NO_RELEASE, NETWORK, CHECKSUM, INSTALL }

/** What Android's installer reported, reduced to what the app acts on. */
enum class InstallOutcome { SUCCESS, CANCELLED, FAILED }

/** The session was abandoned before its commit (the user cancelled during the copy). */
class InstallAbandonedException : Exception("abandoned before commit")

/**
 * Android's package installer, behind an interface so the flow is testable. Everything is keyed
 * by session id, so a late abandon or result of an old session never touches a newer one.
 */
interface InstallGateway {
    fun canInstallPackages(): Boolean

    /**
     * Creates a session, tells [onSession] its id (before the copy), copies [apk] into it and
     * commits it; returns the id. A session abandoned before the commit, or for which [cancelled]
     * says true right before it, is abandoned and never committed ([InstallAbandonedException]).
     * Blocking I/O: never on the main thread.
     */
    fun install(apk: File, onSession: (Int) -> Unit, cancelled: () -> Boolean = { false }): Int

    /** Whether Android's confirmation screen for [session] is waiting to be shown. */
    fun confirmPending(session: Int): Boolean

    /** Starts the waiting confirmation screen of [session]; false when there is none or it could not be started. */
    fun launchConfirm(session: Int): Boolean

    /** Gives up [session] (also if its copy still runs) and forgets its confirmation. */
    fun abandon(session: Int)

    /** The installer reported a final result for [session]: forget it and its confirmation. */
    fun finished(session: Int)
}

/**
 * Updates the app from inside the app: fetch the newest release file, verify it against the
 * published SHA-256, hand it to Android's package installer.
 *
 * Why not just open the download link: browsers hold an APK back behind a "this file might be
 * harmful" question that can stay hidden when the browser was opened from another app. Here nothing
 * is left to a browser. Android still shows its own confirmation, and it refuses any file that is
 * not signed with the key of the installed app.
 *
 * The file lives in the app's cache; a broken download resumes on the next try, and a file that
 * does not verify is deleted, never installed.
 *
 * The state lives in memory only: after process death (mid-download, or with Android's installer
 * dialog open) the next start is [InstallState.Idle] and offers the update again.
 */
class UpdateInstaller(
    private val source: ApkSource,
    private val gateway: InstallGateway,
    private val dir: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    private val _state = MutableStateFlow<InstallState>(InstallState.Idle)
    val state: StateFlow<InstallState> = _state.asStateFlow()

    /** Verified and waiting for the install permission. */
    private var ready: File? = null

    /** The pending confirmation covered the app since it was last started (so it was shown). */
    @Volatile private var confirmShown = false

    private val lock = Any()

    /** Counts install attempts; a cancel belongs to the attempt that was running. */
    private var attempt = 0
    private var cancelledAttempt = -1

    /** The session of the running attempt, once Android handed it out. */
    @Volatile private var session: Int? = null

    /** Starts the update unless one is already running. [installedVersion] is this build's versionName. */
    fun start(installedVersion: String) {
        if (busy()) return
        _state.value = InstallState.Downloading(null)
        scope.launch { run(installedVersion) }
    }

    /** After the user came back from "Install unknown apps": install if it is allowed now. */
    fun onPermissionMaybeGranted() {
        val file = ready ?: return
        if (_state.value != InstallState.NeedsPermission || !gateway.canInstallPackages()) return
        _state.value = InstallState.Installing
        scope.launch { install(file) }
    }

    /**
     * The installer sent its confirmation screen (the receiver handed it to the gateway). Started
     * at once; Android may block that while the app is in the background — then [onUiResumed]
     * starts it again.
     */
    fun onConfirmPending(sessionId: Int) {
        if (sessionId != session || _state.value != InstallState.Installing) return
        confirmShown = false
        gateway.launchConfirm(sessionId)
    }

    /** The UI was covered or left. With a confirmation pending, that is most likely the confirmation itself. */
    fun onUiPaused() {
        val id = session ?: return
        if (_state.value == InstallState.Installing && gateway.confirmPending(id)) confirmShown = true
    }

    /**
     * The UI is in front again: continue after "Install unknown apps", or show a confirmation that
     * Android never put on screen (blocked in the background). A confirmation that did cover the
     * app is not shown again — its result is on the way, and "Cancel" is there if it never comes.
     */
    fun onUiResumed() {
        when (_state.value) {
            InstallState.NeedsPermission -> onPermissionMaybeGranted()
            InstallState.Installing -> session?.let { id ->
                if (gateway.confirmPending(id) && !confirmShown) gateway.launchConfirm(id)
            }
            else -> Unit
        }
    }

    /**
     * "Cancel" while installing: abandons the session — also while its file is still being copied
     * (then it is never committed, and Android shows no confirmation); the offer shows again.
     */
    fun cancelInstall() {
        val id = synchronized(lock) {
            if (_state.value != InstallState.Installing) return
            _state.value = InstallState.Idle
            cancelledAttempt = attempt
            session.also { session = null }
        }
        // No session yet: the attempt abandons it as soon as Android hands it out.
        if (id != null) scope.launch { withContext(io) { runCatching { gateway.abandon(id) } } }
    }

    fun onInstallResult(sessionId: Int, outcome: InstallOutcome) {
        gateway.finished(sessionId)
        // An older session (cancelled, replaced) or a new process: a late answer changes nothing.
        if (sessionId != session || _state.value != InstallState.Installing) return
        session = null
        _state.value = when (outcome) {
            // On success the process is replaced and never sees this; a cancel is not an error.
            InstallOutcome.SUCCESS, InstallOutcome.CANCELLED -> InstallState.Idle
            InstallOutcome.FAILED -> InstallState.Failed(UpdateFailure.INSTALL)
        }
    }

    fun dismissFailure() {
        if (_state.value is InstallState.Failed) _state.value = InstallState.Idle
    }

    private fun busy(): Boolean = when (_state.value) {
        is InstallState.Downloading, InstallState.Verifying, InstallState.Installing -> true
        else -> false
    }

    private suspend fun run(installedVersion: String) {
        try {
            val apk = withContext(io) { source.latestApk() }
            // Never a pre-release, never the same or an older version — whatever the source says.
            if (apk == null || !UpdatePolicy.offerable(apk.version, installedVersion)) return fail(UpdateFailure.NO_RELEASE)
            val file = withContext(io) {
                prepare(apk).also { target ->
                    source.download(apk, target) { have, total ->
                        _state.value = InstallState.Downloading(if (total > 0) have.toFloat() / total else null)
                    }
                }
            }
            _state.value = InstallState.Verifying
            if (withContext(io) { sha256(file) } != apk.sha256) {
                withContext(io) { file.delete() }
                return fail(UpdateFailure.CHECKSUM)
            }
            ready = file
            if (gateway.canInstallPackages()) {
                _state.value = InstallState.Installing
                install(file)
            } else {
                _state.value = InstallState.NeedsPermission
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Network, storage: the partial file stays, the next attempt resumes from it.
            fail(UpdateFailure.NETWORK)
        }
    }

    /** The copy into Android's installer (and its fsync) runs on [io], never on the caller's thread. */
    private suspend fun install(file: File) {
        confirmShown = false
        val mine = synchronized(lock) { session = null; ++attempt }
        val r = withContext(io) {
            runCatching {
                gateway.install(
                    file,
                    onSession = { id ->
                        val cancelled = synchronized(lock) {
                            (cancelledAttempt == mine).also { if (!it) session = id }
                        }
                        // Cancelled before Android handed out the session: give it up before the copy.
                        if (cancelled) gateway.abandon(id)
                    },
                    // Checked right before the commit: a Cancel during the copy is honoured.
                    cancelled = { synchronized(lock) { cancelledAttempt == mine } },
                )
            }
        }
        val cancelled = synchronized(lock) { cancelledAttempt == mine }
        if (r.isFailure && !cancelled) fail(UpdateFailure.INSTALL)
    }

    /** The target file for [apk]; files of other versions are removed so the cache holds one APK. */
    private fun prepare(apk: ApkRelease): File {
        dir.mkdirs()
        dir.listFiles()?.filter { it.name != apk.name }?.forEach { it.delete() }
        return File(dir, apk.name)
    }

    private fun fail(reason: UpdateFailure) {
        _state.value = InstallState.Failed(reason)
    }

    companion object {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
