package io.celox.leitstand.ui.usage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.UsageState
import io.celox.leitstand.iterm.UsageWindow
import io.celox.leitstand.ui.iterm.toolColor
import io.celox.leitstand.ui.iterm.toolName
import io.celox.leitstand.ui.iterm.toolStyle
import io.celox.leitstand.usage.UsageForecast
import io.celox.leitstand.usage.UsageLevel
import io.celox.leitstand.usage.UsageMath

const val USAGE_STRIP_TAG = "usage-strip"
fun usageBarTag(tool: String, window: UsageWindow) = "usage-bar-$tool-${window.wire}"
fun usageCardTag(tool: String) = "usage-card-$tool"
const val USAGE_FORECAST_TAG = "usage-forecast"

/** Traffic-light colours, readable on a dark and a light card. */
@Composable
fun levelColor(level: UsageLevel): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when (level) {
        UsageLevel.Ok -> if (dark) Color(0xFF3FB950) else Color(0xFF1A7F37)
        UsageLevel.Warn -> if (dark) Color(0xFFF5A524) else Color(0xFFB45309)
        UsageLevel.Critical, UsageLevel.Exhausted -> if (dark) Color(0xFFF85149) else Color(0xFFCF222E)
    }
}

fun percent(used: Float): Int = UsageFormat.percent(used)

/** The limit's name: „5-Stunden-Limit“, „Wochenlimit“ …; Claude's paid extra usage by its own name. */
@Composable
fun windowLabel(b: UsageBucket): String = when {
    b.scope == "extra" -> stringResource(R.string.usage_extra)
    else -> when (b.window) {
        UsageWindow.FiveHours -> stringResource(R.string.usage_window_5h)
        UsageWindow.Week -> stringResource(R.string.usage_window_week)
        UsageWindow.Month -> stringResource(R.string.usage_window_month)
        UsageWindow.Other -> stringResource(R.string.usage_window_other)
    }
}

/** „So., 00:00 (in 2 Tagen, 2 Stunden)“ in the device's 12/24-hour setting. */
@Composable
fun resetPhrase(at: Long, now: Long): String {
    val h24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
    return stringResource(R.string.usage_resets, UsageFormat.moment(at, now, h24), UsageFormat.duration(at - now))
}

/** A slim rounded bar, filled to [used] in [color]. */
@Composable
fun UsageBar(used: Float, color: Color, modifier: Modifier = Modifier, height: Int = 6) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    // New readings glide in instead of jumping (read in the draw phase only).
    val fill = androidx.compose.animation.core.animateFloatAsState(used.coerceIn(0f, 1f), label = "usageBar")
    val tint = androidx.compose.animation.animateColorAsState(color, label = "usageBarColor")
    Canvas(modifier.height(height.dp).clip(RoundedCornerShape(50))) {
        drawRect(track)
        drawRect(tint.value, size = size.copy(width = size.width * fill.value))
    }
}

// --- host card strip ---------------------------------------------------------------------------

/**
 * The host card's quick view: per tool its logo and two bars, 5 hours and week (the fullest limit of
 * each). Tap for the sheet with everything. Nothing is shown without readings.
 */
@Composable
fun UsageStrip(providers: List<ProviderUsage>, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    if (providers.isEmpty()) return
    Column(
        modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.usage_open), onClick = onOpen)
            .testTag(USAGE_STRIP_TAG).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        providers.forEach { p -> StripRow(p) }
    }
}

