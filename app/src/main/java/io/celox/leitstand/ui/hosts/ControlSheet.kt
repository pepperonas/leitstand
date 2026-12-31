package io.celox.leitstand.ui.hosts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.DesktopAccessDisabled
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.iterm.ComputerCommand
import io.celox.leitstand.iterm.ComputerControl
import io.celox.leitstand.iterm.ComputerUi
import io.celox.leitstand.keys.LoadedPassword
import io.celox.leitstand.keys.MacPasswords
import io.celox.leitstand.keys.MacTarget
import io.celox.leitstand.ui.security.findFragmentActivity
import kotlin.math.roundToInt

fun hostControlTag(hostId: Long) = "host-control:$hostId"
const val CONTROL_MUTE_TAG = "control-mute"
const val CONTROL_VOLUME_TAG = "control-volume"
const val CONTROL_DOWN_TAG = "control-down"
const val CONTROL_UP_TAG = "control-up"
const val CONTROL_DISPLAY_TAG = "control-display"
const val CONTROL_LOCK_TAG = "control-lock"
const val CONTROL_UNLOCK_TAG = "control-unlock"
const val CONTROL_SETUP_TAG = "control-unlock-setup"
const val CONTROL_FORGET_TAG = "control-unlock-forget"
const val CONTROL_EDIT_TAG = "control-edit"

/** One tap on louder or quieter; the volume keys of a Mac have sixteen steps, too. */
const val VOLUME_STEP = 6

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlSheet(name: String, control: ComputerControl, target: MacTarget, passwords: MacPasswords?, onEdit: () -> Unit, onDismiss: () -> Unit) {
    val activity = LocalContext.current.findFragmentActivity()
    val scope = rememberCoroutineScope()
    val kept = remember(target, passwords, activity) {
        object : KeptPassword {
            override fun has() = passwords?.has(target) == true
            override fun canSave() = activity != null && passwords?.canSave() == true
            override suspend fun save(text: String) = activity != null && passwords?.save(activity, target, text) == true
            override suspend fun load() = if (activity == null) LoadedPassword.Failed else passwords?.load(activity, target) ?: LoadedPassword.Failed
            override fun forget() { passwords?.forget(target.hostId) }
        }
    }
    val flow = remember(control, kept) { UnlockFlow(scope, kept, control::unlock) }
    val owner = LocalLifecycleOwner.current
    // Only while somebody looks: the channel ends with the sheet and with the app's screen.
    LaunchedEffect(control, owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { control.run() } }
    val ui by control.ui.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ControlContent(name, ui, control::send, onEdit, unlock = flow)
    }
    if (flow.entering) UnlockDialog(name, flow.saved, kept.canSave(), flow::enter, flow::cancel)
}

@Composable
fun ControlContent(name: String, ui: ComputerUi, onCommand: (ComputerCommand) -> Unit, onEdit: () -> Unit, modifier: Modifier = Modifier,
    unlock: UnlockFlow? = null) {
    val s = ui.state
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column {
            Text(name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() })
            Text(
                stringResource(
                    when {
                        s == null -> if (ui.offline) R.string.control_offline else R.string.control_connecting
                        s.locked && s.display -> R.string.control_locked
                        s.locked -> R.string.control_locked_dark
                        s.display -> R.string.control_unlocked
                        else -> R.string.control_unlocked_dark
                    },
                ),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (ui.failed) Text(stringResource(R.string.control_failed), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error)
        }
        Volume(s?.volume, s?.muted, ready = s != null, onCommand)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val on = s?.display ?: true
            Action(
                if (on) Icons.Outlined.DesktopAccessDisabled else Icons.Outlined.DesktopWindows,
                stringResource(if (on) R.string.control_display_off else R.string.control_display_on),
                enabled = s != null, Modifier.weight(1f).testTag(CONTROL_DISPLAY_TAG),
            ) { onCommand(ComputerCommand.Display(!on)) }
            // Stays while it works, also when the phone's own prompt has cost us the connection for a moment.
            if (unlock != null && (unlock.busy || s?.locked == true && s.unlock == true))
                Action(Icons.Filled.LockOpen, stringResource(if (unlock.busy) R.string.unlock_busy else R.string.unlock_do), enabled = !unlock.busy,
                    Modifier.weight(1f).testTag(CONTROL_UNLOCK_TAG), onClick = unlock::start)
            else Action(Icons.Filled.Lock, stringResource(R.string.control_lock), enabled = s != null && !s.locked,
                Modifier.weight(1f).testTag(CONTROL_LOCK_TAG)) { onCommand(ComputerCommand.Lock) }
        }
        unlock?.message?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        if (s != null && unlock != null && s.unlock == false) UnlockSetup(s.locked) { onCommand(ComputerCommand.UnlockSetup) }
        else if (s?.locked == true && s.unlock == null) Hint(R.string.control_unlock_hint)
        if (unlock?.saved == true) TextButton(onClick = unlock::forget, enabled = !unlock.busy,
            modifier = Modifier.heightIn(min = 48.dp).testTag(CONTROL_FORGET_TAG)) { Text(stringResource(R.string.unlock_forget)) }
        TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp).testTag(CONTROL_EDIT_TAG)) {
            Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.control_edit))
        }
    }
}

