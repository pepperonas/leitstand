package io.celox.leitstand.status

import android.app.Application
import android.content.Intent
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.MainActivity
import io.celox.leitstand.R
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "de")
class AgentStatusTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()

    private fun tab(id: String, st: Status) = ItermTab(id, 0, 0, "secret-title", "/Users/m/secret", Tool.Claude, st, 80, 24)

    @Test fun countsWaitingAndRunningOverAllHosts() {
        val s = AgentSummary.of(mapOf(1L to listOf(tab("a", Status.Waiting), tab("b", Status.Running)), 2L to listOf(tab("c", Status.Running))), 5)
        assertEquals(AgentSummary.Kind.Waiting, s.kind)
        assertEquals(1, s.waiting); assertEquals(2, s.running)
        assertEquals(1L to "a", s.onlyWaiting)
        val two = AgentSummary.of(mapOf(1L to listOf(tab("a", Status.Waiting)), 2L to listOf(tab("c", Status.Waiting))), 5)
        assertNull("two waiting: no single tab to jump to", two.onlyWaiting)
        assertEquals(AgentSummary.Kind.Quiet, AgentSummary.of(mapOf(1L to listOf(tab("d", Status.Done))), 5).kind)
        assertEquals(AgentSummary.Kind.Offline, AgentSummary.of(emptyMap(), 5).kind)
    }

    @Test fun backgroundWorkCountsAsRunning() {
        val busy = tab("a", Status.Done).copy(hint = "background")
        val s = AgentSummary.of(mapOf(1L to listOf(busy, tab("b", Status.Done))), 5)
        assertEquals(1, s.running); assertEquals(AgentSummary.Kind.Running, s.kind)
    }

    @Test fun onlyRealChangesArePushed() {
        val pushed = mutableListOf<AgentSummary>()
        val st = AgentStatus { pushed += it }
        st.update(AgentSummary(true, 1, 0, null, at = 10))
        st.update(AgentSummary(true, 1, 0, null, at = 20)) // same content, newer time
        st.update(AgentSummary(true, 0, 1, null, at = 30))
        assertEquals(listOf(10L, 30L), pushed.map { it.at })
    }

    @Test fun texts() {
        val w = AgentSummary(true, 2, 1, null, at = 0)
        assertEquals("2 Agenten warten auf dich", AgentStatusText.title(ctx, w))
        assertTrue(AgentStatusText.sub(ctx, AgentSummary(true, 2, 3)).startsWith("3 weitere arbeiten"))
        assertEquals("1 Agent arbeitet", AgentStatusText.title(ctx, AgentSummary(true, 0, 1)))
        assertEquals("Nicht verbunden", AgentStatusText.title(ctx, AgentSummary.OFFLINE))
        assertEquals("2 warten", AgentStatusText.short(ctx, w))
        assertEquals("1 wartet", AgentStatusText.short(ctx, AgentSummary(true, 1, 0)))
        assertTrue(AgentStatusText.sub(ctx, AgentSummary(true, 1, 1)).startsWith("1 weiterer arbeitet"))
    }

    @Test fun theWidgetShowsCountsOnlyAndOpensTheOneWaitingTab() {
        val s = AgentSummary(true, 1, 0, 7L to "tab-9", at = 0)
        val root = AgentWidget.views(ctx, s).apply(ctx, FrameLayout(ctx))
        val title = root.findViewById<TextView>(R.id.widget_title).text.toString()
        val sub = root.findViewById<TextView>(R.id.widget_sub).text.toString()
        assertEquals("1 Agent wartet auf dich", title)
        assertFalse("no host or folder on the home screen", (title + sub).contains("secret"))

        root.findViewById<android.view.View>(R.id.widget_root).performClick()
        val started: Intent = shadowOf(ctx).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals(7L, started.getLongExtra(MainActivity.EXTRA_MIRROR_HOST_ID, -1))
        assertEquals("tab-9", started.getStringExtra(MainActivity.EXTRA_MIRROR_TAB_ID))
    }

    @Test fun withSeveralWaitingTheWidgetOpensTheApp() {
        val i = AgentStatusText.openIntent(ctx, AgentSummary(true, 2, 0, null))
        assertFalse(i.hasExtra(MainActivity.EXTRA_MIRROR_HOST_ID))
    }
}