@Composable
private fun StripRow(p: ProviderUsage) {
    val name = stringResource(toolName(p.tool))
    val windows = listOf(UsageWindow.FiveHours, UsageWindow.Week)
    val labels = windows.map { stringResource(if (it == UsageWindow.FiveHours) R.string.usage_window_5h_short else R.string.usage_window_week_short) }
    val spokenLabels = windows.map { stringResource(if (it == UsageWindow.FiveHours) R.string.usage_window_5h else R.string.usage_window_week) }
    val buckets = windows.map { UsageMath.worst(p, it) }
    val stateText = when (p.state) {
        UsageState.LoginNeeded -> stringResource(R.string.usage_login_short)
        UsageState.Unavailable -> stringResource(R.string.usage_unavailable_short)
        UsageState.Ok -> null
    }
    val partTemplate = stringResource(R.string.usage_spoken_part)
    val spoken = stateText?.let { "$name: $it" } ?: ("$name: " + windows.indices.mapNotNull { i ->
        buckets[i]?.let { partTemplate.format(spokenLabels[i], percent(it.used)) }
    }.joinToString(", "))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.heightIn(min = 24.dp).clearAndSetSemantics { contentDescription = spoken },
    ) {
        Icon(toolStyle(p.tool).icon, contentDescription = null, tint = toolColor(p.tool), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        if (stateText != null) {
            Text(stateText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Row
        }
        windows.forEachIndexed { i, w ->
            if (i > 0) Spacer(Modifier.width(12.dp))
            Text(labels[i], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(min = 22.dp))
            Spacer(Modifier.width(4.dp))
            val b = buckets[i]
            if (b == null) {
                Text("–", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f))
            } else {
                val color = levelColor(UsageMath.level(b.used))
                UsageBar(b.used, color, Modifier.weight(1f).testTag(usageBarTag(p.tool.wire, w)))
                Spacer(Modifier.width(6.dp))
                Text(UsageFormat.percentText(b.used), style = MaterialTheme.typography.labelMedium, color = color,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 42.dp))
            }
        }
    }
}

// --- the sheet ---------------------------------------------------------------------------------

