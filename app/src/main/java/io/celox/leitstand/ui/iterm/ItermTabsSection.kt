package io.celox.leitstand.ui.iterm

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.NoKeyException
import io.celox.leitstand.iterm.Backend
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.usage.Availability
import io.celox.leitstand.usage.SessionQuota
import io.celox.leitstand.usage.UsageLevel
import io.celox.leitstand.usage.sessionQuota
import io.celox.leitstand.usage.UsageMath
import io.celox.leitstand.ui.usage.UsageFormat
import io.celox.leitstand.ui.usage.levelColor
import io.celox.leitstand.ui.usage.quotaClock
import io.celox.leitstand.iterm.UnavailableReason
import io.celox.leitstand.ui.UiText
import io.celox.leitstand.ui.connect.connectErrorText

fun itermTabTag(id: String) = "iterm-tab-$id"
fun itermMoveUpTag(id: String) = "iterm-move-up-$id"
fun itermMoveDownTag(id: String) = "iterm-move-down-$id"
const val ITERM_MOVE_MODE_TAG = "iterm-move-mode"
const val ITERM_COLLAPSE_TAG = "iterm-collapse"

/** The helper's message when tmux is missing (leitstand_iterm/tmux_backend.py). */
internal const val TMUX_MISSING = "tmux is not installed"
const val ITERM_MESSAGE_TAG = "iterm-message"

fun backendTitle(backend: Backend): Int = when (backend) {
    Backend.Iterm2 -> R.string.iterm_section_title
    Backend.Tmux -> R.string.iterm_section_title_tmux
}

/** On Linux an agent in an ordinary terminal window cannot be shown: say what to do. */
fun noTabsText(backend: Backend): Int = when (backend) {
    Backend.Iterm2 -> R.string.iterm_no_tabs
    Backend.Tmux -> R.string.iterm_no_tabs_tmux
}

/** Readable text for a bridge that ended; [host] names the machine in connect errors. */
fun unavailableText(state: BridgeState.Unavailable, host: String): UiText = if (state.busy) UiText(R.string.iterm_busy) else when (state.reason) {
    UnavailableReason.NotInstalled -> UiText(R.string.iterm_not_installed, INSTALL_COMMAND)
    UnavailableReason.WindowsNotSetUp -> UiText(R.string.iterm_windows_not_set_up, WINDOWS_INSTALL_COMMAND)
    UnavailableReason.ItermNotRunning -> when (val m = state.message) {
        null -> UiText(R.string.iterm_not_running, INSTALL_COMMAND)
        // A Linux helper without tmux says so in its own words.
        TMUX_MISSING -> UiText(R.string.iterm_tmux_missing)
        else -> UiText(R.string.iterm_not_running_reason, INSTALL_COMMAND, m)
    }
    UnavailableReason.Unreachable -> UiText(R.string.iterm_unreachable)
    UnavailableReason.Failed -> when (val c = state.cause) {
        null -> UiText(R.string.iterm_failed)
        is NoKeyException -> UiText(R.string.error_no_key)
        else -> connectErrorText(c, host)
    }
}

/** Installs or updates the helper on a Mac or on Linux: `mac/install.sh`, published with every release. */
const val INSTALL_COMMAND = "curl -fsSL https://github.com/pepperonas/leitstand/releases/latest/download/install.sh | sh"

/** Sets up a Windows computer (WSL, Windows' SSH server, the helper): `mac/install.ps1`, published with every release. */
const val WINDOWS_INSTALL_COMMAND = "irm https://github.com/pepperonas/leitstand/releases/latest/download/install.ps1 | iex"
const val ITERM_COPY_INSTALL_TAG = "iterm-copy-install"

internal fun copyInstallCommand(context: Context, command: String = INSTALL_COMMAND) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Leitstand", command))
    if (Build.VERSION.SDK_INT < 33) {
        Toast.makeText(context, R.string.iterm_command_copied, Toast.LENGTH_SHORT).show()
    }
}

fun toolName(tool: Tool): Int = when (tool) {
    Tool.Claude -> R.string.iterm_tool_claude
    Tool.Codex -> R.string.iterm_tool_codex
    Tool.Agy -> R.string.iterm_tool_agy
    Tool.Shell -> R.string.iterm_tool_shell
}

/**
 * The „iTerm2“ group under a host card: the tabs in iTerm2's order with tool, title, folder and
 * status, or why there are none. [state] null = the bridge is about to be opened.
 */
