package io.celox.leitstand.ui.iterm

import android.content.Context
import androidx.core.content.edit

/**
 * The mirror's chosen text sizes (pinch to zoom) and whether „Handy-Format“ is active: the
 * „Handy-Format“ font, the zoom on top of the fitted Mac-size font, and the last format toggle.
 * Not secret, hence not in StorageNames / not excluded from backups.
 */
class MirrorDisplayPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var phoneFormat: Boolean
        get() = prefs.getBoolean(KEY_PHONE_FORMAT, false)
        set(value) = prefs.edit { putBoolean(KEY_PHONE_FORMAT, value) }

    var phoneFont: Float
        get() = prefs.getFloat(KEY_PHONE_FONT, DEFAULT_PHONE_FONT).coerceIn(MirrorLayout.MIN_FONT, MirrorLayout.MAX_FONT)
        set(value) = prefs.edit { putFloat(KEY_PHONE_FONT, value.coerceIn(MirrorLayout.MIN_FONT, MirrorLayout.MAX_FONT)) }

    var desktopZoom: Float
        get() = prefs.getFloat(KEY_ZOOM, 1f).coerceIn(MIN_ZOOM, MAX_ZOOM)
        set(value) = prefs.edit { putFloat(KEY_ZOOM, value.coerceIn(MIN_ZOOM, MAX_ZOOM)) }

    var terminalFont: Float
        get() = prefs.getFloat(KEY_TERMINAL_FONT, DEFAULT_TERMINAL_FONT).coerceIn(MirrorLayout.MIN_FONT, MirrorLayout.MAX_FONT)
        set(value) = prefs.edit { putFloat(KEY_TERMINAL_FONT, value.coerceIn(MirrorLayout.MIN_FONT, MirrorLayout.MAX_FONT)) }

    companion object {
        const val PREFS = "leitstand_mirror"
        private const val KEY_PHONE_FORMAT = "phone_format"
        private const val KEY_PHONE_FONT = "phone_font"
        private const val KEY_ZOOM = "desktop_zoom"
        private const val KEY_TERMINAL_FONT = "terminal_font"
        /** Density units; about 58 columns on a 1080 px wide phone. */
        const val DEFAULT_PHONE_FONT = 11f
        const val DEFAULT_TERMINAL_FONT = 13f
        const val MIN_ZOOM = 0.5f
        const val MAX_ZOOM = 3f
    }
}
