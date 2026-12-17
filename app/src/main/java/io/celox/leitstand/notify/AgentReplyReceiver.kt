package io.celox.leitstand.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import io.celox.leitstand.R
import io.celox.leitstand.container
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs a button of an agent notification: reconnects to the helper if needed, checks that the
 * question is still the same ([AgentReplier]) and types the answer. Not exported; the intents come
 * only from this app's own notifications.
 */
class AgentReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val request = parse(intent) ?: return
        val app = context.applicationContext
        val pending = goAsync()
        app.container.processScope.launch {
            try {
                val outcome = withTimeoutOrNull(TIMEOUT_MS) {
                    app.container.replyToAgent(request.target, request.action)
                } ?: ReplyOutcome.Unreachable
                AgentNotifications.replied(app, request.target, outcome, answerLabel(app, request.action))
            } finally {
                pending.finish()
            }
        }
    }

    internal data class Request(val target: ReplyTarget, val action: ReplyAction)

    companion object {
        private const val ACTION = "io.celox.leitstand.AGENT_REPLY"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_TAB = "tab"
        private const val EXTRA_FINGERPRINT = "fingerprint"
        private const val EXTRA_NOTIFICATION = "notification"
        private const val EXTRA_TOOL = "tool"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_KEY = "key"
        const val KEY_TEXT = "reply_text"

        /** Below the 60 s Android gives a background broadcast, with room to post the result. */
        const val TIMEOUT_MS = 25_000L

        fun intent(context: Context, target: ReplyTarget, action: ReplyAction): Intent =
            Intent(context, AgentReplyReceiver::class.java).setAction(ACTION)
                .putExtra(EXTRA_HOST, target.hostId)
                .putExtra(EXTRA_TAB, target.tabId)
                .putExtra(EXTRA_FINGERPRINT, target.fingerprint)
                .putExtra(EXTRA_NOTIFICATION, target.notificationId)
                .putExtra(EXTRA_TOOL, target.tool)
                .putExtra(EXTRA_KIND, when (action) { is ReplyAction.Option -> "option"; ReplyAction.Enter -> "enter"; is ReplyAction.Text -> "text" })
                .putExtra(EXTRA_KEY, (action as? ReplyAction.Option)?.key)

        /** Null for anything that is not a complete request of ours (a broken bundle counts as none). */
        internal fun parse(intent: Intent): Request? = try {
            if (intent.action != ACTION) null else {
                val host = intent.getLongExtra(EXTRA_HOST, -1L)
                val tab = intent.getStringExtra(EXTRA_TAB)
                val fp = intent.getStringExtra(EXTRA_FINGERPRINT)
                val id = intent.getIntExtra(EXTRA_NOTIFICATION, 0)
                val tool = intent.getStringExtra(EXTRA_TOOL).orEmpty()
                val action = when (intent.getStringExtra(EXTRA_KIND)) {
                    "option" -> intent.getStringExtra(EXTRA_KEY)?.takeIf { it.matches(Regex("\\d{1,2}")) }?.let { ReplyAction.Option(it) }
                    "enter" -> ReplyAction.Enter
                    "text" -> RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()
                        ?.takeIf { it.isNotBlank() }?.let { ReplyAction.Text(it) }
                    else -> null
                }
                if (host <= 0 || tab.isNullOrEmpty() || fp.isNullOrEmpty() || id == 0 || action == null) null
                else Request(ReplyTarget(host, tab, fp, id, tool), action)
            }
        } catch (_: RuntimeException) {
            null
        }

        internal fun answerLabel(context: Context, action: ReplyAction): String = when (action) {
            is ReplyAction.Option -> context.getString(R.string.agent_reply_sent_option, action.key)
            ReplyAction.Enter -> context.getString(R.string.agent_reply_enter)
            is ReplyAction.Text -> action.text.trim().let { if (it.length > 120) it.take(119) + "…" else it }
        }
    }
}
