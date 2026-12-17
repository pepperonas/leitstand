package io.celox.leitstand.ui.changes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.celox.leitstand.R
import io.celox.leitstand.changes.DiffFile
import io.celox.leitstand.changes.DiffLine
import io.celox.leitstand.changes.DiffRender
import io.celox.leitstand.changes.DiffRow
import io.celox.leitstand.changes.Syntax
import io.celox.leitstand.changes.Token

fun diffRowTag(key: String, index: Int) = "diff-row-$key-$index"

/** Colours of a diff, one set for each theme (GitHub's diff colours, which people read fast). */
@Immutable
data class DiffPalette(
    val addBg: Color, val addGutter: Color, val addWord: Color, val addSign: Color,
    val removeBg: Color, val removeGutter: Color, val removeWord: Color, val removeSign: Color,
    val hunkBg: Color, val hunkFg: Color, val gutterFg: Color, val text: Color, val block: Color,
    val keyword: Color, val string: Color, val comment: Color, val number: Color, val type: Color, val annotation: Color,
) {
    companion object {
        val Dark = DiffPalette(
            addBg = Color(0x262EA043), addGutter = Color(0x333FB950), addWord = Color(0x662EA043), addSign = Color(0xFF3FB950),
            removeBg = Color(0x26F85149), removeGutter = Color(0x33F85149), removeWord = Color(0x66F85149), removeSign = Color(0xFFF85149),
            hunkBg = Color(0x1F388BFD), hunkFg = Color(0xFF9DB1C9), gutterFg = Color(0xFF7D8590), text = Color(0xFFE6EDF3), block = Color(0xFF0D1117),
            keyword = Color(0xFFFF7B72), string = Color(0xFFA5D6FF), comment = Color(0xFF8B949E), number = Color(0xFF79C0FF),
            type = Color(0xFFFFA657), annotation = Color(0xFFD2A8FF),
        )
        val Light = DiffPalette(
            addBg = Color(0xFFE6FFEC), addGutter = Color(0xFFCCFFD8), addWord = Color(0xFFABF2BC), addSign = Color(0xFF1A7F37),
            removeBg = Color(0xFFFFEBE9), removeGutter = Color(0xFFFFD7D5), removeWord = Color(0xFFFFB8B3), removeSign = Color(0xFFCF222E),
            hunkBg = Color(0xFFDDF4FF), hunkFg = Color(0xFF57606A), gutterFg = Color(0xFF6E7781), text = Color(0xFF1F2328), block = Color(0xFFFFFFFF),
            keyword = Color(0xFFCF222E), string = Color(0xFF0A3069), comment = Color(0xFF6E7781), number = Color(0xFF0550AE),
            type = Color(0xFF953800), annotation = Color(0xFF8250DF),
        )
    }
}

@Composable
fun diffPalette(): DiffPalette = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) DiffPalette.Dark else DiffPalette.Light

/** A file's diff, ready to draw. [digits]: width of the widest line number. */
class RenderedDiff(val rows: List<DiffRow>, val texts: List<AnnotatedString>, val digits: Int)

/**
 * Numbers, syntax colours and changed-word marks for one file. A block comment's state runs on
 * from line to line and restarts at each hunk, since lines between hunks are not shown.
 */
fun renderDiff(file: DiffFile, p: DiffPalette): RenderedDiff {
    val rows = DiffRender.rows(file.lines)
    val lang = Syntax.lang(file.path)
    var state = Syntax.State()
    val texts = rows.map { row ->
        if (row.kind == DiffLine.Kind.Hunk || row.kind == DiffLine.Kind.Note) {
            state = Syntax.State()
            return@map AnnotatedString(row.text)
        }
        val (tokens, next) = Syntax.tokens(row.text, lang, state)
        state = next
        buildAnnotatedString {
            append(row.text)
            tokens.forEach { t -> addStyle(styleOf(t.type, p), t.start, t.end) }
            val word = if (row.kind == DiffLine.Kind.Add) p.addWord else p.removeWord
            row.changed.forEach { r -> addStyle(SpanStyle(background = word), r.first, r.last + 1) }
        }
    }
    val widest = rows.maxOfOrNull { maxOf(it.oldNo ?: 0, it.newNo ?: 0) } ?: 0
    return RenderedDiff(rows, texts, maxOf(2, widest.toString().length))
}