@Composable
fun ItermTabsSection(
    state: BridgeState?,
    host: String,
    onOpenTab: (ItermTab) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    /** „Agent starten“ (shown while the bridge is ready); null hides the button. */
    onStartAgent: (() -> Unit)? = null,
    /** Long press „Umbenennen“; null (the helper lacks cap `rename`) hides it. */
    onRenameTab: ((ItermTab, String) -> Unit)? = null,
    /** Long press „Schließen“ (after a confirmation); null (no cap `close`) hides it. */
    onCloseTab: ((ItermTab) -> Unit)? = null,
    /** Long press „Farbe“; null (no cap `color`) hides it. */
    onColorTab: ((ItermTab, Int?) -> Unit)? = null,
    onKeepTab: ((ItermTab, Boolean) -> Unit)? = null,
    /** Names the section: „iTerm2“ or „tmux“. */
    backend: Backend = Backend.Iterm2,
    /** Folded to its header line (the waiting count stays visible). */
    collapsed: Boolean = false,
    /** Fold or unfold; null hides the button. */
    onToggleCollapsed: (() -> Unit)? = null,
    /** Moves a tab in iTerm2 itself (cap `move`); null hides the reorder toggle. */
    onMoveTab: ((TabMoveStep) -> Unit)? = null,
    usage: List<ProviderUsage>? = null,
) {
    val quotas = sessionQuotas(usage)
    var moving by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val tabs = (state as? BridgeState.Ready)?.tabs?.let(ItermBridge::sorted)
        val waiting = tabs?.count { it.status == Status.Waiting } ?: 0
        val canMove = onMoveTab != null && !collapsed && (tabs?.size ?: 0) > 1
        if (!canMove) moving = false
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(backendTitle(backend)),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            if (waiting > 0) {
                Spacer(Modifier.width(8.dp))
                StatusBadge(
                    pluralStringResource(R.plurals.iterm_waiting_count, waiting, waiting),
                    MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            Spacer(Modifier.weight(1f))
            if (canMove) {
                IconToggleButton(
                    checked = moving, onCheckedChange = { moving = it },
                    modifier = Modifier.testTag(ITERM_MOVE_MODE_TAG),
                ) {
                    Icon(
                        Icons.Filled.SwapVert, contentDescription = stringResource(R.string.tab_move_mode),
                        tint = if (moving) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (onToggleCollapsed != null) {
                IconButton(onClick = onToggleCollapsed, modifier = Modifier.testTag(ITERM_COLLAPSE_TAG)) {
                    Icon(
                        if (collapsed) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                        contentDescription = stringResource(if (collapsed) R.string.tab_list_expand else R.string.tab_list_collapse),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (!collapsed) when (state) {
            null, BridgeState.Connecting -> Row(verticalAlignment = Alignment.CenterVertically) {
                LoadingIndicator(Modifier.size(32.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.iterm_connecting),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is BridgeState.Ready -> {
                if (tabs.isNullOrEmpty()) {
                    Message(stringResource(noTabsText(backend)))
                } else {
                    tabs.forEach { t ->
                        key(t.id) {
                            if (moving && onMoveTab != null) {
                                val up = TabMove.step(tabs, t.id, up = true)
                                val down = TabMove.step(tabs, t.id, up = false)
                                TabRow(t, quota = quotas[t.tool], onClick = {}, trailing = {
                                    IconButton(onClick = { up?.let(onMoveTab) }, enabled = up != null,
                                        modifier = Modifier.testTag(itermMoveUpTag(t.id))) {
                                        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.tab_move_up))
                                    }
                                    IconButton(onClick = { down?.let(onMoveTab) }, enabled = down != null,
                                        modifier = Modifier.testTag(itermMoveDownTag(t.id))) {
                                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.tab_move_down))
                                    }
                                })
                            } else {
                                TabRow(t, quota = quotas[t.tool], onClick = { onOpenTab(t) }, actions = tabActions(t, onRenameTab, onCloseTab, onColorTab, onKeepTab))
                            }
                        }
                    }
                }
                if (onStartAgent != null && !moving) {
                    FilledTonalButton(onClick = onStartAgent, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.iterm_start_agent))
                    }
                }
            }
            is BridgeState.Unavailable -> {
                val context = LocalContext.current
                val command = if (state.busy) null else when (state.reason) {
                    UnavailableReason.NotInstalled, UnavailableReason.ItermNotRunning -> INSTALL_COMMAND
                    UnavailableReason.WindowsNotSetUp -> WINDOWS_INSTALL_COMMAND
                    else -> null
                }
                Message(unavailableText(state, host).resolve())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.iterm_retry)) }
                    if (command != null) {
                        TextButton(
                            onClick = { copyInstallCommand(context, command) },
                            modifier = Modifier.testTag(ITERM_COPY_INSTALL_TAG),
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.iterm_copy_install))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(ITERM_MESSAGE_TAG),
    )
}

fun tabKeepTag(id: String) = "tab-keep-$id"

internal fun tabActions(
    tab: ItermTab,
    onRename: ((ItermTab, String) -> Unit)?,
    onClose: ((ItermTab) -> Unit)?,
    onColor: ((ItermTab, Int?) -> Unit)? = null,
    onKeep: ((ItermTab, Boolean) -> Unit)? = null,
): TabActions? = TabActions(
    onRename = onRename?.let { f -> { name: String -> f(tab, name) } },
    onClose = onClose?.let { f -> { f(tab) } },
    onColor = onColor?.let { f -> { c: Int? -> f(tab, c) } },
    // Only an agent can be asked; a tab whose agent has ended can still be switched off.
    onKeep = onKeep?.takeIf { tab.tool != Tool.Shell || tab.keep }?.let { f -> { on: Boolean -> f(tab, on) } },
).takeIf { it.any }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TabRow(
    tab: ItermTab,
    onClick: () -> Unit,
    selected: Boolean = false,
    tagPrefix: String = "iterm-tab-",
    /** Long press / accessibility actions; null: a plain tap target. */
    actions: TabActions? = null,
    /** Replaces the status badge (the move buttons in reorder mode). */
    quota: SessionQuota? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val billing = tab.tool == Tool.Claude && tab.hint == "subscription"
    val empty = !billing && quota is SessionQuota.Empty
    val waiting = tab.status == Status.Waiting
    var dialog by remember { mutableStateOf(TabDialog.None) }
    val title = tab.title.ifBlank { stringResource(toolName(tab.tool)) }
    val renameLabel = stringResource(R.string.tab_rename)
    val closeLabel = stringResource(R.string.tab_close)
    val colorLabel = stringResource(R.string.tab_color)
    val keepLabel = stringResource(if (tab.keep) R.string.tab_keep_off else R.string.tab_keep_on)
    val menuLabel = stringResource(R.string.tab_actions)
    val baseRowColor = when {
        waiting -> MaterialTheme.colorScheme.tertiaryContainer
        selected -> MaterialTheme.colorScheme.secondaryContainer
        empty -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    Box {
    Surface(
        shape = MaterialTheme.shapes.large,
        // iTerm2's tab colour as the frame; the chosen tab of the picker gets a wider one.
        border = when {
            empty -> androidx.compose.foundation.BorderStroke(if (selected) 3.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
            tab.color != null -> androidx.compose.foundation.BorderStroke(if (selected) 3.dp else 2.dp, Color(0xFF000000.toInt() or tab.color))
            selected -> androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            else -> null
        },
        color = when {
            waiting -> baseRowColor.copy(alpha = 0.55f)
            selected -> baseRowColor
            else -> baseRowColor.copy(alpha = 0.82f)
        },
        contentColor = if (waiting) MaterialTheme.colorScheme.onSurface else contentColorFor(baseRowColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .testTag("$tagPrefix${tab.id}")
                .combinedClickable(
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = if (actions != null) ({ dialog = TabDialog.Menu }) else null,
                    onLongClickLabel = if (actions != null) menuLabel else null,
                )
                .semantics {
                    if (actions != null) customActions = buildList {
                        if (actions.onKeep != null) add(CustomAccessibilityAction(keepLabel) { actions.onKeep.invoke(!tab.keep); true })
                        if (actions.onRename != null) add(CustomAccessibilityAction(renameLabel) { dialog = TabDialog.Rename; true })
                        if (actions.onColor != null) add(CustomAccessibilityAction(colorLabel) { dialog = TabDialog.Color; true })
                        if (actions.onClose != null) add(CustomAccessibilityAction(closeLabel) { dialog = TabDialog.Close; true })
                    }
                }
                .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                toolStyle(tab.tool).icon, contentDescription = stringResource(toolName(tab.tool)),
                tint = if (empty) MaterialTheme.colorScheme.onSurfaceVariant else toolColor(tab.tool), modifier = Modifier.testTag(toolGlyphTag(tab.id)),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title, color = if (empty) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                tab.cwd?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.StartEllipsis,
                    )
                }
                val hint = when (tab.hint) {
                    "queued" -> R.string.action_question
                    "approval" -> R.string.action_review
                    "tests" -> R.string.action_tests
                    "error" -> R.string.action_error
                    else -> null
                }
                if (hint != null) Text(stringResource(hint), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium)
                if (!billing && quota != null && quota != SessionQuota.Old && quota !is SessionQuota.Meter) {
                    QuotaHint(quota, tab.id)
                }
            }
            if (tab.keep) Icon(
                Icons.Filled.LocalFireDepartment, contentDescription = stringResource(R.string.tab_keep_active),
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(start = 8.dp).size(20.dp).testTag(tabKeepTag(tab.id)),
            )
            // The texts ellipsize before the badge, never under it.
            if (trailing != null) trailing() else {
            if (tab.status != Status.Unknown) Spacer(Modifier.width(8.dp))
            if (billing) StatusBadge(stringResource(R.string.subscription_short),
                MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
            else when (tab.status) {
                Status.Waiting -> StatusBadge(
                    stringResource(R.string.iterm_status_waiting),
                    MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary,
                )
                Status.Running -> StatusBadge(
                    stringResource(R.string.iterm_status_running),
                    MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer,
                    shimmer = true,
                )
                // The turn is over, but a shell or agent it started still works: to the user it runs.
                Status.Done -> if (tab.inBackground) StatusBadge(
                    stringResource(R.string.iterm_status_running),
                    MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer,
                    shimmer = true,
                ) else StatusBadge(
                    stringResource(R.string.iterm_status_done),
                    MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Status.Unknown -> Unit
            }
            }
        }
    }
    if (actions != null) TabActionsUi(title, actions, dialog, { dialog = it }, color = tab.color, keep = tab.keep)
    }
}

/** How far a badge word without descenders moves down to look centred (measured on the S24). */
internal val BADGE_OPTICAL_SHIFT = 2.dp

/** True if [text] has a letter that reaches below the baseline (g, j, p, q, y). */
internal fun hasDescender(text: String): Boolean = text.any { it in "gjpqyGJPQY" && it.isLowerCase() }

@Composable
private fun StatusBadge(text: String, container: Color, content: Color, shimmer: Boolean = false) {
    Surface(color = container, shape = MaterialTheme.shapes.small) {
        // The line box keeps room below the baseline for descenders; a word without any sits high.
        val padding = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            .offset(y = if (hasDescender(text)) 0.dp else BADGE_OPTICAL_SHIFT)
        if (shimmer) {
            ShimmerText(text, content, MaterialTheme.typography.labelMedium, padding)
        } else {
            Text(
                text, style = MaterialTheme.typography.labelMedium, color = content, maxLines = 1, softWrap = false,
                modifier = padding,
            )
        }
    }
}

@Composable
internal fun sessionQuotas(usage: List<ProviderUsage>?): Map<Tool, SessionQuota?> {
    if (usage.isNullOrEmpty()) return emptyMap()
    val now = quotaClock()
    return remember(usage, now) {
        usage.filter { it.tool != Tool.Shell }.associate { it.tool to Availability(it, now).sessionQuota() }
    }
}

@Composable
private fun QuotaHint(quota: SessionQuota, id: String) {
    // One form for every hint on a row: a dot in the severity colour and one line "<state> · <detail>".
    // No percentage and no bar — the numbers live in the host card's strip; a row only says what
    // stops this session, and when that ends.
    val label = when (quota) {
        SessionQuota.Old -> stringResource(R.string.quota_old)
        SessionQuota.LastEmpty -> stringResource(R.string.row_quota_outdated)
        is SessionQuota.Partial -> stringResource(R.string.row_quota_partial, quota.models)
        is SessionQuota.Meter -> stringResource(R.string.session_low, UsageFormat.remaining(quota.used))
        is SessionQuota.Empty -> quota.readyAt?.let {
            val h24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
            stringResource(R.string.row_quota_back, UsageFormat.moment(it, System.currentTimeMillis(), h24))
        } ?: stringResource(R.string.row_quota_empty)
    }
    val color = when (quota) {
        is SessionQuota.Empty, SessionQuota.LastEmpty -> levelColor(UsageLevel.Critical)
        is SessionQuota.Partial -> levelColor(UsageLevel.Warn)
        is SessionQuota.Meter -> levelColor(UsageMath.level(quota.used))
        SessionQuota.Old -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(8.dp).testTag(quotaMeterTag(id))) { drawCircle(color) }
        Text(label, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** Test tag of the quota dot in the tab row [id]. */
fun quotaMeterTag(id: String) = "quota-meter-$id"