/** Everything about the limits of one machine: one card per tool. */
@Composable
fun UsageSheetContent(providers: List<ProviderUsage>, host: String, now: Long, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.usage_title, host), style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        if (providers.isEmpty()) {
            Text(stringResource(R.string.usage_none), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        providers.forEach { ProviderCard(it, now) }
        Text(stringResource(R.string.usage_footer), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun ProviderCard(p: ProviderUsage, now: Long) {
    val name = stringResource(toolName(p.tool))
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().testTag(usageCardTag(p.tool.wire)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val crit = UsageMath.critical(p)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(toolStyle(p.tool).icon, contentDescription = null, tint = toolColor(p.tool), modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, style = MaterialTheme.typography.titleMedium)
                        p.plan?.let {
                            Spacer(Modifier.width(8.dp))
                            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                                Text(it.replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp))
                            }
                        }
                    }
                    p.measuredAt?.let {
                        val ago = UsageFormat.ago(it, now) ?: stringResource(R.string.usage_ago_now)
                        Text(
                            stringResource(if (p.tool.wire == "codex") R.string.usage_measured_codex else R.string.usage_measured, ago),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (p.state == UsageState.Ok && crit != null) Ring(crit.used, levelColor(UsageMath.level(crit.used)))
            }
            when (p.state) {
                UsageState.LoginNeeded -> Text(stringResource(R.string.usage_login_needed, name),
                    style = MaterialTheme.typography.bodyMedium)
                UsageState.Unavailable -> Text(
                    if (p.message == "http_429") stringResource(R.string.usage_limited)
                    else stringResource(R.string.usage_unavailable, name),
                    style = MaterialTheme.typography.bodyMedium)
                UsageState.Ok -> ordered(p.buckets).forEachIndexed { i, b ->
                    if (i > 0) androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    BucketRow(b, now)
                }
            }
            p.message?.takeIf { p.state == UsageState.Ok }?.let {
                Text(
                    if (it == "HTTP 429 · Cache") stringResource(R.string.usage_cached) else it,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Limits that apply first; within them the fullest model group first, then 5 h before week. */
internal fun ordered(buckets: List<UsageBucket>): List<UsageBucket> {
    val groupMax = buckets.filter { !it.disabled }.groupBy { it.scope }.mapValues { (_, l) -> l.maxOf { it.used } }
    return buckets.sortedWith(
        compareBy<UsageBucket>({ it.disabled }, { -(groupMax[it.scope] ?: 0f) }, { it.scope.orEmpty() }, { it.window.ordinal }),
    )
}

/** The fullest limit as a ring with its percentage in the middle. */
@Composable
private fun Ring(used: Float, color: Color) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(60.dp)) {
            val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
            val inset = stroke.width / 2
            val arcSize = size.copy(width = size.width - stroke.width, height = size.height - stroke.width)
            drawArc(track, -90f, 360f, false, topLeft = Offset(inset, inset), size = arcSize, style = stroke)
            drawArc(color, -90f, 360f * used.coerceIn(0f, 1f), false, topLeft = Offset(inset, inset), size = arcSize, style = stroke)
        }
        Text(UsageFormat.percentText(used), style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Bold,
            maxLines = 1)
    }
}

/**
 * One limit as a Material list item: headline (the limit) with supporting text (the model it is
 * for), trailing value (how much is used), the bar, then one supporting line each for when it
 * resets and where it is heading.
 */
@Composable
private fun BucketRow(b: UsageBucket, now: Long) {
    val level = UsageMath.level(b.used)
    val color = if (b.disabled) MaterialTheme.colorScheme.onSurfaceVariant else levelColor(level)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(windowLabel(b), style = MaterialTheme.typography.titleSmall)
                b.scope?.takeIf { it != "extra" }?.let {
                    Text(stringResource(R.string.usage_scope, it), style = MaterialTheme.typography.bodySmall, color = muted)
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(
                when {
                    b.disabled -> stringResource(R.string.usage_not_applying)
                    level == UsageLevel.Exhausted -> stringResource(R.string.usage_used_up)
                    else -> stringResource(R.string.usage_used, UsageFormat.percentText(b.used))
                },
                style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.SemiBold,
            )
        }
        UsageBar(b.used, color, Modifier.fillMaxWidth(), height = 8)
        when {
            b.note == "reset" -> Text(stringResource(R.string.usage_reset_since), style = MaterialTheme.typography.bodySmall, color = muted)
            b.resetsAt != null && b.resetsAt > now -> Text(resetPhrase(b.resetsAt, now), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        if (!b.disabled) when (val f = UsageMath.forecast(b, now)) {
            is UsageForecast.FullAt -> {
                val h24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
                Text(stringResource(R.string.usage_forecast_full, UsageFormat.moment(f.at, now, h24)),
                    style = MaterialTheme.typography.bodySmall, color = levelColor(UsageLevel.Critical), fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag(USAGE_FORECAST_TAG))
            }
            UsageForecast.LastsUntilReset -> Text(stringResource(R.string.usage_forecast_ok),
                style = MaterialTheme.typography.bodySmall, color = levelColor(UsageLevel.Ok),
                modifier = Modifier.testTag(USAGE_FORECAST_TAG))
            null -> Unit
        }
        if (b.history.size >= 2) Sparkline(b, now, color)
        b.note?.takeIf { it != "reset" }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

/** The last 24 h: the used share as a line, gaps without readings left open, 80 % dashed. */
@Composable
private fun Sparkline(b: UsageBucket, now: Long, color: Color) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val warn = levelColor(UsageLevel.Warn)
    val from = now - 24 * 3600_000L
    val desc = stringResource(R.string.usage_trend_cd)
    Canvas(Modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = desc }) {
        val x = { t: Long -> ((t - from).toFloat() / (now - from)).coerceIn(0f, 1f) * size.width }
        val y = { u: Float -> size.height * (1f - u.coerceIn(0f, 1f)) }
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        drawLine(warn.copy(alpha = 0.6f), Offset(0f, y(UsageMath.WARN)), Offset(size.width, y(UsageMath.WARN)),
            strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        val pts = b.history.filter { it.time >= from }.sortedBy { it.time }
        val solid = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
        val faint = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
        // Readings close together are joined solid; across a stretch nobody was watching, dashed.
        pts.zipWithNext().forEach { (a, c) ->
            val seg = Path().apply { moveTo(x(a.time), y(a.used)); lineTo(x(c.time), y(c.used)) }
            if (c.time - a.time > GAP_MS) drawPath(seg, color.copy(alpha = 0.45f), style = faint)
            else drawPath(seg, color, style = solid)
        }
        pts.lastOrNull()?.let { drawCircle(color, 3.dp.toPx(), Offset(x(it.time), y(it.used))) }
    }
}

/** Readings further apart than this are not joined (the app was not watching). */
private const val GAP_MS = 30 * 60_000L

/** The sheet with every limit of one machine; refreshes its clock every 30 s. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun UsageSheet(providers: List<ProviderUsage>, host: String, onDismiss: () -> Unit) {
    var now by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        UsageSheetContent(providers, host, now)
    }
}
