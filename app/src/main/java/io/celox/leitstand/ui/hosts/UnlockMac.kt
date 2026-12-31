package io.celox.leitstand.ui.hosts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.celox.leitstand.R
import io.celox.leitstand.iterm.UnlockResult
import io.celox.leitstand.keys.LoadedPassword
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

const val UNLOCK_FIELD_TAG = "unlock-field"
const val UNLOCK_ASK_TAG = "unlock-ask"
const val UNLOCK_KEEP_TAG = "unlock-keep"
const val UNLOCK_SEND_TAG = "unlock-send"

/** The kept password of one Mac, as the sheet needs it (the Android side is [io.celox.leitstand.keys.MacPasswords]). */
interface KeptPassword {
    fun has(): Boolean
    fun canSave(): Boolean
    suspend fun save(text: String): Boolean
    suspend fun load(): LoadedPassword
    fun forget()
}

/** Entering the password each time, or keeping it on this phone: what happens when. */
@Stable
class UnlockFlow(private val scope: CoroutineScope, private val kept: KeptPassword, private val unlock: suspend (String) -> UnlockResult) {
    var entering by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var saved by mutableStateOf(kept.has()); private set
    /** What to say below the buttons (string resource). */
    var message by mutableStateOf<Int?>(null); private set
    private var enterAgain = false      // the kept one was refused: ask instead of sending it once more

    fun start() {
        if (busy) return
        message = null
        if (!saved || enterAgain) { entering = true; return }
        run {
            when (val p = kept.load()) {
                is LoadedPassword.Text -> if (send(p.value) == UnlockResult.Refused) enterAgain = true
                LoadedPassword.Cancelled -> Unit
                LoadedPassword.Gone -> { saved = false; message = R.string.unlock_gone; entering = true }
                LoadedPassword.Failed -> { enterAgain = true; message = R.string.unlock_not_opened }
            }
        }
    }

    /** From the dialog. Kept only once it has opened the Mac: a wrong one is of no use. */
    fun enter(text: String, keep: Boolean) {
        if (busy || text.isEmpty()) return
        entering = false
        message = null
        if (!keep && saved) forget()
        run {
            if (send(text) == UnlockResult.Done && keep) {
                enterAgain = false
                if (!kept.save(text)) message = R.string.unlock_not_saved
                saved = kept.has()
            }
        }
    }

    fun cancel() { entering = false }

    fun forget() {
        kept.forget()
        saved = false
        enterAgain = false
    }

    private suspend fun send(text: String): UnlockResult = unlock(text).also {
        message = when (it) {
            UnlockResult.Done -> null
            UnlockResult.Refused -> R.string.unlock_refused
            UnlockResult.NotAllowed -> R.string.unlock_not_allowed
            UnlockResult.Failed -> R.string.control_failed
            UnlockResult.Lost -> R.string.unlock_lost
        }
    }

    private fun run(what: suspend () -> Unit) {
        busy = true
        scope.launch { try { what() } finally { busy = false } }
    }
}

@Composable
fun UnlockDialog(name: String, saved: Boolean, canSave: Boolean, onUnlock: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }     // not saveable: it must not end up in the saved state
    var keep by remember { mutableStateOf(saved && canSave) }
    fun go() { if (text.isNotEmpty()) onUnlock(text, keep) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.unlock_title, name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true, label = { Text(stringResource(R.string.unlock_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onDone = { go() }),
                    modifier = Modifier.fillMaxWidth().testTag(UNLOCK_FIELD_TAG),
                )
                Column(Modifier.selectableGroup()) {
                    Choice(R.string.unlock_ask, R.string.unlock_ask_hint, !keep, true, UNLOCK_ASK_TAG) { keep = false }
                    Choice(R.string.unlock_keep, if (canSave) R.string.unlock_keep_hint else R.string.unlock_keep_impossible, keep, canSave,
                        UNLOCK_KEEP_TAG) { keep = true }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::go, enabled = text.isNotEmpty(), modifier = Modifier.testTag(UNLOCK_SEND_TAG)) { Text(stringResource(R.string.unlock_do)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun Choice(label: Int, hint: Int, chosen: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
            .selectable(selected = chosen, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = chosen, onClick = null, enabled = enabled)
        Column {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
