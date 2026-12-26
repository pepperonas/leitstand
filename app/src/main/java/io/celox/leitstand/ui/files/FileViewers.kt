package io.celox.leitstand.ui.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.files.MarkdownModel
import io.celox.leitstand.files.MdBlock
import io.celox.leitstand.files.MdSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/** How far to swipe for the next picture. */
private val SWIPE = 56.dp

const val MARKDOWN_VIEW_TAG = "files-markdown"
const val TEXT_VIEW_TAG = "files-text"
const val IMAGE_VIEW_TAG = "files-image"
const val PDF_VIEW_TAG = "files-pdf"

/**
 * Pinch to zoom (1×–5×), drag to pan while zoomed, double tap to reset. Not zoomed, a sideways
 * swipe calls [onSwipe] once with +1 (to the left: the next one) or -1.
 */
@Composable
private fun Zoomable(modifier: Modifier = Modifier, onSwipe: ((Int) -> Unit)? = null, content: @Composable () -> Unit) {
    val swipe by rememberUpdatedState(onSwipe)
    val swipeBy = with(LocalDensity.current) { SWIPE.toPx() }
    // Of the gesture in progress; null once it swiped or zoomed.
    var travelled by remember { mutableStateOf<Offset?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    travelled = Offset.Zero
                }
            }
            .pointerInput(swipeBy) {
                detectTransformGestures { _, pan, zoom, _ ->
                    if (scale != 1f || zoom != 1f) travelled = null
                    travelled = travelled?.plus(pan)?.let { t ->
                        if (abs(t.x) < swipeBy || abs(t.x) < 2 * abs(t.y)) t else { swipe?.invoke(if (t.x < 0) 1 else -1); null }
                    }
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = 1f; offset = Offset.Zero }) }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    ) { content() }
}

