package io.celox.leitstand.ui.usage

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.LeitstandApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * User preference for showing the animated usage backdrop behind the host list and quota sheet.
 * Non-secret UI flag, hence not listed in `StorageNames`.
 */
class BackdropPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(enable: Boolean) {
        if (_enabled.value == enable) return
        _enabled.value = enable
        prefs.edit { putBoolean(KEY_ENABLED, enable) }
    }

    companion object {
        const val PREFS = "leitstand_backdrop"
        private const val KEY_ENABLED = "enabled"
    }
}

/** Live Compose flag from [BackdropPrefs]; defaults to true in isolated previews/tests without [LeitstandApp]. */
@Composable
fun rememberBackdropEnabled(): Boolean {
    val app = LocalContext.current.applicationContext as? LeitstandApp ?: return true
    return app.container.backdropPrefs.enabled.collectAsStateWithLifecycle().value
}
