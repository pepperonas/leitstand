package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.UiText

const val AGENT_SEARCH_TAG = "agent-search"
const val AGENT_LOADING_TAG = "agent-loading"
const val AGENT_BASE_TAG = "agent-base"
const val AGENT_BASE_FIELD_TAG = "agent-base-field"
const val AGENT_UP_TAG = "agent-up"
const val AGENT_USE_CURRENT_TAG = "agent-use-current"
const val AGENT_NEW_FOLDER_TAG = "agent-new-folder"
const val AGENT_NEW_FOLDER_FIELD_TAG = "agent-new-folder-field"
const val AGENT_NEW_FOLDER_CONFIRM_TAG = "agent-new-folder-confirm"
const val AGENT_BROWSE_SUBFOLDERS_TAG = "agent-browse-subfolders"
const val AGENT_NEW_SUBFOLDER_TAG = "agent-new-subfolder"
const val AGENT_ERROR_TAG = "agent-error"
const val AGENT_CONFIRM_TAG = "agent-confirm"
const val AGENT_TRUNCATED_TAG = "agent-truncated"
fun agentToolTag(tool: Tool) = "agent-tool-${tool.wire}"
fun agentEnterDirTag(name: String) = "agent-enter-$name"

/** The agents offered, in this order; [Tool.Shell] is „Nur Tab öffnen“. */
private val AGENTS = listOf(Tool.Claude, Tool.Codex, Tool.Agy)

