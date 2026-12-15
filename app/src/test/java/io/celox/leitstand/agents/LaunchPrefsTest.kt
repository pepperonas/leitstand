package io.celox.leitstand.agents

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LaunchPrefsTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun baseDirDefaultsToHomeAndIsPerHost() {
        val p = LaunchPrefs(ctx)
        assertEquals("~", p.baseDir(1))
        p.setBaseDir(1, "~/claude")
        assertEquals("~/claude", LaunchPrefs(ctx).baseDir(1))
        assertEquals("~", p.baseDir(2))
        p.setBaseDir(1, "  ")
        assertEquals("~", p.baseDir(1))
    }

    @Test fun recentIsMostRecentFirstWithoutDuplicatesAtMostEight() {
        val p = LaunchPrefs(ctx)
        (1..10).forEach { p.addRecent(1, "/Users/m/p$it") }
        p.addRecent(1, "/Users/m/p5")
        val r = LaunchPrefs(ctx).recent(1)
        assertEquals(8, r.size)
        assertEquals(listOf("/Users/m/p5", "/Users/m/p10", "/Users/m/p9", "/Users/m/p8", "/Users/m/p7", "/Users/m/p6", "/Users/m/p4", "/Users/m/p3"), r)
        assertEquals(emptyList<String>(), p.recent(2))
        p.addRecent(2, "/Users/m/it's \"odd\"\nname")
        assertEquals(listOf("/Users/m/it's \"odd\"\nname"), LaunchPrefs(ctx).recent(2))
    }

    @Test fun warnedIsRememberedPerHost() {
        val p = LaunchPrefs(ctx)
        assertFalse(p.warned(1))
        p.setWarned(1)
        assertTrue(LaunchPrefs(ctx).warned(1))
        assertFalse(p.warned(2))
    }

    @Test fun forgetDropsAHostsPrefs() {
        val p = LaunchPrefs(ctx)
        p.setBaseDir(3, "~/x"); p.addRecent(3, "/x"); p.setWarned(3)
        p.forget(3)
        assertEquals("~", p.baseDir(3)); assertEquals(emptyList<String>(), p.recent(3)); assertFalse(p.warned(3))
    }
}
