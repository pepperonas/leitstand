package io.celox.leitstand.ui.iterm

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.LaunchPrefs
import io.celox.leitstand.iterm.DirEntry
import io.celox.leitstand.iterm.DirsResult
import io.celox.leitstand.iterm.LaunchResult
import io.celox.leitstand.iterm.MkdirResult
import io.celox.leitstand.iterm.Tool
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class AgentLaunchSheetTest {
    @get:Rule val compose = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val vmScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
    private var now = 10_000L
    @org.junit.After fun tearDown() { vmScope.coroutineContext[kotlinx.coroutines.Job]!!.cancel() }
    private val prefs = LaunchPrefs(ctx)
    // Most tests here are about the warning, which only commands without confirmations get.
    private val commands = AgentCommands(ctx).apply { setUnattended(true) }
    private val asked = mutableListOf<String>()
    private val launched = mutableListOf<Pair<String, String>>()
    private val opened = mutableListOf<String>()
    private var dirs: (String) -> DirsResult = { base ->
        DirsResult.Ok("/Users/m", listOf(DirEntry("beta", "/Users/m/beta"), DirEntry("Alpha proj", "/Users/m/Alpha proj")))
    }
    private var launchResult: suspend () -> LaunchResult = { LaunchResult.Ok("T1") }
    private val createdDirs = mutableListOf<Pair<String, String>>()
    private var mkdirResult: suspend (String, String) -> MkdirResult = { parent, name ->
        createdDirs += parent to name
        MkdirResult.Ok("$parent/$name")
    }

    private fun model(load: suspend (String) -> DirsResult = { asked += it; dirs(it) }) = AgentLaunchModel(
        hostId = 1, prefs = prefs, commands = commands,
        loadDirs = load,
        launch = { cwd, cmd -> launched += cwd to cmd; launchResult() },
        scope = vmScope, clock = { now },
        createDir = { parent, name -> mkdirResult(parent, name) },
    )

    private lateinit var m: AgentLaunchModel

    /** Stands in for the host screen: navigates once per started tab. */
    private fun show() {
        m = model()
        compose.setContent {
            AgentLaunchContent(m)
            val tab by m.launched.collectAsState()
            LaunchedEffect(tab) { if (tab != null) m.consumeLaunched()?.let { opened += it } }
        }
    }

    private fun tapTwice(node: androidx.compose.ui.test.SemanticsNodeInteraction) {
        val click = node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!
        compose.runOnIdle { click(); click() }
    }

    @Test fun listsFoldersThenToolsWithTheirCommands() {
        show()
        compose.onNodeWithText("beta").assertIsDisplayed()
        compose.onNodeWithText("Alpha proj").performClick()
        compose.onNodeWithText("/Users/m/Alpha proj").assertIsDisplayed()
        compose.onNodeWithText("claude --dangerously-skip-permissions").assertIsDisplayed()
        compose.onNodeWithText("codex --dangerously-bypass-approvals-and-sandbox").assertIsDisplayed()
        compose.onNodeWithText("agy --mode=accept-edits --dangerously-skip-permissions").assertIsDisplayed()
        compose.onNodeWithText("Open tab only").assertIsDisplayed()
        assertEquals(listOf("~"), asked)
    }

    @Test fun searchFiltersAndSaysWhenNothingMatches() {
        show()
        compose.onNodeWithTag(AGENT_SEARCH_TAG).performTextInput("alp")
        compose.onNodeWithText("Alpha proj").assertIsDisplayed()
        compose.onNodeWithText("beta").assertDoesNotExist()
        compose.onNodeWithTag(AGENT_SEARCH_TAG).performTextReplacement("zzz")
        compose.onNodeWithText("No folder matches", substring = true).assertIsDisplayed()
    }

    @Test fun emptyBaseSaysSo() {
        dirs = { DirsResult.Ok("/Users/m", emptyList()) }
        show()
        compose.onNodeWithText("No folders", substring = true).assertIsDisplayed()
    }

    @Test fun errorsAreSaidPlainly() {
        dirs = { DirsResult.Failed("outside_home") }
        show()
        compose.onNodeWithText("outside your home folder", substring = true).assertIsDisplayed()
    }

    @Test fun anOldHelperExplainsTheUpdateAndLetsTheUserCopyIt() {
        dirs = { DirsResult.HelperTooOld }
        show()
        compose.onNodeWithText("mac/install.sh", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(ITERM_COPY_INSTALL_TAG).performClick()
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        assertEquals(INSTALL_COMMAND, cm.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test fun loadingIsShownUntilTheFoldersArrive() {
        val gate = CompletableDeferred<DirsResult>()
        m = model(load = { gate.await() })
        compose.setContent { AgentLaunchContent(m) }
        compose.onNodeWithTag(AGENT_LOADING_TAG).assertIsDisplayed()
        gate.complete(DirsResult.Ok("/Users/m", listOf(DirEntry("x", "/Users/m/x"))))
        compose.onNodeWithText("x").assertIsDisplayed()
    }

    @Test fun changingTheBaseFolderReloadsAndIsRemembered() {
        show()
        compose.onNodeWithTag(AGENT_BASE_TAG).performClick()
        compose.onNodeWithTag(AGENT_BASE_FIELD_TAG).performTextReplacement("~/claude")
        compose.onNodeWithText("Apply").performClick()
        compose.waitUntil(5_000) { prefs.baseDir(1) == "~/claude" }
        assertEquals(listOf("~", "~/claude"), asked)
    }

    @Test fun firstAgentStartWarnsOnceThenLaunchesAndOpensTheTab() {
        show()
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithTag(agentToolTag(Tool.Claude)).performClick()
        compose.onNodeWithText("Agent without confirmations").assertIsDisplayed()
        assertTrue(launched.isEmpty())
        now += AgentLaunchModel.CONFIRM_GUARD_MS
        compose.onNodeWithText("Understood, start").performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(listOf("/Users/m/beta" to "claude --dangerously-skip-permissions"), launched)
        assertEquals(listOf("T1"), opened)
        assertTrue(prefs.warned(1))
        assertEquals(listOf("/Users/m/beta"), prefs.recent(1))
    }

    @Test fun anAgentThatAsksBeforeItActsStartsWithoutTheWarning() {
        commands.setUnattended(false)
        show()
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithText("claude").assertIsDisplayed()
        compose.onNodeWithTag(agentToolTag(Tool.Claude)).performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        compose.onNodeWithText("Agent without confirmations").assertDoesNotExist()
        assertEquals("/Users/m/beta" to "claude", launched.single())
        assertTrue(!prefs.warned(1)) // a later switch to „without confirmations“ still warns
    }

    @Test fun theWarningIsNotShownAgainOnThisHost() {
        prefs.setWarned(1)
        show()
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithTag(agentToolTag(Tool.Codex)).performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        compose.onNodeWithText("Agent without confirmations").assertDoesNotExist()
        assertEquals("codex --dangerously-bypass-approvals-and-sandbox", launched.single().second)
    }

    @Test fun aDoubleTapOnAToolButtonDoesNotConfirmTheWarning() {
        show()
        compose.onNodeWithText("beta").performClick()
        tapTwice(compose.onNodeWithTag(agentToolTag(Tool.Agy)))
        // The second tap may land on the dialog's confirm at once: ignored for a moment.
        compose.onNodeWithTag(AGENT_CONFIRM_TAG).performClick()
        compose.onNodeWithText("Agent without confirmations").assertIsDisplayed()
        assertTrue(launched.isEmpty())
    }

    @Test fun aDoubleTapOnConfirmStartsOnce() {
        val gate = CompletableDeferred<LaunchResult>()
        launchResult = { gate.await() }
        show()
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithTag(agentToolTag(Tool.Agy)).performClick()
        now += AgentLaunchModel.CONFIRM_GUARD_MS
        tapTwice(compose.onNodeWithTag(AGENT_CONFIRM_TAG))
        compose.onNodeWithText("Understood, start").assertDoesNotExist()
        compose.onNodeWithTag(agentToolTag(Tool.Agy)).assertIsNotEnabled()
        gate.complete(LaunchResult.Ok("T7"))
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(1, launched.size)
        assertEquals(listOf("T7"), opened)
    }

    @Test fun aDoubleTapOnAToolButtonStartsOnceWhenWarned() {
        prefs.setWarned(1)
        val gate = CompletableDeferred<LaunchResult>()
        launchResult = { gate.await() }
        show()
        compose.onNodeWithText("beta").performClick()
        tapTwice(compose.onNodeWithTag(agentToolTag(Tool.Claude)))
        gate.complete(LaunchResult.Ok("T8"))
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(1, launched.size)
    }

    @Test fun theLaunchGoesOnWhenTheSheetLeavesTheScreen() {
        prefs.setWarned(1)
        val gate = CompletableDeferred<LaunchResult>()
        launchResult = { gate.await() }
        var shown by mutableStateOf(true)
        m = model()
        compose.setContent { if (shown) AgentLaunchContent(m) }
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithTag(agentToolTag(Tool.Claude)).performClick()
        shown = false // rotation / back: the UI's scope is gone
        compose.waitForIdle()
        gate.complete(LaunchResult.Ok("T4"))
        compose.waitUntil(5_000) { m.launched.value != null }
        assertEquals("T4", m.consumeLaunched())
        assertEquals(1, launched.size)
    }

    @Test fun theFullCommandIsShownEvenWhenLong() {
        val long = "claude --dangerously-skip-permissions --append-system-prompt 'a very long prompt that does not fit on two lines of a phone screen at all, really not'"
        commands.set(Tool.Claude, long)
        show()
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithText(long).assertIsDisplayed()
        // Whether it wraps cannot be checked here: Robolectric lays such text out on one line, and
        // the layout the semantics report ignores maxLines (a 2-line limit still passes). Device
        // check: docs/e2e-checkliste.md §7b.
    }

    @Test fun aCutListSaysSo() {
        dirs = { DirsResult.Ok("/Users/m", listOf(DirEntry("x", "/Users/m/x")), truncated = true) }
        show()
        compose.onNodeWithTag(AGENT_TRUNCATED_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Only the first 500 folders", substring = true).assertIsDisplayed()
    }

    @Test fun aLaunchTimeoutIsCalledUnclear() {
        prefs.setWarned(1)
        launchResult = { LaunchResult.Timeout(CompletableDeferred()) }
        show()
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithTag(agentToolTag(Tool.Claude)).performClick()
        compose.onNodeWithText("Start unclear", substring = true).assertIsDisplayed()
    }

    @Test fun openTabOnlyNeedsNoWarning() {
        show()
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithTag(agentToolTag(Tool.Shell)).performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(listOf("/Users/m/beta" to ""), launched)
        assertTrue(!prefs.warned(1))
    }

    @Test fun recentFoldersStandOnTop() {
        prefs.addRecent(1, "/Users/m/older")
        prefs.addRecent(1, "/Users/m/newest")
        prefs.setWarned(1)
        show()
        compose.onNodeWithText("Recent").assertIsDisplayed()
        compose.onNodeWithText("newest").performClick()
        compose.onNodeWithTag(agentToolTag(Tool.Shell)).performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals("/Users/m/newest", launched.single().first)
    }

    @Test fun aVanishedFolderIsSaidAndDroppedFromRecent() {
        prefs.addRecent(1, "/Users/m/gone")
        launchResult = { LaunchResult.Failed("no_such_dir") }
        show()
        compose.onNodeWithText("gone").performClick()
        compose.onNodeWithTag(agentToolTag(Tool.Shell)).performClick()
        compose.onNodeWithText("no longer exists", substring = true).assertIsDisplayed()
        assertTrue(opened.isEmpty())
        assertEquals(emptyList<String>(), prefs.recent(1))
    }

    @Test fun anEditedCommandIsWhatGetsStarted() {
        commands.set(Tool.Claude, "claude --dangerously-skip-permissions --no-daemon")
        prefs.setWarned(1)
        show()
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithText("claude --dangerously-skip-permissions --no-daemon").assertIsDisplayed()
        compose.onNodeWithTag(agentToolTag(Tool.Claude)).performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals("claude --dangerously-skip-permissions --no-daemon", launched.single().second)
    }

    @Test @Config(qualifiers = "de")
    fun germanTexts() {
        show()
        compose.onNodeWithText("beta").performClick()
        compose.onNodeWithText("Nur Tab öffnen").assertIsDisplayed()
        compose.onNodeWithTag(agentToolTag(Tool.Claude)).performClick()
        compose.onNodeWithText("Agent ohne Rückfragen").assertIsDisplayed()
        compose.onNodeWithText("Nur die ersten 500", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Verstanden, starten").assertIsDisplayed()
    }

    @Test
    fun canEnterSubfoldersNavigateUpAndBrowseFromToolStep() {
        dirs = { base ->
            when (base) {
                "~", "/Users/m" -> DirsResult.Ok("/Users/m", listOf(DirEntry("claude", "/Users/m/claude")))
                "/Users/m/claude" -> DirsResult.Ok("/Users/m/claude", listOf(DirEntry("leitstand", "/Users/m/claude/leitstand")))
                else -> DirsResult.Ok(base, emptyList())
            }
        }
        show()
        // Drill into "claude" via its folder-open icon, see "leitstand", then step back up.
        compose.onNodeWithTag(agentEnterDirTag("claude")).performClick()
        compose.onNodeWithText("leitstand").assertIsDisplayed()
        assertEquals("/Users/m/claude", prefs.baseDir(1))
        compose.onNodeWithTag(AGENT_UP_TAG).performClick()
        compose.onNodeWithText("claude").assertIsDisplayed()

        // Tapping "claude" directly opens ToolStep, where "Browse subfolders" also enters /Users/m/claude.
        compose.onNodeWithText("claude").performClick()
        compose.onNodeWithTag(AGENT_BROWSE_SUBFOLDERS_TAG).performClick()
        compose.onNodeWithText("leitstand").assertIsDisplayed()
    }

    @Test
    fun createsNewFolderAndImmediatelySelectsItForAgentLaunch() {
        prefs.setWarned(1)
        dirs = { DirsResult.Ok("/Users/m/claude", listOf(DirEntry("leitstand", "/Users/m/claude/leitstand"))) }
        show()
        compose.onNodeWithTag(AGENT_NEW_FOLDER_TAG).performClick()
        compose.onNodeWithTag(AGENT_NEW_FOLDER_FIELD_TAG).performTextInput("fresh-app")
        compose.onNodeWithTag(AGENT_NEW_FOLDER_CONFIRM_TAG).performClick()
        compose.onNodeWithText("/Users/m/claude/fresh-app").assertIsDisplayed()
        assertEquals(listOf("/Users/m/claude" to "fresh-app"), createdDirs)

        compose.onNodeWithTag(agentToolTag(Tool.Claude)).performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals("/Users/m/claude/fresh-app", launched.single().first)
    }
}
