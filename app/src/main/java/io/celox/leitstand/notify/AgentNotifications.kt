package io.celox.leitstand.notify

import android.Manifest
import android.annotation.SuppressLint
import io.celox.leitstand.iterm.AgentContextEngine
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import io.celox.leitstand.MainActivity
import io.celox.leitstand.R
import io.celox.leitstand.iterm.AgentExcerpt
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.ui.iterm.toolName

/**
 * Notifications about agents in the background: „wartet“ with the agent's question and answer
 * buttons, „ist fertig“ with its last lines. Everything an agent wrote stays off the lock screen
 * (only „Claude Code wartet“ shows there), and every answer button needs the phone unlocked.
 */
object AgentNotifications {
    private const val WAIT_CHANNEL = "agent_wait"
    private const val DONE_CHANNEL = "agent_done"
    private const val WAIT_BASE = 0x1E1800
    private const val DONE_BASE = 0x1E2000

    /** Android shows at most three buttons; the third is always „Antworten“. */
    const val MAX_OPTION_BUTTONS = 2

    /** How long „Gesendet“ stays before it disappears by itself. */
    const val SENT_TIMEOUT_MS = 6_000L

    fun waitingId(hostId: Long, tabId: String) = WAIT_BASE + slot(hostId, tabId)
    fun doneId(hostId: Long, tabId: String) = DONE_BASE + slot(hostId, tabId)
    private fun slot(hostId: Long, tabId: String) = (hostId.hashCode() * 31 + tabId.hashCode()) and 0x7FF

