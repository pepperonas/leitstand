package io.celox.leitstand.ui.iterm

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.Recap
import io.celox.leitstand.iterm.RecapResult
import io.celox.leitstand.iterm.RecapSuggestion
import io.celox.leitstand.ui.UiText

sealed interface RecapState {
    data object Loading : RecapState
    data class Ready(val recap: Recap) : RecapState
    data class Failed(val text: UiText) : RecapState
}

internal fun recapState(r: RecapResult): RecapState = when (r) {
    is RecapResult.Ok -> RecapState.Ready(r.recap)
    RecapResult.HelperTooOld -> RecapState.Failed(UiText(R.string.recap_too_old))
    RecapResult.Timeout -> RecapState.Failed(UiText(R.string.recap_failed))
    is RecapResult.Failed -> RecapState.Failed(UiText(when (r.code) {
        "no_cli" -> R.string.prompt_optimize_no_cli
        "recap_busy" -> R.string.recap_busy
        "no_such_tab" -> R.string.tab_manage_gone
        ItermBridge.CODE_UNAVAILABLE -> R.string.tab_manage_unavailable
        else -> R.string.recap_failed
    }))
}

const val RECAP_AGAIN_TAG = "recap-again"
fun recapCopyTag(index: Int) = "recap-copy-$index"

/** Where the session stands, and the next prompt to copy. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecapSheet(state: RecapState, onAgain: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        RecapContent(state, onAgain)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RecapContent(state: RecapState, onAgain: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            .navigationBarsPadding().padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.recap_title), Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge)
            if (state !is RecapState.Loading) IconButton(onClick = onAgain, modifier = Modifier.testTag(RECAP_AGAIN_TAG)) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.recap_again))
            }
        }
        when (state) {
            RecapState.Loading -> Column(
                Modifier.fillMaxWidth().padding(vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LoadingIndicator()
                Text(stringResource(R.string.recap_loading), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is RecapState.Failed -> Text(state.text.resolve(), style = MaterialTheme.typography.bodyLarge)
            is RecapState.Ready -> Summary(state.recap)
        }
    }
}

@Composable
private fun Summary(recap: Recap) {
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(recap.headline, style = MaterialTheme.typography.titleMedium)
            Points(R.string.recap_done, recap.done)
            Points(R.string.recap_open, recap.open)
            if (recap.assessment.isNotBlank()) Section(R.string.recap_assessment) {
                Text(recap.assessment, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Section(if (recap.suggestions.size == 1) R.string.recap_next_one else R.string.recap_next) {
        // The clipboard holds one text: only the prompt copied last is marked.
        var copied by remember(recap) { mutableStateOf<Int?>(null) }
        recap.suggestions.forEachIndexed { i, s -> SuggestionCard(s, i, copied == i) { copied = i } }
    }
    val by = recap.by?.let { stringResource(R.string.recap_by, stringResource(toolName(it))) }
    val source = if (recap.screenOnly) stringResource(R.string.recap_screen_only) else null
    listOfNotNull(source, by).takeIf { it.isNotEmpty() }?.let {
        Text(it.joinToString(" "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Section(title: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun Points(title: Int, points: List<String>) {
    if (points.isEmpty()) return
    Section(title) {
        points.forEach {
            Row {
                Text("•", Modifier.width(16.dp), style = MaterialTheme.typography.bodyMedium)
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** The first card is the recommendation: its button is the filled one. */
@Composable
private fun SuggestionCard(s: RecapSuggestion, index: Int, copied: Boolean, onCopied: () -> Unit) {
    val context = LocalContext.current
    val copy = {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Leitstand", s.prompt))
        onCopied()
        // Android 13 and later show the copied text themselves.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.history_copied, Toast.LENGTH_SHORT).show()
    }
    val label: @Composable () -> Unit = {
        Icon(if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy, contentDescription = null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (copied) R.string.recap_copied else R.string.recap_copy))
    }
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(bottom = 6.dp),
        shape = MaterialTheme.shapes.large,
        color = if (index == 0) colors.secondaryContainer else colors.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.title.isNotBlank()) Text(s.title, style = MaterialTheme.typography.titleSmall)
            if (s.why.isNotBlank()) Text(s.why, style = MaterialTheme.typography.bodySmall)
            Surface(shape = MaterialTheme.shapes.medium, color = colors.surface) {
                SelectionContainer {
                    Text(s.prompt, Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            val button = Modifier.align(Alignment.End).testTag(recapCopyTag(index))
            if (index == 0) Button(onClick = copy, modifier = button) { label() }
            else FilledTonalButton(onClick = copy, modifier = button) { label() }
        }
    }
}
