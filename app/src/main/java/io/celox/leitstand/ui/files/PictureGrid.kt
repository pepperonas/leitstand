package io.celox.leitstand.ui.files

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.celox.leitstand.files.FileTypes
import io.celox.leitstand.ssh.RemoteEntry

const val PICTURE_GRID_TAG = "picture-grid"
fun thumbnailTag(path: String) = "thumbnail:$path"

/** A folder as tiles: pictures as small previews, loaded as they come into view, the rest with its icon. */
@Composable
fun PictureGrid(entries: List<RemoteEntry>, thumbnail: suspend (RemoteEntry) -> Bitmap?, onOpen: (RemoteEntry) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        // Below: room to scroll the last row clear of the upload button.
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().testTag(PICTURE_GRID_TAG),
    ) {
        items(entries, key = { it.path }) { e ->
            val picture by produceState<Bitmap?>(null, e) { value = thumbnail(e) }
            Column(
                Modifier.clip(MaterialTheme.shapes.medium).clickable { onOpen(e) }.testTag(fileEntryTag(e.path)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = picture
                    // The name below says what it is; the picture itself needs no second label.
                    if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize().testTag(thumbnailTag(e.path)), contentScale = ContentScale.Crop)
                    else FileTypeTile(FileTypes.of(e.name, e.isDir))
                }
                Text(
                    e.name, Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
            }
        }
    }
}
