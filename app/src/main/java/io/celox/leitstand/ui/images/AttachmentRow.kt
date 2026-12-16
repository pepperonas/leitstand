package io.celox.leitstand.ui.images

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.images.AttachmentKind
import io.celox.leitstand.images.PreparedAttachment
import io.celox.leitstand.images.UploadProgress

const val ATTACHMENT_TAG_PREFIX = "attachment-"
const val UPLOAD_CANCEL_TAG = "upload-cancel"
const val UPLOAD_PROGRESS_TAG = "upload-progress"
const val ATTACHMENT_PREPARING_TAG = "attachments-preparing"

/** Material's disabled content alpha. */
private const val DISABLED_ALPHA = 0.38f

private val ThumbSize = 56.dp
private val RemoveTarget = 48.dp
/** The remove button sits on the thumbnail's top-end corner and reaches this far above it. */
private val RemoveOverhang = 12.dp

/** Overall progress over all images, 0..1: finished images plus the share of the current one. */
fun overallUploadProgress(p: UploadProgress): Float {
    if (p.count <= 0) return 0f
    val current = if (p.total > 0) p.sent.toFloat() / p.total else 0f
    return (((p.index - 1) + current.coerceIn(0f, 1f)) / p.count).coerceIn(0f, 1f)
}

/**
 * Preview of the attached [images] (scrolls sideways), a spinner at the end while more are being
 * [preparing], and — during an [upload] — a progress line with „Bild i von n“ and a cancel button.
 * While [sending] (also before and after the uploads) the remove buttons are off.
 * Composes nothing when there is nothing to show, so it takes no room then.
 */
@Composable
fun AttachmentRow(
    images: List<PreparedAttachment>,
    upload: UploadProgress?,
    onRemove: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    preparing: Boolean = false,
    sending: Boolean = false,
) {
    if (images.isEmpty() && !preparing && upload == null) return
    Column(modifier) {
        if (images.isNotEmpty() || preparing) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                images.forEachIndexed { i, img ->
                    Thumbnail(img, number = i + 1, removable = upload == null && !sending, onRemove = { onRemove(img.id) })
                }
                if (preparing) {
                    val label = stringResource(R.string.attachment_preparing)
                    Box(
                        Modifier.size(ThumbSize).semantics { contentDescription = label }.testTag(ATTACHMENT_PREPARING_TAG),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
        if (upload != null) UploadLine(upload, onCancel)
    }
}

@Composable
private fun Thumbnail(image: PreparedAttachment, number: Int, removable: Boolean, onRemove: () -> Unit) {
    Box(Modifier.size(ThumbSize + RemoveOverhang).testTag(ATTACHMENT_TAG_PREFIX + image.id)) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(ThumbSize).align(Alignment.BottomStart),
        ) {
            val bitmap = image.thumbnail
            val description = image.label?.let { stringResource(R.string.attachment_named, number, it) }
                ?: stringResource(R.string.attachment_image, number)
            if (image.kind != AttachmentKind.Image) {
                Column(
                    Modifier.padding(4.dp).semantics(mergeDescendants = true) { contentDescription = description },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        if (image.kind == AttachmentKind.Audio) Icons.Filled.AudioFile else Icons.Filled.InsertDriveFile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        image.label ?: image.ext.suffix,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (bitmap != null) {
                Image(bitmap.asImageBitmap(), contentDescription = description, contentScale = ContentScale.Crop)
            } else {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Filled.Image,
                        contentDescription = description,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        IconButton(
            onClick = onRemove,
            enabled = removable,
            modifier = Modifier.size(RemoveTarget).align(Alignment.TopEnd),
        ) {
            // Disabled looks disabled: the standard Material alpha on both container and icon.
            val alpha = if (removable) 1f else DISABLED_ALPHA
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = alpha),
                modifier = Modifier.size(24.dp),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.attachment_remove, number),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = alpha),
                    modifier = Modifier.padding(4.dp),
                )
            }
        }
    }
}

@Composable
private fun UploadLine(upload: UploadProgress, onCancel: () -> Unit) {
    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.upload_progress, upload.index, upload.count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(
                progress = { overallUploadProgress(upload) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag(UPLOAD_PROGRESS_TAG),
            )
        }
        IconButton(onClick = onCancel, modifier = Modifier.testTag(UPLOAD_CANCEL_TAG)) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.upload_cancel))
        }
    }
}
