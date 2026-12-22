package io.celox.leitstand.ui.usage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import io.celox.leitstand.usage.Availability
import io.celox.leitstand.usage.isGoogleQuotaScope
import io.celox.leitstand.usage.recommend
import io.celox.leitstand.usage.QuotaOption
import io.celox.leitstand.usage.SessionQuota
import io.celox.leitstand.usage.sessionQuota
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
import androidx.compose.material3.contentColorFor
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.Tool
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
private fun resetCountdown(at: Long, now: Long, blocked: Boolean): String {
    val h24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
    val left = at - now
    if (left <= 0) return stringResource(R.string.quota_pending)
    val remaining = if (left < 60_000L) stringResource(R.string.quota_under_minute)
        else UsageFormat.duration(left, short = true)
    return stringResource(if (blocked) R.string.quota_again else R.string.quota_next, remaining, UsageFormat.moment(at, now, h24))
}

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

@Composable
private fun status(a: Availability): String? = when {
    a.provider.state == UsageState.LoginNeeded -> stringResource(R.string.usage_login_short)
    a.provider.state == UsageState.Unavailable -> stringResource(R.string.usage_unavailable_short)
    a.sessionQuota() == SessionQuota.LastEmpty -> stringResource(R.string.last_empty)
    a.best == null -> stringResource(R.string.usage_not_applying)
    // An old reading still shows its bars (with its time): see [stripUsed].
    else -> null
}

/**
 * What a bar shows. A window whose reset has passed is free again, whatever the last reading said;
 * otherwise the last reading stands (Codex reports only while it is used, and unused means unspent).
 */
internal fun stripUsed(b: UsageBucket, now: Long): Float =
    if (b.note == "reset" || (b.resetsAt ?: Long.MAX_VALUE) <= now) 0f else b.used

