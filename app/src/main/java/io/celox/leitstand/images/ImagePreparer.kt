package io.celox.leitstand.images

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max

enum class AttachmentKind { Image, File, Audio }

/** Cache subfolder the in-app voice recorder writes to. */
const val RECORDINGS_DIR = "recordings"

/** Cache subfolder a camera app writes a photo to (also in res/xml/file_paths.xml). */
const val PHOTOS_DIR = "photos"
private const val PHOTO_KEEP_MS = 60 * 60 * 1000L

/**
 * Something ready to upload: a prepared image, or a picked file / voice recording copied as is.
 * [label] is the original name shown on the phone (null for images).
 */
data class PreparedAttachment(
    val id: String,
    val file: File,
    val ext: UploadName,
    val bytes: Long,
    val thumbnail: Bitmap?,
    val kind: AttachmentKind = AttachmentKind.Image,
    val label: String? = null,
)

sealed class ImagePrepareError : Exception() {
    class NotAnImage : ImagePrepareError()
    class TooLarge : ImagePrepareError()

    /** The source could not be opened or read (revoked permission, vanished file). */
    class Unreadable : ImagePrepareError()
}

/**
 * Copies a picked content URI into the app cache and makes it sendable: PNGs up to
 * [ImagePolicy.MAX_PNG_BYTES] stay byte for byte, everything else becomes a JPEG (long edge ≤ 2000 px,
 * EXIF orientation applied). Never leaves a partial file behind.
 */
