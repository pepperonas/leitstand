package io.celox.leitstand.security

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppLockTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var now = 1_000_000L
    private fun lock() = AppLock(ctx) { now }

    @Test fun offByDefaultAndNeverLocks() {
        val l = lock()
        assertFalse(l.enabled.value)
        assertFalse(l.locked.value)
        l.onBackground(); now += 10 * AppLock.GRACE_MS; l.onForeground()
        assertFalse(l.locked.value)
    }

    @Test fun turningItOnDoesNotLockAtOnceButANewProcessStartsLocked() {
        val l = lock()
        l.setEnabled(true)
        assertFalse(l.locked.value)
        val again = lock()
        assertTrue(again.enabled.value)
        assertTrue(again.locked.value)
    }

    @Test fun aShortTripAwayDoesNotLockAMinuteDoes() {
        val l = lock().apply { setEnabled(true) }
        l.onBackground(); now += AppLock.GRACE_MS - 1; l.onForeground()
        assertFalse(l.locked.value)
        l.onBackground(); now += AppLock.GRACE_MS; l.onForeground()
        assertTrue(l.locked.value)
        l.unlocked()
        assertFalse(l.locked.value)
    }

    @Test fun foregroundWithoutABackgroundBeforeDoesNothing() {
        val l = lock().apply { setEnabled(true) }
        now += 10 * AppLock.GRACE_MS
        l.onForeground()
        assertFalse(l.locked.value)
    }

    @Test fun turningItOffUnlocks() {
        lock().setEnabled(true)
        val l = lock()
        assertTrue(l.locked.value)
        l.setEnabled(false)
        assertFalse(l.locked.value)
        assertFalse(lock().locked.value)
    }
}
