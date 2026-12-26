package io.celox.leitstand.ui.iterm

import kotlinx.coroutines.launch
import io.celox.leitstand.iterm.AgentContextEngine
import io.celox.leitstand.iterm.PromptExcerpt
import io.celox.leitstand.iterm.Landmark
import androidx.compose.foundation.layout.Column
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.celox.leitstand.R
import io.celox.leitstand.iterm.Color as TermColor
import io.celox.leitstand.iterm.Run
import io.celox.leitstand.iterm.SessionRef
import io.celox.leitstand.session.TerminalPalette
import io.celox.leitstand.session.TermlibBackendFactory
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import androidx.compose.ui.graphics.Color as UiColor

const val HISTORY_TAG = "mirror-history"
const val HISTORY_BACK_TAG = "history-back-to-live"
const val HISTORY_START_TAG = "history-start"
const val HISTORY_LOADING_TAG = "history-loading"
const val HISTORY_NEW_BADGE_TAG = "history-new-below"
const val HISTORY_COPY_TAG = "history-copy"
const val HISTORY_CLEAR_SELECTION_TAG = "history-clear-selection"
fun historyLineTag(index: Int) = "history-line-$index"

/** Overscroll past the last line that leaves the history (an upward pull, like „more“ in a chat). */
private val LEAVE_PULL = 48.dp

/** Keep source indices for copying and jumping, but collapse terminal redraw padding. */
internal fun historyRows(lines: List<List<Run>>): List<Int> = buildList {
    var gap = false
    for ((index, line) in lines.withIndex()) {
        if (line.all { run -> run.text.all { it.isWhitespace() || it == '\u0000' } }) {
            gap = isNotEmpty()
        } else {
            if (gap) add(index - 1)
            add(index)
            gap = false
        }
    }
}

/** Space left and right of the lines; the live terminal has none, but a frozen list reads better with it. */
private val SIDE_PADDING = 4.dp

