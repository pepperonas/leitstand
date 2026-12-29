package io.celox.leitstand.ui.hosts

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.files.RemotePaths
import io.celox.leitstand.iterm.LostTab
import io.celox.leitstand.iterm.LostTabs
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.iterm.toolColor
import io.celox.leitstand.ui.iterm.toolStyle

fun recallRowTag(hostId: Long) = "recall:$hostId"
fun recallItemTag(id: String) = "recall-item:$id"
const val RECALL_BUTTON_TAG = "recall-restore"
const val RECALL_FORGET_TAG = "recall-forget"

/** Under the host card after a restart of the computer: what was open before can come back. */
@Composable
fun RecallRow(lost: LostTabs, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    Surface(
        onClick = onOpen, modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Restore, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(pluralStringResource(R.plurals.recall_row, lost.tabs.size, lost.tabs.size), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.recall_row_hint), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecallSheet(lost: LostTabs, onRestore: (List<String>) -> Unit, onForget: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        RecallContent(lost, onRestore, onForget)
    }
}

@Composable
fun RecallContent(lost: LostTabs, onRestore: (List<String>) -> Unit, onForget: () -> Unit, modifier: Modifier = Modifier) {
    // Only what the user changed: agents start checked, shells (nothing but a folder) do not.
    var flipped by rememberSaveable { mutableStateOf(emptyList<String>()) }
    fun chosen(t: LostTab) = (t.tool != Tool.Shell) != (t.id in flipped)
    val ids = lost.tabs.filter(::chosen).map { it.id }
    val context = LocalContext.current
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.recall_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.recall_text, DateUtils.formatDateTime(context, lost.seen * 1000,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(lost.tabs, key = { it.id }) { t ->
                RecallItem(t, chosen(t)) { flipped = if (t.id in flipped) flipped - t.id else flipped + t.id }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = onForget, modifier = Modifier.testTag(RECALL_FORGET_TAG)) { Text(stringResource(R.string.recall_forget)) }
            Button(onClick = { onRestore(ids) }, enabled = ids.isNotEmpty(), modifier = Modifier.testTag(RECALL_BUTTON_TAG)) {
                Text(if (ids.isEmpty()) stringResource(R.string.recall_restore_none) else stringResource(R.string.recall_restore, ids.size))
            }
        }
    }
}

@Composable
private fun RecallItem(t: LostTab, checked: Boolean, onToggle: () -> Unit) {
    val folder = RemotePaths.name(t.cwd).ifEmpty { t.cwd }
    Row(
        Modifier.testTag(recallItemTag(t.id)).fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(start = 8.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Icon(toolStyle(t.tool).icon, contentDescription = t.tool.name, tint = toolColor(t.tool), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title.ifBlank { folder }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.cwd, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.StartEllipsis)
            val note = when {
                t.tool == Tool.Shell -> R.string.recall_shell_note
                !t.exact -> R.string.recall_unknown_note
                else -> null
            }
            if (note != null) Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
