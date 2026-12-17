package io.celox.leitstand.ui.iterm

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TabMoveTest {
    private fun t(id: String, window: Int, tab: Int) = ItermTab(id, window, tab, id, null, Tool.Claude, Status.Done, 80, 24)

    @Test fun aStepSkipsPanesOfTheSameTab() {
        val tabs = listOf(t("A", 0, 0), t("B", 0, 1), t("B2", 0, 1), t("C", 1, 0))
        assertEquals(TabMoveStep("B2", "A", before = true), TabMove.step(tabs, "B2", up = true))
        assertEquals(TabMoveStep("B", "C", before = false), TabMove.step(tabs, "B", up = false))
        assertEquals(TabMoveStep("C", "B2", before = true), TabMove.step(tabs, "C", up = true))
        assertNull(TabMove.step(tabs, "A", up = true))
        assertNull(TabMove.step(tabs, "C", up = false))
        assertNull(TabMove.step(tabs, "nope", up = true))
    }

    /** iTerm2 shows "Build (claude)"; the rename field starts with "Build". */
    @Test fun theJobSuffixIsNotPartOfTheName() {
        assertEquals("Build", TabMove.withoutJob("Build (claude)"))
        assertEquals("fix flaky test", TabMove.withoutJob("fix flaky test (-zsh)"))
        assertEquals("Release (v2)", TabMove.withoutJob("Release (v2)"))
        assertEquals("(claude)", TabMove.withoutJob("(claude)"))
        assertEquals("Plain", TabMove.withoutJob(" Plain "))
    }

    @Test fun foldStateIsKeptPerHost() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val p = TabListPrefs(ctx)
        assertEquals(emptySet<Long>(), p.collapsed())
        p.setCollapsed(3, true); p.setCollapsed(5, true); p.setCollapsed(3, false)
        assertEquals(setOf(5L), TabListPrefs(ctx).collapsed())
    }
}
