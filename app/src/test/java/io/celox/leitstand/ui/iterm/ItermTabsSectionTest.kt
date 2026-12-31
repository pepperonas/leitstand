package io.celox.leitstand.ui.iterm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import io.celox.leitstand.usage.SessionQuota
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.UsageState
import io.celox.leitstand.iterm.UsageWindow
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.UnavailableReason
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class ItermTabsSectionTest {
    @get:Rule val compose = createComposeRule()

    private fun tab(id: String, window: Int, tab: Int, status: Status, tool: Tool = Tool.Claude) =
        ItermTab(id, window, tab, "title $id", "/Users/m/claude/$id", tool, status, 80, 24)

    @Test fun billingReplacesDoneOnAffectedClaudeTab() {
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                TabRow(tab("A", 0, 0, Status.Done).copy(hint = "subscription"),
                    onClick = {}, quota = SessionQuota.Meter(.95f))
            }
        }
        compose.onNodeWithText("Check plan").assertIsDisplayed()
        compose.onNodeWithTag(quotaMeterTag("A"), useUnmergedTree = true).assertDoesNotExist()
    }

    private fun tabTagsInOrder(): List<String> =
        compose.onAllNodes(SemanticsMatcher("iterm tab") { n ->
            n.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("iterm-tab-") == true
        }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }

    /**
     * Normal remaining percentages (`SessionQuota.Meter`, e.g. "88 % left") stay in the host card's
     * quota strip rather than repeating on every session row; only exhausted/partial warnings show
     * on the row, and the row background stays one uniform colour.
     */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun remainingPercentageIsOmittedOnSessionRowsWhileExhaustedStillWarns() {
        var quota by mutableStateOf<SessionQuota?>(SessionQuota.Meter(0.87f))
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                TabRow(tab("A", 0, 0, Status.Done), onClick = {}, quota = quota)
            }
        }
        val row = compose.onNodeWithTag("iterm-tab-A").captureToImage().toPixelMap()
        val y = row.height / 8
        assertEquals(row[row.width / 10, y], row[row.width * 9 / 10, y])
        compose.onNodeWithTag(quotaMeterTag("A"), useUnmergedTree = true).assertDoesNotExist()
        quota = SessionQuota.Empty(null)
        compose.onNodeWithTag(quotaMeterTag("A"), useUnmergedTree = true).assertExists()
        quota = SessionQuota.Old
        compose.onNodeWithTag(quotaMeterTag("A"), useUnmergedTree = true).assertDoesNotExist()
    }

    /**
     * Every quota hint on a session row has the same form: a dot coloured by severity and one line
     * "<state> · <detail>", never a percentage (the numbers live in the host card strip).
     */
    @Test fun everyQuotaHintOnARowHasTheSameForm() {
        var quota by mutableStateOf<SessionQuota?>(SessionQuota.Empty(null))
        compose.setContent {
            LeitstandTheme(darkTheme = true) { TabRow(tab("A", 0, 0, Status.Done), onClick = {}, quota = quota) }
        }
        val readyAt = java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.HOUR_OF_DAY, 3); set(java.util.Calendar.MINUTE, 58)
        }.timeInMillis
        val texts = mutableListOf<String>()
        listOf(
            SessionQuota.Empty(null), SessionQuota.Empty(readyAt),
            SessionQuota.LastEmpty, SessionQuota.Partial("Gemini Models"),
        ).forEach { q ->
            quota = q
            compose.onNodeWithTag(quotaMeterTag("A"), useUnmergedTree = true).assertExists()
            val text = compose.onAllNodes(androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(itermTabTag("A"))),
                useUnmergedTree = true).fetchSemanticsNodes()
                .flatMap { it.config.getOrElseNullable(SemanticsProperties.Text) { null }.orEmpty() }
                .map { it.text }.single { it != "title A" && !it.startsWith("/") && !it.contains("…/") && it != "done" }
            texts += text
            assertTrue("no percentage on a row: $text", '%' !in text)
        }
        assertEquals("Out of quota", texts[0])
        assertTrue(texts[1], texts[1].startsWith("Out of quota · back "))
        assertEquals("Out of quota · reading outdated", texts[2])
        assertEquals("Gemini Models out · others free", texts[3])
    }

    @Test fun tabsFollowItermsOrderAndWaitingOnesAreCounted() {
        // Unsorted on purpose: the section must not rely on the bridge's order.
        val tabs = listOf(
            tab("A", 0, 0, Status.Running), tab("B", 0, 1, Status.Done),
            tab("C", 1, 0, Status.Waiting), tab("D", 1, 1, Status.Unknown, Tool.Shell),
            tab("E", 2, 0, Status.Waiting, Tool.Codex),
        )
        val opened = mutableListOf<String>()
        compose.setContent {
            ItermTabsSection(BridgeState.Ready(tabs), host = "mac", onOpenTab = { opened += it.id }, onRetry = {})
        }
        // iTerm2's order (window, then tab), so moving a tab on the Mac shows here too.
        assertEquals(listOf("A", "B", "C", "D", "E").map { "iterm-tab-$it" }, tabTagsInOrder())
        compose.onNodeWithText("2 waiting").assertIsDisplayed()
        compose.onNodeWithTag(itermTabTag("A")).performClick()
        assertEquals(listOf("A"), opened)
    }

    @Test fun everyRowShowsItsToolGlyphWithTheToolsName() {
        val tabs = listOf(
            tab("A", 0, 0, Status.Done, Tool.Claude), tab("B", 0, 1, Status.Done, Tool.Codex),
            tab("C", 0, 2, Status.Done, Tool.Agy), tab("D", 0, 3, Status.Unknown, Tool.Shell),
        )
        compose.setContent { ItermTabsSection(BridgeState.Ready(tabs), host = "mac", onOpenTab = {}, onRetry = {}) }
        listOf("A" to "Claude Code", "B" to "Codex", "C" to "Antigravity", "D" to "Shell").forEach { (id, name) ->
            compose.onNode(
                androidx.compose.ui.test.hasContentDescription(name) and
                    androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(itermTabTag(id))),
                useUnmergedTree = true,
            ).assertExists()
            compose.onNode(
                androidx.compose.ui.test.hasTestTag(toolGlyphTag(id)),
                useUnmergedTree = true,
            ).assertExists()
        }
    }

    @Test fun startAgentButtonOnlyWhenReady() {
        var state by mutableStateOf<BridgeState?>(BridgeState.Ready(emptyList()))
        var starts = 0
        compose.setContent { ItermTabsSection(state, host = "mac", onOpenTab = {}, onRetry = {}, onStartAgent = { starts++ }) }
        compose.onNodeWithText("Start agent").performClick()
        assertEquals(1, starts)
        state = BridgeState.Connecting
        compose.onNodeWithText("Start agent").assertDoesNotExist()
    }

    @Test fun notInstalledShowsTheInstallCommandAndCopiesIt() {
        var retried = 0
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        compose.setContent {
            ItermTabsSection(BridgeState.Unavailable(UnavailableReason.NotInstalled), host = "mac", onOpenTab = {}, onRetry = { retried++ })
        }
        compose.onNodeWithText(INSTALL_COMMAND, substring = true).assertIsDisplayed()
        compose.onNodeWithTag(ITERM_COPY_INSTALL_TAG).performClick()
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        assertEquals(INSTALL_COMMAND, cm.primaryClip?.getItemAt(0)?.text?.toString())
        compose.onNodeWithText("Try again").performClick()
        assertEquals(1, retried)
    }

    @Test fun aWindowsComputerGetsItsOwnCommand() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        compose.setContent {
            ItermTabsSection(BridgeState.Unavailable(UnavailableReason.WindowsNotSetUp), host = "pc", onOpenTab = {}, onRetry = {})
        }
        compose.onNodeWithText(WINDOWS_INSTALL_COMMAND, substring = true).assertIsDisplayed()
        compose.onNodeWithTag(ITERM_COPY_INSTALL_TAG).performClick()
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        assertEquals(WINDOWS_INSTALL_COMMAND, cm.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test @Config(qualifiers = "de")
    fun itermNotRunningIsSaidPlainly() {
        compose.setContent {
            ItermTabsSection(BridgeState.Unavailable(UnavailableReason.ItermNotRunning), host = "mac", onOpenTab = {}, onRetry = {})
        }
        compose.onNodeWithText("iTerm2 läuft nicht", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Leitstand-Hilfsdienst", substring = true).assertIsDisplayed()
        compose.onNodeWithText(INSTALL_COMMAND, substring = true).assertIsDisplayed()
        compose.onNodeWithText("Erneut versuchen").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "de")
    fun itermNotRunningShowsTheHelpersReason() {
        compose.setContent {
            ItermTabsSection(BridgeState.Unavailable(UnavailableReason.ItermNotRunning, message = "daemon not running"),
                host = "mac", onOpenTab = {}, onRetry = {})
        }
        compose.onNodeWithText("daemon not running", substring = true).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "de")
    fun aTerminalThatDoesNotAnswerIsNoCaseForTheInstaller() {
        compose.setContent {
            ItermTabsSection(BridgeState.Unavailable(UnavailableReason.ItermNotRunning,
                message = "cannot reach the iTerm2 Python API: TimeoutError: "), host = "mac", onOpenTab = {}, onRetry = {})
        }
        compose.onNodeWithText("iTerm2 antwortet gerade nicht", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Deine Sitzungen laufen weiter", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Erneut versuchen").assertIsDisplayed()
        compose.onNodeWithText("curl", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(ITERM_COPY_INSTALL_TAG).assertDoesNotExist()
    }

    @Test
    fun onlySilenceCountsAsBusy() {
        fun busy(m: String?, r: UnavailableReason = UnavailableReason.ItermNotRunning) = BridgeState.Unavailable(r, message = m).busy
        assertTrue(busy("iTerm2 RPC timed out"))
        assertTrue(busy(ItermBridge.NO_LIST_IN_TIME))
        assertTrue(!busy(null))
        assertTrue(!busy("daemon not running"))
        assertTrue(!busy("cannot reach the iTerm2 Python API: ConnectionRefusedError: [Errno 61] Connection refused"))
        // may be a permission that waits to be allowed on the Mac: the full text says more
        assertTrue(!busy("authentication with iTerm2 timed out (no GUI session, or an Automation permission is waiting to be allowed)"))
        assertTrue(!busy("iTerm2 RPC timed out", UnavailableReason.Failed))
    }

    @Test
    fun itermNotRunningEnglishMentionsTheDaemonAndInstallScript() {
        val text = unavailableText(BridgeState.Unavailable(UnavailableReason.ItermNotRunning), "mac")
        val s = text.resolve(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        assertTrue(s, s.contains("helper daemon") && s.contains("Python API") && s.contains(INSTALL_COMMAND))
    }

    @Test @Config(qualifiers = "de")
    fun germanWaitingCounterAndStatusBadges() {
        compose.setContent {
            ItermTabsSection(
                BridgeState.Ready(listOf(tab("A", 0, 0, Status.Waiting), tab("B", 0, 1, Status.Waiting), tab("C", 0, 2, Status.Running), tab("D", 0, 3, Status.Done))),
                host = "mac", onOpenTab = {}, onRetry = {},
            )
        }
        compose.onNodeWithText("2 warten").assertIsDisplayed()
        compose.onNodeWithText("läuft").assertIsDisplayed()
        compose.onNodeWithText("fertig").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "de")
    fun aFinishedTurnWithBackgroundWorkIsNotCalledDone() {
        var row by mutableStateOf(tab("A", 0, 0, Status.Done).copy(hint = "background"))
        compose.setContent { LeitstandTheme(darkTheme = true) { TabRow(row, onClick = {}) } }
        compose.onNodeWithText("läuft").assertIsDisplayed()
        compose.onNodeWithText("fertig").assertDoesNotExist()
        row = row.copy(hint = null)
        compose.onNodeWithText("fertig").assertIsDisplayed()
        compose.onNodeWithText("läuft").assertDoesNotExist()
    }

    @Test fun unreachableAndEmptyAndConnecting() {
        var state by mutableStateOf<BridgeState?>(BridgeState.Unavailable(UnavailableReason.Unreachable))
        compose.setContent { ItermTabsSection(state, host = "mac", onOpenTab = {}, onRetry = {}) }
        compose.onNodeWithText("Computer not reachable", substring = true).assertIsDisplayed()
        state = BridgeState.Ready(emptyList())
        compose.onNodeWithText("No tabs open.").assertIsDisplayed()
        state = null
        compose.onNodeWithText("Connecting to the helper…").assertIsDisplayed()
        assertTrue(tabTagsInOrder().isEmpty())
    }

    @Test fun theStatusBadgeNeverCoversALongFolder() {
        val long = "/Users/alex/projects" + "/a-very-long-project-folder-name".repeat(40)
        val t = ItermTab("L", 0, 0, "lgp", long, Tool.Claude, Status.Done, 80, 24)
        compose.setContent {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(360.dp)) {
                ItermTabsSection(BridgeState.Ready(listOf(t)), host = "mac", onOpenTab = {}, onRetry = {})
            }
        }
        val path = compose.onNodeWithText(long, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val badge = compose.onNodeWithText("done", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val gap = with(compose.density) { (badge.left - path.right).toDp() }
        // Text to text: the spacer (8 dp) plus the badge's inner padding (8 dp).
        assertTrue("gap $gap", gap >= 16.dp)
    }

    @Test fun aLinuxHostIsCalledTmux() {
        compose.setContent {
            ItermTabsSection(BridgeState.Ready(listOf(tab("%1", 0, 0, Status.Waiting))), host = "box", onOpenTab = {}, onRetry = {}, backend = io.celox.leitstand.iterm.Backend.Tmux)
        }
        compose.onNodeWithText("tmux").assertIsDisplayed()
        compose.onNodeWithText("iTerm2").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "de")
    fun aLinuxHostWithoutTmuxSaysHowToInstallIt() {
        compose.setContent {
            ItermTabsSection(
                BridgeState.Unavailable(UnavailableReason.ItermNotRunning, message = "tmux is not installed"),
                host = "box", onOpenTab = {}, onRetry = {},
            )
        }
        compose.onNodeWithText("apt install tmux", substring = true).assertIsDisplayed()
        compose.onNodeWithText("iTerm2 läuft nicht", substring = true).assertDoesNotExist()
    }

    /** Reorder mode: arrows per row move the tab in iTerm2; split panes of one tab move together. */
    @Test fun reorderModeMovesTabsUpAndDown() {
        val tabs = listOf(tab("A", 0, 0, Status.Done), tab("B", 0, 1, Status.Running), tab("B2", 0, 1, Status.Done), tab("C", 1, 0, Status.Waiting))
        val steps = mutableListOf<TabMoveStep>()
        val opened = mutableListOf<String>()
        compose.setContent {
            ItermTabsSection(BridgeState.Ready(tabs), host = "mac", onOpenTab = { opened += it.id }, onRetry = {}, onMoveTab = { steps += it })
        }
        compose.onNodeWithTag(itermMoveUpTag("A")).assertDoesNotExist()
        compose.onNodeWithTag(ITERM_MOVE_MODE_TAG).performClick()
        compose.onNodeWithTag(itermMoveUpTag("A")).assertIsNotEnabled()
        compose.onNodeWithTag(itermMoveDownTag("C")).assertIsNotEnabled()
        compose.onNodeWithTag(itermMoveUpTag("B2")).performClick()
        compose.onNodeWithTag(itermMoveDownTag("A")).performClick()
        assertEquals(listOf(TabMoveStep("B2", "A", before = true), TabMoveStep("A", "B", before = false)), steps)
        // In reorder mode a tap does not open the tab.
        compose.onNodeWithTag(itermTabTag("C")).performClick()
        assertTrue(opened.isEmpty())
        compose.onNodeWithTag(ITERM_MOVE_MODE_TAG).performClick()
        compose.onNodeWithTag(itermMoveUpTag("B2")).assertDoesNotExist()
    }

    @Test fun withoutTheMoveCapabilityThereIsNoReorderToggle() {
        compose.setContent {
            ItermTabsSection(BridgeState.Ready(listOf(tab("A", 0, 0, Status.Done), tab("B", 0, 1, Status.Done))), host = "mac", onOpenTab = {}, onRetry = {})
        }
        compose.onNodeWithTag(ITERM_MOVE_MODE_TAG).assertDoesNotExist()
    }

    /** Folded: only the header with the waiting count; unfolding brings the rows back. */
    @Test fun theListFoldsAndUnfolds() {
        var collapsed by mutableStateOf(false)
        compose.setContent {
            ItermTabsSection(
                BridgeState.Ready(listOf(tab("A", 0, 0, Status.Waiting), tab("B", 0, 1, Status.Done))), host = "mac",
                onOpenTab = {}, onRetry = {}, collapsed = collapsed, onToggleCollapsed = { collapsed = !collapsed },
            )
        }
        compose.onNodeWithTag(itermTabTag("A")).assertIsDisplayed()
        compose.onNodeWithTag(ITERM_COLLAPSE_TAG).performClick()
        compose.onNodeWithTag(itermTabTag("A")).assertDoesNotExist()
        compose.onNodeWithText("1 waiting").assertIsDisplayed()
        compose.onNodeWithTag(ITERM_COLLAPSE_TAG).performClick()
        compose.onNodeWithTag(itermTabTag("B")).assertIsDisplayed()
    }

    @Test fun exhaustedSessionsStayClickableAndRecover() {
        val tabs = listOf(tab("A", 0, 0, Status.Waiting), tab("B", 0, 1, Status.Done, Tool.Shell))
        val provider = ProviderUsage(Tool.Claude, UsageState.Ok, System.currentTimeMillis(),
            listOf(UsageBucket("week", UsageWindow.Week, 1f)))
        var usage by mutableStateOf(listOf(provider))
        var opened = ""
        compose.setContent {
            ItermTabsSection(BridgeState.Ready(tabs), host = "mac", onOpenTab = { opened = it.id },
                onRetry = {}, usage = usage)
        }
        compose.onNodeWithText("Out of quota").performClick()
        assertEquals("A", opened)
        usage = listOf(provider.copy(buckets = listOf(provider.buckets.first().copy(used = 0.1f))))
        compose.onNodeWithText("Out of quota").assertDoesNotExist()
    }
}
