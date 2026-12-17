package io.celox.leitstand.notify

import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.PromptExcerpt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** [ReplyChannel] over a host's [ItermBridge]; waits up to [readyTimeoutMs] for a fresh connection. */
class BridgeReplyChannel(
    private val bridge: ItermBridge,
    private val readyTimeoutMs: Long = READY_TIMEOUT_MS,
) : ReplyChannel {
    override suspend fun tabs(): List<ItermTab>? {
        val st = withTimeoutOrNull(readyTimeoutMs) { bridge.state.first { it !is BridgeState.Connecting } }
        return (st as? BridgeState.Ready)?.tabs
    }

    override suspend fun screen(tabId: String): List<String>? =
        bridge.history(tabId, PromptExcerpt.SCREEN_LINES)?.let(PromptExcerpt::plain)

    override suspend fun send(tabId: String, text: String): Boolean = bridge.send(tabId, text)

    companion object {
        const val READY_TIMEOUT_MS = 15_000L
    }
}
