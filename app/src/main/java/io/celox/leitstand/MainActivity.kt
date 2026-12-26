package io.celox.leitstand

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.fragment.app.FragmentActivity
import io.celox.leitstand.images.shareUris
import io.celox.leitstand.ui.AppNav
import io.celox.leitstand.ui.security.AppLockGate
import io.celox.leitstand.ui.theme.LeitstandTheme

/** A [FragmentActivity] (not just a ComponentActivity) because Android's unlock prompt needs one. */
class MainActivity : FragmentActivity() {
    /** Counts the shares handled by this instance; AppNav returns to the host list on each. Not saved: recreation does not replay. */
    private var shareSignal by mutableIntStateOf(0)
    private var sessionTarget by mutableStateOf<String?>(null)
    private var mirrorTarget by mutableStateOf<Pair<Long, String>?>(null)
    private var navSignal by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            navSignal = savedInstanceState.getInt(STATE_NAV_SIGNAL, 0)
            shareSignal = savedInstanceState.getInt(STATE_SHARE_SIGNAL, 0)
        }
        // Before the screens exist: Navigation reads the activity's intent when it builds them.
        intent?.let(::dropNavigation)
        sessionTarget = sessionIdFrom(intent)
        mirrorTarget = mirrorTargetFrom(intent)
        // A recreated activity gets the original intent again: its share was handled the first time.
        if (savedInstanceState == null) intent?.let(::handleShare)
        val lock = container.appLock
        setContent {
            val enabled by lock.enabled.collectAsState()
            val locked by lock.locked.collectAsState()
            // With the lock on, Recents shows no screen content: Android 13+ has a switch for exactly
            // that; older versions only have FLAG_SECURE (which also blocks screenshots).
            LaunchedEffect(enabled) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(!enabled)
                else if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            // While locked the app's screens are not composed at all: dialogs, sheets and menus are
            // windows of their own and would otherwise sit above the lock screen. Their state is kept
            // and comes back on unlock (navigation, scroll positions, typed text).
            val saved = rememberSaveableStateHolder()
            LeitstandTheme {
                if (locked) {
                    AppLockGate(onUnlocked = lock::unlocked, onLeave = { moveTaskToBack(true) })
                } else {
                    saved.SaveableStateProvider("app") {
                        AppNav(
                            initialSessionId = sessionTarget,
                            initialMirror = mirrorTarget,
                            navSignal = navSignal,
                            shareSignal = shareSignal,
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_NAV_SIGNAL, navSignal)
        outState.putInt(STATE_SHARE_SIGNAL, shareSignal)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        dropNavigation(intent)
        // Replaces the launch intent, so a later recreation does not see a stale one.
        setIntent(intent)
        handleShare(intent)
        val newSession = sessionIdFrom(intent)
        val newMirror = mirrorTargetFrom(intent)
        if (newSession != null || newMirror != null) {
            sessionTarget = newSession
            mirrorTarget = newMirror
            navSignal++
        }
    }

    /** Images other apps share: kept process-wide until the user opens a session. Anything else is ignored. */
    private fun handleShare(intent: Intent) {
        // Reopened from Recents: the task's root intent is the old SEND, already handled.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val shared = shareUris(intent, packageName)
        if (shared.uris.isEmpty()) return
        container.pendingShare.offer(shared.uris, shared.truncated)
        shareSignal++
    }

    companion object {
        /** Opens the terminal of this running session (used by the session notification). */
        const val EXTRA_SESSION_ID = "io.celox.leitstand.SESSION_ID"
        /** Opens the mirror of this waiting agent tab (used by the waiting-agent notification). */
        const val EXTRA_MIRROR_HOST_ID = "io.celox.leitstand.MIRROR_HOST_ID"
        const val EXTRA_MIRROR_TAB_ID = "io.celox.leitstand.MIRROR_TAB_ID"
        private const val STATE_NAV_SIGNAL = "state_nav_signal"
        private const val STATE_SHARE_SIGNAL = "state_share_signal"
    }
}

/**
 * Navigation follows a route in an intent's address or extras by itself, so any app could open any
 * screen here (a file of a host, for one). Nothing of this app uses that: it is taken out.
 */
internal fun dropNavigation(intent: Intent) {
    if (intent.data != null) intent.setDataAndType(null, intent.type)
    try {
        intent.extras?.keySet().orEmpty().filter { it.startsWith("android-support-nav:") }.forEach(intent::removeExtra)
    } catch (_: RuntimeException) {
        intent.replaceExtras(null as Bundle?) // cannot be read, by Navigation neither
    }
}

/**
 * The session to open, or null. Any app can send this exported activity an intent, and reading one
 * extra unparcels the whole bundle: a bundle that cannot be read counts as no extra.
 */
internal fun sessionIdFrom(intent: Intent?): String? = try {
    if (intent == null || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) null
    else intent.getStringExtra(MainActivity.EXTRA_SESSION_ID)
} catch (_: RuntimeException) {
    null
}

/** The mirrored tab `(hostId to tabId)` to open from a notification intent, or null. Poison-safe. */
internal fun mirrorTargetFrom(intent: Intent?): Pair<Long, String>? = try {
    if (intent == null ||
        (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0 ||
        !intent.hasExtra(MainActivity.EXTRA_MIRROR_HOST_ID)
    ) null
    else {
        val hostId = intent.getLongExtra(MainActivity.EXTRA_MIRROR_HOST_ID, -1L)
        val tabId = intent.getStringExtra(MainActivity.EXTRA_MIRROR_TAB_ID)
        if (hostId > 0L && !tabId.isNullOrEmpty()) hostId to tabId else null
    }
} catch (_: RuntimeException) {
    null
}
