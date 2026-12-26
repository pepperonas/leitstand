package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.celox.leitstand.R
import io.celox.leitstand.iterm.Frame
import io.celox.leitstand.iterm.SessionRef
import io.celox.leitstand.iterm.SessionRefs
import io.celox.leitstand.session.TermlibBackendFactory
import kotlin.math.floor

const val MIRROR_REFLOW_TAG = "mirror-reflow"
fun reflowLineTag(index: Int) = "reflow-line-$index"

/**
 * The font the terminal draws with (`Typeface.MONOSPACE`, as termlib uses). Compose's generic
 * `FontFamily.Monospace` resolves by name, and a phone's own font style may replace it (seen on a
 * Samsung with a chosen system font: the history came out proportional).
 */
val TerminalFont: FontFamily = FontFamily(android.graphics.Typeface.MONOSPACE)

/** Side padding of the wrapped view, so letters do not touch the screen edge. */
private val REFLOW_PADDING = 6.dp

/** How far to drag down past the oldest line to open the history. */
private val PULL_FOR_HISTORY = 96.dp

/**
 * The Mac's screen wrapped to the phone ([reflow]): readable at [fontSp], no sideways panning, the
 * newest lines at the bottom next to the prompt field. Scroll up to read; it follows new lines
 * again once back at the bottom. Two fingers change the size (the wrap follows); dragging down at
 * the top opens the history ([onPullDown]). Ignores the system font scale, like the terminal.
 */
@Composable
internal fun ReflowView(
    frame: Frame?,
    fontSp: Float,
    onPullDown: () -> Unit,
    onZoomed: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** The tab's folder, for relative paths. */
    cwd: String? = null,
    /** Whether `[Image #20]` can be opened too. */
    pasted: Boolean = false,
    /** A tap on a line with paths or links; null leaves them plain. */
    onOpen: ((List<SessionRef>) -> Unit)? = null,
) {
    val outer = LocalDensity.current
    val density = outer.density
    val cell = remember(fontSp, density) { monospaceCell(fontSp * density) }
    val pull by rememberUpdatedState(onPullDown)
    val zoom by rememberUpdatedState(onZoomed)
    val connection = remember(density) { PullDownConnection(PULL_FOR_HISTORY.value * density) { pull() } }
    val style = remember(fontSp, cell, density) {
        TextStyle(
            fontFamily = TerminalFont,
            fontSize = fontSp.sp,
            lineHeight = (cell.height / density).sp,
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            color = TermlibBackendFactory.Foreground,
        )
    }
    CompositionLocalProvider(LocalDensity provides Density(density, 1f)) {
        BoxWithConstraints(modifier.background(TermlibBackendFactory.Background).testTag(MIRROR_REFLOW_TAG)) {
            val cols = reflowColumns(constraints.maxWidth, fontSp, density)
            val linked = onOpen != null
            val source = remember(frame, cwd, linked, pasted) {
                frame?.let { if (linked) SessionRefs.mark(it.lines, it.cols, cwd, pasted) else it.lines }
            }
            val wrapped = remember(source, cols) {
                frame?.let { reflow(source.orEmpty(), cols, it.cursorY, it.cursorX) } ?: Reflowed(listOf(emptyList()), -1)
            }
            val lines = wrapped.lines
            val n = lines.size
            val list = rememberLazyListState()
            // Item 0 is the newest line, at the bottom: a short screen sits next to the prompt field,
            // and at the bottom the list stays there while new lines arrive.
            LaunchedEffect(n) { if (list.firstVisibleItemIndex <= 1) list.scrollToItem(0) }
            val lineHeight = with(LocalDensity.current) { cell.height.toDp() }
            val openLabel = stringResource(R.string.refs_open)
            LazyColumn(
                state = list,
                reverseLayout = true,
                // Bottom: a short screen sits next to the prompt field, not at the top.
                verticalArrangement = Arrangement.Bottom,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(connection) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            connection.startGesture()
                            // Two fingers: size, not scroll.
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val down = event.changes.count { it.pressed }
                                if (down == 0) break
                                if (down >= 2) {
                                    val z = event.calculateZoom()
                                    if (z != 1f) zoom(z)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                    .nestedScroll(connection),
            ) {
                items(count = n, key = { it }) { i ->
                    val index = n - 1 - i
                    val text = remember(lines[index]) { historyLineText(lines[index]) }
                    val refs = remember(lines[index]) { refsOf(lines[index]) }
                    Text(
                        text, style = style, softWrap = false, maxLines = 1,
                        modifier = Modifier.fillMaxWidth().height(lineHeight)
                            // The whole line takes the tap: a path is too small a target at this size.
                            .then(if (onOpen == null || refs.isEmpty()) Modifier
                                else Modifier.clickable(onClickLabel = openLabel, role = Role.Button) { onOpen(refs) })
                            .padding(horizontal = REFLOW_PADDING).testTag(reflowLineTag(index)),
                    )
                }
            }
        }
    }
}

/** Fires [onPull] once per gesture when the list is dragged down [thresholdPx] past its oldest line. */
internal class PullDownConnection(private val thresholdPx: Float, private val onPull: () -> Unit) : NestedScrollConnection {
    private var pulled = 0f
    private var fired = false

    fun startGesture() {
        pulled = 0f
        fired = false
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        // In a reversed list dragging down towards older lines is a positive y the list could not use.
        if (available.y <= 0f) return Offset.Zero
        pulled += available.y
        if (!fired && pulled >= thresholdPx) {
            fired = true
            onPull()
        }
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        pulled = 0f
        return Velocity.Zero
    }
}

/** Columns the wrapped view has at [fontSp] in a box [widthPx] wide (as [ReflowView] computes them). */
internal fun reflowColumns(widthPx: Int, fontSp: Float, density: Float): Int {
    val cell = monospaceCell(fontSp * density)
    return floor((widthPx - 2 * REFLOW_PADDING.value * density) / cell.width).toInt().coerceAtLeast(8)
}