/** Decodes [file] scaled down so its longer side is at most [maxSide] pixels; null if it is no image. */
internal fun decodeSampled(file: File, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

@Composable
private fun maxBitmapSide(): Int {
    val size = LocalWindowInfo.current.containerSize
    // Twice the window's longer side: sharp at 2× zoom without decoding a 50-megapixel photo.
    return (maxOf(size.width, size.height) * 2).coerceIn(1024, 4096)
}

@Composable
fun ImageFileView(file: File, onSwipe: ((Int) -> Unit)? = null) {
    val maxSide = maxBitmapSide()
    val state by produceState<Result<Bitmap>?>(null, file, maxSide) {
        value = withContext(Dispatchers.IO) {
            decodeSampled(file, maxSide)?.let { Result.success(it) } ?: Result.failure(java.io.IOException("decode failed"))
        }
    }
    val result = state ?: return
    val decoded = result.getOrNull()
    Box(Modifier.fillMaxSize().testTag(IMAGE_VIEW_TAG), contentAlignment = Alignment.Center) {
        if (decoded != null) {
            Zoomable(Modifier.fillMaxSize(), onSwipe) {
                Image(decoded.asImageBitmap(), contentDescription = file.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        } else {
            Text(stringResource(R.string.files_image_failed), Modifier.padding(24.dp))
        }
    }
}

/** One page at a time through Android's PdfRenderer (it allows only one open page). */
private class PdfDocument(file: File) : AutoCloseable {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try { PdfRenderer(fd) } catch (e: Throwable) { fd.close(); throw e }
    private val lock = Mutex()
    val pageCount = renderer.pageCount
    @Volatile private var closed = false

    suspend fun render(index: Int, width: Int): Bitmap? = lock.withLock {
        if (closed || width <= 0) return null
        withContext(Dispatchers.IO) {
            renderer.openPage(index).use { page ->
                if (page.width <= 0 || page.height <= 0) return@use null
                val rawHeight = (width.toFloat() * page.height / page.width).coerceAtLeast(1f)
                val maxSide = 4096f
                val scale = if (rawHeight > maxSide) maxSide / rawHeight else 1f
                val outW = (width * scale).toInt().coerceAtLeast(1)
                val outH = (rawHeight * scale).toInt().coerceAtLeast(1)
                val bmp = androidx.core.graphics.createBitmap(outW, outH)
                bmp.eraseColor(AndroidColor.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { renderer.close() }
        runCatching { fd.close() }
    }
}

@Composable
fun PdfFileView(file: File) {
    val doc by produceState<Result<PdfDocument>?>(null, file) {
        val opened = withContext(Dispatchers.IO) { runCatching { PdfDocument(file) } }
        value = opened
        awaitDispose { opened.getOrNull()?.close() }
    }
    val result = doc ?: return
    val pdf = result.getOrNull()
    if (pdf == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.files_pdf_failed), Modifier.padding(24.dp))
        }
        return
    }
    // Rendered at twice the window width (pinch zoom stays sharp), capped for memory.
    val width = (LocalWindowInfo.current.containerSize.width * 2).coerceIn(800, 2400)
    Zoomable(Modifier.fillMaxSize().testTag(PDF_VIEW_TAG)) {
        LazyColumn(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(pdf.pageCount) { index ->
                val page by produceState<Bitmap?>(null, pdf, index) { value = pdf.render(index, width) }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val bmp = page
                    if (bmp != null) {
                        Image(
                            bmp.asImageBitmap(),
                            contentDescription = stringResource(R.string.files_pdf_page, index + 1, pdf.pageCount),
                            modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height),
                        )
                    } else {
                        Box(Modifier.fillMaxWidth().aspectRatio(0.707f).background(MaterialTheme.colorScheme.surfaceContainerHigh))
                    }
                    Text(
                        stringResource(R.string.files_pdf_page, index + 1, pdf.pageCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

/** Plain text, monospaced, one lazy row per line (files up to FileKinds.MAX_TEXT_BYTES). */
@Composable
fun TextFileView(file: File) {
    val lines by produceState<List<String>?>(null, file) {
        value = withContext(Dispatchers.IO) { String(file.readBytes(), Charsets.UTF_8).replace("\r\n", "\n").split('\n') }
    }
    val text = lines ?: return
    SelectionContainer(Modifier.fillMaxSize().testTag(TEXT_VIEW_TAG)) {
        LazyColumn(contentPadding = PaddingValues(12.dp)) {
            items(text) { line ->
                Text(
                    line.replace("\t", "    "),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
        }
    }
}

/**
 * Markdown drawn natively. [onLink] gets every link destination (the screen decides: web link
 * outside, relative path inside); [loadImage] fetches a relative image, null when it cannot.
 */
@Composable
fun MarkdownFileView(
    file: File,
    docPath: String,
    onLink: (String) -> Unit,
    loadImage: suspend (String) -> File?,
) {
    val blocks by produceState<List<MdBlock>?>(null, file) {
        value = withContext(Dispatchers.Default) { MarkdownModel.parse(String(file.readBytes(), Charsets.UTF_8)) }
    }
    val list = blocks ?: return
    SelectionContainer(Modifier.fillMaxSize().testTag(MARKDOWN_VIEW_TAG)) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(list) { _, block -> MdBlockView(block, docPath, onLink, loadImage) }
        }
    }
}

@Composable
private fun MdBlockView(block: MdBlock, docPath: String, onLink: (String) -> Unit, loadImage: suspend (String) -> File?) {
    when (block) {
        is MdBlock.Heading -> {
            val style = when (block.level) {
                1 -> MaterialTheme.typography.headlineSmall
                2 -> MaterialTheme.typography.titleLarge
                3 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            }
            Column {
                if (block.level <= 2) Spacer(Modifier.height(6.dp))
                Text(spansText(block.spans, onLink), style = style.copy(fontWeight = FontWeight.SemiBold))
                if (block.level <= 2) HorizontalDivider(Modifier.padding(top = 6.dp))
            }
        }
        is MdBlock.Paragraph -> Text(spansText(block.spans, onLink), style = MaterialTheme.typography.bodyMedium)
        is MdBlock.Code -> Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                block.text,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                softWrap = false,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(12.dp),
            )
        }
        is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                block.blocks.forEach { MdBlockView(it, docPath, onLink, loadImage) }
            }
        }
        is MdBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.items.forEachIndexed { i, item ->
                Row {
                    Text(
                        if (block.start != null) "${block.start + i}." else "•",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.widthIn(min = 22.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.forEach { MdBlockView(it, docPath, onLink, loadImage) }
                    }
                }
            }
        }
        is MdBlock.Table -> Box(Modifier.horizontalScroll(rememberScrollState())) {
            MdTable(block, onLink)
        }
        is MdBlock.Image -> MdImage(block, docPath, loadImage)
        MdBlock.Rule -> HorizontalDivider()
    }
}

/**
 * A table whose columns line up: every column is as wide as its widest cell (72–280 dp, long text
 * wraps), every row as tall as its tallest cell, with a grid drawn between them.
 */
@Composable
private fun MdTable(block: MdBlock.Table, onLink: (String) -> Unit) {
    val rows = listOf(block.header).plus(block.rows)
    val columns = rows.maxOf { it.size }
    val line = MaterialTheme.colorScheme.outlineVariant
    val header = MaterialTheme.colorScheme.surfaceContainerHigh
    val density = LocalDensity.current
    val minW = with(density) { 72.dp.roundToPx() }
    val maxW = with(density) { 280.dp.roundToPx() }
    val pad = with(density) { 8.dp.roundToPx() }
    val stroke = with(density) { 1.dp.toPx() }
    // Written by layout, read by drawing in the same frame: no state, so no extra recomposition.
    val grid = remember { arrayOf(IntArray(0), IntArray(0)) }
    Layout(
        content = {
            rows.forEachIndexed { r, row ->
                for (c in 0 until columns) {
                    val cell = row.getOrNull(c).orEmpty()
                    Text(
                        spansText(cell, onLink),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = if (r == 0) FontWeight.SemiBold else null),
                    )
                }
            }
        },
        modifier = Modifier.drawBehind {
            val xs = grid[0]
            val ys = grid[1]
            if (xs.isEmpty() || ys.isEmpty()) return@drawBehind
            drawRect(header, topLeft = Offset(0f, 0f), size = Size(xs.last().toFloat(), ys[1].toFloat()))
            for (x in xs) drawLine(line, Offset(x.toFloat(), 0f), Offset(x.toFloat(), ys.last().toFloat()), stroke)
            for (y in ys) drawLine(line, Offset(0f, y.toFloat()), Offset(xs.last().toFloat(), y.toFloat()), stroke)
        },
    ) { measurables, _ ->
        val widths = IntArray(columns) { c ->
            rows.indices.maxOf { r -> measurables[r * columns + c].maxIntrinsicWidth(Int.MAX_VALUE) + 2 * pad }.coerceIn(minW, maxW)
        }
        val placeables = measurables.mapIndexed { i, m ->
            m.measure(Constraints(maxWidth = widths[i % columns] - 2 * pad))
        }
        val heights = IntArray(rows.size) { r -> (0 until columns).maxOf { c -> placeables[r * columns + c].height } + 2 * pad }
        val xs = IntArray(columns + 1).also { for (c in 0 until columns) it[c + 1] = it[c] + widths[c] }
        val ys = IntArray(rows.size + 1).also { for (r in rows.indices) it[r + 1] = it[r] + heights[r] }
        grid[0] = xs
        grid[1] = ys
        layout(xs.last() + 1, ys.last() + 1) {
            placeables.forEachIndexed { i, p -> p.place(xs[i % columns] + pad, ys[i / columns] + pad) }
        }
    }
}

@Composable
private fun MdImage(block: MdBlock.Image, docPath: String, loadImage: suspend (String) -> File?) {
    val maxSide = maxBitmapSide()
    val bitmap by produceState<Bitmap?>(null, block.source, docPath) {
        val path = io.celox.leitstand.files.RemotePaths.resolveRelative(docPath, block.source)
        value = if (path == null) null else loadImage(path)?.let { withContext(Dispatchers.IO) { decodeSampled(it, maxSide) } }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(
            bmp.asImageBitmap(),
            contentDescription = block.alt.ifBlank { null },
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
        )
    } else {
        // Web images are not fetched (no request leaves for a third party); the alt text stands in.
        Text(
            stringResource(R.string.files_md_image_missing, block.alt.ifBlank { block.source }),
            style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun spansText(spans: List<MdSpan>, onLink: (String) -> Unit): AnnotatedString {
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    return remember(spans, linkColor, codeBg, onLink) {
        buildAnnotatedString {
            for (s in spans) {
                val style = SpanStyle(
                    fontWeight = if (s.bold) FontWeight.Bold else null,
                    fontStyle = if (s.italic) FontStyle.Italic else null,
                    fontFamily = if (s.code) FontFamily.Monospace else null,
                    background = if (s.code) codeBg else androidx.compose.ui.graphics.Color.Unspecified,
                    textDecoration = when {
                        s.strike -> TextDecoration.LineThrough
                        s.link != null -> TextDecoration.Underline
                        else -> null
                    },
                    color = if (s.link != null) linkColor else androidx.compose.ui.graphics.Color.Unspecified,
                )
                val link = s.link
                if (link != null) {
                    withLink(LinkAnnotation.Clickable(link) { onLink(link) }) { withStyle(style) { append(s.text) } }
                } else {
                    withStyle(style) { append(s.text) }
                }
            }
        }
    }
}
