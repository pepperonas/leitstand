package io.celox.leitstand.ui.changes

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.changes.Commit
import io.celox.leitstand.changes.DiffFile
import io.celox.leitstand.changes.DiffLine
import io.celox.leitstand.changes.GitReport
import io.celox.leitstand.changes.GitResult
import io.celox.leitstand.files.FileTypes
import io.celox.leitstand.ui.files.FileTypeTile

const val CHANGES_LIST_TAG = "changes-list"
fun changesFileTag(path: String) = "changes-file-$path"
fun changesCommitTag(sha: String) = "changes-commit-$sha"
fun changesUnpushedTag(sha: String) = "changes-unpushed-$sha"
const val CHANGES_PUSH_TAG = "changes-push"

/** Added and removed lines on any surface: tinted, never relying on colour alone (+ / − stay). */
private val AddBg = Color(0x3329A346)
private val RemoveBg = Color(0x33E5534B)
private val AddFg = Color(0xFF3FB950)
private val RemoveFg = Color(0xFFF85149)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangesScreen(vm: ChangesViewModel, onBack: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val commit = ui.commit
    BackHandler(enabled = commit != null, onBack = vm::closeCommit)
    val folder = vm.cwd.trimEnd('/').substringAfterLast('/').ifEmpty { vm.cwd }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            if (commit != null) commit.commit.subject else stringResource(R.string.changes_title),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        val branch = ((ui.result as? GitResult.Ok)?.report?.branch)
                        Text(
                            if (commit != null) commit.commit.sha else listOfNotNull(folder, branch).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (commit != null) vm.closeCommit() else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (commit == null) IconButton(onClick = vm::refresh, enabled = !ui.loading) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.changes_refresh))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (ui.loading || (commit != null && commit.files == null && !commit.failed)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            when {
                commit != null -> when {
                    commit.failed -> Message(stringResource(R.string.changes_failed), onRetry = { vm.openCommit(commit.commit) })
                    commit.files != null -> FileList(commit.files, ui.expanded, vm::toggle, keyPrefix = commit.commit.sha + ":", header = {
                        if (commit.files.isEmpty()) item(key = "empty") { Clean() }
                    })
                }
                ui.result is GitResult.Ok -> Overview((ui.result as GitResult.Ok).report, ui, vm)
                ui.result == GitResult.NotARepo -> Message(stringResource(R.string.changes_not_a_repo, folder))
                ui.result == GitResult.NoFolder -> Message(stringResource(R.string.changes_no_folder, vm.cwd))
                ui.result == GitResult.NoGit -> Message(stringResource(R.string.changes_no_git))
                ui.result == GitResult.UnsafeConfig -> Message(stringResource(R.string.changes_unsafe_config))
                ui.failed -> Message(stringResource(R.string.changes_failed), onRetry = vm::refresh)
            }
        }
    }
}

@Composable
private fun Overview(report: GitReport, ui: ChangesUi, vm: ChangesViewModel) {
    val recent = stringResource(R.string.changes_recent_commits)
    val uncommitted = stringResource(R.string.changes_uncommitted)
    FileList(
        report.files, ui.expanded, vm::toggle,
        header = {
            item(key = "summary") { Gap { Summary(report, ui.failed) } }
            if (report.files.isEmpty()) item(key = "clean") { Clean() }
            else item(key = "h-open") { Heading(uncommitted) }
        },
        footer = {
            if (report.commits.isNotEmpty()) {
                item(key = "h-commits") { Heading(recent) }
                items(report.commits, key = { "c:" + it.sha }) { c -> Gap { CommitRow(c) { vm.openCommit(c) } } }
            }
        },
    )
}

