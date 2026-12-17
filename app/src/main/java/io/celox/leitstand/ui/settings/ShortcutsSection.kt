package io.celox.leitstand.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.agents.Shortcut
import io.celox.leitstand.agents.Shortcuts
import io.celox.leitstand.ui.shortcuts.ShortcutDialog

const val SHORTCUTS_ADD_TAG = "settings-shortcut-add"
const val SHORTCUTS_EXAMPLES_TAG = "settings-shortcut-examples"
fun settingsShortcutTag(id: String) = "settings-shortcut-$id"

private val NEW = Shortcut("", "", "")

/** Shortcuts shown first in the mirror's key row: list, order, add, edit, a few examples. */
@Composable
fun ShortcutsSection(shortcuts: Shortcuts) {
    val list by shortcuts.list.collectAsState()
    var editing by remember { mutableStateOf<Shortcut?>(null) }
    val examples = listOf(
        stringResource(R.string.shortcut_example_tests_label) to stringResource(R.string.shortcut_example_tests_text),
        stringResource(R.string.shortcut_example_commit_label) to stringResource(R.string.shortcut_example_commit_text),
        "/compact" to "/compact",
    )

    Text(
        stringResource(R.string.settings_shortcuts_intro),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    list.forEachIndexed { i, sc ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(settingsShortcutTag(sc.id))
                .clickable(onClickLabel = stringResource(R.string.shortcut_edit)) { editing = sc },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (sc.send) Icons.Filled.Bolt else Icons.Filled.EditNote, contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(sc.label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    sc.text.replace('\n', ' '), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { shortcuts.move(sc.id, -1) }, enabled = i > 0) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.shortcut_move_up, sc.label))
            }
            IconButton(onClick = { shortcuts.move(sc.id, 1) }, enabled = i < list.lastIndex) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.shortcut_move_down, sc.label))
            }
        }
    }
    // Wraps: at a large font size the two buttons do not fit side by side.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (list.size < Shortcuts.MAX) FilledTonalButton(
            onClick = { editing = NEW },
            modifier = Modifier.heightIn(min = 48.dp).testTag(SHORTCUTS_ADD_TAG),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.shortcut_add))
        }
        if (list.isEmpty()) {
            OutlinedButton(
                onClick = { shortcuts.addExamples(examples) },
                modifier = Modifier.heightIn(min = 48.dp).testTag(SHORTCUTS_EXAMPLES_TAG),
            ) { Text(stringResource(R.string.shortcut_examples)) }
        }
    }

    editing?.let { sc ->
        ShortcutDialog(
            editing = sc.takeIf { it !== NEW },
            onSave = { shortcuts.save(it); editing = null },
            onDelete = { shortcuts.remove(it.id); editing = null },
            onDismiss = { editing = null },
        )
    }
}
