package io.celox.leitstand.ui.iterm

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.LaunchPrefs
import io.celox.leitstand.iterm.DirEntry
import io.celox.leitstand.iterm.DirsResult
import io.celox.leitstand.iterm.LaunchResult
import io.celox.leitstand.iterm.Tool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class AgentLaunchModelTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val prefs = LaunchPrefs(ctx)
    // Most tests here are about the warning, which only commands without confirmations get.
    private val commands = AgentCommands(ctx).apply { setUnattended(true) }
    /** Stands in for the view model's scope; the UI's scope is separate. */
    private val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var now = 1_000L
    private val calls = AtomicInteger()
    private var dirs: suspend (String) -> DirsResult = { DirsResult.Ok("/Users/m", listOf(DirEntry("p", "/Users/m/p"))) }
    private var launchResult: suspend () -> LaunchResult = { LaunchResult.Ok("T1") }

    @After fun tearDown() { vmScope.cancel() }

    private fun model() = AgentLaunchModel(
        hostId = 1, prefs = prefs, commands = commands,
        loadDirs = { dirs(it) },
        launch = { _, _ -> calls.incrementAndGet(); launchResult() },
        scope = vmScope, clock = { now },
    )

    private suspend fun AgentLaunchModel.loaded() = withTimeout(5_000) { state.first { it.listing is Listing.Loaded } }

    @Test fun theLaunchSurvivesTheCallersScope() = runBlocking {
        prefs.setWarned(1)
        val gate = CompletableDeferred<LaunchResult>()
        launchResult = { gate.await() }
        val m = model()
        m.loaded()
        m.pick("/Users/m/p")
        // The UI calls from its own scope, which then dies (rotation, back, sheet swiped away).
        val ui = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        ui.launch { m.choose(Tool.Claude) }.join()
        ui.cancel()
        assertTrue(m.state.value.launching)
        gate.complete(LaunchResult.Ok("T9"))
        assertEquals("T9", withTimeout(5_000) { m.launched.first { it != null } })
        assertEquals(1, calls.get())
        assertEquals(listOf("/Users/m/p"), prefs.recent(1))
    }

    @Test fun twoTapsMakeOneRequest() = runBlocking {
        prefs.setWarned(1)
        val gate = CompletableDeferred<LaunchResult>()
        launchResult = { gate.await() }
        val m = model()
        m.loaded()
        m.pick("/Users/m/p")
        m.choose(Tool.Codex)
        m.choose(Tool.Codex)
        m.choose(Tool.Claude)
        gate.complete(LaunchResult.Ok("T1"))
        withTimeout(5_000) { m.launched.first { it != null } }
        assertEquals(1, calls.get())
    }

    @Test fun theResultIsConsumedExactlyOnce() = runBlocking {
        prefs.setWarned(1)
        val m = model()
        m.loaded()
        m.pick("/Users/m/p")
        m.choose(Tool.Claude)
        withTimeout(5_000) { m.launched.first { it != null } }
        assertEquals("T1", m.consumeLaunched())
        assertNull(m.consumeLaunched())
        assertNull(m.launched.value)
    }

    @Test fun confirmIsIgnoredRightAfterTheWarningAppears() = runBlocking {
        val m = model()
        m.loaded()
        m.pick("/Users/m/p")
        m.choose(Tool.Claude)
        assertEquals(Tool.Claude, m.state.value.warningFor)
        now += AgentLaunchModel.CONFIRM_GUARD_MS - 1
        m.confirmWarning() // the second tap of a fast double tap on the tool button
        assertEquals(Tool.Claude, m.state.value.warningFor)
        assertEquals(0, calls.get())
        now += 1
        m.confirmWarning()
        m.confirmWarning() // double tap on confirm
        withTimeout(5_000) { m.launched.first { it != null } }
        assertEquals(1, calls.get())
        assertTrue(prefs.warned(1))
    }

    @Test fun aLaunchTimeoutSaysItIsUnclearAndALateReplyStillOpensTheTab() = runBlocking {
        prefs.setWarned(1)
        val late = CompletableDeferred<String?>()
        launchResult = { LaunchResult.Timeout(late) }
        val m = model()
        m.loaded()
        m.pick("/Users/m/p")
        m.choose(Tool.Claude)
        withTimeout(5_000) { m.state.first { !it.launching && it.error != null } }
        assertEquals(io.celox.leitstand.R.string.agent_launch_unclear, m.state.value.error!!.id)
        late.complete("T3")
        assertEquals("T3", withTimeout(5_000) { m.launched.first { it != null } })
        assertNull(m.state.value.error)
    }

    @Test fun closingTheSheetDropsALateReplySilently() = runBlocking {
        prefs.setWarned(1)
        val late = CompletableDeferred<String?>()
        launchResult = { LaunchResult.Timeout(late) }
        val m = model()
        m.loaded()
        m.pick("/Users/m/p")
        m.choose(Tool.Claude)
        withTimeout(5_000) { m.state.first { !it.launching && it.error != null } }
        m.closed()
        late.complete("T3")
        delay(200)
        assertNull(m.launched.value)
    }

    @Test fun theSheetCannotBeClosedWhileLaunching() = runBlocking {
        prefs.setWarned(1)
        val gate = CompletableDeferred<LaunchResult>()
        launchResult = { gate.await() }
        val m = model()
        m.loaded()
        m.pick("/Users/m/p")
        m.choose(Tool.Claude)
        assertFalse(m.canClose())
        gate.complete(LaunchResult.Ok("T1"))
        withTimeout(5_000) { m.state.first { !it.launching } }
        assertTrue(m.canClose())
    }

    @Test fun theBaseFolderIsSavedOnlyWhenItLoaded() = runBlocking {
        val m = model()
        m.loaded()
        dirs = { DirsResult.Failed("no_such_dir") }
        m.applyBase("~/nope")
        withTimeout(5_000) { m.state.first { it.listing is Listing.Problem } }
        assertEquals("~", prefs.baseDir(1))
        dirs = { DirsResult.Ok("/Users/m/claude", emptyList()) }
        m.applyBase("~/claude")
        withTimeout(5_000) { m.state.first { (it.listing as? Listing.Loaded)?.base == "/Users/m/claude" } }
        assertEquals("~/claude", prefs.baseDir(1))
    }

    @Test fun openingAgainStartsAtTheFoldersAndClearsTheError() = runBlocking {
        prefs.setWarned(1)
        launchResult = { LaunchResult.Failed("internal") }
        val m = model()
        m.open(1) // the tap that created it
        m.loaded()
        m.pick("/Users/m/p")
        m.choose(Tool.Claude)
        withTimeout(5_000) { m.state.first { it.error != null } }
        m.closed()
        m.open(1) // the same open seen again (rotation) changes nothing
        assertEquals("/Users/m/p", m.state.value.folder)
        m.open(2)
        assertNull(m.state.value.folder)
        assertNull(m.state.value.error)
    }
}