@Composable
private fun Hint(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Once per Mac, in front of it: only there can the permission be given. */
@Composable
private fun UnlockSetup(locked: Boolean, onSetup: () -> Unit) {
    var asked by remember { mutableStateOf(false) }
    Column {
        Hint(if (locked) R.string.unlock_setup_locked else if (asked) R.string.unlock_setup_asked else R.string.unlock_setup_hint)
        if (!locked) TextButton(onClick = { asked = true; onSetup() }, modifier = Modifier.heightIn(min = 48.dp).testTag(CONTROL_SETUP_TAG)) {
            Text(stringResource(R.string.unlock_setup))
        }
    }
}

@Composable
private fun Volume(volume: Int?, muted: Boolean?, ready: Boolean, onCommand: (ComputerCommand) -> Unit) {
    // While the finger is on the slider only the finger counts; the computer gets the value where it lets go.
    var dragged by remember { mutableStateOf<Float?>(null) }
    val shown = dragged?.roundToInt() ?: volume
    val label = stringResource(R.string.control_volume)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                when {
                    !ready -> ""
                    shown == null -> stringResource(R.string.control_volume_elsewhere)
                    muted == true && dragged == null -> stringResource(R.string.control_muted)
                    else -> stringResource(R.string.control_percent, shown)
                },
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconToggleButton(
                checked = muted == true, onCheckedChange = { onCommand(ComputerCommand.Mute(it)) },
                enabled = muted != null, modifier = Modifier.testTag(CONTROL_MUTE_TAG),
            ) {
                Icon(if (muted == true) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = stringResource(R.string.control_mute))
            }
            Step(Icons.Filled.Remove, R.string.control_quieter, volume != null && volume > 0, CONTROL_DOWN_TAG) {
                onCommand(ComputerCommand.Volume(((volume ?: 0) - VOLUME_STEP).coerceAtLeast(0)))
            }
            Slider(
                value = dragged ?: (volume ?: 0).toFloat(), valueRange = 0f..100f, enabled = volume != null,
                onValueChange = { dragged = it },
                onValueChangeFinished = { dragged?.let { onCommand(ComputerCommand.Volume(it.roundToInt())) }; dragged = null },
                modifier = Modifier.weight(1f).testTag(CONTROL_VOLUME_TAG).semantics { contentDescription = label },
            )
            Step(Icons.Filled.Add, R.string.control_louder, volume != null && (volume < 100 || muted == true), CONTROL_UP_TAG) {
                onCommand(ComputerCommand.Volume(((volume ?: 0) + VOLUME_STEP).coerceAtMost(100)))
            }
        }
    }
}

@Composable
private fun Step(icon: ImageVector, label: Int, enabled: Boolean, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(tag)) {
        Icon(icon, contentDescription = stringResource(label))
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 56.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, maxLines = 2)
    }
}
