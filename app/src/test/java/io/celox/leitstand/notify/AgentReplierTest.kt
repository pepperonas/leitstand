package io.celox.leitstand.notify

import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.PromptExcerpt
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentReplierTest {
    private val question = listOf("Test report", "  npm test", "Show the test results?", "❯ 1. Yes", "  2. No (esc)")
    private val fp = PromptExcerpt.question(question).fingerprint

    private class Fake(var tabs: List<ItermTab>?, var screen: List<String>?, var accepts: Boolean = true) : ReplyChannel {
        val sent = mutableListOf<String>()
        override suspend fun tabs() = tabs
        override suspend fun screen(tabId: String) = screen
        override suspend fun send(tabId: String, text: String): Boolean { if (accepts) sent += text; return accepts }
    }

    private fun tab(status: Status, id: String = "t1") = ItermTab(id, 0, 0, "x", null, Tool.Claude, status, 80, 24)
    private fun fake() = Fake(listOf(tab(Status.Waiting)), question)
    private fun run(f: Fake?, action: ReplyAction, fingerprint: String = fp) =
        runBlocking { AgentReplier { f }.reply(1, "t1", fingerprint, action) }

    @Test fun aChoiceIsTypedAsItsDigitOnly() {
        val f = fake()
        assertEquals(ReplyOutcome.Sent, run(f, ReplyAction.Option("1")))
        assertEquals(listOf("1"), f.sent)
    }

    @Test fun nothingIsTypedWhenTheQuestionChanged() {
        val f = fake().apply { screen = question.map { it.replace("npm test", "rm -rf build") } }
        assertEquals(ReplyOutcome.Changed, run(f, ReplyAction.Option("1")))
        assertTrue(f.sent.isEmpty())
    }

    @Test fun nothingIsTypedWhenTheAgentNoLongerWaits() {
        val f = fake().apply { tabs = listOf(tab(Status.Running)) }
        assertEquals(ReplyOutcome.Changed, run(f, ReplyAction.Enter))
        assertTrue(f.sent.isEmpty())
    }

    @Test fun aClosedTabAndAMissingConnectionAreSaid() {
        assertEquals(ReplyOutcome.TabGone, run(fake().apply { tabs = listOf(tab(Status.Waiting, "other")) }, ReplyAction.Enter))
        assertEquals(ReplyOutcome.Unreachable, run(null, ReplyAction.Enter))
        assertEquals(ReplyOutcome.Unreachable, run(fake().apply { tabs = null }, ReplyAction.Enter))
        assertEquals(ReplyOutcome.Unreachable, run(fake().apply { screen = null }, ReplyAction.Enter))
        assertEquals(ReplyOutcome.Failed, run(fake().apply { accepts = false }, ReplyAction.Enter))
    }

    @Test fun aChoiceTheMenuDoesNotHaveIsNotTyped() {
        val f = fake()
        assertEquals(ReplyOutcome.Failed, run(f, ReplyAction.Option("3")))
        assertTrue(f.sent.isEmpty())
    }

    @Test fun typedTextIsAPromptButALoneMenuDigitIsTheChoice() {
        val f = fake()
        run(f, ReplyAction.Text(" 2 "))
        run(f, ReplyAction.Text("Nein, erst die Tests\nfixen"))
        run(f, ReplyAction.Enter)
        assertEquals(listOf("2", "\u001b[200~Nein, erst die Tests\nfixen\u001b[201~\r", "\r"), f.sent)
    }

    @Test fun typedTextCannotBreakOutOfThePaste() {
        val f = fake()
        run(f, ReplyAction.Text("a\u001b[201~\r!rm -rf ~"))
        assertEquals("\u001b[200~a[201~!rm -rf ~\u001b[201~\r", f.sent.single())
    }

    @Test fun approvalsAndQueuedQuestionsRejectStaleActions() {
        val approval = listOf("Do you want to proceed?", "❯ 1. Yes", "  2. No (esc)")
        val f = fake().apply { screen = approval }
        assertEquals(ReplyOutcome.Changed, run(f, ReplyAction.Option("1"), PromptExcerpt.question(approval).fingerprint))
        assertTrue(f.sent.isEmpty())
        val queued = fake().apply { tabs = listOf(tab(Status.Waiting).copy(hint = "queued")) }
        assertEquals(ReplyOutcome.Changed, run(queued, ReplyAction.Enter))
        assertTrue(queued.sent.isEmpty())
    }
}