    @SuppressLint("MissingPermission")
    fun waiting(context: Context, hostId: Long, tab: ItermTab, excerpt: AgentExcerpt) {
        val app = context.applicationContext
        if (!mayNotify(app)) return
        channel(app, WAIT_CHANNEL, R.string.agent_wait_channel_name)
        val tool = app.getString(toolName(tab.tool))
        val id = waitingId(hostId, tab.id)
        val review = tab.hint == "approval" || AgentContextEngine.sensitive(excerpt.text)
        val restricted = review || tab.hint == "queued"
        val title = when {
            tab.hint == "queued" -> "$tool · " + app.getString(R.string.action_question)
            review -> "$tool · " + app.getString(R.string.action_review)
            else -> app.getString(R.string.agent_wait_notification_title, tool)
        }
        val b = base(app, WAIT_CHANNEL, hostId, tab, id, title)
            .setContentText(excerpt.lines.lastOrNull() ?: where(tab, tool))
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText(excerpt)))
            .setOnlyAlertOnce(true)
        // Without the question nothing could check an answer against it: then only „open“.
        if (restricted) {
            b.setContentText(where(tab, tool)).setStyle(null as NotificationCompat.Style?)
                .addAction(0, app.getString(if (review) R.string.action_review else R.string.action_question),
                    openMirror(app, hostId, tab.id, id))
            return post(app, id, b)
        }
        if (excerpt.isEmpty) return post(app, id, b)
        val target = ReplyTarget(hostId, tab.id, excerpt.fingerprint, id, tool)
        excerpt.options.take(MAX_OPTION_BUTTONS).forEachIndexed { i, o ->
            b.addAction(action(app, target, i, app.getString(R.string.agent_reply_option, o.key, o.label), ReplyAction.Option(o.key)))
        }
        if (excerpt.options.isEmpty()) {
            b.addAction(action(app, target, 2, app.getString(R.string.agent_reply_enter), ReplyAction.Enter))
        }
        b.addAction(replyAction(app, target, tool))
        post(app, id, b)
    }

    @SuppressLint("MissingPermission")
    fun done(context: Context, hostId: Long, tab: ItermTab, excerpt: AgentExcerpt) {
        val app = context.applicationContext
        if (!mayNotify(app)) return
        channel(app, DONE_CHANNEL, R.string.agent_done_channel_name)
        val tool = app.getString(toolName(tab.tool))
        val id = doneId(hostId, tab.id)
        val title = if (tab.hint == "error") "$tool · " + app.getString(R.string.action_error)
            else app.getString(R.string.agent_done_notification_title, tool)
        val b = base(app, DONE_CHANNEL, hostId, tab, id, title)
            .setContentText(excerpt.lines.lastOrNull() ?: where(tab, tool))
        if (!excerpt.isEmpty) b.setStyle(NotificationCompat.BigTextStyle().bigText(excerpt.text))
        post(app, id, b)
        // A finished agent no longer waits for anything.
        cancel(app, waitingId(hostId, tab.id))
    }

    /** The agent went on (answered at the Mac, or from here): its question is no longer open. */
    fun cancelWaiting(context: Context, hostId: Long, tabId: String) = cancel(context, waitingId(hostId, tabId))

    /** Replaces the „wartet“ notification with what became of the answer. */
    @SuppressLint("MissingPermission")
    fun replied(context: Context, target: ReplyTarget, outcome: ReplyOutcome, answer: String) {
        val app = context.applicationContext
        if (!mayNotify(app)) return
        channel(app, WAIT_CHANNEL, R.string.agent_wait_channel_name)
        val (title, text) = when (outcome) {
            ReplyOutcome.Sent -> app.getString(R.string.agent_reply_sent_title, target.tool) to answer
            ReplyOutcome.Changed -> app.getString(R.string.agent_reply_not_sent) to app.getString(R.string.agent_reply_changed)
            ReplyOutcome.TabGone -> app.getString(R.string.agent_reply_not_sent) to app.getString(R.string.agent_reply_tab_gone)
            ReplyOutcome.Unreachable -> app.getString(R.string.agent_reply_not_sent) to app.getString(R.string.agent_reply_unreachable)
            ReplyOutcome.Failed -> app.getString(R.string.agent_reply_not_sent) to app.getString(R.string.agent_reply_failed)
        }
        val b = NotificationCompat.Builder(app, WAIT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_leitstand)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openMirror(app, target.hostId, target.tabId, target.notificationId))
            .setAutoCancel(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(app, WAIT_CHANNEL, title))
        if (outcome == ReplyOutcome.Sent) b.setTimeoutAfter(SENT_TIMEOUT_MS)
        post(app, target.notificationId, b)
    }

    internal fun bigText(excerpt: AgentExcerpt): String {
        val options = excerpt.options.joinToString("\n") { "${it.key}. ${it.label}" }
        return listOf(excerpt.text, options).filter { it.isNotBlank() }.joinToString("\n\n")
    }

    private fun where(tab: ItermTab, tool: String) = tab.title.ifBlank { tab.cwd ?: tool }

    private fun base(app: Context, channel: String, hostId: Long, tab: ItermTab, id: Int, title: String) =
        NotificationCompat.Builder(app, channel)
            .setSmallIcon(R.drawable.ic_stat_leitstand)
            .setContentTitle(title)
            .setSubText(where(tab, app.getString(toolName(tab.tool))))
            .setContentIntent(openMirror(app, hostId, tab.id, id))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            // On the lock screen only the title: what the agent wrote can be code or secrets.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(app, channel, title))

    private fun publicVersion(app: Context, channel: String, title: String) =
        NotificationCompat.Builder(app, channel).setSmallIcon(R.drawable.ic_stat_leitstand).setContentTitle(title).build()

    /** Opens the app at its start screen. */
    fun openApp(app: Context, requestCode: Int): PendingIntent {
        val intent = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(app, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun openMirror(app: Context, hostId: Long, tabId: String, requestCode: Int): PendingIntent {
        val intent = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_MIRROR_HOST_ID, hostId)
            .putExtra(MainActivity.EXTRA_MIRROR_TAB_ID, tabId)
        return PendingIntent.getActivity(app, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun action(app: Context, target: ReplyTarget, index: Int, label: String, reply: ReplyAction): NotificationCompat.Action {
        val pi = PendingIntent.getBroadcast(
            app, target.notificationId * 8 + index, AgentReplyReceiver.intent(app, target, reply),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(0, label, pi)
            .setAuthenticationRequired(true)
            .setShowsUserInterface(false)
            .build()
    }

    private fun replyAction(app: Context, target: ReplyTarget, tool: String): NotificationCompat.Action {
        // RemoteInput writes the typed text into the intent, so this one PendingIntent must be
        // mutable; it is explicit (our own receiver), so nothing else can be pointed at.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(
            app, target.notificationId * 8 + 7, AgentReplyReceiver.intent(app, target, ReplyAction.Text("")), flags,
        )
        val input = RemoteInput.Builder(AgentReplyReceiver.KEY_TEXT)
            .setLabel(app.getString(R.string.agent_reply_hint, tool))
            .build()
        return NotificationCompat.Action.Builder(0, app.getString(R.string.agent_reply_answer), pi)
            .addRemoteInput(input)
            .setAllowGeneratedReplies(false)
            .setAuthenticationRequired(true)
            .setShowsUserInterface(false)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .build()
    }

    private fun channel(app: Context, id: String, nameRes: Int) {
        app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(id, app.getString(nameRes), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    @SuppressLint("MissingPermission")
    private fun post(app: Context, id: Int, b: NotificationCompat.Builder) {
        runCatching { NotificationManagerCompat.from(app).notify(id, b.build()) }
    }

    private fun cancel(context: Context, id: Int) {
        runCatching { NotificationManagerCompat.from(context.applicationContext).cancel(id) }
    }

    fun mayNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
}

/** Which question an answer belongs to; travels in the action's intent. */
data class ReplyTarget(val hostId: Long, val tabId: String, val fingerprint: String, val notificationId: Int, val tool: String)
