package io.celox.leitstand.ui.terminal

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import io.celox.leitstand.images.ImagePolicy
import io.celox.leitstand.images.PendingShare
import io.celox.leitstand.images.PreparedAttachment
import io.celox.leitstand.images.UploadProgress
import io.celox.leitstand.R
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ui.UiText
import io.celox.leitstand.ui.images.imageErrorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.celox.leitstand.AppContainer
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.session.TerminalSession

/**
 * Looks the session up by the route's `sessionId`. Holds no connection itself — the session
 * belongs to [SessionManager], so clearing this ViewModel never closes a shell.
 */
class TerminalViewModel(
    handle: SavedStateHandle,
    private val sessions: SessionManager,
    /** Copies a picked image into the cache and makes it sendable (the production one is `ImagePreparer.prepare`). */
    private val prepare: suspend (Uri) -> PreparedAttachment,
    /** Deletes a prepared image's file (`ImagePreparer.discard`). */
    private val discard: (PreparedAttachment) -> Unit,
    /** Images shared from other apps: taken once, and only by a screen that can use them at once. */
    private val pendingShare: PendingShare? = null,
    /** Copies a picked file or recording unchanged (`ImagePreparer.prepareFile`). */
    private val prepareFile: suspend (Uri) -> PreparedAttachment = prepare,
) : ViewModel() {
    val sessionId: String = checkNotNull(handle["sessionId"])

    /** The session while it is listed; null once [SessionManager.close] removed it. */
    val session: StateFlow<TerminalSession?> = sessions.sessions
        .map { list -> list.firstOrNull { it.id == sessionId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, sessions.get(sessionId))

    /** True if the session existed when the screen opened (then its removal means „leave“, not „missing“). */
    val existedAtStart: Boolean = session.value != null

    /** The user ends the session explicitly („Trennen“ / „Schließen“). */
    fun close() = sessions.close(sessionId)

    /** Another try after the session gave up reconnecting by itself. */
    fun reconnect() { session.value?.reconnect() }

    private val _upload = MutableStateFlow<UploadProgress?>(null)
    /** Non-null while images are uploading. */
    val upload: StateFlow<UploadProgress?> = _upload.asStateFlow()

    private val _preparing = MutableStateFlow(false)
    /** True from the pick until the upload starts (or the batch ends). */
    val preparing: StateFlow<Boolean> = _preparing.asStateFlow()

    private val _messages = Channel<UiText>(Channel.BUFFERED)
    /** One-off messages (failures, limits) for a snackbar. */
    val messages: Flow<UiText> = _messages.receiveAsFlow()

    private var sendJob: Job? = null
    /** Main thread: a batch (prepare + upload + type) is in flight; picks meanwhile are refused. */
    private var busy = false

    /** What one batch tells the user: at most one message, a failure beats a note. */
    private class Batch {
        var note: UiText? = null
        var failure: UiText? = null
    }

    /**
     * Prepares the picked [uris] (first [ImagePolicy.MAX_ATTACHMENTS]), uploads them, then types their
     * remote paths at the cursor — without Enter. Ignored while a batch is in flight.
     */
    fun attachImages(uris: List<Uri>) = attach(uris, prepare)

    /** Like [attachImages] for files of any type and voice recordings: sent unchanged. */
    fun attachFiles(uris: List<Uri>) = attach(uris, prepareFile)

    private fun attach(uris: List<Uri>, prepare: suspend (Uri) -> PreparedAttachment) {
        if (uris.isEmpty() || busy) return
        val images = mutableListOf<PreparedAttachment>()
        launchBatch(cleanup = { images.forEach(discard) }) { batch ->
            if (openSession(batch) == null) return@launchBatch
            if (uris.size > ImagePolicy.MAX_ATTACHMENTS) batch.note = UiText(R.string.image_limit_reached)
            for (u in uris.take(ImagePolicy.MAX_ATTACHMENTS)) {
                try {
                    images += prepare(u)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (batch.note == null) batch.note = imageErrorText(e)
                }
            }
            uploadAndInsert(images, batch)
        }
    }

    /**
     * Images prepared elsewhere (shared into the app); same limit. Ownership passes here: the files
     * are discarded afterwards — at once if a batch is already in flight.
     */
    fun attachPrepared(images: List<PreparedAttachment>) {
        if (images.isEmpty()) return
        if (busy) { images.forEach(discard); return }
        val own = images.take(ImagePolicy.MAX_ATTACHMENTS)
        images.drop(ImagePolicy.MAX_ATTACHMENTS).forEach(discard)
        launchBatch(cleanup = { own.forEach(discard) }) { batch ->
            if (images.size > own.size) batch.note = UiText(R.string.image_limit_reached)
            if (openSession(batch) != null) uploadAndInsert(own, batch)
        }
    }

    /** Stops the running batch, preparing or uploading; nothing is typed, nothing is said. */
    fun cancelUpload() {
        sendJob?.cancel()
    }

    /** Runs [block] as the one batch; [cleanup] runs in every case, then the user hears at most one message. */
    private fun launchBatch(cleanup: () -> Unit, block: suspend (Batch) -> Unit) {
        busy = true
        _preparing.value = true
        val batch = Batch()
        // UNDISPATCHED: even a screen that is already gone still discards the files.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            sendJob = coroutineContext[Job]
            var done = false
            try {
                block(batch)
                done = true
            } finally {
                sendJob = null
                busy = false
                _preparing.value = false
                _upload.value = null
                cleanup()
                if (done) (batch.failure ?: batch.note)?.let { _messages.trySend(it) }
            }
        }
    }

    /** The session if its shell is open; otherwise the one „not connected“ message. */
    private fun openSession(batch: Batch): TerminalSession? {
        val s = session.value
        if (s != null && s.state.value is TerminalSession.State.Open) return s
        batch.failure = imageErrorText(SshError.Disconnected("not connected"))
        return null
    }

    private suspend fun uploadAndInsert(images: List<PreparedAttachment>, batch: Batch) {
        if (images.isEmpty()) return
        val s = openSession(batch) ?: return
        _preparing.value = false
        val paths = try {
            images.mapIndexed { i, img ->
                _upload.value = UploadProgress(i + 1, images.size, 0, img.bytes)
                s.uploadImage(img.file, img.ext) { sent, total ->
                    _upload.value = UploadProgress(i + 1, images.size, sent, total)
                }.path
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A cancel that surfaced as some other exception is still the user's cancel: say nothing.
            currentCoroutineContext().ensureActive()
            batch.failure = imageErrorText(e)
            return
        }
        // No suspension point from here to the write: a cleared screen or a closed session wins.
        currentCoroutineContext().ensureActive()
        if (s.state.value !is TerminalSession.State.Open) {
            batch.failure = imageErrorText(SshError.Disconnected("not connected"))
            return
        }
        s.write(terminalImageInsert(paths, s.bracketedPaste).toByteArray())
    }

    /** Images shared while this screen is open (count of the new share); the screen offers „attach here“. */
    val shareArrived: Flow<Int> = (pendingShare?.images ?: MutableStateFlow(emptyList()))
        .map { it.size }.distinctUntilChanged().drop(1).filter { it > 0 }

    /**
     * Attaches the pending share to this session if it can use it now: the shell is open and no batch
     * is in flight (a batch handed in meanwhile would be discarded). Otherwise the share stays pending;
     * [say] tells why.
     */
    fun takeShare(say: Boolean = true) {
        val share = pendingShare ?: return
        if (share.images.value.isEmpty()) return
        if (session.value?.state?.value !is TerminalSession.State.Open) {
            if (say) _messages.trySend(imageErrorText(SshError.Disconnected("not connected")))
            return
        }
        if (busy) {
            if (say) _messages.trySend(UiText(R.string.attachment_preparing))
            return
        }
        attachPrepared(share.take())
    }

    // After every property above: a share waiting when the screen opens goes to an open session at once.
    init { takeShare(say = false) }

    override fun onCleared() {
        // viewModelScope is cancelled: running uploads end and discard their files themselves.
        _messages.close()
    }

    companion object {
        fun factory(c: AppContainer) = viewModelFactory {
            initializer {
                TerminalViewModel(createSavedStateHandle(), c.sessions, c.imagePreparer::prepare, c.imagePreparer::discard, c.pendingShare, c.imagePreparer::prepareFile)
            }
        }
    }
}
