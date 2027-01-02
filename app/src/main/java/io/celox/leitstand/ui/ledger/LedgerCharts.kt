package io.celox.leitstand.ui.ledger

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.celox.leitstand.ledger.Bucket

/**
 * The colours of the history. Apart from the tools' logo colours because areas next to each other must also be told
 * apart without seeing red or green: chosen and checked as a set, for both themes.
 */
data class LedgerPalette(val claude: Color, val codex: Color, val agy: Color, val added: Color, val removed: Color) {
    fun tool(name: String, other: Color) = when (name) { "claude" -> claude; "codex" -> codex; "agy" -> agy; else -> other }

    companion object {
        val Dark = LedgerPalette(Color(0xFFDB6F38), Color(0xFF1FA38A), Color(0xFF7C8FF0), Color(0xFF2FA3B8), Color(0xFFD9607A))
        val Light = LedgerPalette(Color(0xFFC9581A), Color(0xFF16957C), Color(0xFF3D5FD0), Color(0xFF1F7FA8), Color(0xFFC8385A))
    }
}

@Composable
fun ledgerPalette(): LedgerPalette = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) LedgerPalette.Dark else LedgerPalette.Light

/** A part of a bar: [value] in the unit of the axis. */
data class Segment(val value: Double, val color: Color)

/** What is drawn for one [Bucket]: [up] from the base line, [down] below it. */
data class Column(val up: List<Segment>, val down: List<Segment> = emptyList()) {
    val above get() = up.sumOf { it.value }
    val below get() = down.sumOf { it.value }
}

/**
 * Bars over time. A tap, or a finger drawn across, chooses one; what it holds is written above the chart by the
 * caller. A screen reader hears [description] and steps through the bars with two actions.
 */
@Composable
fun BarChart(
    columns: List<Column>,
    labels: Triple<String, String?, String>,
    axis: (Double) -> String,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    description: String,
    selectedText: String,
    previous: String,
    next: String,
    modifier: Modifier = Modifier,
    height: Dp = 180.dp,
) {
    val inset = remember { mutableFloatStateOf(0f) }
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, tween(450)) }
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = ink)
    val choose by rememberUpdatedState(onSelect)
    val now by rememberUpdatedState(selected)
    val n = columns.size
    val top = LedgerFormat.niceTop(columns.maxOfOrNull { it.above } ?: 0.0)
    val lowest = columns.maxOfOrNull { it.below } ?: 0.0
    // Below the line the same scale as above: a removed line is as long as an added one.
    val bottom = if (lowest > 0) lowest * 1.05 else 0.0

    Canvas(
        modifier.fillMaxWidth().height(height)
            .semantics {
                contentDescription = description
                stateDescription = selectedText
                customActions = listOf(
                    CustomAccessibilityAction(previous) { choose(((now ?: n) - 1).coerceAtLeast(0)); true },
                    CustomAccessibilityAction(next) { choose(((now ?: -1) + 1).coerceAtMost(n - 1)); true },
                )
            }
            .pointerInput(n) { detectTapGestures { o -> index(o.x - inset.floatValue, size.width - inset.floatValue, n).let { choose(if (it == now) null else it) } } }
            .pointerInput(n) { detectHorizontalDragGestures { c, _ -> c.consume(); choose(index(c.position.x - inset.floatValue, size.width - inset.floatValue, n)) } },
    ) {
        val line = measurer.measure("0", style).size.height
        val area = Rect(0f, line + 2.dp.toPx(), size.width, size.height - line - 6.dp.toPx())
        val scale = area.height / (top + bottom)
        val base = area.top + (top * scale).toFloat()
        // The marks have their own column: on the bars they could not be read.
        val marks = listOf(top, top / 2).map { it to measurer.measure(axis(it), style) }
        val left = marks.maxOf { it.second.size.width } + 8.dp.toPx()
        inset.floatValue = left
        for ((v, text) in marks) {
            val y = base - (v * scale).toFloat()
            drawLine(grid.copy(alpha = 0.5f), Offset(left, y), Offset(size.width, y), 1.dp.toPx())
            drawText(text, topLeft = Offset(left - 8.dp.toPx() - text.size.width, y - text.size.height / 2f))
        }
        if (n > 0) {
            val slot = (size.width - left) / n
            val width = minOf(slot * 0.72f, 24.dp.toPx())
            val gap = if (width > 5.dp.toPx()) 2.dp.toPx() else 1.dp.toPx()
            val round = minOf(4.dp.toPx(), width / 2)
            columns.forEachIndexed { i, c ->
                val x = left + slot * i + (slot - width) / 2
                val alpha = if (selected == null || selected == i) 1f else 0.35f
                stack(c.up, x, width, base, -1f, scale * grow.value, gap, round, alpha)
                stack(c.down, x, width, base, 1f, scale * grow.value, gap, round, alpha)
            }
        }
        drawLine(grid, Offset(left, base), Offset(size.width, base), 1.dp.toPx())
        val y = size.height - line
        val (first, middle, last) = labels
        drawText(measurer, first, Offset(left, y), style)
        measurer.measure(last, style).let { drawText(it, topLeft = Offset(size.width - it.size.width, y)) }
        if (middle != null) measurer.measure(middle, style).let { drawText(it, topLeft = Offset(left + (size.width - left - it.size.width) / 2, y)) }
    }
}