/** The diff of [files], one card per file that opens to its lines, between [header] and [footer]. */
@Composable
private fun FileList(
    files: List<DiffFile>,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
    /** Separates what is open in the overview from what is open in a commit. */
    keyPrefix: String = "f:",
    header: LazyListScope.() -> Unit = {},
    footer: LazyListScope.() -> Unit = {},
) {
    val palette = diffPalette()
    // Rendered once per file and theme, on first opening: numbers, colours and word marks.
    // Rendered in the background (a diff is remote input and can be large), once per file and theme.
    val rendered = remember(files, palette) { mutableStateMapOf<String, RenderedDiff>() }
    files.forEach { f ->
        val key = keyPrefix + f.path
        if (key in expanded && key !in rendered) LaunchedEffect(key, palette) {
            rendered[key] = withContext(Dispatchers.Default) { renderDiff(f, palette) }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().testTag(CHANGES_LIST_TAG),
        // No spacing between items: a file's diff lines are items too and must read as one block.
        // Cards, headings and commits bring their own gap ([Gap]).
        contentPadding = PaddingValues(16.dp),
    ) {
        header()
        files.forEach { f ->
            val key = keyPrefix + f.path
            item(key = key) { Gap { FileRow(f, key in expanded) { onToggle(key) } } }
            if (key in expanded) {
                val d = rendered[key]
                if (d == null) item(key = "$key:loading") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
                else items(d.rows.size, key = { "$key:$it" }) { i ->
                    DiffRowView(d, i, palette, first = i == 0, last = i == d.rows.lastIndex,
                        modifier = Modifier.testTag(diffRowTag(key, i)))
                }
                item(key = "$key:end") { DiffEnd() }
            }
            if (key in expanded && f.cut) item(key = "$key:cut") {
                Text(stringResource(R.string.changes_file_cut), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        footer()
    }
}

@Composable
private fun Summary(report: GitReport, stale: Boolean) {
    val added = report.files.sumOf { it.added }
    val removed = report.files.sumOf { it.removed }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                pluralStringResource(R.plurals.changes_files, report.files.size, report.files.size),
                style = MaterialTheme.typography.titleMedium,
            )
            if (report.files.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("+$added", color = AddFg, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                Text("−$removed", color = RemoveFg, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            }
            PushLine(report)
            if (report.truncated) Text(stringResource(R.string.changes_truncated), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (stale) Text(stringResource(R.string.changes_stale), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error)
        }
    }
}

/**
 * Whether the branch is pushed, quietly: one small line under the counts. Known from the last
 * push or fetch on the computer; Leitstand does not ask the remote.
 */
@Composable
private fun PushLine(report: GitReport) {
    val push = report.push
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val (icon, tint, text) = when {
        push == null -> Triple(Icons.Outlined.CloudOff, dim, stringResource(R.string.changes_push_none))
        push.ahead > 0 -> Triple(Icons.Outlined.CloudUpload, MaterialTheme.colorScheme.tertiary,
            pluralStringResource(R.plurals.changes_push_ahead, push.ahead, push.ahead, push.upstream))
        else -> Triple(Icons.Outlined.CloudDone, dim, stringResource(R.string.changes_push_done, push.upstream))
    }
    val behind = push?.behind?.takeIf { it > 0 }
        ?.let { pluralStringResource(R.plurals.changes_push_behind, it, it) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag(CHANGES_PUSH_TAG)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(listOfNotNull(text, behind).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = dim)
    }
}

/** The space every card, heading and commit row keeps around itself. */
@Composable
private fun Gap(content: @Composable () -> Unit) {
    Box(Modifier.padding(vertical = 4.dp)) { content() }
}

@Composable
private fun Clean() {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.changes_clean), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
}

@Composable
private fun FileRow(f: DiffFile, open: Boolean, onClick: () -> Unit) {
    val name = f.path.substringAfterLast('/')
    val dir = f.path.substringBeforeLast('/', "")
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag(changesFileTag(f.path)),
    ) {
        Row(
            Modifier.clickable(enabled = f.lines.isNotEmpty(), onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FileTypeTile(FileTypes.of(name, false), size = 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when (f.kind) {
                    DiffFile.Kind.Renamed -> stringResource(R.string.changes_renamed_from, f.oldPath.orEmpty())
                    else -> dir
                }
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                kindLabel(f.kind)?.let { Badge(it) }
                if (f.kind != DiffFile.Kind.Binary) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("+${f.added}", color = AddFg, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Text("−${f.removed}", color = RemoveFg, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (f.lines.isNotEmpty()) Icon(
                if (open) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun kindLabel(kind: DiffFile.Kind): String? = when (kind) {
    DiffFile.Kind.Added -> stringResource(R.string.changes_kind_new)
    DiffFile.Kind.Deleted -> stringResource(R.string.changes_kind_deleted)
    DiffFile.Kind.Renamed -> stringResource(R.string.changes_kind_renamed)
    DiffFile.Kind.Binary -> stringResource(R.string.changes_kind_binary)
    DiffFile.Kind.Modified -> null
}

@Composable
private fun Badge(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun CommitRow(c: Commit, onClick: () -> Unit) {
    val age = DateUtils.getRelativeTimeSpanString(c.time * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(vertical = 4.dp)
            .testTag(changesCommitTag(c.sha)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(c.sha, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary)

        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(c.subject, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(age.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Only commits not on the remote branch get a mark; pushed ones stay as they were.
        if (c.pushed == false) Icon(Icons.Outlined.CloudUpload, contentDescription = stringResource(R.string.changes_commit_unpushed),
            tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(start = 8.dp).size(18.dp).testTag(changesUnpushedTag(c.sha)))
        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Message(text: String, onRetry: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onRetry != null) OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.changes_retry))
            }
        }
    }
}
