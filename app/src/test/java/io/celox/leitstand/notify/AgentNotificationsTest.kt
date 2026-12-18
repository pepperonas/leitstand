package io.celox.leitstand.notify

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.iterm.AgentExcerpt
import io.celox.leitstand.iterm.AgentOption
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class AgentNotificationsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val tab = ItermTab("t1", 0, 0, "fix flaky test", "/Users/m/shop", Tool.Claude, Status.Waiting, 80, 24)
    private val question = AgentExcerpt(
        listOf("npm test -- checkout", "Show the test results?"),
        listOf(AgentOption("1", "Yes"), AgentOption("2", "Only failures"), AgentOption("3", "No")),
    )

    @org.junit.Before fun allowNotifications() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test fun withoutThePermissionNothingIsPosted() {
        shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        AgentNotifications.waiting(app, 1, tab, question)
        assertNull(shadowOf(nm).getNotification(AgentNotifications.waitingId(1, "t1")))
    }

    private fun posted(id: Int): Notification = shadowOf(nm).getNotification(id)

    @Test fun waitingShowsTheQuestionAllChoicesAndThreeButtons() {
        AgentNotifications.waiting(app, 1, tab, question)
        val n = posted(AgentNotifications.waitingId(1, "t1"))
        assertEquals("Claude Code is waiting", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Show the test results?", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        val big = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(big, big.contains("npm test -- checkout") && big.contains("3. No"))
        assertEquals(listOf("1 · Yes", "2 · Only failures", "Answer"), n.actions.map { it.title.toString() })
        val compat = (0 until NotificationCompat.getActionCount(n)).map { NotificationCompat.getAction(n, it)!! }
        assertTrue(compat.all { it.isAuthenticationRequired })
        assertNotNull(compat.last().remoteInputs)
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals("Claude Code is waiting", n.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        assertNull(n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
    }

    @Test fun aQuestionWithoutChoicesOffersEnterAndAnswer() {
        AgentNotifications.waiting(app, 1, tab, AgentExcerpt(listOf("Soll ich committen?"), emptyList()))
        val n = posted(AgentNotifications.waitingId(1, "t1"))
        assertEquals(listOf("Enter", "Answer"), n.actions.map { it.title.toString() })
    }

    @Test fun withoutTheQuestionThereAreNoButtons() {
        AgentNotifications.waiting(app, 1, tab, AgentExcerpt.EMPTY)
        val n = posted(AgentNotifications.waitingId(1, "t1"))
        assertTrue(n.actions.isNullOrEmpty())
        assertEquals("fix flaky test", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test fun doneShowsTheLastLinesAndClearsTheWaitingOne() {
        AgentNotifications.waiting(app, 1, tab, question)
        AgentNotifications.done(app, 1, tab.copy(status = Status.Done), AgentExcerpt(listOf("All 14 tests pass.", "Committed a41c2e9."), emptyList()))
        assertNull(shadowOf(nm).getNotification(AgentNotifications.waitingId(1, "t1")))
        val n = posted(AgentNotifications.doneId(1, "t1"))
        assertEquals("Committed a41c2e9.", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test fun anAnswerReplacesTheNotificationAndASentOneGoesAway() {
        val target = ReplyTarget(1, "t1", question.fingerprint, AgentNotifications.waitingId(1, "t1"), "Claude Code")
        AgentNotifications.replied(app, target, ReplyOutcome.Sent, "Choice 1")
        val sent = posted(target.notificationId)
        assertEquals("Sent to Claude Code", sent.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(AgentNotifications.SENT_TIMEOUT_MS, sent.timeoutAfter)
        assertTrue(sent.actions.isNullOrEmpty())
        AgentNotifications.replied(app, target, ReplyOutcome.Changed, "Choice 1")
        val changed = posted(target.notificationId)
        assertEquals("Not sent", changed.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(0L, changed.timeoutAfter)
    }

    @Test fun theReceiverReadsOnlyCompleteRequestsOfItsOwn() {
        val target = ReplyTarget(1, "t1", "abc", 99, "Codex")
        val opt = AgentReplyReceiver.intent(app, target, ReplyAction.Option("2"))
        assertEquals(AgentReplyReceiver.Request(target, ReplyAction.Option("2")), AgentReplyReceiver.parse(opt))
        assertEquals(ReplyAction.Enter, AgentReplyReceiver.parse(AgentReplyReceiver.intent(app, target, ReplyAction.Enter))!!.action)

        // Typed text arrives through RemoteInput.
        val text = AgentReplyReceiver.intent(app, target, ReplyAction.Text(""))
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(AgentReplyReceiver.KEY_TEXT).build()), text,
            Bundle().apply { putCharSequence(AgentReplyReceiver.KEY_TEXT, "Ja, mach") },
        )
        assertEquals(ReplyAction.Text("Ja, mach"), AgentReplyReceiver.parse(text)!!.action)
        // Empty typed text, a foreign action, a broken key and missing fields are no request.
        assertNull(AgentReplyReceiver.parse(AgentReplyReceiver.intent(app, target, ReplyAction.Text(""))))
        assertNull(AgentReplyReceiver.parse(Intent(opt).setAction("other")))
        assertNull(AgentReplyReceiver.parse(Intent(opt).putExtra("key", "1; rm")))
        assertNull(AgentReplyReceiver.parse(Intent(opt).removeExtraCompat("fingerprint")))
    }

    private fun Intent.removeExtraCompat(name: String): Intent = apply { removeExtra(name) }

    @Test fun approvalsAndQueuedQuestionsOnlyOpenTheSession() {
        for (hint in listOf("queued", "approval")) {
            AgentNotifications.waiting(app, 1, tab.copy(hint = hint), question)
            val n = posted(AgentNotifications.waitingId(1, "t1"))
            assertEquals(1, n.actions.size)
            assertNull(n.actions.single().remoteInputs)
        }
    }
}
