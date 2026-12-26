package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.files.RemotePaths
import io.celox.leitstand.iterm.SessionRef

fun refRowTag(index: Int) = "ref-row-$index"

/** Pictures, files, folders and links a session mentions, to open with one tap. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefsSheet(refs: List<SessionRef>, loading: Boolean, onOpen: (SessionRef) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) { RefsContent(refs, loading, onOpen) }
}

@Composable
fun RefsContent(refs: List<SessionRef>, loading: Boolean, onOpen: (SessionRef) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
        Text(
            stringResource(R.string.refs_menu), Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (refs.isEmpty() && !loading) Text(
            stringResource(R.string.refs_empty), Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn {
            itemsIndexed(refs, key = { _, r -> r.targets.first() }) { i, ref -> RefRow(ref, Modifier.testTag(refRowTag(i))) { onOpen(ref) } }
        }
    }
}

@Composable
private fun RefRow(ref: SessionRef, modifier: Modifier, onClick: () -> Unit) {
    val target = ref.targets.first()
    val web = ref.kind == SessionRef.Kind.Web
    val name = ref.number?.let { stringResource(R.string.refs_pasted, it) }
        ?: if (web) target.substringAfter("://") else RemotePaths.name(target)
    val place = if (web || ref.number != null) null else target.substringBeforeLast('/').ifEmpty { "/" }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(onClickLabel = stringResource(R.string.refs_open), role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when (ref.kind) {
                SessionRef.Kind.Web -> Icons.Filled.Language
                SessionRef.Kind.Image, SessionRef.Kind.Pasted -> Icons.Filled.Image
                SessionRef.Kind.File -> Icons.Filled.Description
                SessionRef.Kind.Folder -> Icons.Filled.Folder
            },
            contentDescription = null, tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (place != null) Text(
                place, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}