class ImagePreparer(
    private val context: Context,
    private val dir: File = File(context.cacheDir, "attachments"),
    private val maxResultBytes: Long = ImagePolicy.MAX_RESULT_BYTES,
    private val maxSourceBytes: Long = ImagePolicy.MAX_SOURCE_BYTES,
    private val maxFileBytes: Long = ImagePolicy.MAX_FILE_BYTES,
) {
    /** Files prepared by this process instance, protected from concurrent start-up [clearStale]. */
    private val createdThisProcess: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    suspend fun prepare(uri: Uri): PreparedAttachment = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val id = UUID.randomUUID().toString()
        val source = File(dir, "$id.src")
        val result = File(dir, "$id.jpg")
        val keptPng = File(dir, "$id.png")
        try {
            copy(uri, source)
            if (source.length() == 0L) throw ImagePrepareError.NotAnImage()
            val isPng = hasPngMagic(source)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw ImagePrepareError.NotAnImage()
            currentCoroutineContext().ensureActive()

            val orientation = readOrientation(source)
            val swap = orientation in 5..8
            val shownW = if (swap) bounds.outHeight else bounds.outWidth
            val shownH = if (swap) bounds.outWidth else bounds.outHeight

            val out: File
            val ext: UploadName
            when (val plan = ImagePolicy.plan(isPng, source.length(), shownW, shownH)) {
                ImagePolicy.Plan.Keep -> {
                    if (!source.renameTo(keptPng)) throw java.io.IOException("rename failed")
                    out = keptPng; ext = UploadName.Png
                }
                is ImagePolicy.Plan.Reencode -> {
                    reencode(source, result, bounds.outWidth, bounds.outHeight, orientation, plan)
                    source.delete()
                    out = result; ext = UploadName.Jpg
                }
            }
            if (out.length() > maxResultBytes) throw ImagePrepareError.TooLarge()
            currentCoroutineContext().ensureActive()
            val thumb = thumbnail(out)
            createdThisProcess += out.absolutePath
            PreparedAttachment(id, out, ext, out.length(), thumb)
        } catch (t: Throwable) {
            source.delete(); result.delete(); keptPng.delete()
            throw t
        } finally {
            // A photo taken for this is consumed by its copy, usable or not.
            ownSource(uri, photosDir)?.delete()
        }
    }

    /**
     * Copies a picked file of any type into the cache unchanged (up to [maxFileBytes]). Audio by
     * MIME type or extension becomes [AttachmentKind.Audio], everything else [AttachmentKind.File].
     */
    suspend fun prepareFile(uri: Uri): PreparedAttachment = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val id = UUID.randomUUID().toString()
        val target = File(dir, "$id.bin")
        try {
            val label = displayName(uri)
            copy(uri, target, maxFileBytes)
            currentCoroutineContext().ensureActive()
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            val name = UploadName.forDisplayName(label)
            val kind = if (mime?.startsWith("audio/") == true || name.suffix in AUDIO_SUFFIXES) AttachmentKind.Audio else AttachmentKind.File
            createdThisProcess += target.absolutePath
            PreparedAttachment(id, target, name, target.length(), null, kind, label ?: name.stem ?: id)
        } catch (t: Throwable) {
            target.delete()
            throw t
        } finally {
            // A recording made in the app is consumed by its copy, kept or not.
            ownSource(uri, recordingsDir)?.delete()
        }
    }

    /** Where the in-app recorder writes; [prepareFile] deletes a recording from here once copied. */
    val recordingsDir: File get() = File(context.cacheDir, RECORDINGS_DIR)

    /** Where the camera app writes; [prepare] deletes a photo from here once copied. */
    val photosDir: File get() = File(context.cacheDir, PHOTOS_DIR)

    /** The file behind [uri] if it lies directly in our own [folder]. */
    private fun ownSource(uri: Uri, folder: File): File? {
        if (uri.scheme != "file") return null
        val f = File(uri.path ?: return null)
        return f.takeIf { it.canonicalFile.parentFile == folder.canonicalFile }
    }

    private fun displayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    fun discard(image: PreparedAttachment) {
        createdThisProcess -= image.file.absolutePath
        image.file.delete()
    }

    fun clearAll() {
        createdThisProcess.clear()
        dir.listFiles()?.forEach { remove(it) }
    }

    /** Unlike deleteRecursively() this does not mind a file that someone else removes at the same moment. */
    internal fun remove(f: File) {
        f.listFiles()?.forEach(::remove)
        f.delete()
    }

    /** Removes files last modified before [olderThanMs] (epoch millis): leftovers of an earlier process. */
    fun clearStale(olderThanMs: Long) {
        dir.listFiles()?.forEach {
            if (it.absolutePath !in createdThisProcess && it.lastModified() < olderThanMs) remove(it)
        }
        recordingsDir.listFiles()?.forEach { if (it.lastModified() < olderThanMs) it.delete() }
        // Android may have ended the app behind the camera: its photo is about to be attached.
        photosDir.listFiles()?.forEach { if (it.lastModified() < olderThanMs - PHOTO_KEEP_MS) it.delete() }
    }

    private suspend fun copy(uri: Uri, target: File, limit: Long = maxSourceBytes) {
        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (_: java.io.IOException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: throw ImagePrepareError.Unreadable()
        input.use { src ->
            FileOutputStream(target).use { dst ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = try {
                        src.read(buf)
                    } catch (_: java.io.IOException) {
                        throw ImagePrepareError.Unreadable()
                    }
                    if (n < 0) break
                    total += n
                    if (total > limit) throw ImagePrepareError.TooLarge()
                    dst.write(buf, 0, n)
                }
            }
        }
    }

    private fun hasPngMagic(file: File): Boolean {
        val magic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val head = ByteArray(magic.size)
        val n = file.inputStream().use { it.read(head) }
        return n == magic.size && head.contentEquals(magic)
    }

    private fun readOrientation(file: File): Int = try {
        file.inputStream().use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private suspend fun reencode(
        source: File, target: File, rawW: Int, rawH: Int, orientation: Int, plan: ImagePolicy.Plan.Reencode,
    ) {
        val swap = orientation in 5..8
        // Target size in the un-rotated frame, so the sample size can be chosen from the raw bounds.
        val tw = if (swap) plan.height else plan.width
        val th = if (swap) plan.width else plan.height
        var sample = 1
        while (rawW / (sample * 2) >= tw && rawH / (sample * 2) >= th) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeFile(source.path, opts) ?: throw ImagePrepareError.NotAnImage()
        currentCoroutineContext().ensureActive()

        val m = Matrix()
        m.postScale(tw.toFloat() / decoded.width, th.toFloat() / decoded.height)
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
        }
        val shaped = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        if (shaped !== decoded) decoded.recycle()
        // JPEG has no alpha: put transparent PNG/WebP sources on white instead of black.
        val flat = if (shaped.hasAlpha()) {
            Bitmap.createBitmap(shaped.width, shaped.height, Bitmap.Config.ARGB_8888).also {
                Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(shaped, 0f, 0f, null) }
                shaped.recycle()
            }
        } else shaped
        try {
            FileOutputStream(target).use { flat.compress(Bitmap.CompressFormat.JPEG, ImagePolicy.JPEG_QUALITY, it) }
        } finally {
            flat.recycle()
        }
    }

    private fun thumbnail(file: File): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMB_EDGE) sample *= 2
        val small = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        small?.let {
            val long = max(it.width, it.height)
            if (long <= THUMB_EDGE) it else {
                val s = THUMB_EDGE.toFloat() / long
                Bitmap.createScaledBitmap(it, (it.width * s).toInt().coerceAtLeast(1), (it.height * s).toInt().coerceAtLeast(1), true)
            }
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val THUMB_EDGE = 160
        val AUDIO_SUFFIXES = setOf("m4a", "mp3", "wav", "ogg", "oga", "opus", "aac", "flac", "amr", "3gp", "weba")
    }
}
