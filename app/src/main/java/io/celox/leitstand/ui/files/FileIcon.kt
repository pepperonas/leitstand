package io.celox.leitstand.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContactPage
import androidx.compose.material.icons.filled.Css
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Html
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Javascript
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.celox.leitstand.files.FileType

/** The symbol for [type]. */
fun fileTypeIcon(type: FileType): ImageVector = when (type) {
    FileType.FOLDER -> Icons.Filled.Folder
    FileType.GIT -> Icons.Filled.AccountTree
    FileType.IMAGE -> Icons.Filled.Image
    FileType.VECTOR -> Icons.Filled.Draw
    FileType.AUDIO -> Icons.Filled.AudioFile
    FileType.VIDEO -> Icons.Filled.VideoFile
    FileType.MODEL_3D -> Icons.Filled.ViewInAr
    FileType.FONT -> Icons.Filled.FontDownload
    FileType.PDF -> Icons.Filled.PictureAsPdf
    FileType.MARKDOWN -> Icons.Filled.Article
    FileType.TEXT -> Icons.AutoMirrored.Filled.Notes
    FileType.LOG -> Icons.AutoMirrored.Filled.ReceiptLong
    FileType.DOCUMENT -> Icons.Filled.Description
    FileType.TABLE -> Icons.Filled.TableChart
    FileType.SLIDES -> Icons.Filled.Slideshow
    FileType.EBOOK -> Icons.AutoMirrored.Filled.MenuBook
    FileType.LICENSE -> Icons.Filled.Gavel
    FileType.CHANGELOG -> Icons.Filled.History
    FileType.CODE -> Icons.Filled.Code
    FileType.SHELL -> Icons.Filled.Terminal
    FileType.HTML -> Icons.Filled.Html
    FileType.CSS -> Icons.Filled.Css
    FileType.JAVASCRIPT -> Icons.Filled.Javascript
    FileType.DATA -> Icons.Filled.DataObject
    FileType.BUILD -> Icons.Filled.Build
    FileType.LOCK -> Icons.Filled.Lock
    FileType.NOTEBOOK -> Icons.Filled.Science
    FileType.ARCHIVE -> Icons.Filled.FolderZip
    FileType.DISK_IMAGE -> Icons.Filled.Album
    FileType.ANDROID_PACKAGE -> Icons.Filled.Android
    FileType.DATABASE -> Icons.Filled.Storage
    FileType.KEY -> Icons.Filled.Key
    FileType.CALENDAR -> Icons.Filled.Event
    FileType.CONTACT -> Icons.Filled.ContactPage
    FileType.OTHER -> Icons.Filled.InsertDriveFile
}

/**
 * Colour families, the ones people already know from office and file apps: red PDF, blue text,
 * green tables, orange slides. [NEUTRAL] and [FOLDER] follow the theme instead of a fixed hue.
 */
enum class FileHue { FOLDER, NEUTRAL, BLUE, GREEN, ORANGE, RED, PURPLE, PINK, TEAL, AMBER }

fun fileTypeHue(type: FileType): FileHue = when (type) {
    FileType.FOLDER -> FileHue.FOLDER
    FileType.PDF -> FileHue.RED
    FileType.MARKDOWN, FileType.TEXT, FileType.DOCUMENT, FileType.EBOOK -> FileHue.BLUE
    FileType.TABLE, FileType.ANDROID_PACKAGE -> FileHue.GREEN
    FileType.SLIDES, FileType.GIT, FileType.JAVASCRIPT, FileType.HTML -> FileHue.ORANGE
    FileType.IMAGE, FileType.VECTOR -> FileHue.PINK
    FileType.AUDIO, FileType.VIDEO, FileType.MODEL_3D, FileType.FONT -> FileHue.PURPLE
    FileType.CODE, FileType.SHELL, FileType.CSS, FileType.DATA, FileType.NOTEBOOK -> FileHue.TEAL
    FileType.ARCHIVE, FileType.DISK_IMAGE, FileType.KEY, FileType.DATABASE -> FileHue.AMBER
    FileType.LOG, FileType.LOCK, FileType.BUILD, FileType.LICENSE, FileType.CHANGELOG,
    FileType.CALENDAR, FileType.CONTACT, FileType.OTHER -> FileHue.NEUTRAL
}

/** Symbol colour of [hue]: a darker tone on a light theme, a lighter one on a dark theme (both ≥ 3:1 on their tile). */
@Composable
private fun hueColor(hue: FileHue): Color {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    fun pick(light: Long, darkTone: Long) = Color(if (dark) darkTone else light)
    return when (hue) {
        FileHue.FOLDER -> scheme.primary
        FileHue.NEUTRAL -> scheme.onSurfaceVariant
        FileHue.BLUE -> pick(0xFF1A62C9, 0xFF8AB4F8)
        FileHue.GREEN -> pick(0xFF137333, 0xFF81C995)
        FileHue.ORANGE -> pick(0xFFB0510A, 0xFFFCAD70)
        FileHue.RED -> pick(0xFFC5221F, 0xFFF28B82)
        FileHue.PURPLE -> pick(0xFF7B2EBF, 0xFFD7AEFB)
        FileHue.PINK -> pick(0xFFB0145A, 0xFFF48FB1)
        FileHue.TEAL -> pick(0xFF00695C, 0xFF80CBC4)
        FileHue.AMBER -> pick(0xFF8C5600, 0xFFFDD663)
    }
}

/**
 * The tile in front of a file: its symbol on a soft wash of its own colour. Hidden entries (".name")
 * are drawn quieter, links carry a small chain badge in the corner.
 */
@Composable
fun FileTypeTile(type: FileType, modifier: Modifier = Modifier, size: Dp = 40.dp, hidden: Boolean = false, link: Boolean = false) {
    val tint = hueColor(fileTypeHue(type))
    val surface = MaterialTheme.colorScheme.surface
    val wash = if (type == FileType.FOLDER) MaterialTheme.colorScheme.primaryContainer else tint.copy(alpha = 0.14f).compositeOver(surface)
    val iconTint = if (type == FileType.FOLDER) MaterialTheme.colorScheme.onPrimaryContainer else tint
    Box(modifier.size(size)) {
        Box(
            Modifier.size(size).alpha(if (hidden) 0.55f else 1f)
                .background(wash, RoundedCornerShape(size * 0.3f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(fileTypeIcon(type), contentDescription = null, tint = iconTint, modifier = Modifier.size(size * 0.55f))
        }
        if (link) {
            val badge = size * 0.42f
            Box(
                Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp).size(badge)
                    .background(MaterialTheme.colorScheme.surface, CircleShape).padding(1.5.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Link, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(badge * 0.7f))
            }
        }
    }
}
