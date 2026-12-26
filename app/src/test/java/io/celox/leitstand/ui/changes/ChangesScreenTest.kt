package io.celox.leitstand.ui.changes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.ssh.CommandChannel
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.ExecResult
import io.celox.leitstand.ssh.RemoteFiles
import io.celox.leitstand.ssh.ShellChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChangesScreenTest {
    @get:Rule val compose = createComposeRule()

    private val report = "\u001eBRANCH\nmain\n\u001eLOG\na41c2e9\u001fCart: apply coupons\u001f1700000000\n" +
        "\u001eDIFF\ndiff --git a/src/cart.ts b/src/cart.ts\nindex 1..2 100644\n--- a/src/cart.ts\n+++ b/src/cart.ts\n" +
        "@@ -1,2 +1,2 @@\n context\n-old line\n+new line\n" +
        "\n\u001eNEW\ndiff --git a/notes.md b/notes.md\nnew file mode 100644\n--- /dev/null\n+++ b/notes.md\n@@ -0,0 +1 @@\n+Übersicht\n" +
        "\n\u001eEND\n"

    private class Fake(val answer: (String) -> ExecResult) : Connection {
        val commands = mutableListOf<String>()
        override suspend fun exec(command: String, timeoutMs: Long): ExecResult { commands += command; return answer(command) }
        override suspend fun openShell(cols: Int, rows: Int, command: String?): ShellChannel = error("unused")
        override suspend fun openCommand(command: String): CommandChannel = error("unused")
        override suspend fun openFiles(): RemoteFiles = error("unused")
        override val isConnected = true
        override fun close() {}
    }

    /** An opened file's lines are prepared in the background: they appear a moment after the tap. */
    private fun scrollToRendered(text: String) = compose.waitUntil(10_000) {
        runCatching { compose.onNodeWithTag(CHANGES_LIST_TAG).performScrollToNode(hasText(text)) }.isSuccess
    }

    @Test fun showsTheSummaryFilesAndCommitsAndOpensThem() {
        val conn = Fake { cmd ->
            // The report prints its section names; a commit's diff does not.
            if (cmd.contains("BRANCH")) ExecResult(0, report, "")
            else ExecResult(0, "diff --git a/src/cart.ts b/src/cart.ts\n@@ -1 +1 @@\n-a\n+coupon\n", "")
        }
        val vm = ChangesViewModel(1, "/Users/m/shop") { conn }
        compose.setContent { ChangesScreen(vm, onBack = {}) }
        compose.onNodeWithText("2 changed files").assertIsDisplayed()
        compose.onNodeWithText("shop · main").assertIsDisplayed()
        compose.onNodeWithText("new").assertIsDisplayed()
        compose.onNodeWithTag(changesFileTag("src/cart.ts")).performClick()
        scrollToRendered("new line")
        compose.onNodeWithText("new line").assertIsDisplayed()
        compose.onNodeWithText("old line").assertExists()
        compose.onNodeWithTag(CHANGES_LIST_TAG).performScrollToNode(hasTestTag(changesCommitTag("a41c2e9")))
        compose.onNodeWithTag(changesCommitTag("a41c2e9")).performClick()
        compose.onNodeWithText("Cart: apply coupons").assertIsDisplayed()
        compose.onNodeWithTag(changesFileTag("src/cart.ts")).performClick()
        scrollToRendered("coupon")
        compose.onNodeWithText("coupon").assertIsDisplayed()
        assertTrue(conn.commands.last().contains("a41c2e9"))
    }

    @Test fun aFolderOutsideARepositoryAndAFailedReadAreSaid() {
        val vm = ChangesViewModel(1, "/Users/m/tmp") { Fake { ExecResult(4, "", "") } }
        compose.setContent { ChangesScreen(vm, onBack = {}) }
        compose.onNodeWithText("tmp is not a Git repository.").assertIsDisplayed()
    }

    @Test fun withoutAConnectionThereIsARetry() {
        var conn: Connection? = null
        val vm = ChangesViewModel(1, "/Users/m/shop") { conn }
        compose.setContent { ChangesScreen(vm, onBack = {}) }
        compose.onNodeWithText("Could not read the changes. Is the connection still there?").assertIsDisplayed()
        conn = Fake { ExecResult(0, report, "") }
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("2 changed files").assertIsDisplayed()
        assertEquals(1, (conn as Fake).commands.size)
    }

    /** Not pushed: one quiet line in the summary and a mark on the commit; pushed ones stay plain. */
    @Test fun showsWhatIsNotPushed() {
        val withPush = report.replace("\u001eLOG\na41c2e9\u001fCart: apply coupons\u001f1700000000\n",
            "\u001eLOG\na41c2e9\u001fCart: apply coupons\u001f1700000000\nb52d3f0\u001fOlder\u001f1690000000\n" +
                "\u001eUPSTREAM\norigin/main\n\u001eAHEAD\n1\t0\n\u001eUNPUSHED\na41c2e9\n")
        assertTrue(withPush != report)
        val vm = ChangesViewModel(1, "/Users/m/shop") { Fake { ExecResult(0, withPush, "") } }
        compose.setContent { ChangesScreen(vm, onBack = {}) }
        compose.onNodeWithText("1 commit not pushed to origin/main").assertIsDisplayed()
        compose.onNodeWithTag(CHANGES_LIST_TAG).performScrollToNode(hasTestTag(changesCommitTag("b52d3f0")))
        compose.onNodeWithTag(changesUnpushedTag("a41c2e9"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(changesUnpushedTag("b52d3f0"), useUnmergedTree = true).assertDoesNotExist()
    }
}