/**
 * „Agent starten“: browse freely through folders on the Mac, create a new folder if needed, then
 * pick an agent; the helper opens a new iTerm2 tab there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentLaunchSheet(model: AgentLaunchModel, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || model.canClose() },
    )
    ModalBottomSheet(onDismissRequest = { if (model.canClose()) onDismiss() }, sheetState = sheetState) {
        AgentLaunchContent(model)
    }
}

/** Last path segment, for recent folders. */
private fun folderName(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

/** The sheet's content (testable without the sheet's window). */
@Composable
fun AgentLaunchContent(model: AgentLaunchModel, modifier: Modifier = Modifier) {
    val st by model.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val cmds by model.commandsFlow.collectAsState()

    Column(
        modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.agent_sheet_title), style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        val chosen = st.folder
        if (chosen == null) {
            FolderStep(
                base = st.base,
                resolvedBase = st.resolvedBase,
                canNavigateUp = st.canNavigateUp,
                listing = st.listing,
                query = query,
                recent = st.recent,
                editingBase = st.editingBase,
                onQuery = { query = it },
                onEditBase = model::editBase,
                onApplyBase = { query = ""; model.applyBase(it) },
                onNavigateUp = { query = ""; model.navigateUp() },
                onEnterDir = { query = ""; model.enterDir(it) },
                onOpenCreateFolder = { model.openCreateFolder() },
                onRetry = model::reload,
                onPick = model::pick,
            )
        } else {
            ToolStep(
                folder = chosen,
                commands = cmds,
                launching = st.launching,
                error = st.error,
                onBack = model::back,
                onEnterFolder = { query = ""; model.enterDir(chosen) },
                onCreateInFolder = { model.openCreateFolder(chosen) },
                onChoose = model::choose,
            )
        }
    }

    val creatingParent = st.creatingIn
    if (creatingParent != null) {
        CreateFolderDialog(
            parent = creatingParent,
            busy = st.creatingBusy,
            error = st.createError,
            onDismiss = model::dismissCreateFolder,
            onCreate = model::createFolder,
        )
    }

    if (st.warningFor != null) {
        AlertDialog(
            onDismissRequest = model::dismissWarning,
            title = { Text(stringResource(R.string.agent_warning_title)) },
            text = { Text(stringResource(R.string.agent_warning_text)) },
            confirmButton = {
                TextButton(onClick = model::confirmWarning, modifier = Modifier.testTag(AGENT_CONFIRM_TAG)) {
                    Text(stringResource(R.string.agent_warning_confirm))
                }
            },
            dismissButton = { TextButton(onClick = model::dismissWarning) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun CreateFolderDialog(
    parent: String,
    busy: Boolean,
    error: UiText?,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by rememberSaveable(parent) { mutableStateOf("") }
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.agent_new_folder_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.agent_new_folder_in, parent),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.StartEllipsis,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.agent_new_folder_label)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (!busy) onCreate(name) }),
                    modifier = Modifier.fillMaxWidth().testTag(AGENT_NEW_FOLDER_FIELD_TAG),
                )
                error?.let { err ->
                    Text(
                        err.resolve(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (err.id == R.string.agent_mkdir_too_old || err.id == R.string.agent_helper_too_old) {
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
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(name) },
                enabled = !busy && name.isNotBlank(),
                modifier = Modifier.testTag(AGENT_NEW_FOLDER_CONFIRM_TAG),
            ) {
                Text(stringResource(R.string.agent_new_folder_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderStep(
    base: String,
    resolvedBase: String,
    canNavigateUp: Boolean,
    listing: Listing,
    query: String,
    recent: List<String>,
    editingBase: Boolean,
    onQuery: (String) -> Unit,
    onEditBase: () -> Unit,
    onApplyBase: (String) -> Unit,
    onNavigateUp: () -> Unit,
    onEnterDir: (String) -> Unit,
    onOpenCreateFolder: () -> Unit,
    onRetry: () -> Unit,
    onPick: (String) -> Unit,
) {
    if (editingBase) {
        var draft by rememberSaveable { mutableStateOf(base) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                draft, onValueChange = { draft = it }, singleLine = true,
                label = { Text(stringResource(R.string.agent_base_change)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onApplyBase(draft) }),
                modifier = Modifier.weight(1f).testTag(AGENT_BASE_FIELD_TAG),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { onApplyBase(draft) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.agent_base_apply))
            }
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (canNavigateUp) {
                IconButton(
                    onClick = onNavigateUp,
                    modifier = Modifier.testTag(AGENT_UP_TAG),
                ) {
                    Icon(
                        Icons.Filled.ArrowUpward,
                        contentDescription = stringResource(R.string.agent_parent_folder),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.agent_base_change), onClick = onEditBase)
                    .testTag(AGENT_BASE_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.agent_base, resolvedBase),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Filled.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
            IconButton(
                onClick = onOpenCreateFolder,
                modifier = Modifier.testTag(AGENT_NEW_FOLDER_TAG),
            ) {
                Icon(
                    Icons.Filled.CreateNewFolder,
                    contentDescription = stringResource(R.string.agent_new_folder),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
    if (listing is Listing.Loaded) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AssistChip(
                onClick = { onPick(listing.base) },
                label = { Text("${stringResource(R.string.agent_use_current_folder)} (${folderName(listing.base)})") },
                leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag(AGENT_USE_CURRENT_TAG),
            )
            AssistChip(
                onClick = onOpenCreateFolder,
                label = { Text(stringResource(R.string.agent_new_folder)) },
                leadingIcon = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
        }
    }
    OutlinedTextField(
        query, onValueChange = onQuery, singleLine = true,
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        placeholder = { Text(stringResource(R.string.agent_search)) },
        modifier = Modifier.fillMaxWidth().testTag(AGENT_SEARCH_TAG),
    )
    val q = query.trim()
    fun matches(name: String) = q.isEmpty() || name.contains(q, ignoreCase = true)
    val recentShown = recent.filter { matches(folderName(it)) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
        if (recentShown.isNotEmpty()) {
            item { SectionLabel(stringResource(R.string.agent_recent)) }
            items(recentShown, key = { "r:$it" }) { path ->
                FolderRow(
                    name = folderName(path),
                    path = path,
                    icon = Icons.Filled.History,
                    onClick = { onPick(path) },
                    onEnterSubfolders = { onEnterDir(path) },
                )
            }
            item { HorizontalDivider(Modifier.padding(vertical = 4.dp)) }
        }
        when (listing) {
            Listing.Loading -> item {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                    LoadingIndicator(Modifier.size(40.dp).testTag(AGENT_LOADING_TAG))
                }
            }
            is Listing.Problem -> item {
                val context = LocalContext.current
                val text = listing.text.resolve()
                Column {
                    Text(
                        text, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag(AGENT_ERROR_TAG),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.iterm_retry)) }
                        if (listing.text.id == R.string.agent_helper_too_old) {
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
            is Listing.Loaded -> {
                val shown = listing.dirs.filter { matches(it.name) }
                item { SectionLabel(stringResource(R.string.agent_all_folders)) }
                when {
                    listing.dirs.isEmpty() -> item { Note(stringResource(R.string.agent_no_folders, listing.base)) }
                    shown.isEmpty() -> item { Note(stringResource(R.string.agent_no_match, q)) }
                    else -> items(shown, key = { "d:${it.path}" }) { d ->
                        FolderRow(
                            name = d.name,
                            path = null,
                            icon = Icons.Filled.Folder,
                            onClick = { onPick(d.path) },
                            onEnterSubfolders = { onEnterDir(d.path) },
                            enterTag = agentEnterDirTag(d.name),
                        )
                    }
                }
                if (listing.truncated) {
                    item {
                        Text(
                            stringResource(R.string.agent_truncated), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp).testTag(AGENT_TRUNCATED_TAG),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
    )
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun FolderRow(
    name: String,
    path: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    onEnterSubfolders: (() -> Unit)? = null,
    enterTag: String? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (path != null) {
                    Text(
                        path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.StartEllipsis,
                    )
                }
            }
        }
        if (onEnterSubfolders != null) {
            IconButton(
                onClick = onEnterSubfolders,
                modifier = if (enterTag != null) Modifier.testTag(enterTag) else Modifier,
            ) {
                Icon(
                    Icons.Filled.FolderOpen,
                    contentDescription = stringResource(R.string.agent_open_subfolders_cd, name),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolStep(
    folder: String,
    commands: Map<Tool, String>,
    launching: Boolean,
    error: UiText?,
    onBack: () -> Unit,
    onEnterFolder: () -> Unit,
    onCreateInFolder: () -> Unit,
    onChoose: (Tool) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, enabled = !launching) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.agent_other_folder))
        }
        Text(folder, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f))
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AssistChip(
            onClick = onEnterFolder,
            enabled = !launching,
            label = { Text(stringResource(R.string.agent_open_subfolders)) },
            leadingIcon = { Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag(AGENT_BROWSE_SUBFOLDERS_TAG),
        )
        AssistChip(
            onClick = onCreateInFolder,
            enabled = !launching,
            label = { Text(stringResource(R.string.agent_new_folder_here)) },
            leadingIcon = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag(AGENT_NEW_SUBFOLDER_TAG),
        )
    }
    error?.let {
        val context = LocalContext.current
        Text(it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(AGENT_ERROR_TAG))
        if (it.id == R.string.agent_helper_too_old) {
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
    val onTool = MaterialTheme.colorScheme.surfaceContainerLowest
    AGENTS.forEach { tool ->
        val color = toolColor(tool)
        Button(
            onClick = { onChoose(tool) },
            enabled = !launching,
            colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = onTool),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag(agentToolTag(tool)),
        ) {
            Icon(toolStyle(tool).icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(toolName(tool)), style = MaterialTheme.typography.titleMedium)
                Text(commands[tool].orEmpty(), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    OutlinedButton(
        onClick = { onChoose(Tool.Shell) },
        enabled = !launching,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(agentToolTag(Tool.Shell)),
    ) {
        Icon(toolStyle(Tool.Shell).icon, contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.agent_open_tab_only), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.agent_open_tab_only_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
    if (launching) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LoadingIndicator(Modifier.size(32.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.agent_starting), style = MaterialTheme.typography.bodyMedium)
        }
    }
    Spacer(Modifier.size(8.dp))
}
