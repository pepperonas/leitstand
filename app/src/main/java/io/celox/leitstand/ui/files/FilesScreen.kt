package io.celox.leitstand.ui.files

import android.widget.Toast
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.derivedStateOf
import io.celox.leitstand.files.FileTypes
import io.celox.leitstand.ui.code.CodeFileView
import io.celox.leitstand.ui.hosts.FAB_ROOM
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.files.FileKind
import io.celox.leitstand.files.FileKinds
import io.celox.leitstand.files.RemotePaths
import io.celox.leitstand.iterm.NoKeyException
import io.celox.leitstand.ssh.RemoteEntry
import io.celox.leitstand.ssh.RemoteFileError
import io.celox.leitstand.ui.UiText
import io.celox.leitstand.ui.connect.HostKeyDialog
import io.celox.leitstand.ui.connect.connectErrorText
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date

fun fileEntryTag(path: String) = "file-entry:$path"
const val FILES_LIST_TAG = "files-list"
const val FILES_GRID_TAG = "files-grid"
const val FILES_UPLOAD_TAG = "files-upload"
const val FILES_UPLOAD_PROGRESS_TAG = "files-upload-progress"
const val FILES_CONFLICT_GO_TAG = "files-conflict-go"
const val FILES_SORT_TAG = "files-sort"
const val FILES_SEARCH_BUTTON_TAG = "files-search-button"
const val FILES_SEARCH_INPUT_TAG = "files-search-input"
const val FILES_SEARCH_SUBFOLDERS_TAG = "files-search-subfolders"
fun conflictChoiceTag(c: ConflictChoice) = "files-conflict-${c.name}"
fun fileSortOptionTag(sort: FileSort) = "files-sort-${sort.field.name.lowercase()}-${if (sort.ascending) "asc" else "desc"}"

