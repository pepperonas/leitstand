package io.celox.leitstand

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import android.os.Looper

/** The process lifecycle drives the app's pace: fast in front, slow behind. */
@RunWith(AndroidJUnit4::class)
class AppInFrontTest {
    @Test fun theAppIsInFrontBetweenStartAndStop() {
        val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
        val owner = ProcessLifecycleOwner.get().lifecycle as androidx.lifecycle.LifecycleRegistry
        owner.handleLifecycleEvent(Lifecycle.Event.ON_START)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(true, app.container.appInFront.value)
        owner.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(false, app.container.appInFront.value)
    }
}
