package io.celox.leitstand.ui.hosts

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.ssh.HostResourceSnapshot
import io.celox.leitstand.ssh.HostResources
import io.celox.leitstand.ssh.HostTelemetryState
import io.celox.leitstand.ui.connect.connectErrorText
import java.util.Locale

fun hostTelemetryToggleTag(hostId: Long) = "host-telemetry-toggle-$hostId"
fun hostTelemetryStripTag(hostId: Long) = "host-telemetry-strip-$hostId"
fun hostTelemetryDeckTag(hostId: Long) = "host-telemetry-deck-$hostId"

private val SignalCyan = Color(0xFF7FD8E8)
private val SignalAmber = Color(0xFFF2B45A)
private val SignalCoral = Color(0xFFF07178)
private val SignalMint = Color(0xFF6FD39A)

private fun metricColor(percent: Float): Color = when {
    percent >= 85f -> SignalCoral
    percent >= 65f -> SignalAmber
    else -> SignalCyan
}

/**
 * Live host telemetry section embedded at the bottom of a [HostCard]:
 * - Collapsed: a single uncluttered row of 3 micro-gauges (`CPU`, `RAM`, `Disk`) + chevron.
 * - Expanded: radial arc gauges, a live 30-sample CPU/RAM sparkline chart, load/uptime metadata,
 *   and top active processes.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HostResourcesSection(
    hostId: Long,
    hostname: String,
    state: HostTelemetryState?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state == null && !expanded) return
    Column(modifier.fillMaxWidth()) {
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        when (state) {
            null, HostTelemetryState.Loading -> Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 20.dp, vertical = 10.dp)
                    .testTag(hostTelemetryStripTag(hostId)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LoadingIndicator(Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.resources_loading),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            is HostTelemetryState.Error -> Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 20.dp, vertical = 10.dp)
                    .testTag(hostTelemetryStripTag(hostId)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val msg = state.cause?.let { connectErrorText(it, hostname).resolve() }
                    ?: stringResource(R.string.resources_unavailable)
                Text(
                    msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Filled.ExpandLess,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            is HostTelemetryState.Live -> {
                CompactTelemetryBar(
                    hostId = hostId,
                    snap = state.latest,
                    expanded = expanded,
                    onClick = onToggleExpanded,
                )
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    ExpandedTelemetryDeck(
                        hostId = hostId,
                        live = state,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactTelemetryBar(
    hostId: Long,
    snap: HostResourceSnapshot,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 9.dp)
            .testTag(hostTelemetryStripTag(hostId)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MiniMetricPill("CPU", snap.cpuPercent, Modifier.weight(1f))
        MiniMetricPill("RAM", snap.ramPercent, Modifier.weight(1f))
        MiniMetricPill(driveLabel(snap.drive), snap.diskPercent, Modifier.weight(1f))
        Icon(
            if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = stringResource(
                if (expanded) R.string.resources_collapse else R.string.resources_expand,
            ),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun MiniMetricPill(label: String, percent: Float, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(targetValue = (percent / 100f).coerceIn(0f, 1f), label = "mini-$label")
    val tint = metricColor(percent)
    val trackColor = MaterialTheme.colorScheme.surfaceContainerLowest
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                HostResources.formatPercent(percent),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = tint,
                maxLines = 1,
            )
        }
        Canvas(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp))) {
            drawRoundRect(color = trackColor, cornerRadius = CornerRadius(size.height, size.height))
            if (animated > 0f) {
                drawRoundRect(
                    color = tint,
                    size = Size(size.width * animated, size.height),
                    cornerRadius = CornerRadius(size.height, size.height),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ExpandedTelemetryDeck(
    hostId: Long,
    live: HostTelemetryState.Live,
) {
    var details by rememberSaveable(hostId) { mutableStateOf(false) }
    if (details) {
        ModalBottomSheet(
            onDismissRequest = { details = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) { ResourceDetails(live) }
    }
    val snap = live.latest
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.72f),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
            .testTag(hostTelemetryDeckTag(hostId)),
    ) {
        Column(
            Modifier.clickable(onClickLabel = stringResource(R.string.resources_more)) { details = true }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Three Radial Arc Gauges (CPU, RAM, Disk)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Top,
            ) {
                RadialGauge(
                    title = "CPU",
                    percent = snap.cpuPercent,
                    detail = stringResource(R.string.resources_cores, snap.cores),
                    modifier = Modifier.weight(1f),
                )
                RadialGauge(
                    title = "RAM",
                    percent = snap.ramPercent,
                    detail = HostResources.formatBytes(snap.ramUsedBytes),
                    modifier = Modifier.weight(1f),
                )
                RadialGauge(
                    title = driveLabel(snap.drive),
                    percent = snap.diskPercent,
                    detail = HostResources.formatBytes(snap.diskUsedBytes),
                    modifier = Modifier.weight(1f),
                )
            }

            // 2. Live CPU & RAM Sparkline Chart
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.resources_live_chart),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        LegendDot(color = metricColor(snap.cpuPercent), label = "CPU")
                        LegendDot(color = SignalMint, label = "RAM")
                    }
                }
                TelemetrySparkline(
                    cpuHistory = live.cpuHistory,
                    ramHistory = live.ramHistory,
                    cpuColor = metricColor(snap.cpuPercent),
                    modifier = Modifier.fillMaxWidth().height(72.dp),
                )
            }

            // 3. System metadata chips (OS/arch, Load Avg, Uptime)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MetaChip(snap.osLabel)
                snap.loadAvg?.let { (l1, l5, l15) ->
                    MetaChip(
                        stringResource(
                            R.string.resources_load,
                            String.format(Locale.US, "%.2f · %.2f · %.2f", l1, l5, l15),
                        ),
                    )
                }
                snap.uptimeSeconds?.let { sec ->
                    MetaChip(stringResource(R.string.resources_uptime, HostResources.formatUptime(sec)))
                }
            }

            // 4. Top CPU processes
            if (snap.topProcesses.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        stringResource(R.string.resources_top_processes),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    snap.topProcesses.take(3).forEach { proc ->
                        ProcessBarRow(proc.name, proc.cpuPercent)
                    }
                }
            }
            Text(
                stringResource(R.string.resources_more) + "  →",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun ResourceDetails(live: HostTelemetryState.Live) {
    val snap = live.latest
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.resources_more), style = MaterialTheme.typography.headlineSmall)
        Text(snap.osLabel + " · " + stringResource(R.string.resources_cores, snap.cores),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            LegendDot(SignalCyan, "CPU " + HostResources.formatPercent(snap.cpuPercent))
            LegendDot(SignalMint, "RAM " + HostResources.formatPercent(snap.ramPercent))
        }
        TelemetrySparkline(live.cpuHistory, live.ramHistory, SignalCyan, Modifier.fillMaxWidth().height(104.dp))
        Text(stringResource(R.string.resources_window, live.cpuHistory.size), style = MaterialTheme.typography.labelMedium)
        listOf("CPU" to live.cpuHistory, "RAM" to live.ramHistory).forEach { (label, samples) ->
            if (samples.isNotEmpty()) DetailLine(label, "Ø " + HostResources.formatPercent(samples.average().toFloat()) +
                "    Max " + HostResources.formatPercent(samples.max()))
        }
        snap.loadAvg?.let { (a, b, c) ->
            DetailLine(stringResource(R.string.resources_load, "1 / 5 / 15 min"),
                String.format(Locale.US, "%.2f · %.2f · %.2f", a, b, c))
        }
        HorizontalDivider()
        Text(stringResource(R.string.resources_capacity), style = MaterialTheme.typography.titleMedium)
        Capacity("RAM", snap.ramUsedBytes, snap.ramTotalBytes)
        snap.swap?.let { Capacity("Swap", it.used, it.total) }
        Capacity(driveLabel(snap.drive), snap.diskUsedBytes, snap.diskTotalBytes)
        if (snap.traffic.isNotEmpty()) {
            HorizontalDivider()
            Text(stringResource(R.string.resources_network), style = MaterialTheme.typography.titleMedium)
            if (live.bytesPerSecond.isEmpty()) Text(stringResource(R.string.resources_loading))
            live.bytesPerSecond.toSortedMap().forEach { (name, rate) ->
                DetailLine(name, "↓ " + HostResources.formatRate(rate.received) + "    ↑ " + HostResources.formatRate(rate.sent))
            }
        }
        HorizontalDivider()
        snap.processCount?.let { DetailLine(stringResource(R.string.resources_process_count), it.toString()) }
        if (snap.topProcesses.isNotEmpty()) {
            Text(stringResource(R.string.resources_top_processes) + " · CPU", style = MaterialTheme.typography.titleMedium)
            snap.topProcesses.forEach { ProcessBarRow(it.name, it.cpuPercent) }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun Capacity(label: String, used: Long, total: Long) {
    if (total <= 0L) return
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        DetailLine(label, HostResources.formatBytes(used) + " / " + HostResources.formatBytes(total))
        val fraction = (used.toFloat() / total).coerceIn(0f, 1f)
        androidx.compose.material3.LinearProgressIndicator(
            progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = metricColor(fraction * 100),
        )
        Text(stringResource(R.string.resources_remaining, HostResources.formatBytes(total - used)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailLine(label: String, value: String) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun RadialGauge(
    title: String,
    percent: Float,
    detail: String,
    modifier: Modifier = Modifier,
) {
    val animated by animateFloatAsState(targetValue = (percent / 100f).coerceIn(0f, 1f), label = "arc-$title")
    val arcColor = metricColor(percent)
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(5.dp)) {
                val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = trackColor,
                    startAngle = 140f,
                    sweepAngle = 260f,
                    useCenter = false,
                    style = stroke,
                )
                if (animated > 0f) {
                    drawArc(
                        color = arcColor,
                        startAngle = 140f,
                        sweepAngle = 260f * animated,
                        useCenter = false,
                        style = stroke,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    HostResources.formatPercent(percent),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            detail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TelemetrySparkline(
    cpuHistory: List<Float>,
    ramHistory: List<Float>,
    cpuColor: Color,
    modifier: Modifier = Modifier,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLow
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 8.dp)) {
            val w = size.width
            val h = size.height
            // 25%, 50%, 75% reference grid lines
            for (step in listOf(0.25f, 0.5f, 0.75f)) {
                val y = h * (1f - step)
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
            }

            val slots = maxOf(HostResources.HISTORY_POINTS - 1, 1)
            fun xFor(index: Int, count: Int): Float {
                val offsetSlots = HostResources.HISTORY_POINTS - count + index
                return (offsetSlots.toFloat() / slots.toFloat()).coerceIn(0f, 1f) * w
            }
            fun yFor(pct: Float): Float = h * (1f - (pct / 100f).coerceIn(0f, 1f))

            // Secondary dashed RAM curve
            if (ramHistory.isNotEmpty()) {
                val ramPoints = if (ramHistory.size == 1) listOf(ramHistory[0], ramHistory[0]) else ramHistory
                val path = Path()
                ramPoints.forEachIndexed { idx, v ->
                    val x = if (ramHistory.size == 1) (if (idx == 0) 0f else w) else xFor(idx, ramPoints.size)
                    val y = yFor(v)
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = SignalMint.copy(alpha = 0.75f),
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                    ),
                )
            }

            // Primary filled CPU area + stroke + live endpoint beacon
            if (cpuHistory.isNotEmpty()) {
                val pts = if (cpuHistory.size == 1) {
                    listOf(Offset(w * 0.85f, yFor(cpuHistory[0])), Offset(w, yFor(cpuHistory[0])))
                } else {
                    cpuHistory.mapIndexed { idx, v -> Offset(xFor(idx, cpuHistory.size), yFor(v)) }
                }
                val linePath = Path().apply {
                    pts.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
                }
                val areaPath = Path().apply {
                    addPath(linePath)
                    lineTo(pts.last().x, h)
                    lineTo(pts.first().x, h)
                    close()
                }
                drawPath(
                    path = areaPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(cpuColor.copy(alpha = 0.34f), cpuColor.copy(alpha = 0.02f)),
                        startY = 0f,
                        endY = h,
                    ),
                )
                drawPath(
                    path = linePath,
                    color = cpuColor,
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                val last = pts.last()
                drawCircle(color = cpuColor.copy(alpha = 0.30f), radius = 6.dp.toPx(), center = last)
                drawCircle(color = cpuColor, radius = 3.dp.toPx(), center = last)
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.size(7.dp)) { drawCircle(color) }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MetaChip(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ProcessBarRow(name: String, cpuPercent: Float) {
    val tint = metricColor(cpuPercent)
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val fill = (cpuPercent / 100f).coerceIn(0.02f, 1f)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            name,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Canvas(Modifier.width(72.dp).height(5.dp).clip(RoundedCornerShape(99.dp))) {
            drawRoundRect(track, cornerRadius = CornerRadius(size.height, size.height))
            drawRoundRect(
                tint,
                size = Size(size.width * fill, size.height),
                cornerRadius = CornerRadius(size.height, size.height),
            )
        }
        Text(
            String.format(Locale.US, "%4.1f%%", cpuPercent),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = tint,
        )
    }
}

/** „SSD“ or „HDD“ when the probe could tell, otherwise the generic word. */
@Composable
internal fun driveLabel(drive: io.celox.leitstand.ssh.DriveKind): String = when (drive) {
    io.celox.leitstand.ssh.DriveKind.Ssd -> "SSD"
    io.celox.leitstand.ssh.DriveKind.Hdd -> "HDD"
    io.celox.leitstand.ssh.DriveKind.Unknown -> stringResource(R.string.resources_disk_short)
}