private fun styleOf(t: Token.Type, p: DiffPalette) = when (t) {
    Token.Type.Keyword -> SpanStyle(color = p.keyword)
    Token.Type.Str -> SpanStyle(color = p.string)
    Token.Type.Comment -> SpanStyle(color = p.comment, fontStyle = FontStyle.Italic)
    Token.Type.Number -> SpanStyle(color = p.number)
    Token.Type.TypeName -> SpanStyle(color = p.type)
    Token.Type.Annotation -> SpanStyle(color = p.annotation)
}

private val Code = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)
private val Gutter = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, lineHeight = 17.sp, textAlign = TextAlign.End)

/**
 * One row: old and new line number, the sign, the code. Wrapped lines stay right of the gutter,
 * so indentation still lines up. [first]/[last] round the block's corners.
 */
@Composable
fun DiffRowView(d: RenderedDiff, index: Int, p: DiffPalette, first: Boolean, last: Boolean, modifier: Modifier = Modifier) {
    val row = d.rows[index]
    val shape: Shape = RoundedCornerShape(
        topStart = if (first) 12.dp else 0.dp, topEnd = if (first) 12.dp else 0.dp,
        bottomStart = if (last) 12.dp else 0.dp, bottomEnd = if (last) 12.dp else 0.dp,
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val gutterWidth = remember(d.digits, density) {
        with(density) { measurer.measure("0".repeat(d.digits), Gutter).size.width.toDp() } + 10.dp
    }
    val base = modifier.fillMaxWidth().clip(shape).background(p.block)
    when (row.kind) {
        DiffLine.Kind.Hunk -> {
            val label = row.newNo?.let { stringResource(R.string.changes_hunk_line, it) } ?: row.text
            Row(base.background(p.hunkBg).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = Code.copy(fontWeight = FontWeight.Bold), color = p.hunkFg)
                row.section?.let {
                    Text("  $it", style = Code, color = p.hunkFg.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        DiffLine.Kind.Note -> Text(
            row.text, style = Code.copy(fontStyle = FontStyle.Italic), color = p.gutterFg,
            modifier = base.padding(start = gutterWidth * 2 + 18.dp, top = 2.dp, bottom = 2.dp),
        )
        else -> {
            val (bg, gutterBg, sign, signColor) = when (row.kind) {
                DiffLine.Kind.Add -> Quad(p.addBg, p.addGutter, "+", p.addSign)
                DiffLine.Kind.Remove -> Quad(p.removeBg, p.removeGutter, "−", p.removeSign)
                else -> Quad(Color.Transparent, Color.Transparent, " ", p.gutterFg)
            }
            val spoken = when (row.kind) {
                DiffLine.Kind.Add -> stringResource(R.string.changes_line_added, row.newNo ?: 0, row.text)
                DiffLine.Kind.Remove -> stringResource(R.string.changes_line_removed, row.oldNo ?: 0, row.text)
                else -> row.text
            }
            Row(base.background(bg).height(IntrinsicSize.Min).semantics(mergeDescendants = true) { contentDescription = spoken }) {
                Box(Modifier.background(gutterBg).fillMaxHeight()) {
                    Row {
                        Num(row.oldNo, gutterWidth, p)
                        Num(row.newNo, gutterWidth, p)
                    }
                }
                Text(sign, style = Code.copy(fontWeight = FontWeight.Bold), color = signColor,
                    modifier = Modifier.width(16.dp).padding(start = 4.dp))
                Text(d.texts[index], style = Code, color = p.text, modifier = Modifier.weight(1f).padding(end = 8.dp))
            }
        }
    }
}

@Composable
private fun Num(n: Int?, width: Dp, p: DiffPalette) {
    Text(n?.toString().orEmpty(), style = Gutter, color = p.gutterFg, maxLines = 1,
        modifier = Modifier.width(width).padding(end = 6.dp))
}

/** Space under a file's block. */
@Composable
fun DiffEnd() = Box(Modifier.height(8.dp))

private data class Quad(val a: Color, val b: Color, val c: String, val d: Color)
