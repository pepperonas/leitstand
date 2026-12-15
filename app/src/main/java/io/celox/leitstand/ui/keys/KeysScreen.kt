package io.celox.leitstand.ui.keys

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.data.SshKeyEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class KeyDialog { GENERATE, IMPORT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeysScreen(vm: KeysViewModel, onBack: () -> Unit) {
    val keys by vm.keys.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var dialog by rememberSaveable { mutableStateOf<KeyDialog?>(null) }
    var toDelete by remember { mutableStateOf<SshKeyEntity?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it.resolve(context)) } }
    LaunchedEffect(vm) { vm.done.collect { dialog = null } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.keys_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = { dialog = KeyDialog.IMPORT }) {
                        Icon(Icons.Filled.FileOpen, contentDescription = stringResource(R.string.key_import))
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { dialog = KeyDialog.GENERATE },
                icon = { Icon(Icons.Filled.VpnKey, contentDescription = null) },
                text = { Text(stringResource(R.string.key_generate)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val list = keys
        when {
            list == null -> Unit
            list.isEmpty() -> Box(Modifier.padding(padding).fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Key, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.keys_empty), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.keys_empty_hint), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(list, key = { it.id }) { k ->
                    KeyCard(
                        k,
                        onCopy = {
                            copyToClipboard(context, k.publicKey)
                            // Android 13+ shows its own confirmation; older versions get ours.
                            if (android.os.Build.VERSION.SDK_INT < 33) {
                                android.widget.Toast.makeText(context, R.string.key_copied, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        onShare = { sharePublicKey(context, k) },
                        onDelete = { toDelete = k },
                    )
                }
            }
        }
    }

    when (dialog) {
        KeyDialog.GENERATE -> GenerateDialog(busy, onGenerate = vm::generate, onDismiss = { dialog = null })
        KeyDialog.IMPORT -> ImportDialog(busy, onImport = vm::import, onDismiss = { dialog = null })
        null -> Unit
    }
    toDelete?.let { k ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.key_delete_title)) },
            text = { Text(stringResource(R.string.key_delete_body, k.name)) },
            confirmButton = { TextButton(onClick = { vm.delete(k); toDelete = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun KeyCard(k: SshKeyEntity, onCopy: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Text(k.name, style = MaterialTheme.typography.titleMedium)
            Text(
                k.type + if (k.requiresUserAuth) " · " + stringResource(R.string.key_needs_unlock) else "",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                k.publicKey, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp, end = 12.dp),
            )
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.End) {
                IconButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, stringResource(R.string.key_copy_cd)) }
                IconButton(onClick = onShare) { Icon(Icons.Filled.Share, stringResource(R.string.key_share_cd)) }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, stringResource(R.string.key_delete_cd)) }
            }
        }
    }
}

@Composable
private fun GenerateDialog(busy: Boolean, onGenerate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("leitstand-" + android.os.Build.MODEL.lowercase().replace(' ', '-')) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.key_generate)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.key_generate_body))
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.key_name)) }, singleLine = true)
                // No „require unlock“ switch until BiometricPrompt exists (CLAUDE.md „Offen“).
            }
        },
        confirmButton = { Button(onClick = { onGenerate(name) }, enabled = !busy) { Text(stringResource(R.string.key_generate_action)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ImportDialog(busy: Boolean, onImport: (String, String, CharArray?) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    // Deliberately not rememberSaveable: the private key must not land in the saved-state bundle.
    var pem by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var fileError by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) { readSmallText(context, uri) }
            fileError = text == null
            if (text != null) pem = text
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.key_import)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.key_name)) }, singleLine = true)
                OutlinedTextField(
                    pem, { pem = it },
                    label = { Text(stringResource(R.string.key_import_paste)) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 3, maxLines = 6,
                    isError = fileError,
                    supportingText = if (fileError) { { Text(stringResource(R.string.key_import_file_error)) } } else null,
                )
                OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                    Icon(Icons.Filled.FileOpen, contentDescription = null)
                    Text(stringResource(R.string.key_import_file), Modifier.padding(start = 8.dp))
                }
                OutlinedTextField(
                    passphrase, { passphrase = it },
                    label = { Text(stringResource(R.string.key_passphrase)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onImport(name, pem, passphrase.toCharArray()) },
                enabled = !busy && pem.isNotBlank(),
            ) { Text(stringResource(R.string.key_import_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Reads at most 64 KiB of text; null if larger or unreadable (a key file is a few KiB). */
private fun readSmallText(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        while (buf.size() <= MAX_KEY_FILE) {
            val n = input.read(chunk)
            if (n < 0) break
            buf.write(chunk, 0, n)
        }
        if (buf.size() > MAX_KEY_FILE) null else buf.toString(Charsets.UTF_8.name())
    }
}.getOrNull()

private const val MAX_KEY_FILE = 64 * 1024

private fun copyToClipboard(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.key_clipboard_label), text))
}

private fun sharePublicKey(context: Context, k: SshKeyEntity) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, k.publicKey)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.key_share_cd)))
}
