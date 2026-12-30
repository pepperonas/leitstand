package io.celox.leitstand.ui.terminal

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import io.celox.leitstand.images.ImagePolicy
import io.celox.leitstand.ui.images.AttachButton
import io.celox.leitstand.ui.images.AttachmentRow
import io.celox.leitstand.ui.images.UPLOAD_CANCEL_TAG
import io.celox.leitstand.ui.images.UPLOAD_PROGRESS_TAG
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.LinearProgressIndicator
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.session.TerminalSession
import io.celox.leitstand.ui.connect.closedReasonText

fun terminalTestTag(sessionId: String) = "terminal-$sessionId"

const val TERMINAL_IMAGE_BUTTON_TAG = "terminal-image-button"

/** Back leaves the session running (host list shows it as connected); „Trennen“ ends it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(vm: TerminalViewModel, onBack: () -> Unit) {
    val session by vm.session.collectAsStateWithLifecycle()
    val upload by vm.upload.collectAsStateWithLifecycle()
    val preparing by vm.preparing.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(vm) {
        vm.messages.collect { msg ->
            if (snackbar.currentSnackbarData == null) launch { snackbar.showSnackbar(msg.resolve(context)) }
        }
    }
    val resources = LocalResources.current
    LaunchedEffect(vm) {
        // Images shared while this screen is open: never navigate away (that would drop the draft or
        // cancel an upload); offer to attach them here. Left alone, they wait on the host list.
        vm.shareArrived.collect { count ->
            val result = snackbar.showSnackbar(
                message = resources.getQuantityString(R.plurals.share_arrived, count, count),
                actionLabel = resources.getString(R.string.share_attach_here),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) vm.takeShare()
        }
    }
    BackHandler(onBack = onBack)
    // Removed while shown (closed here or elsewhere): leave instead of flashing „missing“.
    if (session == null && vm.existedAtStart) LaunchedEffect(Unit) { onBack() }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(session?.title ?: stringResource(R.string.terminal_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    session?.let { s ->
                        val state by s.state.collectAsStateWithLifecycle()
                        AttachButton(
                            enabled = state is TerminalSession.State.Open && upload == null && !preparing,
                            onImages = vm::attachImages,
                            onFiles = vm::attachFiles,
                            contentDescription = stringResource(R.string.terminal_send_image),
                            modifier = Modifier.testTag(TERMINAL_IMAGE_BUTTON_TAG),
                        )
                    }
                    if (session != null) IconButton(onClick = { vm.close(); onBack() }) {
                        Icon(Icons.Filled.LinkOff, contentDescription = stringResource(R.string.terminal_disconnect))
                    }
                },
            )
        },
    ) { padding ->
        // System bars come from the Scaffold; the keyboard shrinks the terminal so the prompt stays
        // visible (consumeWindowInsets keeps the nav bar from being counted twice under the IME).
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                .testTag(terminalTestTag(vm.sessionId)),
        ) {
            val s = session
            if (s == null) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (!vm.existedAtStart) {
                        Text(stringResource(R.string.terminal_missing), Modifier.align(Alignment.Center).padding(24.dp))
                    }
                }
            } else {
                val state by s.state.collectAsStateWithLifecycle()
                val ctrl by s.ctrlLatched.collectAsStateWithLifecycle()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // Also after a remote close: the last screen (often the error output) stays visible.
                    TerminalHost(s, Modifier.fillMaxSize())
                    // Laid over the terminal's top edge, not above it: the terminal keeps its size, so the
                    // remote gets no window-change while pictures upload.
                    if (preparing || upload != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                        ) {
                            val up = upload
                            if (up != null) {
                                AttachmentRow(
                                    images = emptyList(),
                                    upload = up,
                                    onRemove = {},
                                    onCancel = vm::cancelUpload,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            } else {
                                PreparingLine(onCancel = vm::cancelUpload, modifier = Modifier.padding(vertical = 8.dp))
                            }
                        }
                    }
                    if (state is TerminalSession.State.Connecting) {
                        ReconnectingLine(Modifier.align(Alignment.TopCenter))
                    }
                    (state as? TerminalSession.State.Closed)?.let { closed ->
                        ClosedCard(
                            closedReasonText(closed.error, s.title).resolve(),
                            onClose = { vm.close(); onBack() },
                            onReconnect = if (s.canReconnect) vm::reconnect else null,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
                TerminalKeyBar(
                    ctrlLatched = ctrl,
                    onToggleCtrl = s::toggleCtrl,
                    onKey = s::sendKey,
                    onRawBytes = s::write,
                    enabled = state is TerminalSession.State.Open,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
        }
    }
}

/** The row's counterpart before the first upload byte: indeterminate bar, same cancel button. */
@Composable
private fun PreparingLine(onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.attachment_preparing),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp).testTag(UPLOAD_PROGRESS_TAG))
        }
        IconButton(onClick = onCancel, modifier = Modifier.testTag(UPLOAD_CANCEL_TAG)) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.upload_cancel))
        }
    }
}

/** The connection broke and is being opened again; over the terminal, which keeps its size. */
@Composable
private fun ReconnectingLine(modifier: Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                stringResource(R.string.mirror_reconnecting),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

@Composable
private fun ClosedCard(reason: String, onClose: () -> Unit, onReconnect: (() -> Unit)?, modifier: Modifier) {
    Card(
        modifier = modifier.padding(24.dp),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.terminal_closed_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(reason, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            if (onReconnect == null) {
                Button(onClick = onClose) { Text(stringResource(R.string.close)) }
            } else {
                Button(onClick = onReconnect) { Text(stringResource(R.string.terminal_reconnect)) }
                TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
            }
        }
    }
}
