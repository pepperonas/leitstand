package io.celox.leitstand.ui.iterm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MirrorDisplayPrefsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun defaultsWithoutAStoredValue() {
        val p = MirrorDisplayPrefs(context)
        assertEquals("Auto-Format is on until switched off", true, p.phoneFormat)
        assertEquals(MirrorDisplayPrefs.DEFAULT_PHONE_FONT, p.phoneFont, 0f)
        assertEquals(1f, p.desktopZoom, 0f)
    }

    @Test fun chosenSizesSurviveANewInstance() {
        MirrorDisplayPrefs(context).apply { phoneFormat = false; phoneFont = 13.5f; desktopZoom = 1.4f }
        val again = MirrorDisplayPrefs(context)
        assertEquals("switched off stays off", false, again.phoneFormat)
        assertEquals(13.5f, again.phoneFont, 0f)
        assertEquals(1.4f, again.desktopZoom, 0f)
        assertEquals(true, context.getSharedPreferences(MirrorDisplayPrefs.PREFS, Context.MODE_PRIVATE).contains("phone_font"))
    }

    @Test fun outOfRangeValuesAreClamped() {
        val p = MirrorDisplayPrefs(context)
        p.phoneFont = 99f
        assertEquals(MirrorLayout.MAX_FONT, MirrorDisplayPrefs(context).phoneFont, 0f)
        p.phoneFont = 1f
        assertEquals(MirrorLayout.MIN_FONT, MirrorDisplayPrefs(context).phoneFont, 0f)
        p.desktopZoom = 50f
        assertEquals(MirrorDisplayPrefs.MAX_ZOOM, MirrorDisplayPrefs(context).desktopZoom, 0f)
    }
}