private fun index(x: Float, width: Float, n: Int) = if (n == 0) 0 else (x / width * n).toInt().coerceIn(0, n - 1)

/** [segments] one on the other from [base] in [direction] (-1 up, 1 down); only the far end is round. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.stack(
    segments: List<Segment>, x: Float, width: Float, base: Float, direction: Float, scale: Double, gap: Float, round: Float, alpha: Float,
) {
    var at = 0f
    val shown = segments.filter { it.value > 0 }
    shown.forEachIndexed { i, s ->
        // Something is never drawn as nothing.
        val long = maxOf((s.value * scale).toFloat(), 1.5f)
        val from = base + direction * (at + if (i > 0) minOf(gap, long / 2) else 0f)
        val to = base + direction * (at + long)
        val last = i == shown.lastIndex
        val r = CornerRadius(minOf(round, long / 2))
        val none = CornerRadius.Zero
        drawPath(
            Path().apply {
                addRoundRect(RoundRect(x, minOf(from, to), x + width, maxOf(from, to),
                    if (last && direction < 0) r else none, if (last && direction < 0) r else none,
                    if (last && direction > 0) r else none, if (last && direction > 0) r else none))
            }, s.color, alpha,
        )
        at += long
    }
}

/** One whole in parts, in their order; a part at zero draws nothing. */
@Composable
fun ShareBar(parts: List<Segment>, description: String, modifier: Modifier = Modifier, height: Dp = 10.dp) {
    val whole = parts.sumOf { it.value }
    Row(
        modifier.fillMaxWidth().height(height).semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        parts.filter { it.value > 0 }.forEach {
            Box(Modifier.weight((it.value / whole).toFloat().coerceAtLeast(0.005f)).height(height).background(it.color, RoundedCornerShape(3.dp)))
        }
    }
}

/** [part] of [whole] as a bar on a track. */
@Composable
fun PartBar(part: Double, whole: Double, color: Color, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        val w = if (whole > 0) (part / whole).coerceIn(0.0, 1.0).toFloat() * size.width else 0f
        if (w > 0) drawRoundRect(color, size = Size(maxOf(w, size.height), size.height), cornerRadius = r)
    }
}

/** Stacked segments scaled to [maxWhole] on a shared track, so rows compare both total size and split. */
@Composable
fun ScaledShareBar(parts: List<Segment>, maxWhole: Double, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier.fillMaxWidth().height(height)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        val shown = parts.filter { it.value > 0 }
        val sum = shown.sumOf { it.value }
        if (maxWhole <= 0 || sum <= 0) return@Canvas
        val gap = 2.dp.toPx()
        val totalWidth = maxOf((sum / maxWhole).coerceIn(0.0, 1.0).toFloat() * size.width, size.height)
        val usable = (totalWidth - gap * (shown.size - 1)).coerceAtLeast(size.height)
        var x = 0f
        shown.forEachIndexed { i, s ->
            val w = maxOf((s.value / sum).toFloat() * usable, 2.dp.toPx())
            val right = (x + w).coerceAtMost(size.width)
            if (right > x) {
                val leftR = if (i == 0) r else CornerRadius.Zero
                val rightR = if (i == shown.lastIndex) r else CornerRadius.Zero
                drawPath(Path().apply { addRoundRect(RoundRect(x, 0f, right, size.height, leftR, rightR, rightR, leftR)) }, s.color)
            }
            x = right + gap
        }
    }
}

@Composable
fun Swatch(color: Color, modifier: Modifier = Modifier) = Box(modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Legend(entries: List<Pair<String, Color>>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        entries.forEach { (name, color) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Swatch(color)
                Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
