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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import io.celox.leitstand.iterm.UnavailableReason
import io.celox.leitstand.ui.UiText
import io.celox.leitstand.ui.connect.connectErrorText

fun itermTabTag(id: String) = "iterm-tab-$id"

/** The helper's message when tmux is missing (leitstand_iterm/tmux_backend.py). */
internal const val TMUX_MISSING = "tmux is not installed"
const val ITERM_MESSAGE_TAG = "iterm-message"

fun backendTitle(backend: Backend): Int = when (backend) {
    Backend.Iterm2 -> R.string.iterm_section_title
    Backend.Tmux -> R.string.iterm_section_title_tmux
}

/** Readable text for a bridge that ended; [host] names the machine in connect errors. */
fun unavailableText(state: BridgeState.Unavailable, host: String): UiText = when (state.reason) {
    UnavailableReason.NotInstalled -> UiText(R.string.iterm_not_installed, INSTALL_COMMAND)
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

const val INSTALL_COMMAND = "~/claude/leitstand/mac/install.sh"
const val ITERM_COPY_INSTALL_TAG = "iterm-copy-install"

internal fun copyInstallCommand(context: Context) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Leitstand", INSTALL_COMMAND))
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
 * The „iTerm2“ group under a host card: the tabs (waiting ones first) with tool, title, folder and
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
    /** Names the section: „iTerm2“ or „tmux“. */
    backend: Backend = Backend.Iterm2,
) {
    Column(modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val tabs = (state as? BridgeState.Ready)?.tabs?.let(ItermBridge::sorted)
        val waiting = tabs?.count { it.status == Status.Waiting } ?: 0
        Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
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
        }
        when (state) {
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
                    Message(stringResource(R.string.iterm_no_tabs))
                } else {
                    tabs.forEach { t ->
                        key(t.id) {
                            TabRow(t, onClick = { onOpenTab(t) }, actions = tabActions(t, onRenameTab, onCloseTab))
                        }
                    }
                }
                if (onStartAgent != null) {
                    FilledTonalButton(onClick = onStartAgent, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.iterm_start_agent))
                    }
                }
            }
            is BridgeState.Unavailable -> {
                val context = LocalContext.current
                val needsInstall = state.reason == UnavailableReason.NotInstalled || state.reason == UnavailableReason.ItermNotRunning
                Message(unavailableText(state, host).resolve())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.iterm_retry)) }
                    if (needsInstall) {
                        TextButton(
                            onClick = { copyInstallCommand(context) },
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

internal fun tabActions(
    tab: ItermTab,
    onRename: ((ItermTab, String) -> Unit)?,
    onClose: ((ItermTab) -> Unit)?,
): TabActions? = TabActions(
    onRename = onRename?.let { f -> { name: String -> f(tab, name) } },
    onClose = onClose?.let { f -> { f(tab) } },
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
) {
    val waiting = tab.status == Status.Waiting
    var dialog by remember { mutableStateOf(TabDialog.None) }
    val title = tab.title.ifBlank { stringResource(toolName(tab.tool)) }
    val renameLabel = stringResource(R.string.tab_rename)
    val closeLabel = stringResource(R.string.tab_close)
    val menuLabel = stringResource(R.string.tab_actions)
    Box {
    Surface(
        shape = MaterialTheme.shapes.large,
        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        color = when {
            waiting -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
            selected -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainer
        },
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
                        if (actions.onRename != null) add(CustomAccessibilityAction(renameLabel) { dialog = TabDialog.Rename; true })
                        if (actions.onClose != null) add(CustomAccessibilityAction(closeLabel) { dialog = TabDialog.Close; true })
                    }
                }
                .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                toolStyle(tab.tool).icon, contentDescription = stringResource(toolName(tab.tool)),
                tint = toolColor(tab.tool), modifier = Modifier.testTag(toolGlyphTag(tab.id)),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                tab.cwd?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.StartEllipsis,
                    )
                }
            }
            // The texts ellipsize before the badge, never under it.
            if (tab.status != Status.Unknown) Spacer(Modifier.width(8.dp))
            when (tab.status) {
                Status.Waiting -> StatusBadge(
                    stringResource(R.string.iterm_status_waiting),
                    MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary,
                )
                Status.Running -> StatusBadge(
                    stringResource(R.string.iterm_status_running),
                    MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer,
                    shimmer = true,
                )
                Status.Done -> StatusBadge(
                    stringResource(R.string.iterm_status_done),
                    MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Status.Unknown -> Unit
            }
        }
    }
    if (actions != null) TabActionsUi(title, actions, dialog) { dialog = it }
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
