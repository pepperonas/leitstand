package io.celox.leitstand.update

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class UpdateCheckStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = UpdateCheckStore(context)

    private fun check(installed: String = "0.3.0", answer: () -> String?) =
        UpdateChecker.check(context, store, { answer() }, installed)

    @Test
    fun `the check is on until someone switches it off, and off stays off`() {
        assertTrue(store.enabled)
        store.enabled = false
        assertFalse(store.enabled)
        assertFalse(UpdateCheckStore(context).enabled)
    }

    @Test
    fun `switched off, a check asks nobody`() {
        store.enabled = false
        var asked = 0
        assertEquals(UpdatePolicy.Outcome.DISABLED, check { asked++; "v9.9.9" })
        assertEquals(0, asked)
        assertNull(UpdateChecker.bannerVersion(store, "0.3.0"))
    }

    @Test
    fun `an answered check is remembered with its time, a failed one is not`() {
        check { null }
        assertEquals(0L, store.checkedAt)
        check { "garbage" }
        assertEquals(0L, store.checkedAt)
        assertNull(store.latestSeen)
        check { "v9.9.9" }
        assertTrue(store.checkedAt > 0)
        assertEquals("9.9.9", UpdateChecker.bannerVersion(store, "0.3.0"))
    }

    @Test
    fun `forgetting the findings forgets the time too`() {
        check { "v9.9.9" }
        store.clearFindings()
        assertEquals(0L, store.checkedAt)
        assertNull(store.latestSeen)
        assertNull(store.notifiedVersion)
    }

    @Test
    fun `a new version is notified once, and only when the notification could be shown`() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val nm = shadowOf(manager)
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(UpdatePolicy.Outcome.NOTIFY, check { "v9.9.9" })
        assertEquals(0, nm.allNotifications.size)
        assertNull("not shown, so not told", store.notifiedVersion)

        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(UpdatePolicy.Outcome.NOTIFY, check { "v9.9.9" })
        assertEquals(1, nm.allNotifications.size)
        assertEquals("v9.9.9", store.notifiedVersion)

        manager.cancelAll()
        assertEquals(UpdatePolicy.Outcome.ALREADY_NOTIFIED, check { "v9.9.9" })
        assertEquals(0, nm.allNotifications.size)
    }

    @Test
    fun `switched off while the answer was on its way - nothing is kept, nobody is told`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = shadowOf(context.getSystemService(NotificationManager::class.java))
        check { store.enabled = false; "v9.9.9" }
        assertNull(store.latestSeen)
        assertEquals(0L, store.checkedAt)
        assertNull(store.notifiedVersion)
        assertEquals(0, nm.allNotifications.size)
    }

    @Test
    fun `a pre-release is remembered as an answer but never offered`() {
        assertEquals(UpdatePolicy.Outcome.UP_TO_DATE, check { "v9.9.9-rc.1" })
        assertNull(UpdateChecker.bannerVersion(store, "0.3.0"))
    }

    @Test
    fun `changes emit on every write`() = runTest {
        val seen = mutableListOf<Int>()
        val job = launch { store.changes().take(3).toList(seen) }
        testScheduler.advanceUntilIdle()
        store.recordLatest("v1.0.0")
        shadowOf(android.os.Looper.getMainLooper()).idle()
        store.enabled = false
        shadowOf(android.os.Looper.getMainLooper()).idle()
        testScheduler.advanceUntilIdle()
        job.join()
        assertEquals(listOf(0, 1, 2), seen)
        assertEquals(0, store.changes().first())
    }

    @Test
    fun `the self-update flag is read once`() {
        assertFalse(SelfUpdateMarker.consume(context))
        SelfUpdateMarker.set(context)
        assertTrue(SelfUpdateMarker.consume(context))
        assertFalse(SelfUpdateMarker.consume(context))
    }

    @Test
    fun `the preference files carry this app's names`() {
        assertEquals("leitstand_updates", UpdateCheckStore.PREFS)
        assertEquals("leitstand_self_update", SelfUpdateMarker.PREFS)
        assertEquals("leitstand-update-check", UpdateScheduler.PERIODIC_WORK)
        assertEquals("leitstand-update-check-now", UpdateScheduler.IMMEDIATE_WORK)
    }
}
