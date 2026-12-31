package io.celox.leitstand.ui.images

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.celox.leitstand.R
import io.celox.leitstand.images.ImagePolicy
import io.celox.leitstand.images.PHOTOS_DIR
import io.celox.leitstand.images.RECORDINGS_DIR
import kotlinx.coroutines.delay
import java.io.File
import java.util.UUID

const val ATTACH_MENU_PHOTO_TAG = "attach-menu-photo"
const val ATTACH_MENU_IMAGE_TAG = "attach-menu-image"
const val ATTACH_MENU_FILE_TAG = "attach-menu-file"
const val ATTACH_MENU_VOICE_TAG = "attach-menu-voice"
const val VOICE_DIALOG_TAG = "voice-dialog"

/** Longest voice recording, in milliseconds. */
const val VOICE_MAX_MS = 10 * 60 * 1000

/**
 * The attach button of the terminal and the agent mirror: a menu with Take photo (the phone's camera app), Image (photo picker), File
 * (any type, Android's document picker) and Voice recording (recorded here, attached as `.m4a`).
 * Photos and images go to [onImages], files and recordings to [onFiles] (a photo or recording as a `file://` URI in the
 * cache, which the preparer deletes once it has copied it).
 */
@Composable
fun AttachButton(
    enabled: Boolean,
    onImages: (List<Uri>) -> Unit,
    onFiles: (List<Uri>) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Filled.AttachFile,
    contentDescription: String = stringResource(R.string.prompt_attach),
) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    val images = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(ImagePolicy.MAX_ATTACHMENTS),
    ) { uris -> onImages(uris) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> onFiles(uris) }
    // Saved: the camera needs memory, and Android may end this app behind it.
    var photo by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = photo?.let(::File)
        photo = null
        if (file != null) {
            if (taken && file.length() > 0) onImages(listOf(Uri.fromFile(file))) else file.delete()
        }
    }
    val noCamera = stringResource(R.string.photo_no_camera)
    val noPermission = stringResource(R.string.voice_no_permission)
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) recording = true else Toast.makeText(context, noPermission, Toast.LENGTH_LONG).show()
    }

    Box {
        IconButton(onClick = { open = true }, enabled = enabled, modifier = modifier) {
            Icon(icon, contentDescription = contentDescription)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuItem(R.string.attach_photo, Icons.Filled.PhotoCamera, ATTACH_MENU_PHOTO_TAG) {
                open = false
                val file = File(File(context.cacheDir, PHOTOS_DIR).apply { mkdirs() }, "${UUID.randomUUID()}.jpg")
                photo = file.path
                try {
                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
                } catch (_: ActivityNotFoundException) {
                    photo = null
                    Toast.makeText(context, noCamera, Toast.LENGTH_LONG).show()
                }
            }
            MenuItem(R.string.attach_image, Icons.Filled.Image, ATTACH_MENU_IMAGE_TAG) {
                open = false
                images.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            MenuItem(R.string.attach_file, Icons.Filled.InsertDriveFile, ATTACH_MENU_FILE_TAG) {
                open = false
                files.launch(arrayOf("*/*"))
            }
            MenuItem(R.string.attach_voice, Icons.Filled.Mic, ATTACH_MENU_VOICE_TAG) {
                open = false
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) recording = true else mic.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    if (recording) {
        VoiceRecorderDialog(
            onDone = { file ->
                recording = false
                onFiles(listOf(Uri.fromFile(file)))
            },
            onDismiss = { recording = false },
        )
    }
}

@Composable
private fun MenuItem(label: Int, icon: ImageVector, tag: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

/** Minutes and seconds, `m:ss`. */
fun formatRecordingTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * Records from the microphone into the cache as AAC (`.m4a`) as soon as it shows. Attach stops and
 * hands the file to [onDone]; Cancel (or leaving) stops and deletes it. Stops by itself after
 * [VOICE_MAX_MS] and attaches what it has.
 */
@Composable
private fun VoiceRecorderDialog(onDone: (File) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val failed = stringResource(R.string.voice_failed)
    val tooShort = stringResource(R.string.voice_too_short)
    val session = remember { VoiceSession(context) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var level by remember { mutableFloatStateOf(0f) }
    var finished by remember { mutableStateOf(false) }

    fun finish(keep: Boolean) {
        if (finished) return
        finished = true
        val file = session.stop(keep)
        when {
            !keep -> onDismiss()
            file != null -> onDone(file)
            else -> {
                Toast.makeText(context, tooShort, Toast.LENGTH_SHORT).show()
                onDismiss()
            }
        }
    }

    DisposableEffect(session) {
        if (!session.start(onMaxReached = { finish(keep = true) })) {
            finished = true
            Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
            onDismiss()
        }
        // Leaving the screen mid-recording (rotation, back) drops it.
        onDispose { if (!finished) session.stop(keep = false) }
    }
    LaunchedEffect(session) {
        while (!finished) {
            elapsed = session.elapsedMs()
            level = session.level()
            delay(100)
        }
    }

    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.voice_title)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.voice_recording), style = MaterialTheme.typography.bodyMedium)
                Text(
                    formatRecordingTime(elapsed),
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                LinearProgressIndicator(progress = { level }, modifier = Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.voice_limit),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { finish(keep = true) }) { Text(stringResource(R.string.voice_attach)) } },
        dismissButton = { TextButton(onClick = { finish(keep = false) }) { Text(stringResource(R.string.voice_cancel)) } },
        modifier = Modifier.testTag(VOICE_DIALOG_TAG),
    )
}

/** One microphone recording into `cache/recordings/sprachaufnahme-….m4a`. */
private class VoiceSession(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    fun start(onMaxReached: () -> Unit): Boolean = try {
        val dir = File(context.cacheDir, RECORDINGS_DIR).apply { mkdirs() }
        val f = File(dir, "sprachaufnahme-${UUID.randomUUID().toString().take(8)}.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioEncodingBitRate(64_000)
        r.setAudioSamplingRate(44_100)
        r.setMaxDuration(VOICE_MAX_MS)
        r.setOutputFile(f.path)
        r.setOnInfoListener { _, what, _ ->
            if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onMaxReached()
        }
        r.prepare()
        r.start()
        recorder = r
        file = f
        startedAt = SystemClock.elapsedRealtime()
        true
    } catch (_: Exception) {
        release(delete = true)
        false
    }

    fun elapsedMs(): Long = if (recorder == null) 0 else SystemClock.elapsedRealtime() - startedAt

    /** 0..1 from the loudest sample since the last call. */
    fun level(): Float = runCatching { (recorder?.maxAmplitude ?: 0) / 32767f }.getOrDefault(0f).coerceIn(0f, 1f)

    /** The finished file, or null when [keep] is false or nothing usable was recorded. */
    fun stop(keep: Boolean): File? {
        val r = recorder ?: return null
        // stop() throws when no audio frame was written (stopped right after the start).
        val ok = runCatching { r.stop() }.isSuccess
        val f = file
        release(delete = !(keep && ok))
        return if (keep && ok) f?.takeIf { it.length() > 0 } else null
    }

    private fun release(delete: Boolean) {
        runCatching { recorder?.release() }
        recorder = null
        if (delete) file?.delete()
    }
}