@Composable
internal fun quotaClock(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

private fun alignedDots(label: String) = buildAnnotatedString {
    append(label)
    label.forEachIndexed { index, c ->
        if (c == '·') addStyle(SpanStyle(baselineShift = BaselineShift(-0.08f)), index, index + 1)
    }
}

@Composable
fun UsageStrip(providers: List<ProviderUsage>, onOpen: () -> Unit, modifier: Modifier = Modifier, now: Long = quotaClock()) {
    if (providers.isEmpty()) return
    val entries = remember(providers, now) {
        providers.map { Availability(it, now) }.sortedBy { it.overviewRank }
    }
    Column(
        modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.usage_open), onClick = onOpen)
            .testTag(USAGE_STRIP_TAG).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.quota_strip), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary)
        entries.forEach { a -> androidx.compose.runtime.key(a.provider.tool, a.overviewGroup?.scope) {
            val p = a.provider
            val note = status(a)
            val quota = a.sessionQuota()
            val primaryGroup = a.overviewGroup
            // For Antigravity, if Google's own Gemini quota still has capacity (even if a 3rd-party
            // bucket is empty), keep showing the Google quota bars in the overview strip.
            val googleStillAvailable = p.tool == Tool.Agy && primaryGroup != null &&
                isGoogleQuotaScope(primaryGroup.scope) && primaryGroup.narrowest.used < UsageMath.FULL
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(toolStyle(p.tool).icon, stringResource(toolName(p.tool)), tint = toolColor(p.tool), modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(10.dp))
                if (p.subscriptionWarning) {
                    Text(alignedDots(stringResource(toolName(p.tool)) + " · " + stringResource(R.string.subscription_short)),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                } else if (!googleStillAvailable && (quota is SessionQuota.Partial || quota is SessionQuota.Empty)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(stringResource(toolName(p.tool)), style = MaterialTheme.typography.labelMedium)
                        val models = a.groups.filter { it.scope != null }.ifEmpty { a.groups }
                        models.filter { it.narrowest.used >= UsageMath.FULL }
                            .sortedByDescending { p.tool == Tool.Agy && isGoogleQuotaScope(it.scope) }
                            .forEach { group ->
                                val blocked = group.scope?.let { stringResource(R.string.session_partial, it) }
                                    ?: stringResource(R.string.session_empty)
                                Text(alignedDots(blocked), color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                                group.readyAt?.let { at ->
                                    Text(alignedDots(resetCountdown(at, now, blocked = true)),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        if (quota is SessionQuota.Partial) a.best?.let { available ->
                            Text(alignedDots(available.scope.orEmpty() + " · " + stringResource(R.string.quota_free,
                                UsageFormat.remaining(available.narrowest.used))), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else if (note != null) {
                    Text(alignedDots(stringResource(toolName(p.tool)) + " · " + note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val group = primaryGroup ?: return@Row
                    Column(Modifier.weight(1f)) {
                        group.scope?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val windows = listOf(UsageWindow.FiveHours, UsageWindow.Week)
                            val shown = if (group.narrowest.window in windows) windows else listOf(group.narrowest.window)
                            shown.forEach { window ->
                                val b = group.window(window)
                                val label = when (window) {
                                    UsageWindow.FiveHours -> stringResource(R.string.usage_window_5h_short)
                                    UsageWindow.Week -> stringResource(R.string.usage_window_week_short)
                                    else -> windowLabel(group.narrowest)
                                }
                                val used = b?.let { stripUsed(it, now) }
                                val spoken = if (b == null || used == null) "$label –" else windowLabel(b) + " " + stringResource(R.string.quota_free, UsageFormat.remaining(used))
                                Row(Modifier.weight(1f).heightIn(min = 24.dp).clearAndSetSemantics { contentDescription = spoken },
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(label, style = MaterialTheme.typography.labelSmall)
                                    if (b == null || used == null) Text("–") else {
                                        val tint = levelColor(UsageMath.level(used))
                                        UsageBar(1f - used, tint, Modifier.weight(1f).testTag(usageBarTag(p.tool.wire, window)))
                                        Text(UsageFormat.remaining(used), style = MaterialTheme.typography.labelMedium, color = tint)
                                    }
                                }
                            }
                        }
                        // An old reading says how old it is instead of hiding its numbers.
                        if (a.stale) p.measuredAt?.let { at ->
                            val h24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
                            Text(stringResource(R.string.quota_as_of, UsageFormat.moment(at, now, h24)),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        } }
    }
}

@Composable
private fun optionName(option: QuotaOption): String {
    val name = stringResource(toolName(option.tool))
    return option.group.scope?.let { "$name · $it" } ?: name
}

@Composable
fun UsageSheetContent(providers: List<ProviderUsage>, host: String, now: Long, modifier: Modifier = Modifier) {
    val entries = Availability.sorted(providers, now)
    var help by rememberSaveable { mutableStateOf(false) }
    val backdropEnabled = rememberBackdropEnabled()
    val sheetBlobs = remember(providers, now, backdropEnabled) {
        if (backdropEnabled) UsageBackdrop.fromProviders(providers, now) else emptyList()
    }
    val sheetBase = MaterialTheme.colorScheme.surfaceContainerLow
    val dark = sheetBase.luminance() < 0.5f
    val motion = rememberBackdropMotion()
    Box(
        modifier
            .fillMaxWidth()
            .then(
                if (sheetBlobs.isNotEmpty()) Modifier.usageBackdrop(sheetBlobs, sheetBase, dark = dark, animate = motion)
                else Modifier,
            ),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)
                .navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.usage_title, host), style = MaterialTheme.typography.titleLarge)
            if (entries.isEmpty()) {
                Text(stringResource(R.string.usage_none))
                return@Column
            }
            val winner = entries.firstOrNull { !it.provider.subscriptionWarning && it.rank < 1f }
            if (winner != null) {
                val group = winner.best!!
                val b = group.narrowest
                val providerName = stringResource(toolName(winner.provider.tool))
                val primaryBase = MaterialTheme.colorScheme.primaryContainer
                Surface(
                    color = if (sheetBlobs.isNotEmpty()) primaryBase.copy(alpha = 0.88f) else primaryBase,
                    contentColor = contentColorFor(primaryBase),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(when {
                            winner.rank >= UsageMath.WARN -> R.string.quota_low
                            entries.count { it.comparable && !it.provider.subscriptionWarning } == 1 -> R.string.quota_current
                            else -> R.string.quota_best
                        }),
                            style = MaterialTheme.typography.labelMedium)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(group.scope ?: providerName, style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold)
                                if (group.scope != null) Text(providerName, style = MaterialTheme.typography.bodySmall)
                            }
                            Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(max = 132.dp)) {
                                Text(stringResource(R.string.quota_free, UsageFormat.remaining(b.used)), style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold)
                                Text(windowLabel(b), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            } else {
                val allOut = entries.all {
                    it.rank == 1f || (!it.cached && (it.sessionQuota() as? SessionQuota.Empty)?.readyAt != null)
                }
                Text(stringResource(if (allOut) R.string.quota_none else R.string.quota_unknown),
                    style = MaterialTheme.typography.titleMedium)
            }
            val advice = remember(entries) { recommend(entries) }
            if (advice != null && entries.size > 1) {
                val pick = advice.pick
                val other = advice.alternative
                val colors = MaterialTheme.colorScheme
                Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerHigh.copy(alpha = .92f)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp).testTag("quota-advice"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(if (other == null) R.string.advice_only else R.string.advice_prefer,
                            optionName(pick)), style = MaterialTheme.typography.titleSmall, color = colors.primary)
                        val h24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
                        val reason = when {
                            pick.firstShortfall != null -> stringResource(R.string.advice_risk,
                                UsageFormat.moment(pick.firstShortfall, now, h24))
                            pick.group.narrowest.used >= UsageMath.WARN -> stringResource(R.string.advice_low)
                            other != null && other.free <= .200001f -> stringResource(R.string.advice_tight,
                                optionName(other), UsageFormat.remaining(other.group.narrowest.used))
                            other?.firstShortfall != null -> stringResource(R.string.advice_other_risk,
                                optionName(other), UsageFormat.moment(other.firstShortfall, now, h24))
                            pick.weekCovered -> stringResource(R.string.advice_safe)
                            else -> stringResource(R.string.advice_snapshot)
                        }
                        Text(stringResource(R.string.advice_detail, UsageFormat.remaining(pick.group.narrowest.used),
                            windowLabel(pick.group.narrowest), reason), style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant)
                    }
                }
            }
            androidx.compose.material3.TextButton(onClick = { help = !help }) {
                Text(stringResource(if (help) R.string.quota_hide else R.string.quota_guide))
            }
            if (help) {
                Text(stringResource(R.string.quota_explain), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.usage_footer), style = MaterialTheme.typography.bodySmall)
            }
            entries.forEach { a -> androidx.compose.runtime.key(a.provider.tool) { ProviderCard(a, dark, sheetBlobs.isNotEmpty()) } }
        }
    }
}

@Composable
private fun ProviderCard(a: Availability, dark: Boolean, translucent: Boolean) {
    val p = a.provider
    val now = a.now
    val name = stringResource(toolName(p.tool))
    var expanded by rememberSaveable(p.tool) { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val cardBlobs = remember(p, now) { UsageBackdrop.fromProviders(listOf(p), now) }
    val baseContainer = if (translucent) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHigh
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (translucent) baseContainer.copy(alpha = 0.88f) else baseContainer,
            contentColor = contentColorFor(baseContainer),
        ),
        border = UsageBackdrop.cardBorder(cardBlobs, dark),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().testTag(usageCardTag(p.tool.wire)),
    ) {
        val toggle = if (p.state == UsageState.Ok) Modifier.clickable { expanded = !expanded } else Modifier
        Column(toggle.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(toolStyle(p.tool).icon, null, tint = toolColor(p.tool), modifier = Modifier.size(26.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    p.measuredAt?.let {
                        val ago = UsageFormat.ago(it, now) ?: stringResource(R.string.usage_ago_now)
                        Text(stringResource(if (p.state == UsageState.Unavailable || a.cached) R.string.usage_last_success else if (p.tool.wire == "codex") R.string.usage_measured_codex else R.string.usage_measured, ago),
                            style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                }
                p.plan?.let { Text(it.replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.labelMedium, color = muted) }
                if (p.state == UsageState.Ok) Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    stringResource(if (expanded) R.string.quota_close else R.string.quota_open))
            }
            if (p.subscriptionWarning) {
                Text(stringResource(R.string.subscription_session), color = MaterialTheme.colorScheme.error)
                val handler = androidx.compose.ui.platform.LocalUriHandler.current
                val context = androidx.compose.ui.platform.LocalContext.current
                androidx.compose.material3.TextButton(onClick = {
                    runCatching { handler.openUri("https://claude.ai/settings/billing") }.onFailure {
                        android.widget.Toast.makeText(context, R.string.open_link_failed, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(R.string.claude_billing)) }
            } else when (p.state) {
                UsageState.LoginNeeded -> Text(stringResource(R.string.usage_login_needed, name))
                UsageState.Unavailable -> Text(when {
                    p.message != "http_429" -> stringResource(R.string.usage_unavailable, name)
                    p.retryAt != null && p.retryAt > now -> stringResource(R.string.usage_limited_until, retryClock(p.retryAt, now))
                    else -> stringResource(R.string.usage_limited)
                })
                UsageState.Ok -> {
                    // The sheet names an old reading as such; the host card shows its bars with the time instead.
                    val quota = a.sessionQuota()
                    val line = when {
                        a.cached && p.retryAt != null && p.retryAt > now -> stringResource(R.string.usage_cached_until, retryClock(p.retryAt, now))
                        a.cached -> stringResource(R.string.usage_cached)
                        else -> status(a) ?: when {
                            quota is SessionQuota.Empty && quota.readyAt != null -> null
                            a.stale -> stringResource(R.string.quota_old)
                            !a.comparable -> stringResource(R.string.quota_pending)
                            else -> null
                        }
                    }
                    line?.let { Text(it, color = muted, style = MaterialTheme.typography.labelMedium) }
                    // What Codex itself said last (limit reached, plan ended): its own words, not a guess.
                    if (p.tool == Tool.Codex && !a.cached) p.message?.let { CodexNotice(it) }
                    if (!expanded) {
                        val orderedGroups = a.groups.sortedWith(
                            compareByDescending<io.celox.leitstand.usage.QuotaGroup> {
                                p.tool == Tool.Agy && isGoogleQuotaScope(it.scope)
                            }.thenByDescending { it.narrowest.used },
                        )
                        orderedGroups.forEach { group ->
                            if (group.scope != null || a.groups.size > 1) Text(group.scope ?: stringResource(R.string.quota_shared),
                                style = MaterialTheme.typography.labelMedium, color = muted)
                            val own = group.limits.filter { it.scope == group.scope }
                            own.sortedBy { it.window.ordinal }.forEach { b ->
                                val validMeasured = p.measuredAt != null && p.measuredAt <= now + 60_000L
                                val confirmedEmpty = !a.cached && validMeasured && b.used >= UsageMath.FULL && (b.resetsAt ?: 0L) > now
                                val tint = if (a.comparable || confirmedEmpty) levelColor(UsageMath.level(b.used)) else muted
                                val value = when {
                                    b.note == "reset" || (b.resetsAt ?: Long.MAX_VALUE) <= now -> stringResource(R.string.quota_pending)
                                    b.used >= 1f -> stringResource(R.string.quota_empty)
                                    else -> stringResource(R.string.quota_free, UsageFormat.remaining(b.used))
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text(windowLabel(b), Modifier.weight(1.3f), style = MaterialTheme.typography.bodySmall)
                                        if (a.comparable) UsageBar(1f - b.used, tint, Modifier.weight(1f))
                                        Text(value, style = MaterialTheme.typography.labelLarge, color = tint)
                                    }
                                    if (b.resetsAt != null && b.resetsAt > now && (a.comparable || confirmedEmpty)) {
                                        val countdownTint = if (b.used >= UsageMath.WARN) levelColor(UsageMath.level(b.used)) else muted
                                        Text(alignedDots(resetCountdown(b.resetsAt, now, b.used >= UsageMath.FULL)),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = countdownTint)
                                    }
                                }
                            }
                        }
                    } else {
                        if (p.buckets.none { it.window == UsageWindow.Week && !it.disabled && it.scope != "extra" }) {
                            Text(stringResource(R.string.week_missing), style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                        ordered(p.buckets, p.tool).forEach { b ->
                            androidx.compose.material3.HorizontalDivider()
                            BucketRow(b, now, a.comparable)
                        }
                        if (!a.cached && p.tool != Tool.Codex) p.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodexNotice(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    val handler = androidx.compose.ui.platform.LocalUriHandler.current
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.TextButton(onClick = {
        runCatching { handler.openUri("https://chatgpt.com/settings/usage") }.onFailure {
            android.widget.Toast.makeText(context, R.string.open_link_failed, android.widget.Toast.LENGTH_SHORT).show()
        }
    }) { Text(stringResource(R.string.codex_usage_open)) }
}

/** Limits that apply first; for Antigravity Google/Gemini quotas first, then fullest model group, then 5 h before week. */
internal fun ordered(buckets: List<UsageBucket>, tool: Tool? = null): List<UsageBucket> {
    val groupMax = buckets.filter { !it.disabled }.groupBy { it.scope }.mapValues { (_, l) -> l.maxOf { it.used } }
    return buckets.sortedWith(
        compareBy<UsageBucket>(
            { it.disabled },
            { !(tool == Tool.Agy && isGoogleQuotaScope(it.scope)) },
            { -(groupMax[it.scope] ?: 0f) },
            { it.scope.orEmpty() },
            { it.window.ordinal },
        ),
    )
}

@Composable
private fun BucketRow(b: UsageBucket, now: Long, current: Boolean) {
    val level = UsageMath.level(b.used)
    val color = if (!current || b.disabled) MaterialTheme.colorScheme.onSurfaceVariant else levelColor(level)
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
                    b.note == "reset" || (b.resetsAt ?: Long.MAX_VALUE) <= now -> stringResource(R.string.quota_pending)
                    level == UsageLevel.Exhausted -> stringResource(R.string.usage_used_up)
                    else -> stringResource(R.string.quota_free, UsageFormat.remaining(b.used))
                },
                style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.SemiBold,
            )
        }
        if (!b.disabled && current) UsageBar(1f - b.used, color, Modifier.fillMaxWidth(), height = 8)
        when {
            b.note == "reset" -> Text(stringResource(R.string.usage_reset_since), style = MaterialTheme.typography.bodySmall, color = muted)
            b.resetsAt != null && b.resetsAt > now -> Text(resetPhrase(b.resetsAt, now), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        if (current && !b.disabled && b.scope != "extra") when (val f = UsageMath.forecast(b, now)) {
            is UsageForecast.FullAt -> {
                val h24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
                Text(stringResource(R.string.usage_forecast_full, UsageFormat.moment(f.at, now, h24)),
                    style = MaterialTheme.typography.bodySmall, color = levelColor(UsageLevel.Critical), fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag(USAGE_FORECAST_TAG))
            }
            UsageForecast.LastsUntilReset -> Text(stringResource(R.string.usage_forecast_ok),
                style = MaterialTheme.typography.bodySmall, color = levelColor(UsageLevel.Ok),
                modifier = Modifier.testTag(USAGE_FORECAST_TAG))
            null -> if (b.window == UsageWindow.Week && b.used < UsageMath.FULL) {
                Text(stringResource(if (b.resetsAt == null) R.string.week_no_reset else R.string.week_insufficient),
                    style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
        if (current && !b.disabled && b.history.count { it.time in (now - 86_400_000L)..now } >= 3) {
            Text(stringResource(R.string.usage_trend_cd), style = MaterialTheme.typography.labelSmall, color = muted)
            Sparkline(b, now, color)
        }
        b.note?.takeIf { it != "reset" }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

/** The last 24 h: remaining share with a dashed 20 % threshold. */
@Composable
private fun Sparkline(b: UsageBucket, now: Long, color: Color) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val warn = levelColor(UsageLevel.Warn)
    val from = now - 24 * 3600_000L
    val desc = stringResource(R.string.usage_trend_cd)
    Canvas(Modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = desc }) {
        val x = { t: Long -> ((t - from).toFloat() / (now - from)).coerceIn(0f, 1f) * size.width }
        val y = { u: Float -> size.height * u.coerceIn(0f, 1f) }
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        drawLine(warn.copy(alpha = 0.6f), Offset(0f, y(UsageMath.WARN)), Offset(size.width, y(UsageMath.WARN)),
            strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        val pts = b.history.filter { it.time in from..now }.sortedBy { it.time }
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
    val now = quotaClock()
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        UsageSheetContent(providers, host, now)
    }
}

/** The time of the next allowed reading, as the phone shows times ("14:30" or "Sat, 14:30"). */
@Composable
private fun retryClock(at: Long, now: Long): String {
    val h24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
    return UsageFormat.moment(at, now, h24)
}
