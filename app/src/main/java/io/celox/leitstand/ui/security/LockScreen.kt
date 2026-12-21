package io.celox.leitstand.ui.security

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R

const val LOCK_SCREEN_TAG = "lock-screen"
const val LOCK_UNLOCK_TAG = "lock-unlock"

/**
 * Covers the whole app while it is locked: opaque, swallows every touch, and Back leaves the app
 * instead of reaching the screen underneath. Asks for the fingerprint once on its own; after a
 * cancel the button asks again.
 */
@Composable
fun LockScreen(
    onUnlock: (onResult: (AuthResult) -> Unit) -> Unit,
    onLeave: () -> Unit,
    available: Boolean = true,
) {
    var failed by remember { mutableStateOf(false) }
    val ask = { onUnlock { r -> failed = r == AuthResult.Failed } }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        keyboard?.hide() // a field that had focus is gone, its keyboard must go too
        ask()
    }
    BackHandler(onBack = onLeave)
    Box(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .testTag(LOCK_SCREEN_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(112.dp).clip(RoundedCornerShape(28.dp))) {
                Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.lock_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(
                    when {
                        !available -> R.string.lock_settings_unavailable
                        failed -> R.string.lock_failed
                        else -> R.string.lock_body
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = ask, modifier = Modifier.heightIn(min = 48.dp).testTag(LOCK_UNLOCK_TAG)) {
                Icon(Icons.Filled.Fingerprint, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.lock_unlock))
            }
        }
    }
}

/** Wires [LockScreen] to Android's prompt for the activity it is shown in. */
@Composable
fun AppLockGate(onUnlocked: () -> Unit, onLeave: () -> Unit) {
    val context = LocalContext.current
    val activity = context.findFragmentActivity()
    var canAuthenticate by remember { mutableStateOf(Authenticator.available(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(context) {
        canAuthenticate = Authenticator.available(context)
        onPauseOrDispose { }
    }
    val title = stringResource(R.string.lock_prompt_title)
    LockScreen(
        onUnlock = { report ->
            val okNow = Authenticator.available(context)
            canAuthenticate = okNow
            if (activity == null || !okNow) report(AuthResult.Failed)
            else Authenticator.prompt(activity, title, null) { r ->
                if (r == AuthResult.Success) onUnlocked()
                report(r)
            }
        },
        onLeave = onLeave,
        available = canAuthenticate,
    )
}
