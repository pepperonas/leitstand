package io.celox.leitstand.ui.ledger

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column as Col
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ledger.DayUse
import io.celox.leitstand.ledger.LedgerMath
import io.celox.leitstand.ledger.LedgerReport
import io.celox.leitstand.ledger.LedgerState
import io.celox.leitstand.ledger.LedgerStore
import io.celox.leitstand.ledger.LedgerSync
import io.celox.leitstand.ledger.Machine
import io.celox.leitstand.ledger.Named
import io.celox.leitstand.ledger.Period
import io.celox.leitstand.ledger.PriceBook
import io.celox.leitstand.ledger.PriceSync
import io.celox.leitstand.ledger.Prices
import io.celox.leitstand.ledger.Totals
import io.celox.leitstand.ledger.plus
import io.celox.leitstand.ui.iterm.toolName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.abs

const val LEDGER_LIST_TAG = "ledger-list"
const val LEDGER_COST_CHART_TAG = "ledger-cost-chart"
const val LEDGER_LINES_CHART_TAG = "ledger-lines-chart"
const val LEDGER_TOTAL_TAG = "ledger-total"
const val LEDGER_PERIOD_BUTTON_TAG = "ledger-period"
fun ledgerPeriodOptionTag(period: Period) = "ledger-period-${period.name}"
fun ledgerToolTag(tool: String) = "ledger-tool-$tool"
fun ledgerLinesToolTag(tool: String) = "ledger-lines-tool-$tool"
fun ledgerSectionTag(section: LedgerSection) = "ledger-section-${section.name}"

@Composable
fun LedgerScreen(store: LedgerStore, sync: LedgerSync, prices: PriceSync, hostNames: Map<Long, String>, onBack: () -> Unit) {
    val days by store.days.collectAsStateWithLifecycle(null)
    val machines by store.machines.collectAsStateWithLifecycle(emptyList())
    val states by sync.states.collectAsStateWithLifecycle()
    val book by Prices.book.collectAsStateWithLifecycle()
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(sync) {
        today = LocalDate.now()
        sync.refreshAll(60_000)
        prices.refresh()
        onPauseOrDispose {}
    }
    LedgerContent(days, machines, states.filterKeys { it in hostNames }, hostNames, today, onRefresh = { sync.refreshAll() }, onBack = onBack, book = book)
}

