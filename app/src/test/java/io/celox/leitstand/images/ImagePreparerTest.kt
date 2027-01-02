package io.celox.leitstand.images

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImagePreparerTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir = File(context.cacheDir, "attachments")
    private var n = 0

    @Before fun clean() { dir.deleteRecursively() }
    @After fun cleanUp() { dir.deleteRecursively() }

    private fun bitmapBytes(w: Int, h: Int, format: Bitmap.CompressFormat): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFF3366CC.toInt())
        return ByteArrayOutputStream().also { bmp.compress(format, 90, it) }.toByteArray()
    }

    private fun serve(bytes: ByteArray): Uri {
        val uri = Uri.parse("content://test.images/${n++}")
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))
        return uri
    }

    private fun prepare(bytes: ByteArray, preparer: ImagePreparer = ImagePreparer(context)) =
        runBlocking { preparer.prepare(serve(bytes)) }

    private fun size(file: File): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        return o.outWidth to o.outHeight
    }

    @Test fun pngStaysUnchanged() {
        val png = bitmapBytes(300, 200, Bitmap.CompressFormat.PNG)
        val out = prepare(png)
        assertEquals(UploadName.Png, out.ext)
        assertArrayEquals(png, out.file.readBytes())
        assertEquals(png.size.toLong(), out.bytes)
        assertEquals(dir.canonicalFile, out.file.canonicalFile.parentFile)
        assertNotNull(out.thumbnail)
        val thumb = out.thumbnail!!
        assertTrue(maxOf(thumb.width, thumb.height) <= 160)
        assertEquals(listOf(out.file.name), dir.list()!!.toList())
    }

    @Test fun largeJpegIsScaledDown() {
        val out = prepare(bitmapBytes(4000, 3000, Bitmap.CompressFormat.JPEG))
        assertEquals(UploadName.Jpg, out.ext)
        assertEquals(2000 to 1500, size(out.file))
        assertEquals(listOf(out.file.name), dir.list()!!.toList()) // source copy removed
    }

    @Test fun webpBecomesJpeg() {
        val out = prepare(bitmapBytes(300, 200, Bitmap.CompressFormat.WEBP_LOSSY))
        assertEquals(UploadName.Jpg, out.ext)
        assertEquals(300 to 200, size(out.file))
    }

    @Test fun exifOrientationIsApplied() {
        val file = File(context.cacheDir, "exif-src.jpg")
        file.writeBytes(bitmapBytes(400, 200, Bitmap.CompressFormat.JPEG))
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val out = prepare(file.readBytes())
        file.delete()
        assertEquals(200 to 400, size(out.file))
    }

    @Test fun hugeSourceIsDecodedWithSampling() {
        // 12000x9000 would need ~432 MB as a full-size bitmap; sampling keeps decoding bounded.
        val out = prepare(bitmapBytes(12000, 9000, Bitmap.CompressFormat.JPEG))
        assertEquals(2000 to 1500, size(out.file))
    }

    @Test fun textIsNotAnImage() {
        try { prepare("hello world".toByteArray()); fail() } catch (_: ImagePrepareError.NotAnImage) {}
        assertTrue(dir.list().isNullOrEmpty())
    }

    @Test fun emptyStreamIsNotAnImage() {
        try { prepare(ByteArray(0)); fail() } catch (_: ImagePrepareError.NotAnImage) {}
        assertTrue(dir.list().isNullOrEmpty())
    }

    @Test fun resultOverTheLimitIsRejectedWithoutLeftovers() {
        val preparer = ImagePreparer(context, maxResultBytes = 10)
        try { prepare(bitmapBytes(400, 300, Bitmap.CompressFormat.JPEG), preparer); fail() } catch (_: ImagePrepareError.TooLarge) {}
        assertTrue(dir.list().isNullOrEmpty())
    }

    @Test fun discardDeletesTheFile() {
        val out = prepare(bitmapBytes(50, 50, Bitmap.CompressFormat.PNG))
        ImagePreparer(context).discard(out)
        assertFalse(out.file.exists())
    }

    @Test fun clearAllEmptiesTheDirectory() {
        prepare(bitmapBytes(50, 50, Bitmap.CompressFormat.PNG))
        prepare(bitmapBytes(60, 60, Bitmap.CompressFormat.PNG))
        assertEquals(2, dir.list()!!.size)
        ImagePreparer(context).clearAll()
        assertEquals(0, dir.list()!!.size)
    }

    /** Fails to open in the three ways a real provider can. */
    class FailingProvider : ContentProvider() {
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = when (uri.lastPathSegment) {
            "io" -> throw FileNotFoundException("gone")
            "sec" -> throw SecurityException("revoked")
            else -> null
        }
        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    private fun assertUnreadable(uri: Uri) {
        try { runBlocking { ImagePreparer(context).prepare(uri) }; fail() } catch (_: ImagePrepareError.Unreadable) {}
        assertTrue(dir.list().isNullOrEmpty())
    }

    @Test fun openFailuresAreUnreadable() {
        Robolectric.setupContentProvider(FailingProvider::class.java, "test.fail")
        assertUnreadable(Uri.parse("content://test.fail/null"))
        assertUnreadable(Uri.parse("content://test.fail/io"))
        assertUnreadable(Uri.parse("content://test.fail/sec"))
    }

    @Test fun readFailureIsUnreadableAndLeavesNothing() {
        val uri = Uri.parse("content://test.images/readfail")
        shadowOf(context.contentResolver).registerInputStream(uri, object : InputStream() {
            var first = true
            override fun read(): Int = throw IOException("boom")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (first) { first = false; b[off] = 1; return 1 }
                throw IOException("boom")
            }
        })
        assertUnreadable(uri)
    }

    @Test fun endlessSourceIsCutOffAtTheInputLimit() {
        var handedOut = 0L
        val uri = Uri.parse("content://test.images/endless")
        shadowOf(context.contentResolver).registerInputStream(uri, object : InputStream() {
            override fun read(): Int = 'x'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int { handedOut += len; return len }
        })
        val limit = 100L * 1024
        try { runBlocking { ImagePreparer(context, maxSourceBytes = limit).prepare(uri) }; fail() }
        catch (_: ImagePrepareError.TooLarge) {}
        assertTrue("read $handedOut", handedOut <= limit + 64 * 1024)
        assertTrue(dir.list().isNullOrEmpty())
    }

    @Test fun cancelledPrepareLeavesNoFile() {
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val uri = Uri.parse("content://test.images/slow")
        shadowOf(context.contentResolver).registerInputStream(uri, object : InputStream() {
            var calls = 0
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (++calls == 1) { b[off] = 1; reading.countDown(); return 1 }
                release.await(10, TimeUnit.SECONDS)
                b[off] = 1
                return 1
            }
        })
        var cancelled = false
        runBlocking {
            val job = launch(Dispatchers.Default) {
                try { ImagePreparer(context).prepare(uri) } catch (e: CancellationException) { cancelled = true; throw e }
            }
            assertTrue(reading.await(10, TimeUnit.SECONDS))
            job.cancel()
            release.countDown()
            job.join()
        }
        assertTrue(cancelled)
        assertTrue(dir.list().isNullOrEmpty())
    }

    @Test fun removingMindsNeitherFoldersNorFilesThatAreGone() {
        val preparer = ImagePreparer(context)
        val folder = File(context.cacheDir, "gone-test/a").apply { mkdirs() }
        File(folder, "b").writeText("x")
        preparer.remove(folder.parentFile!!)
        assertFalse(folder.parentFile!!.exists())
        preparer.remove(folder)     // deleteRecursively() fails here when assertions are on
    }

    @Test fun clearStaleRemovesOnlyOldFiles() {
        dir.mkdirs()
        // The app's own start-up cleanup (LeitstandApp, clearStale(startedAt)) may run on this
        // directory at any moment; dating "fresh" in the future keeps it out of that sweep too.
        val now = System.currentTimeMillis()
        val old = File(dir, "old.jpg").apply { writeBytes(byteArrayOf(1)); setLastModified(1_000) }
        val fresh = File(dir, "fresh.jpg").apply { writeBytes(byteArrayOf(1)); setLastModified(now + 3_600_000) }
        ImagePreparer(context).clearStale(olderThanMs = now)
        assertFalse(old.exists())
        assertTrue(fresh.exists())
    }

    @Test fun aPickedFileIsCopiedByteForByteWithItsName() {
        val bytes = "%PDF-1.7 not really".toByteArray()
        val out = runBlocking { ImagePreparer(context).prepareFile(serve(bytes)) }
        assertArrayEquals(bytes, out.file.readBytes())
        assertEquals(AttachmentKind.File, out.kind)
        assertEquals(null, out.thumbnail)
    }

    @Test fun aFileOverTheLimitIsRefusedAndLeavesNothing() {
        val big = ByteArray(2048)
        try {
            runBlocking { ImagePreparer(context, maxFileBytes = 1024).prepareFile(serve(big)) }
            org.junit.Assert.fail("expected TooLarge")
        } catch (_: ImagePrepareError.TooLarge) {
        }
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun aRecordingIsAudioAndIsDeletedOnceCopied() {
        val preparer = ImagePreparer(context)
        val rec = File(preparer.recordingsDir.apply { mkdirs() }, "sprachaufnahme-test.m4a").apply { writeBytes(byteArrayOf(0, 0, 0, 24)) }
        val out = runBlocking { preparer.prepareFile(Uri.fromFile(rec)) }
        assertEquals(AttachmentKind.Audio, out.kind)
        assertEquals(UploadName("m4a", "sprachaufnahme-test"), out.ext)
        assertEquals("sprachaufnahme-test.m4a", out.label)
        assertFalse(rec.exists())
    }

    @Test fun aPhotoIsDeletedOnceCopiedAlsoWhenItCannotBeUsed() {
        val preparer = ImagePreparer(context)
        val dir = preparer.photosDir.apply { mkdirs() }
        val photo = File(dir, "a.jpg")
        android.graphics.Bitmap.createBitmap(40, 30, android.graphics.Bitmap.Config.ARGB_8888).let { b ->
            photo.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        }
        val out = runBlocking { preparer.prepare(Uri.fromFile(photo)) }
        assertEquals(AttachmentKind.Image, out.kind)
        assertFalse(photo.exists())
        val broken = File(dir, "b.jpg").apply { writeText("no picture") }
        runCatching { runBlocking { preparer.prepare(Uri.fromFile(broken)) } }
        assertFalse(broken.exists())
    }

    /** The camera needs memory, and Android may end the app behind it: the photo waits for the restarted app. */
    @Test fun aFreshPhotoSurvivesARestartAndAnOldOneDoesNot() {
        val preparer = ImagePreparer(context)
        val dir = preparer.photosDir.apply { mkdirs() }
        val now = System.currentTimeMillis()
        val fresh = File(dir, "fresh.jpg").apply { writeText("x"); setLastModified(now - 60_000) }
        val old = File(dir, "old.jpg").apply { writeText("x"); setLastModified(now - 2 * 60 * 60 * 1000) }
        preparer.clearStale(now)
        assertTrue(fresh.exists())
        assertFalse(old.exists())
        fresh.delete()
    }

    @Test fun aFileOutsideTheRecordingsFolderIsNeverDeleted() {
        val other = File(context.cacheDir, "keep-me.txt").apply { writeText("x") }
        runBlocking { ImagePreparer(context).prepareFile(Uri.fromFile(other)) }
        runCatching { runBlocking { ImagePreparer(context).prepare(Uri.fromFile(other)) } }
        assertTrue(other.exists())
        other.delete()
    }
}