/**
 * The tab's scrollback, frozen: one line per item, oldest at the top, opening at the last line so
 * the switch from the live picture reads as scrolling on. Same monospace font, size and colours
 * as the live terminal (and, like it, independent of the system font scale). Lines never wrap;
 * the whole list scrolls sideways together when a line is wider than the view. At the last line,
 * pulling further up calls [onLeave].
 *
 * Long-pressing a line selects it (no extra chrome beforehand); tapping another line extends the
 * selection into a contiguous block so stack traces, paths and URLs copy cleanly in reading order.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryView(lines: List<List<Run>>, fontSp: Float, modifier: Modifier, onUse: ((String) -> Unit)? = null, onOpen: ((List<SessionRef>) -> Unit)? = null, onLeave: () -> Unit = {}) {
    val outer = LocalDensity.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = outer.density
    val cell = remember(fontSp, density) { monospaceCell(fontSp * density) }
    val maxCells = remember(lines) { lines.maxOfOrNull { l -> l.sumOf { it.text.codePointCount(0, it.text.length) } } ?: 0 }
    val leave by rememberUpdatedState(onLeave)
    val threshold = with(outer) { LEAVE_PULL.toPx() }
    val connection = remember(threshold) { HistoryLeaveConnection(threshold) { leave() } }
    val list = rememberLazyListState()
    val sideways = rememberScrollState()
    val rows = remember(lines) { historyRows(lines) }
    val n = rows.size
    var anchor by remember(lines) { mutableStateOf<Int?>(null) }
    var selection by remember(lines) { mutableStateOf<IntRange?>(null) }
    BackHandler(enabled = selection != null) { anchor = null; selection = null }
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
    val style = remember(fontSp, cell, density) {
        TextStyle(
            fontFamily = TerminalFont,
            fontSize = fontSp.sp,
            lineHeight = (cell.height / density).sp,
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            color = TermlibBackendFactory.Foreground,
        )
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val targets = remember(lines) { AgentContextEngine.landmarks(PromptExcerpt.plain(lines)) }
    var jump by remember(lines) { mutableStateOf<Pair<Landmark, Int>?>(null) }
    Column(modifier.background(TermlibBackendFactory.Background).clipToBounds()) {
        if (targets.isNotEmpty() || selection != null && onUse != null) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                if (selection != null && onUse != null) {
                    androidx.compose.material3.TextButton(onClick = {
                        selection?.let { onUse(historySelectedText(lines, it)) }
                    }) { Text(stringResource(R.string.hist_use)) }
                }
                for ((kind, title) in listOf(Landmark.Quota to R.string.hist_quota,
                    Landmark.Question to R.string.hist_question, Landmark.Error to R.string.hist_error,
                    Landmark.Prompt to R.string.hist_prompt)) {
                    val indices = targets[kind] ?: continue
                    val current = jump?.takeIf { it.first == kind }?.second
                    androidx.compose.material3.TextButton(onClick = {
                        val index = if (current == null || current == 0) indices.lastIndex else current - 1
                        jump = kind to index
                        scope.launch {
                            sideways.scrollTo(0)
                            list.scrollToItem((n - 1 - rows.binarySearch(indices[index]) - 2).coerceAtLeast(0))
                        }
                    }) { Text(stringResource(title) + " " + (current?.let { "${it + 1}/" } ?: "") + indices.size) }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
        // Like the live terminal: the grid ignores the system font scale.
        CompositionLocalProvider(LocalDensity provides Density(density, 1f)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val pad = with(LocalDensity.current) { SIDE_PADDING.toPx() }
                val contentPx = max(constraints.maxWidth, ceil(maxCells * cell.width + 2 * pad).toInt())
                val lineHeight = with(LocalDensity.current) { cell.height.toDp() }
                Box(Modifier.fillMaxSize().horizontalScroll(sideways)) {
                    LazyColumn(
                        state = list,
                        // Item 0 is the last line, at the bottom: the list opens there without a jump.
                        reverseLayout = true,
                        verticalArrangement = Arrangement.Top,
                        modifier = Modifier
                            .width(with(LocalDensity.current) { contentPx.toDp() })
                            .fillMaxHeight()
                            .pointerInput(connection) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    connection.startGesture()
                                }
                            }
                            .nestedScroll(connection)
                            .testTag(HISTORY_TAG),
                    ) {
                        items(count = n + 1, key = { it }, contentType = { if (it == n) 1 else 0 }) { i ->
                            if (i == n) {
                                CompositionLocalProvider(LocalDensity provides outer) { StartMarker() }
                            } else {
                                val lineIdx = rows[n - 1 - i]
                                val line = lines[lineIdx]
                                val selected = selection?.let { lineIdx in it } == true ||
                                    jump?.let { targets[it.first]?.getOrNull(it.second) == lineIdx } == true
                                val text = remember(line) { historyLineText(line) }
                                Text(
                                    text,
                                    style = style,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(lineHeight)
                                        .then(if (selected) Modifier.background(highlight) else Modifier)
                                        .combinedClickable(
                                            onClick = {
                                                val a = anchor
                                                val cur = selection
                                                if (a == null || cur == null) {
                                                    val refs = refsOf(line)
                                                    if (refs.isNotEmpty()) onOpen?.invoke(refs)
                                                } else {
                                                    if (cur.first == lineIdx && cur.last == lineIdx) {
                                                        anchor = null; selection = null
                                                    } else {
                                                        selection = minOf(a, lineIdx)..maxOf(a, lineIdx)
                                                    }
                                                }
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                anchor = lineIdx
                                                selection = lineIdx..lineIdx
                                            },
                                        )
                                        .padding(horizontal = SIDE_PADDING)
                                        .testTag(historyLineTag(lineIdx)),
                                )
                            }
                        }
                    }
                }
            }
        }
        val sel = selection
        if (sel != null) {
            val count = sel.last - sel.first + 1
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                tonalElevation = 4.dp,
                shadowElevation = 4.dp,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            ) {
                Row(
                    Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = {
                            val copied = historySelectedText(lines, sel)
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Leitstand", copied))
                            if (Build.VERSION.SDK_INT < 33) {
                                Toast.makeText(context, R.string.history_copied, Toast.LENGTH_SHORT).show()
                            }
                            anchor = null
                            selection = null
                        },
                        modifier = Modifier.testTag(HISTORY_COPY_TAG),
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.history_copy, count))
                    }
                    IconButton(
                        onClick = { anchor = null; selection = null },
                        modifier = Modifier.testTag(HISTORY_CLEAR_SELECTION_TAG),
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.history_clear_selection))
                    }
                }
            }
        }
    }
    }
}

/** Selected history lines in chronological order, trailing cell padding trimmed per line. */
internal fun historySelectedText(lines: List<List<Run>>, range: IntRange): String {
    val first = range.first.coerceAtLeast(0)
    val last = range.last.coerceAtMost(lines.lastIndex)
    if (first > last) return ""
    return (first..last).joinToString("\n") { idx ->
        lines[idx].joinToString("") { it.text }.trimEnd()
    }
}

