package io.celox.leitstand.notify

import io.celox.leitstand.iterm.AgentExcerpt
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.PromptExcerpt
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.ui.iterm.promptPayload

/** What the user chose in an agent notification. */
sealed interface ReplyAction {
    /** A numbered choice of the agent's menu (the digit selects it, like pressing it at the Mac). */
    data class Option(val key: String) : ReplyAction
    /** Enter, for a question without numbered choices (confirms what the agent proposes). */
    data object Enter : ReplyAction
    /** Typed text: sent as a prompt; a lone digit of the menu counts as that choice. */
    data class Text(val text: String) : ReplyAction
}

enum class ReplyOutcome {
    Sent,
    /** The tab no longer shows the question the notification was about (answered at the Mac, moved on). */
    Changed,
    /** The tab was closed. */
    TabGone,
    /** No connection to the helper. */
    Unreachable,
    /** Connected, but the helper did not take the input. */
    Failed,
}

/** The few things a reply needs from a host's helper; [ItermBridge] behind it in the app. */
interface ReplyChannel {
    /** The tab list, or null if the helper cannot be reached. */
    suspend fun tabs(): List<ItermTab>?

    /** The end of [tabId]'s screen as plain lines, or null. */
    suspend fun screen(tabId: String): List<String>?

    suspend fun send(tabId: String, text: String): Boolean
}

/**
 * Answers a waiting agent from its notification. Before anything is typed it reads the tab again:
 * the agent must still be waiting and still show the same question ([AgentExcerpt.fingerprint]).
 * A digit meant for one question must never land in the next one.
 */
class AgentReplier(private val channelFor: suspend (hostId: Long) -> ReplyChannel?) {

    suspend fun reply(hostId: Long, tabId: String, fingerprint: String, action: ReplyAction): ReplyOutcome {
        val channel = channelFor(hostId) ?: return ReplyOutcome.Unreachable
        val tabs = channel.tabs() ?: return ReplyOutcome.Unreachable
        val tab = tabs.firstOrNull { it.id == tabId } ?: return ReplyOutcome.TabGone
        if (tab.status != Status.Waiting) return ReplyOutcome.Changed
        val screen = channel.screen(tabId) ?: return ReplyOutcome.Unreachable
        val now = PromptExcerpt.question(screen)
        if (tab.hint in listOf("queued", "approval") || io.celox.leitstand.iterm.AgentContextEngine.sensitive(now.text))
            return ReplyOutcome.Changed
        if (now.fingerprint != fingerprint) return ReplyOutcome.Changed
        val payload = payloadFor(action, now) ?: return ReplyOutcome.Failed
        return if (channel.send(tabId, payload)) ReplyOutcome.Sent else ReplyOutcome.Failed
    }

    companion object {
        /** The bytes [action] types for the question [excerpt] (null: nothing sensible to send). */
        fun payloadFor(action: ReplyAction, excerpt: AgentExcerpt): String? = when (action) {
            is ReplyAction.Option -> action.key.takeIf { k -> excerpt.options.any { it.key == k } }
            ReplyAction.Enter -> "\r"
            is ReplyAction.Text -> {
                val t = action.text.trim()
                excerpt.options.firstOrNull { it.key == t }?.key ?: promptPayload(action.text)
            }
        }
    }
}