/** What went wrong, in words, for a folder or file at [path] on [host]. */
fun filesErrorText(e: Throwable, path: String, host: String): UiText = when (e) {
    is RemoteFileError.NoAccess -> UiText(R.string.files_error_no_access, RemotePaths.name(path))
    is RemoteFileError.NotFound -> UiText(R.string.files_error_not_found, RemotePaths.name(path))
    is RemoteFileError.Unsupported -> UiText(R.string.files_error_sftp)
    is RemoteFileError.Other -> UiText(R.string.files_error_other, e.reason)
    is NoKeyException -> UiText(R.string.files_no_key)
    else -> connectErrorText(e, host)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(vm: FilesViewModel, onBack: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val prompt by vm.prompt.collectAsStateWithLifecycle()
    val viewer = ui.viewer

    // A file opened from a session closes back into the session, not into its folder.
    val closeViewer = { if (ui.direct) onBack() else vm.closeViewer() }
    BackHandler(enabled = viewer != null) { closeViewer() }
    BackHandler(enabled = viewer == null && ui.searching) { vm.closeSearch() }
    BackHandler(enabled = viewer == null && !ui.searching && ui.path != null && ui.path != (ui.start ?: ui.home) && ui.connectError == null) {
        if (!vm.up()) onBack()
    }

    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(vm) {
        vm.messages.collect { msg ->
            val text = when (msg) {
                is FilesMessage.Text -> msg.text.resolve(context)
                is FilesMessage.Uploaded -> resources.getQuantityString(R.plurals.files_uploaded, msg.count, msg.count)
            }
            launch { snackbar.showSnackbar(text) }
        }
    }
    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.upload(uris.map { localPick(context, it) })
    }

    // One scroll position per folder: going back up lands where you left it.
    val listStates = remember { HashMap<String, LazyListState>() }
    val listState = remember(ui.path) { listStates.getOrPut(ui.path.orEmpty()) { LazyListState() } }
    LaunchedEffect(ui.sort, ui.searchQuery) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0)
        }
    }
    var sortMenuOpen by rememberSaveable { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(ui.searching) {
        if (ui.searching) runCatching { searchFocus.requestFocus() }
    }
    val fabExpanded by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
    }

    if (viewer != null) {
        val pictures = remember(ui.dir, ui.showHidden, ui.searchQuery, ui.sort, ui.subfolderMatches) { FilesViewModel.pictures(ui) }
        val at = pictures.indexOfFirst { it.path == viewer.entry.path }
        FileViewerScreen(vm, viewer, ui.exporting, ui.hostLabel, closeViewer, if (at >= 0 && pictures.size > 1) at + 1 to pictures.size else null)
    } else {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                if (ui.dir is DirState.Ready && ui.connectError == null && ui.upload == null) {
                    // Like the sessions FAB: full label at the top, only the icon once the list scrolls.
                    ExtendedFloatingActionButton(
                        onClick = { uploadPicker.launch(arrayOf("*/*")) },
                        icon = {
                            Icon(
                                Icons.Filled.Upload,
                                contentDescription = if (fabExpanded) null else stringResource(R.string.files_upload),
                            )
                        },
                        text = { Text(stringResource(R.string.files_upload)) },
                        expanded = fabExpanded,
                        modifier = Modifier.testTag(FILES_UPLOAD_TAG),
                    )
                }
            },
            bottomBar = { ui.upload?.let { UploadBar(it, vm::cancelUpload) } },
            topBar = {
                TopAppBar(
                    title = {
                        if (ui.searching) {
                            TextField(
                                value = ui.searchQuery,
                                onValueChange = vm::setSearchQuery,
                                singleLine = true,
                                placeholder = { Text(stringResource(R.string.files_search_hint), maxLines = 1) },
                                trailingIcon = if (ui.searchQuery.isNotEmpty()) ({
                                    IconButton(onClick = { vm.setSearchQuery("") }) {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.files_search_clear))
                                    }
                                }) else null,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                ),
                                modifier = Modifier.fillMaxWidth().focusRequester(searchFocus).testTag(FILES_SEARCH_INPUT_TAG),
                            )
                        } else {
                            Column {
                                Text(stringResource(R.string.files_title), maxLines = 1)
                                if (ui.hostLabel.isNotEmpty()) {
                                    Text(ui.hostLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        if (ui.searching) {
                            IconButton(onClick = vm::closeSearch) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.files_search_close))
                            }
                        } else {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.files_close_cd))
                            }
                        }
                    },
                    actions = {
                        if (!ui.searching) {
                            IconButton(
                                onClick = vm::openSearch,
                                modifier = Modifier.testTag(FILES_SEARCH_BUTTON_TAG),
                            ) {
                                Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.files_search))
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { sortMenuOpen = true },
                                modifier = Modifier.testTag(FILES_SORT_TAG),
                            ) {
                                Icon(
                                    Icons.Filled.SwapVert,
                                    contentDescription = stringResource(R.string.files_sort),
                                    tint = if (ui.sort != FileSort.NAME_ASC) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                                FileSort.ALL.forEach { option ->
                                    val selected = ui.sort == option
                                    DropdownMenuItem(
                                        text = { Text(stringResource(sortLabelRes(option))) },
                                        trailingIcon = if (selected) ({
                                            Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        }) else null,
                                        onClick = {
                                            vm.setSort(option)
                                            sortMenuOpen = false
                                        },
                                        modifier = Modifier.testTag(fileSortOptionTag(option)),
                                    )
                                }
                            }
                        }
                        val ready = (ui.dir as? DirState.Ready)?.entries.orEmpty()
                        if (!ui.searching && ready.any(FilesViewModel::isPicture)) {
                            val grid = FilesViewModel.asGrid(ui, FilesViewModel.visible(ready, ui.showHidden))
                            IconButton(onClick = { vm.setGrid(!grid) }, modifier = Modifier.testTag(FILES_GRID_TAG)) {
                                Icon(
                                    if (grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                                    contentDescription = stringResource(if (grid) R.string.files_as_list else R.string.files_as_grid),
                                )
                            }
                        }
                        IconButton(onClick = vm::toggleHidden) {
                            Icon(
                                if (ui.showHidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(if (ui.showHidden) R.string.files_hidden_hide else R.string.files_hidden_show),
                            )
                        }
                    },
                )
            },
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize()) {
                val connectError = ui.connectError
                val path = ui.path
                if (connectError != null) {
                    ErrorBlock(filesErrorText(connectError, path ?: "/", ui.hostLabel).resolve(), vm::retry)
                } else {
                    if (path != null) Breadcrumbs(path, ui.home, vm::navigate)
                    when (val dir = ui.dir) {
                        DirState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                LoadingIndicator()
                                if (path == null) Text(stringResource(R.string.files_connecting), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        is DirState.Failed -> ErrorBlock(filesErrorText(dir.error, path ?: "/", ui.hostLabel).resolve(), vm::refresh)
                        is DirState.Ready -> PullToRefreshBox(isRefreshing = false, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
                            val trimmedQuery = ui.searchQuery.trim()
                            val entries = remember(dir.entries, ui.showHidden, trimmedQuery, ui.sort, ui.subfolderMatches) {
                                FilesViewModel.visible(dir.entries, ui.showHidden, trimmedQuery, ui.sort, ui.subfolderMatches)
                            }
                            Column(Modifier.fillMaxSize()) {
                                if (ui.searching && trimmedQuery.isNotEmpty()) {
                                    SubfolderSearchBar(
                                        searchingSubfolders = ui.searchingSubfolders,
                                        subfolderMatches = ui.subfolderMatches,
                                        onSearchSubfolders = vm::searchSubfolders,
                                    )
                                }
                                if (entries.isEmpty()) {
                                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            if (trimmedQuery.isNotEmpty()) stringResource(R.string.files_search_empty, trimmedQuery)
                                            else stringResource(R.string.files_empty),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                } else if (FilesViewModel.asGrid(ui, entries)) {
                                    PictureGrid(entries, vm::thumbnail, vm::open)
                                } else {
                                    LazyColumn(
                                        state = listState,
                                        // Room under the last row so it can scroll clear of the FAB.
                                        contentPadding = PaddingValues(bottom = FAB_ROOM),
                                        modifier = Modifier.fillMaxSize().testTag(FILES_LIST_TAG),
                                    ) {
                                        items(entries, key = { it.path }) { e -> EntryRow(e, basePath = path) { vm.open(e) } }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    ui.conflict?.let { ConflictDialog(it, vm::resolveConflict) }

    prompt?.let { p ->
        HostKeyDialog(
            prompt = p,
            onTrust = { vm.answerPrompt(true) },
            onCancel = { vm.answerPrompt(false) },
            onClose = vm::dismissPrompt,
        )
    }
}

/** Name and size of a picked document; the stream is opened when the upload reaches it. */
private fun localPick(context: Context, uri: Uri): LocalPick {
    var name: String? = null
    var size: Long? = null
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0)
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
    }
    return LocalPick(RemotePaths.safeFileName(name ?: uri.lastPathSegment), size) {
        context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot open $uri")
    }
}

@Composable
private fun UploadBar(upload: BrowserUpload, onCancel: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.testTag(FILES_UPLOAD_PROGRESS_TAG)) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.files_upload_progress, upload.index, upload.count, upload.name),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
                val size = upload.size
                if (size != null && size > 0) {
                    LinearProgressIndicator(progress = { (upload.sent.toFloat() / size).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
            IconButton(onClick = onCancel) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.files_upload_cancel))
            }
        }
    }
}

@Composable
private fun ConflictDialog(conflict: UploadConflict, onChoice: (ConflictChoice?) -> Unit) {
    var choice by remember(conflict) { mutableStateOf(ConflictChoice.KeepBoth) }
    val example = RemotePaths.keepBothName(conflict.names.first(), conflict.names.toSet())
    AlertDialog(
        onDismissRequest = { onChoice(null) },
        title = { Text(pluralStringResource(R.plurals.files_conflict_title, conflict.names.size, conflict.names.size)) },
        text = {
            Column(Modifier.selectableGroup()) {
                Text(
                    conflict.names.take(5).joinToString("\n") + if (conflict.names.size > 5) "\n…" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                listOf(
                    ConflictChoice.KeepBoth to R.string.files_conflict_keep_both,
                    ConflictChoice.Replace to R.string.files_conflict_replace,
                    ConflictChoice.Skip to R.string.files_conflict_skip,
                ).forEach { (c, label) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = choice == c, onClick = { choice = c }, role = Role.RadioButton)
                            .testTag(conflictChoiceTag(c)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == c, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                            if (c == ConflictChoice.KeepBoth) {
                                Text(
                                    stringResource(R.string.files_conflict_keep_both_hint, example),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onChoice(choice) }, modifier = Modifier.testTag(FILES_CONFLICT_GO_TAG)) {
                Text(stringResource(R.string.files_conflict_go))
            }
        },
        dismissButton = { TextButton(onClick = { onChoice(null) }) { Text(stringResource(R.string.voice_cancel)) } },
    )
}

@Composable
private fun Breadcrumbs(path: String, home: String?, onOpen: (String) -> Unit) {
    val crumbs = RemotePaths.crumbs(path, home)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { i, c ->
            if (i > 0) Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { onOpen(c.path) }, enabled = i < crumbs.lastIndex) {
                Text(c.label, maxLines = 1)
            }
        }
    }
}

private fun sortLabelRes(sort: FileSort): Int = when (sort.field) {
    FileSortField.Name -> if (sort.ascending) R.string.files_sort_name_asc else R.string.files_sort_name_desc
    FileSortField.Date -> if (sort.ascending) R.string.files_sort_date_asc else R.string.files_sort_date_desc
}

@Composable
private fun SubfolderSearchBar(
    searchingSubfolders: Boolean,
    subfolderMatches: List<RemoteEntry>?,
    onSearchSubfolders: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (searchingSubfolders) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                searchingSubfolders -> Text(
                    stringResource(R.string.files_searching_subfolders),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                subfolderMatches == null -> AssistChip(
                    onClick = onSearchSubfolders,
                    label = { Text(stringResource(R.string.files_search_subfolders)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag(FILES_SEARCH_SUBFOLDERS_TAG),
                )
                else -> Text(
                    pluralStringResource(R.plurals.files_subfolder_results, subfolderMatches.size, subfolderMatches.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EntryRow(e: RemoteEntry, basePath: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp).testTag(fileEntryTag(e.path)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val hidden = e.name.startsWith(".")
        FileTypeTile(FileTypes.of(e.name, e.isDir), hidden = hidden, link = e.isLink)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                e.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                color = if (hidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            val relativeFolder = remember(e.path, basePath) {
                if (basePath == null) null
                else {
                    val prefix = if (basePath == "/") "/" else "$basePath/"
                    if (e.path.startsWith(prefix)) {
                        val rel = e.path.removePrefix(prefix)
                        if ('/' in rel) rel.substringBeforeLast('/') else null
                    } else null
                }
            }
            val details = listOfNotNull(
                relativeFolder,
                if (e.isDir) null else FileKinds.formatSize(e.size),
                if (e.mtime > 0) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(e.mtime * 1000)) else null,
            ).joinToString(" · ")
            if (details.isNotEmpty()) {
                Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
        if (e.isDir) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun ErrorBlock(text: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.size(16.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.files_retry)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileViewerScreen(
    vm: FilesViewModel,
    viewer: ViewerState,
    exporting: RemoteEntry?,
    hostLabel: String,
    onClose: () -> Unit,
    /** Which picture of how many in its folder; null hides it. */
    position: Pair<Int, Int>?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val entry = viewer.entry
    var pendingSavePath by androidx.compose.runtime.saveable.rememberSaveable(entry.path) { mutableStateOf<String?>(null) }
    val savedText = stringResource(R.string.files_saved, entry.name)
    val saveFailedText = stringResource(R.string.files_save_failed)
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(FileKinds.mimeType(entry.name))) { uri ->
        val savedPath = pendingSavePath
        pendingSavePath = null
        if (uri != null) {
            scope.launch {
                val file = savedPath?.let(::File)?.takeIf { it.isFile } ?: vm.localCopy(entry)
                val ok = file != null && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { FileIntents.copyTo(context, file, uri) }
                Toast.makeText(context, if (ok) savedText else saveFailedText, Toast.LENGTH_SHORT).show()
            }
        }
    }
    fun withCopy(action: (File) -> Unit) {
        scope.launch { vm.localCopy(entry)?.let(action) }
    }
    val noApp = stringResource(R.string.files_no_app)
    val canExport = exporting == null && viewer !is ViewerState.Loading && viewer !is ViewerState.Failed

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(entry.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        if (position != null) Text(
                            stringResource(R.string.files_position, position.first, position.second),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.files_close_cd))
                    }
                },
                actions = {
                    IconButton(onClick = { withCopy { FileIntents.start(context, FileIntents.share(context, it)) } }, enabled = canExport) {
                        Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.files_share))
                    }
                    IconButton(onClick = { withCopy { pendingSavePath = it.absolutePath; saveLauncher.launch(entry.name) } }, enabled = canExport) {
                        Icon(Icons.Filled.SaveAlt, contentDescription = stringResource(R.string.files_save))
                    }
                    IconButton(onClick = {
                        withCopy { if (!FileIntents.start(context, FileIntents.view(context, it))) Toast.makeText(context, noApp, Toast.LENGTH_SHORT).show() }
                    }, enabled = canExport) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.files_open_with))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (exporting != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            when (viewer) {
                is ViewerState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LoadingIndicator()
                        val progress = if (viewer.entry.size > 0) "${FileKinds.formatSize(viewer.bytes)} / ${FileKinds.formatSize(viewer.entry.size)}" else ""
                        Text(stringResource(R.string.files_loading, progress), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is ViewerState.Failed -> ErrorBlock(filesErrorText(viewer.error, viewer.entry.path, hostLabel).resolve()) {
                    vm.retryViewer(viewer)
                }
                is ViewerState.NoPreview -> NoPreview(viewer) { withCopy { FileIntents.start(context, FileIntents.share(context, it)) } }
                is ViewerState.Ready -> when (viewer.kind) {
                    FileKind.IMAGE -> key(viewer.file) { ImageFileView(viewer.file, if (position != null) vm::step else null) }
                    FileKind.PDF -> PdfFileView(viewer.file)
                    FileKind.MARKDOWN -> MarkdownFileView(
                        viewer.file, entry.path,
                        onLink = { link ->
                            val target = RemotePaths.resolveRelative(entry.path, link)
                            if (target != null) vm.openPath(target)
                            // Only web and mail links leave the app; any other scheme is dropped.
                            else if (RemotePaths.isSafeExternalLink(link)) runCatching { uriHandler.openUri(link.trim()) }
                        },
                        loadImage = vm::fetchImage,
                    )
                    FileKind.TEXT -> key(viewer.file) { CodeFileView(viewer.file, entry.name) }
                    FileKind.OTHER -> NoPreview(ViewerState.NoPreview(entry, FileKind.OTHER)) {}
                }
            }
        }
    }
}

@Composable
private fun NoPreview(state: ViewerState.NoPreview, onShare: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FileTypeTile(FileTypes.of(state.entry.name, false), size = 72.dp)
        Spacer(Modifier.size(12.dp))
        Text(state.entry.name, style = MaterialTheme.typography.titleMedium)
        Text(FileKinds.formatSize(state.entry.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(12.dp))
        Text(
            if (state.kind != FileKind.OTHER) stringResource(R.string.files_too_large, FileKinds.formatSize(state.entry.size))
            else stringResource(R.string.files_no_preview),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.size(16.dp))
        AssistChip(onClick = onShare, label = { Text(stringResource(R.string.files_share)) }, leadingIcon = { Icon(Icons.Filled.Share, null) })
    }
}