@Composable
private fun StartMarker() {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 12.dp),
        horizontalArrangement = Arrangement.Start,
    ) {
        Surface(
            shape = CircleShape,
            color = TermlibBackendFactory.Foreground.copy(alpha = 0.10f),
            contentColor = TermlibBackendFactory.Foreground.copy(alpha = 0.80f),
            modifier = Modifier.testTag(HISTORY_START_TAG),
        ) {
            Text(
                stringResource(R.string.history_start),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * Controls over the terminal area while history is not off: a thin progress bar while it loads,
 * „Zurück zu live“ at the bottom end once shown (a dot when a newer screen arrived, „Agent wartet“
 * in the tertiary colour when the agent asks something), and system back closes it first.
 */
@Composable
fun HistoryOverlay(history: MirrorHistory, onClose: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(enabled = history !is MirrorHistory.Off) { onClose() }
    // The last shown state: the button keeps its look while it animates out.
    var last by remember { mutableStateOf<MirrorHistory.Shown?>(null) }
    if (history is MirrorHistory.Shown) last = history
    Box(modifier.fillMaxWidth()) {
        if (history == MirrorHistory.Loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter).testTag(HISTORY_LOADING_TAG))
        }
        AnimatedVisibility(
            visible = history is MirrorHistory.Shown,
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 0.8f),
            modifier = Modifier.align(Alignment.BottomEnd).padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            val shown = last ?: return@AnimatedVisibility
            val waiting = shown.agentWaiting
            val scheme = MaterialTheme.colorScheme
            ExtendedFloatingActionButton(
                onClick = onClose,
                containerColor = if (waiting) scheme.tertiaryContainer else scheme.primaryContainer,
                contentColor = if (waiting) scheme.onTertiaryContainer else scheme.onPrimaryContainer,
                icon = {
                    BadgedBox(
                        badge = {
                            if (shown.newBelow) {
                                val description = stringResource(R.string.history_new_below)
                                Badge(Modifier.testTag(HISTORY_NEW_BADGE_TAG).semantics { contentDescription = description })
                            }
                        },
                    ) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
                    }
                },
                text = { Text(stringResource(if (waiting) R.string.history_agent_waiting else R.string.history_back_to_live)) },
                modifier = Modifier.testTag(HISTORY_BACK_TAG),
            )
        }
    }
}

/** One history line as styled text; colours as the live terminal draws them. */
internal fun historyLineText(runs: List<Run>): AnnotatedString = buildAnnotatedString {
    for (run in runs) {
        val style = if (run.ref == null) spanStyle(run) else linkStyle(run)
        if (style == null) append(run.text) else withStyle(style) { append(run.text) }
    }
}

/** The paths and links of a line, each once, left to right. */
internal fun refsOf(line: List<Run>): List<SessionRef> = line.mapNotNull { it.ref }.distinct()

/** Underlined, and in the link colour unless the terminal gave the text a colour of its own. */
private fun linkStyle(run: Run): SpanStyle {
    val base = spanStyle(run) ?: SpanStyle()
    return base.copy(
        color = if (base.color == UiColor.Unspecified) LINK_COLOR else base.color,
        textDecoration = TextDecoration.Underline,
    )
}

private val LINK_COLOR = UiColor(0xFF8AB4F8)

private fun spanStyle(run: Run): SpanStyle? {
    var fg = run.fg?.let(::uiColor)
    var bg = run.bg?.let(::uiColor)
    if (run.inverse) {
        val f = fg ?: TermlibBackendFactory.Foreground
        fg = bg ?: TermlibBackendFactory.Background
        bg = f
    }
    if (fg == null && bg == null && !run.bold && !run.italic && !run.underline) return null
    return SpanStyle(
        color = fg ?: UiColor.Unspecified,
        background = bg ?: UiColor.Unspecified,
        fontWeight = if (run.bold) FontWeight.Bold else null,
        fontStyle = if (run.italic) FontStyle.Italic else null,
        textDecoration = if (run.underline) TextDecoration.Underline else null,
    )
}

private fun uiColor(c: TermColor): UiColor = when (c) {
    is TermColor.Rgb -> UiColor(0xFF000000.toInt() or c.rgb)
    is TermColor.Palette -> UiColor(TerminalPalette.argb(c.index))
}

/**
 * Leaves the history when the user pulls on past the last line: sums the upward drag the list
 * could not use and calls [onLeave] once [thresholdPx] is reached. Only a drag that STARTED at the
 * last line counts: once the list scrolled during a drag, that drag never leaves (a drag that
 * scrolls back down and overshoots must not lose the reader's place). Fling leftovers never count.
 * [startGesture] is called when a finger goes down.
 */
internal class HistoryLeaveConnection(private val thresholdPx: Float, private val onLeave: () -> Unit) : NestedScrollConnection {
    private var pulled = 0f
    private var fired = false
    private var scrolled = false

    fun startGesture() {
        pulled = 0f
        fired = false
        scrolled = false
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        if (consumed.y != 0f) scrolled = true
        if (scrolled || available.y >= 0f) {
            pulled = 0f
            return Offset.Zero
        }
        pulled -= available.y
        if (!fired && pulled >= thresholdPx) {
            fired = true
            onLeave()
        }
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        startGesture()
        return Velocity.Zero
    }
}

/**
 * The live view's pull into history: one finger past the touch [slop], moving down more than
 * sideways, while the view is at its top ([panY] 0 — it cannot pan further that way) and the
 * mirror is [live] (otherwise history cannot open and the drag pans as before).
 */
internal fun pullOpensHistory(travel: Offset, slop: Float, panY: Float, live: Boolean): Boolean =
    live && travel.getDistance() > slop && travel.y > abs(travel.x) && panY >= 0f
