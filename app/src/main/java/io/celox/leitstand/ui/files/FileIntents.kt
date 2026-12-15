package io.celox.leitstand.ui.files

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import io.celox.leitstand.files.FileKinds
import java.io.File

/** Sharing and opening fetched files through the app's FileProvider (`<applicationId>.files`). */
object FileIntents {
    fun authority(context: Context) = "${context.packageName}.files"

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    /** ACTION_SEND for [file], readable by the receiving app only through the grant. */
    fun share(context: Context, file: File): Intent {
        val uri = uriFor(context, file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(FileKinds.mimeType(file.name))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Some targets read the grant from the clip, not the extra.
        send.clipData = ClipData.newRawUri(file.name, uri)
        return Intent.createChooser(send, file.name)
    }

    /** ACTION_VIEW for [file] ("Open with…"). */
    fun view(context: Context, file: File): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uriFor(context, file), FileKinds.mimeType(file.name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Starts [intent]; false when no app can handle it. */
    fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    /** Copies [file] to [target] (a document the user picked with "Save"). */
    fun copyTo(context: Context, file: File, target: Uri): Boolean = runCatching {
        val out = context.contentResolver.openOutputStream(target, "w") ?: return false
        out.use { o -> file.inputStream().use { it.copyTo(o) } }
        true
    }.getOrDefault(false)
}
