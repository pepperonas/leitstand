package io.celox.leitstand.ui.code

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import io.celox.leitstand.R
import io.celox.leitstand.code.CodeDocument
import io.celox.leitstand.code.CodeText
import io.celox.leitstand.code.Syntax
import io.celox.leitstand.code.Token
import io.celox.leitstand.ui.changes.Code
import io.celox.leitstand.ui.changes.DiffPalette
import io.celox.leitstand.ui.changes.diffPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

const val TEXT_VIEW_TAG = "files-text"
const val WRAP_TAG = "code-wrap"

internal fun syntaxStyle(t: Token.Type, p: DiffPalette) = when (t) {
    Token.Type.Keyword -> SpanStyle(color = p.keyword)
    Token.Type.Str -> SpanStyle(color = p.string)
    Token.Type.Comment -> SpanStyle(color = p.comment, fontStyle = FontStyle.Italic)
    Token.Type.Number, Token.Type.Attribute -> SpanStyle(color = p.number)
    Token.Type.TypeName -> SpanStyle(color = p.type)
    Token.Type.Annotation, Token.Type.Function -> SpanStyle(color = p.annotation)
    Token.Type.Key -> SpanStyle(color = p.key)
}

/** Whether long lines wrap: remembered for code (off at first) and for prose (on) on their own. */
private class WrapPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("leitstand_code", Context.MODE_PRIVATE)
    fun get(code: Boolean) = prefs.getBoolean(key(code), !code)
    fun set(code: Boolean, wrap: Boolean) = prefs.edit { putBoolean(key(code), wrap) }
    private fun key(code: Boolean) = if (code) "wrap_code" else "wrap_text"
}

/**
 * A text file as an editor shows it: line numbers that stay in place, colours for the language, and
 * code that keeps its lines and scrolls sideways. Wrapped, a line goes on under its own indentation.
 */
@Composable
fun CodeFileView(file: File, name: String) {
    val doc by produceState<CodeDocument?>(null, file) {
        withContext(Dispatchers.Default) {
            val text = CodeText.decode(file.readBytes())
            // A large file shows its text at once; the colours follow.
            if (text.length > 100_000) value = CodeText.document(name, text, coloured = false)
            value = CodeText.document(name, text) { ensureActive() }
        }
    }
    doc?.let { CodeDocumentView(it) }
}

@Composable
fun CodeDocumentView(doc: CodeDocument) {
    val p = diffPalette()
    val context = LocalContext.current
    val prefs = remember { WrapPrefs(context) }
    var wrap by remember(doc.code) { mutableStateOf(prefs.get(doc.code)) }
    Column(Modifier.fillMaxSize().background(p.block)) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val lines = pluralStringResource(R.plurals.code_lines, doc.lines, doc.lines)
            Text(
                if (doc.indented) "$lines · ${stringResource(R.string.code_indented)}" else lines,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconToggleButton(wrap, { wrap = it; prefs.set(doc.code, it) }, Modifier.testTag(WRAP_TAG)) {
                Icon(Icons.AutoMirrored.Filled.WrapText, contentDescription = stringResource(R.string.code_wrap))
            }
        }
        HorizontalDivider()
        Rows(doc, wrap, p)
    }
}

/** Every row as tall as a line inside a wrapped one: by default a single line loses its line spacing. */
private val RowStyle = Code.copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

@Composable
private fun Rows(doc: CodeDocument, wrap: Boolean, p: DiffPalette) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // One wide measurement instead of one glyph: a rounded glyph would be off by pixels per line.
    val cell = remember(density) { with(density) { measurer.measure("0".repeat(100), Code).size.width.toDp() / 100 } }
    val digits = maxOf(2, doc.lines.toString().length)
    val number = cell * digits + 14.dp
    val sideways = rememberScrollState()
    val list = rememberLazyListState()
    SelectionContainer(Modifier.fillMaxSize().testTag(TEXT_VIEW_TAG)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val window = maxWidth
            val width = maxOf(window, number + 10.dp + cell * (doc.columns + 2))
            Box(if (wrap) Modifier.fillMaxSize() else Modifier.fillMaxHeight().horizontalScroll(sideways)) {
                LazyColumn(
                    if (wrap) Modifier.fillMaxSize() else Modifier.width(width).fillMaxHeight(),
                    state = list,
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(doc.rows) { row ->
                        val text = remember(row, p) { codeString(row.text, row.tokens, p) }
                        Box(Modifier.fillMaxWidth()) {
                            val style = if (!wrap) RowStyle else {
                                val deep = row.text.takeWhile { it == ' ' }.length
                                val indent = minOf(cell * (deep + 2), (window - number) * 0.4f)
                                with(density) { RowStyle.copy(textIndent = TextIndent(0.sp, indent.toSp())) }
                            }
                            Text(
                                text, style = style, color = p.text, softWrap = wrap, overflow = TextOverflow.Visible,
                                modifier = Modifier.padding(start = number + 10.dp, end = 8.dp),
                            )
                            // As tall as the row: code scrolled sideways must not show below a number.
                            Box(Modifier.matchParentSize().clearAndSetSemantics {}) {
                                DisableSelection {
                                    Text(
                                        row.number?.toString().orEmpty(), style = RowStyle.copy(textAlign = TextAlign.End), color = p.gutterFg, maxLines = 1,
                                        modifier = Modifier
                                            .graphicsLayer { translationX = if (wrap) 0f else sideways.value.toFloat() }
                                            .background(p.block)
                                            .fillMaxHeight().width(number).padding(end = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun codeString(text: String, tokens: List<Token>, p: DiffPalette): AnnotatedString =
    if (tokens.isEmpty()) AnnotatedString(text) else buildAnnotatedString {
        append(text)
        tokens.forEach { addStyle(syntaxStyle(it.type, p), it.start, it.end) }
    }

/** Longest block coloured while drawing; a longer one stays plain, scrolling must not wait for it. */
private const val MAX_BLOCK = 20_000

/** A code block of a Markdown file in one text, coloured for the language named at its fence. */
@Composable
internal fun codeBlock(text: String, language: String?): AnnotatedString {
    val p = diffPalette()
    return remember(text, language, p) {
        val lang = Syntax.fence(language)
        var state = Syntax.start(lang)
        buildAnnotatedString {
            text.split('\n').forEachIndexed { i, raw ->
                val line = CodeText.expandTabs(raw)
                if (i > 0) append('\n')
                val at = length
                append(line)
                if (text.length <= MAX_BLOCK) {
                    val (tokens, next) = Syntax.tokens(line, lang, state)
                    state = next
                    tokens.forEach { addStyle(syntaxStyle(it.type, p), at + it.start, at + it.end) }
                }
            }
        }
    }
}