/** A report with the choice it answers: while the next one is worked out, the old numbers keep their own words. */
private class Shown(val report: LedgerReport?, val period: Period, val tool: String?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerContent(
    days: List<DayUse>?,
    machines: List<Machine>,
    states: Map<Long, LedgerState>,
    hostNames: Map<Long, String>,
    today: LocalDate,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    compute: CoroutineDispatcher = Dispatchers.Default,
    /** The prices in use: the report is worked out anew when they change. */
    book: PriceBook = Prices.builtIn,
    folds: LedgerFolds = rememberLedgerFolds(),
) {
    var period by rememberSaveable { mutableStateOf(Period.Month) }
    var tool by rememberSaveable { mutableStateOf<String?>(null) }
    var machine by rememberSaveable { mutableStateOf<String?>(null) }
    // Null until the records are read, then the report or nothing at all.
    val read by produceState<Shown?>(null, days, today, period, tool, machine, book) {
        val d = days ?: return@produceState
        value = Shown(withContext(compute) { LedgerMath.report(d, today, period, tool, machine) }, period, tool)
    }
    val reading = states.values.any { it is LedgerState.Reading }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ledger_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
    ) { padding ->
        PullToRefreshBox(isRefreshing = reading && days?.isNotEmpty() == true, onRefresh = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) {
            val done = read ?: return@PullToRefreshBox
            val report = done.report
            LazyColumn(
                Modifier.fillMaxSize().testTag(LEDGER_LIST_TAG),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (report != null || machine != null) item("filters") {
                    Filters(
                        period, { period = it }, report?.let { LedgerFormat.span(it.from, it.to) },
                        tool, { tool = it }, report?.tools.orEmpty(), machine, { machine = it; tool = null }, machines,
                    )
                }
                states.forEach { (id, s) -> if (s !is LedgerState.Done) item("state-$id") { HostState(hostNames[id].orEmpty(), s) } }
                if (report == null) item("empty") { Hint(stringResource(R.string.ledger_empty)) }
                else if (report.total.requests == 0L && !report.total.hasLines) item("none") { Hint(stringResource(R.string.ledger_none)) }
                else cards(report, done.period, done.tool, book.checked, folds) { tool = it }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.cards(r: LedgerReport, period: Period, tool: String?, checked: String, folds: LedgerFolds, onTool: (String?) -> Unit) {
    item("total") { TotalCard(r, period) }
    item("cost") { CostCard(r, folds) }
    if (tool == null && r.tools.size > 1) item("tools") { ToolsCard(r, folds, onTool) }
    item("lines") { LinesCard(r, folds, tool, onTool) }
    item("kinds") { KindsCard(r.total, folds) }
    if (r.models.isNotEmpty()) item("models") { RankCard(LedgerSection.Models, folds, stringResource(R.string.ledger_models), r.models, r.total) { it } }
    if (r.projects.isNotEmpty()) item("projects") {
        val none = stringResource(R.string.ledger_no_project)
        RankCard(LedgerSection.Projects, folds, stringResource(R.string.ledger_projects), r.projects, r.total) { name ->
            val number = HIDDEN_PROJECT.matchEntire(name)?.groupValues?.get(1)
            if (name == "?") none else if (number != null) stringResource(R.string.ledger_project_n, number) else name
        }
    }
    item("foot") { Footnote(r, checked) }
}

@Composable
private fun toolTitle(name: String): String = Tool.entries.firstOrNull { it.wire == name && it != Tool.Shell }?.let { stringResource(toolName(it)) } ?: name

@Composable
private fun toolTint(name: String): Color = ledgerPalette().tool(name, MaterialTheme.colorScheme.outline)

@Composable
private fun Filters(
    period: Period, onPeriod: (Period) -> Unit, span: String?, tool: String?, onTool: (String?) -> Unit, tools: List<Named>,
    machine: String?, onMachine: (String?) -> Unit, machines: List<Machine>,
) {
    Col {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PeriodDropdown(period, onPeriod)
            Spacer(Modifier.weight(1f))
            if (span != null) Text(span, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (tools.size > 1 || tool != null) {
            val names = (tools.map { it.name } + listOfNotNull(tool)).distinct()
            Chips(listOf<Pair<String?, String>>(null to stringResource(R.string.ledger_all_tools)) + names.map { it to toolTitle(it) }, tool, onTool)
        }
        if (machines.size > 1) {
            Chips(listOf<Pair<String?, String>>(null to stringResource(R.string.ledger_all_machines)) +
                machines.map { it.machine to it.label.ifBlank { stringResource(R.string.ledger_machine) } }, machine, onMachine)
        }
    }
}

@Composable
private fun PeriodDropdown(period: Period, onPeriod: (Period) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(periodName(period))
    val cd = stringResource(R.string.ledger_period_cd, label)
    Box {
        FilterChip(
            selected = true,
            onClick = { open = true },
            label = { Text(label, maxLines = 1) },
            leadingIcon = { Icon(Icons.Filled.DateRange, null, Modifier.size(18.dp)) },
            trailingIcon = { Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, Modifier.size(18.dp)) },
            modifier = Modifier.testTag(LEDGER_PERIOD_BUTTON_TAG).semantics { contentDescription = cd },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Period.entries.forEach { p ->
                val selected = p == period
                DropdownMenuItem(
                    text = { Text(stringResource(periodName(p)), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
                    trailingIcon = if (selected) { { Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) } } else null,
                    onClick = { open = false; onPeriod(p) },
                    modifier = Modifier.testTag(ledgerPeriodOptionTag(p)),
                )
            }
        }
    }
}

private fun periodName(p: Period) = when (p) {
    Period.Day -> R.string.ledger_day
    Period.Week -> R.string.ledger_week
    Period.Month -> R.string.ledger_month
    Period.Quarter -> R.string.ledger_quarter
    Period.HalfYear -> R.string.ledger_half_year
    Period.Year -> R.string.ledger_year
    Period.All -> R.string.ledger_all_time
}

@Composable
private fun <T> Chips(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, name) -> FilterChip(selected = value == chosen, onClick = { onChoose(value) }, label = { Text(name, maxLines = 1) }) }
    }
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(vertical = 24.dp, horizontal = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun HostState(name: String, s: LedgerState) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Col(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (s) {
            is LedgerState.Reading -> if (s.progress == null) Text(stringResource(R.string.ledger_reading, name), color = quiet, style = MaterialTheme.typography.bodySmall)
            else {
                Text(stringResource(R.string.ledger_counting, name, LedgerFormat.percent(s.progress / 100.0)), color = quiet, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { s.progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            LedgerState.HelperTooOld -> Text(stringResource(R.string.ledger_helper_old, name), color = quiet, style = MaterialTheme.typography.bodySmall)
            LedgerState.Failed -> Text(stringResource(R.string.ledger_failed, name), color = quiet, style = MaterialTheme.typography.bodySmall)
            is LedgerState.Done -> Unit
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.large,
    ) {
        content()
    }
}

/** A card under a title; a tap on the title folds it. */
@Composable
private fun Section(section: LedgerSection, folds: LedgerFolds, title: String, content: @Composable ColumnScope.() -> Unit) = Panel {
    val folded = section in folds.folded
    val state = stringResource(if (folded) R.string.ledger_folded else R.string.ledger_unfolded)
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = stringResource(if (folded) R.string.ledger_unfold else R.string.ledger_fold)) { folds.toggle(section) }
            .semantics { heading(); stateDescription = state }
            .testTag(ledgerSectionTag(section))
            .heightIn(min = 52.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Icon(if (folded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    AnimatedVisibility(!folded) {
        Col(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun Small(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) =
    Text(text, modifier, textAlign = align, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun TotalCard(r: LedgerReport, period: Period) = Panel {
    Col(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val t = r.total
        Col {
            Small(stringResource(R.string.ledger_cost))
            Text(LedgerFormat.money(t.cost), Modifier.testTag(LEDGER_TOTAL_TAG), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)
            val before = r.before?.cost ?: 0.0
            if (period.days != null && before > 0) {
                val change = t.cost / before - 1
                Small(
                    if (period == Period.Day) when {
                        abs(change) < 0.005 -> stringResource(R.string.ledger_same_day)
                        change > 0 -> stringResource(R.string.ledger_more_day, LedgerFormat.percent(change))
                        else -> stringResource(R.string.ledger_less_day, LedgerFormat.percent(-change))
                    } else when {
                        abs(change) < 0.005 -> stringResource(R.string.ledger_same, period.days.toInt())
                        change > 0 -> stringResource(R.string.ledger_more, LedgerFormat.percent(change), period.days.toInt())
                        else -> stringResource(R.string.ledger_less, LedgerFormat.percent(-change), period.days.toInt())
                    },
                )
            }
            Small(stringResource(R.string.ledger_cost_hint), Modifier.padding(top = 4.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(stringResource(R.string.ledger_tokens), LedgerFormat.count(t.tokens), Modifier.weight(1f))
            Tile(stringResource(R.string.ledger_requests), LedgerFormat.count(t.requests), Modifier.weight(1f))
            Tile(stringResource(R.string.ledger_lines_written), if (t.hasLines) LedgerFormat.count(t.added + t.changed) else "–", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier) = Col(modifier) {
    Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
    Small(label)
}

/** What is chosen in a chart, or the whole; always two lines high so that nothing jumps under the finger. */
@Composable
private fun Reading(title: String, parts: String) = Col(Modifier.heightIn(min = 40.dp)) {
    Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    Small(parts)
}

/** Half a line is no mark. */
private fun axisCount(v: Double) = if (v % 1 == 0.0) LedgerFormat.count(v.toLong()) else ""

private fun labels(r: LedgerReport): Triple<String, String?, String> {
    val b = r.buckets
    val long = b.size > 1 && b[b.size / 2].start.plusDays(20) < b[b.size / 2].end
    fun name(i: Int) = if (long) b[i].start.format(java.time.format.DateTimeFormatter.ofPattern("MMM yy")) else LedgerFormat.day(b[i].start)
    return Triple(name(0), if (b.size > 8 && b.size % 2 == 1) name(b.size / 2) else null, if (b.size > 1) name(b.lastIndex) else "")
}

@Composable
private fun CostCard(r: LedgerReport, folds: LedgerFolds) {
    var tokens by rememberSaveable { mutableStateOf(false) }
    var at by rememberSaveable(r.from.toString(), r.buckets.size) { mutableIntStateOf(-1) }
    val chosen = at.takeIf { it in r.buckets.indices }
    val names = LedgerMath.order(r.buckets.flatMap { it.tools.keys }.distinct())
    val tint = names.associateWith { toolTint(it) }
    val title = names.associateWith { toolTitle(it) }
    fun value(t: Totals) = if (tokens) t.tokens.toDouble() else t.cost
    fun text(t: Totals) = if (tokens) LedgerFormat.count(t.tokens) else LedgerFormat.money(t.cost)
    Section(LedgerSection.Cost, folds, stringResource(if (tokens) R.string.ledger_tokens_over_time else R.string.ledger_cost_over_time)) {
        Chips(listOf(false to stringResource(R.string.ledger_cost_short), true to stringResource(R.string.ledger_tokens)), tokens) { tokens = it }
        val single = r.buckets.size == 1
        val bucket = chosen?.let { r.buckets[it] } ?: if (single) r.buckets.firstOrNull() else null
        val headline = bucket?.let { LedgerFormat.span(it.start, it.end) + " · " + text(it.total) } ?: (LedgerFormat.span(r.from, r.to) + " · " + text(r.total))
        val parts = if (bucket == null) stringResource(R.string.ledger_tap)
        else names.filter { it in bucket.tools }.joinToString(" · ") { title.getValue(it) + " " + text(bucket.tools.getValue(it)) }.ifEmpty { stringResource(R.string.ledger_nothing_used) }
        Reading(headline, parts)
        BarChart(
            r.buckets.map { b -> Column(names.map { Segment(value(b.tools[it] ?: Totals()), tint.getValue(it)) }) },
            labels(r), { if (tokens) axisCount(it) else LedgerFormat.axisMoney(it) },
            chosen, { at = it ?: -1 }, stringResource(R.string.ledger_chart_cd, LedgerFormat.span(r.from, r.to)), "$headline. $parts",
            stringResource(R.string.ledger_previous), stringResource(R.string.ledger_next), Modifier.testTag(LEDGER_COST_CHART_TAG),
        )
        if (names.size > 1) Legend(names.map { title.getValue(it) to tint.getValue(it) })
    }
}

@Composable
private fun ToolsCard(r: LedgerReport, folds: LedgerFolds, onTool: (String?) -> Unit) = Section(LedgerSection.Tools, folds, stringResource(R.string.ledger_tools)) {
    val sum = r.tools.sumOf { it.totals.cost }
    val parts = r.tools.map { toolTitle(it.name) + " " + LedgerFormat.share(it.totals.cost, sum) }
    if (sum > 0) ShareBar(r.tools.map { Segment(it.totals.cost, toolTint(it.name)) }, parts.joinToString(", "))
    Col {
        r.tools.forEach { t ->
            val x = t.totals
            val lines = if (x.hasLines) stringResource(R.string.ledger_lines_short, LedgerFormat.count(x.added), LedgerFormat.count(x.removed)) else stringResource(R.string.ledger_lines_unknown)
            Row(
                Modifier.fillMaxWidth().clickable { onTool(t.name) }.padding(vertical = 10.dp).testTag(ledgerToolTag(t.name)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Swatch(toolTint(t.name))
                Col(Modifier.weight(1f)) {
                    Text(toolTitle(t.name), style = MaterialTheme.typography.bodyLarge)
                    Small(stringResource(R.string.ledger_tokens_n, LedgerFormat.count(x.tokens)) + " · " + lines)
                }
                Col(horizontalAlignment = Alignment.End) {
                    Text(LedgerFormat.money(x.cost), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Small(LedgerFormat.share(x.cost, sum))
                }
            }
        }
    }
}

@Composable
private fun LinesCard(r: LedgerReport, folds: LedgerFolds, tool: String?, onTool: (String?) -> Unit) = Section(LedgerSection.Lines, folds, stringResource(R.string.ledger_lines)) {
    val t = r.total
    if (!t.hasLines) {
        Small(if (tool != null) stringResource(R.string.ledger_lines_none_tool, toolTitle(tool)) else stringResource(R.string.ledger_lines_none))
        return@Section
    }
    var at by rememberSaveable(r.from.toString(), r.buckets.size) { mutableIntStateOf(-1) }
    val chosen = at.takeIf { it in r.buckets.indices }
    val p = ledgerPalette()
    val changed = MaterialTheme.colorScheme.outline
    val x = chosen?.let { r.buckets[it].total } ?: t
    val headline = chosen?.let { r.buckets[it] }?.let { LedgerFormat.span(it.start, it.end) } ?: LedgerFormat.span(r.from, r.to)
    val parts = stringResource(R.string.ledger_lines_parts, LedgerFormat.count(x.added), LedgerFormat.count(x.changed), LedgerFormat.count(x.removed))
    Reading(headline, parts)
    BarChart(
        r.buckets.map { b -> Column(listOf(Segment(b.total.added.toDouble(), p.added), Segment(b.total.changed.toDouble(), changed)), listOf(Segment(b.total.removed.toDouble(), p.removed))) },
        labels(r), ::axisCount, chosen, { at = it ?: -1 },
        stringResource(R.string.ledger_lines_cd, LedgerFormat.span(r.from, r.to)), "$headline. $parts",
        stringResource(R.string.ledger_previous), stringResource(R.string.ledger_next), Modifier.testTag(LEDGER_LINES_CHART_TAG),
    )
    Legend(listOf(stringResource(R.string.ledger_added) to p.added, stringResource(R.string.ledger_changed) to changed, stringResource(R.string.ledger_removed) to p.removed))
    if (tool == null && r.tools.isNotEmpty()) {
        val byTool = if (chosen != null) {
            val bucketTools = r.buckets[chosen].tools
            r.tools.map { it.name to (bucketTools[it.name] ?: Totals()) }
        } else {
            r.tools.map { it.name to it.totals }
        }
        val recorded = r.tools.associate { it.name to it.totals.hasLines }
        LinesByProvider(byTool, recorded, p, changed, onTool)
    }
    Small(stringResource(if (tool == null && r.tools.any { !it.totals.hasLines }) R.string.ledger_lines_hint_some else R.string.ledger_lines_hint))
}

@Composable
private fun LinesByProvider(
    rows: List<Pair<String, Totals>>,
    recorded: Map<String, Boolean>,
    palette: LedgerPalette,
    changedColor: Color,
    onTool: (String?) -> Unit,
) {
    val maxVolume = rows.maxOfOrNull { it.second.added + it.second.changed + it.second.removed }?.toDouble() ?: 0.0
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    Col(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.ledger_lines_by_provider),
                Modifier.weight(1.35f),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(stringResource(R.string.ledger_added), Modifier.weight(0.75f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = palette.added, maxLines = 1)
            Text(stringResource(R.string.ledger_changed), Modifier.weight(0.75f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(stringResource(R.string.ledger_removed), Modifier.weight(0.75f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = palette.removed, maxLines = 1)
        }
        rows.forEach { (name, totals) ->
            val label = toolTitle(name)
            val cd = if (totals.hasLines) {
                stringResource(R.string.ledger_lines_provider_cd, label, LedgerFormat.count(totals.added), LedgerFormat.count(totals.changed), LedgerFormat.count(totals.removed))
            } else {
                "$label: ${stringResource(R.string.ledger_lines_unknown)}"
            }
            Col(
                Modifier.fillMaxWidth()
                    .clickable { onTool(name) }
                    .semantics(mergeDescendants = true) { contentDescription = cd }
                    .padding(vertical = 4.dp)
                    .testTag(ledgerLinesToolTag(name)),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.weight(1.35f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Swatch(toolTint(name))
                        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (totals.hasLines) {
                        Text("+${LedgerFormat.count(totals.added)}", Modifier.weight(0.75f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = palette.added, maxLines = 1)
                        Text(LedgerFormat.count(totals.changed), Modifier.weight(0.75f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                        Text("−${LedgerFormat.count(totals.removed)}", Modifier.weight(0.75f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = palette.removed, maxLines = 1)
                    } else {
                        Small(
                            if (recorded[name] == true) "–" else stringResource(R.string.ledger_lines_not_recorded_short),
                            Modifier.weight(2.25f),
                            TextAlign.End,
                        )
                    }
                }
                if (totals.hasLines && maxVolume > 0) {
                    ScaledShareBar(
                        listOf(
                            Segment(totals.added.toDouble(), palette.added),
                            Segment(totals.changed.toDouble(), changedColor),
                            Segment(totals.removed.toDouble(), palette.removed),
                        ),
                        maxVolume,
                    )
                }
            }
        }
    }
}

@Composable
private fun KindsCard(t: Totals, folds: LedgerFolds) = Section(LedgerSection.Kinds, folds, stringResource(R.string.ledger_kinds)) {
    // Steps of one hue: parts of one thing, not four things.
    val base = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surfaceContainer
    fun step(a: Float) = androidx.compose.ui.graphics.lerp(surface, base, a)
    val rows = listOf(
        Triple(stringResource(R.string.ledger_cache_read), t.cacheRead, step(0.4f)),
        Triple(stringResource(R.string.ledger_cache_write), t.cacheWrite, step(0.6f)),
        Triple(stringResource(R.string.ledger_input), t.input, step(0.8f)),
        Triple(stringResource(R.string.ledger_output), t.output, step(1f)),
    )
    ShareBar(rows.map { Segment(it.second.toDouble(), it.third) }, rows.map { it.first + " " + LedgerFormat.share(it.second.toDouble(), t.tokens.toDouble()) }.joinToString(", "))
    rows.forEach { (name, n, color) ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Swatch(color)
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(LedgerFormat.count(n), style = MaterialTheme.typography.bodyMedium)
            Small(LedgerFormat.share(n.toDouble(), t.tokens.toDouble()), Modifier.widthIn(min = 44.dp), TextAlign.End)
        }
    }
}

@Composable
private fun RankCard(
    section: LedgerSection, folds: LedgerFolds, title: String, all: List<Named>, total: Totals, name: @Composable (String) -> String,
) = Section(section, folds, title) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    val shown = if (open || all.size <= SHOWN + 1) all else all.take(SHOWN)
    val byCost = total.cost > 0
    shown.forEach { RankRow(name(it.name), it.totals, total, byCost, it.tool?.let { t -> toolTint(t) } ?: MaterialTheme.colorScheme.primary) }
    val rest = all.drop(shown.size)
    if (rest.isNotEmpty()) RankRow(stringResource(R.string.ledger_others, rest.size), rest.map { it.totals }.reduce { a, b -> a + b }, total, byCost, MaterialTheme.colorScheme.outline)
    if (all.size > SHOWN + 1) TextButton(onClick = { open = !open }) { Text(stringResource(if (open) R.string.ledger_fewer else R.string.ledger_show_all)) }
}

/** What a backup without project names calls them. */
private val HIDDEN_PROJECT = Regex("Project (\\d{1,6})")

private const val SHOWN = 5

@Composable
private fun RankRow(name: String, t: Totals, total: Totals, byCost: Boolean, color: Color) = Col(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val unpriced = t.unpriced > 0 && t.cost == 0.0
        Text(if (unpriced) stringResource(R.string.ledger_no_price) else LedgerFormat.money(t.cost), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
    if (byCost) PartBar(t.cost, total.cost, color) else PartBar(t.tokens.toDouble(), total.tokens.toDouble(), color)
    val lines = if (t.hasLines) " · " + stringResource(R.string.ledger_lines_short, LedgerFormat.count(t.added), LedgerFormat.count(t.removed)) else ""
    Small(stringResource(R.string.ledger_tokens_n, LedgerFormat.count(t.tokens)) + lines)
}

@Composable
private fun Footnote(r: LedgerReport, checked: String) = Col(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (r.total.unpriced > 0) Small(stringResource(R.string.ledger_unpriced, LedgerFormat.count(r.total.unpriced), r.unpricedModels.joinToString(", ")))
    Small(stringResource(R.string.ledger_foot, LocalDate.parse(checked).let { LedgerFormat.span(it, it) } + " " + checked.take(4)))
}
