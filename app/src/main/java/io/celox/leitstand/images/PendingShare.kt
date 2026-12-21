package io.celox.leitstand.images

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What came of one share: the causes of the images that were refused, and whether the list was cut. */
data class ShareReport(val rejected: List<Throwable>, val truncated: Boolean)

/** The usable URIs of a share intent (at most [ImagePolicy.MAX_ATTACHMENTS]) and whether more were offered. */
data class SharedUris(val uris: List<Uri>, val truncated: Boolean)

/**
 * The stream URIs of a SEND / SEND_MULTIPLE intent — input from another app, so only `content://`
 * URIs of other apps pass: a `file://` URI (or one of this app's own providers) could point into
 * this app's data and make it upload its own database or keys. A wrong extra type gives nothing.
 * The first [ImagePolicy.MAX_ATTACHMENTS] are kept, before anything is prepared. Never logs a URI.
 */
fun shareUris(intent: Intent, ownPackage: String): SharedUris {
    val raw: List<Uri> = try {
        when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(streamUri(intent))
            Intent.ACTION_SEND_MULTIPLE -> streamUris(intent)
            else -> emptyList()
        }
    } catch (_: RuntimeException) {
        emptyList()
    }
    val usable = raw.filter { isForeignContentUri(it, ownPackage) }
    return SharedUris(usable.take(ImagePolicy.MAX_ATTACHMENTS), usable.size > ImagePolicy.MAX_ATTACHMENTS)
}

private fun isForeignContentUri(uri: Uri, ownPackage: String): Boolean {
    if (!"content".equals(uri.scheme, ignoreCase = true)) return false
    // "user@authority": the content resolver reads the part after the last '@' as the authority.
    val authority = uri.authority?.substringAfterLast('@')?.lowercase() ?: return false
    return authority.isNotEmpty() && !authority.startsWith(ownPackage.lowercase())
}

private fun streamUri(intent: Intent): Uri? = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)

private fun streamUris(intent: Intent): List<Uri> {
    // Typed as List<*>: a list of strings must not blow up later, element by element.
    val list: List<*> = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
    return list.filterIsInstance<Uri>()
}

/**
 * Images shared from other apps wait here, process-wide, until the user opens a session: the one
 * view model that opens it [take]s them. A new share replaces (and cleans up) a pending one.
 * Main thread only.
 */
class PendingShare(
    private val prepare: suspend (Uri) -> PreparedAttachment,
    private val discardImage: (PreparedAttachment) -> Unit,
    private val scope: CoroutineScope,
) {
    private val _images = MutableStateFlow<List<PreparedAttachment>>(emptyList())
    val images: StateFlow<List<PreparedAttachment>> = _images.asStateFlow()

    private val _preparing = MutableStateFlow(false)
    /** True while a share's images are being copied and shrunk. */
    val preparing: StateFlow<Boolean> = _preparing.asStateFlow()

    private val _report = MutableStateFlow<ShareReport?>(null)
    /**
     * What came of the last share (refused images, list cut), held until a visible screen has shown
     * it and called [reportShown]: with two activity instances whichever is in front shows it, once.
     */
    val report: StateFlow<ShareReport?> = _report.asStateFlow()

    /** The report was shown: forget it. */
    fun reportShown() { _report.value = null }

    private var job: Job? = null

    /** Replaces a pending share: the old files go, a running preparation is cancelled. Keeps the first 10. */
    fun offer(uris: List<Uri>, truncated: Boolean = false) {
        if (uris.isEmpty()) return
        clear()
        val wanted = uris.take(ImagePolicy.MAX_ATTACHMENTS)
        val cut = truncated || uris.size > wanted.size
        _preparing.value = true
        lateinit var thisJob: Job
        thisJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val done = mutableListOf<PreparedAttachment>()
            val errors = mutableListOf<Throwable>()
            var committed = false
            try {
                for (u in wanted) {
                    ensureActive()
                    try {
                        done += prepare(u)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        ensureActive()
                        errors += e
                    }
                }
                ensureActive()
                if (job === thisJob) {
                    _images.value = done
                    _preparing.value = false
                    job = null
                    committed = true
                    if (errors.isNotEmpty() || cut) _report.value = ShareReport(errors, cut)
                }
            } finally {
                if (!committed) {
                    done.forEach(discardImage) // replaced or discarded meanwhile: nobody will take them
                }
            }
        }
        job = thisJob
        thisJob.start()
    }

    /** Hands the images over (and forgets them): the caller owns the files from here on. */
    fun take(): List<PreparedAttachment> {
        val taken = _images.value
        _images.value = emptyList()
        return taken
    }

    /** Throws the share away: cancels a preparation and deletes the files. */
    fun discard() {
        clear()
    }

    private fun clear() {
        job?.cancel()
        job = null
        _preparing.value = false
        _report.value = null
        val old = _images.value
        _images.value = emptyList()
        old.forEach(discardImage)
    }
}
