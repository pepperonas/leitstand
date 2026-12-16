package io.celox.leitstand.images

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
class PendingShareTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val discarded = mutableListOf<String>()
    private var gate: CompletableDeferred<Unit>? = null

    @After fun tearDown() = scope.cancel()

    private fun uris(n: Int, prefix: String = "ok") = List(n) { Uri.parse("content://other.provider/$prefix$it") }

    private fun share() = PendingShare(
        prepare = { u ->
            val name = u.lastPathSegment!!
            if (name.startsWith("bad")) throw ImagePrepareError.Unreadable()
            if (name.startsWith("slow")) gate?.await()
            PreparedAttachment(name, File("/nonexistent/$name"), UploadName.Jpg, 1, null)
        },
        discardImage = { discarded += it.id },
        scope = scope,
    )

    @Test fun offerThreeGivesThreeImages() {
        val s = share()
        s.offer(uris(3))
        assertEquals(3, s.images.value.size)
        assertFalse(s.preparing.value)
    }

    @Test fun anotherOfferReplacesAndDeletesTheFirstFiles() {
        val s = share()
        s.offer(uris(3, "a"))
        s.offer(uris(2, "b"))
        assertEquals(listOf("b0", "b1"), s.images.value.map { it.id })
        assertEquals(listOf("a0", "a1", "a2"), discarded)
    }

    @Test fun offerTwelveKeepsTen() {
        val s = share()
        s.offer(uris(12))
        assertEquals(10, s.images.value.size)
        assertTrue(s.report.value!!.truncated)
    }

    @Test fun oneUnreadableOfThreeGivesTwoAndAReport() {
        val s = share()
        s.offer(listOf(Uri.parse("content://p/ok1"), Uri.parse("content://p/bad"), Uri.parse("content://p/ok2")))
        assertEquals(2, s.images.value.size)
        val report = s.report.value!!
        assertEquals(1, report.rejected.size)
        assertTrue(report.rejected.single() is ImagePrepareError.Unreadable)
        assertFalse(report.truncated)
    }

    @Test fun takeEmptiesWithoutDeleting() {
        val s = share()
        s.offer(uris(2))
        val taken = s.take()
        assertEquals(2, taken.size)
        assertTrue(s.images.value.isEmpty())
        assertTrue(discarded.isEmpty())
        assertTrue(s.take().isEmpty())
    }

    @Test fun discardDeletes() {
        val s = share()
        s.offer(uris(2))
        s.discard()
        assertTrue(s.images.value.isEmpty())
        assertEquals(listOf("ok0", "ok1"), discarded)
    }

    @Test fun aNewOfferCancelsAShareStillPreparing() {
        val s = share()
        gate = CompletableDeferred()
        s.offer(listOf(Uri.parse("content://p/ok0"), Uri.parse("content://p/slow1")))
        assertTrue(s.preparing.value)
        assertTrue(s.images.value.isEmpty())
        s.offer(listOf(Uri.parse("content://p/new")))
        assertEquals(listOf("new"), s.images.value.map { it.id })
        assertFalse(s.preparing.value)
        gate!!.complete(Unit)
        // The first share's finished image was thrown away, the new one is untouched.
        assertEquals(listOf("ok0"), discarded)
        assertEquals(listOf("new"), s.images.value.map { it.id })
    }

    @Test fun aReportIsHeldUntilSomeoneShowedItAndThenShownOnlyOnce() {
        val s = share()
        s.offer(listOf(Uri.parse("content://p/bad")))
        // Two screens (two activity instances) watch the same state; the hidden one never shows it.
        val hidden = s.report
        val front = s.report
        assertEquals(1, hidden.value!!.rejected.size)
        assertEquals(1, front.value!!.rejected.size)
        s.reportShown()
        assertEquals(null, hidden.value)
        assertEquals(null, front.value)
    }

    @Test fun aNewShareReplacesTheOldReport() {
        val s = share()
        s.offer(listOf(Uri.parse("content://p/bad")))
        s.offer(uris(1))
        assertEquals(null, s.report.value)
    }

    @Test fun emptyOfferChangesNothing() {
        val s = share()
        s.offer(uris(2))
        s.offer(emptyList())
        assertEquals(2, s.images.value.size)
    }

    // --- shareUris: the intent is input from another app ---

    private fun send(uri: Uri?) = Intent(Intent.ACTION_SEND).apply { if (uri != null) putExtra(Intent.EXTRA_STREAM, uri) }

    private fun sendMany(list: List<Uri>) =
        Intent(Intent.ACTION_SEND_MULTIPLE).apply { putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(list)) }

    private val own = "io.celox.leitstand"

    @Test @Config(sdk = [26]) fun singleStreamOnApi26() {
        val u = Uri.parse("content://media/external/images/media/5")
        assertEquals(listOf(u), shareUris(send(u), own).uris)
        assertTrue(shareUris(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, "content://p/x"), own).uris.isEmpty())
    }

    @Test @Config(sdk = [26]) fun multipleStreamsOnApi26() {
        val list = uris(3)
        assertEquals(list, shareUris(sendMany(list), own).uris)
        assertTrue(shareUris(Intent(Intent.ACTION_SEND_MULTIPLE).putStringArrayListExtra(Intent.EXTRA_STREAM, arrayListOf("content://p/x")), own).uris.isEmpty())
    }

    /** A file fetched from a host and shared back into the app must not be uploaded from our own provider. */
    @Test fun ownFileProviderUrisAreDropped() {
        assertTrue(shareUris(send(Uri.parse("content://io.celox.leitstand.files/remote/1/k/a.png")), own).uris.isEmpty())
    }

    @Test fun fileUrisAreDropped() {
        assertTrue(shareUris(send(Uri.parse("file:///data/data/io.celox.leitstand/databases/leitstand.db")), own).uris.isEmpty())
        assertTrue(shareUris(send(Uri.parse("android.resource://io.celox.leitstand/1")), own).uris.isEmpty())
        assertTrue(shareUris(send(Uri.parse("/sdcard/x.png")), own).uris.isEmpty())
    }

    @Test fun ownAuthorityContentUrisAreDropped() {
        assertTrue(shareUris(send(Uri.parse("content://io.celox.leitstand.fileprovider/x")), own).uris.isEmpty())
        assertTrue(shareUris(send(Uri.parse("content://IO.CELOX.LEITSTAND/x")), own).uris.isEmpty())
        // A user prefix must not hide the real authority.
        assertTrue(shareUris(send(Uri.parse("content://0@io.celox.leitstand.fileprovider/x")), own).uris.isEmpty())
    }

    @Test fun otherContentUrisAreKept() {
        val u = Uri.parse("content://media/external/images/media/5")
        assertEquals(listOf(u), shareUris(send(u), own).uris)
    }

    @Test fun mixedListKeepsOnlyForeignContent() {
        val keep = Uri.parse("content://com.android.providers.media.documents/document/image%3A5")
        val r = shareUris(sendMany(listOf(Uri.parse("file:///x"), keep, Uri.parse("content://io.celox.leitstand.x/y"))), own)
        assertEquals(listOf(keep), r.uris)
        assertFalse(r.truncated)
    }

    @Test fun twelveOfferedGiveTenAndSayTruncated() {
        val r = shareUris(sendMany(uris(12)), own)
        assertEquals(10, r.uris.size)
        assertTrue(r.truncated)
    }

    @Test fun missingOrWrongTypedExtraGivesNothing() {
        assertTrue(shareUris(send(null), own).uris.isEmpty())
        assertTrue(shareUris(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, "content://p/x"), own).uris.isEmpty())
        assertTrue(shareUris(Intent(Intent.ACTION_SEND_MULTIPLE).putExtra(Intent.EXTRA_STREAM, 42), own).uris.isEmpty())
        assertTrue(shareUris(Intent(Intent.ACTION_SEND_MULTIPLE).putStringArrayListExtra(Intent.EXTRA_STREAM, arrayListOf("content://p/x")), own).uris.isEmpty())
        assertTrue(shareUris(Intent(Intent.ACTION_VIEW, Uri.parse("content://p/x")), own).uris.isEmpty())
        assertNotNull(shareUris(Intent(), own))
    }
}
