package io.celox.leitstand.iterm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BridgeHostsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun remembersAcrossInstances() {
        val a = BridgeHosts(context)
        a.remember(3); a.remember(5); a.forget(3)
        assertEquals(setOf(5L), a.ids.value)
        val b = BridgeHosts(context)
        assertTrue(b.has(5))
        assertFalse(b.has(3))
        assertTrue(context.getSharedPreferences(BridgeHosts.PREFS, Context.MODE_PRIVATE).contains("hosts"))
    }
}
