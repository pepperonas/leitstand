package io.celox.leitstand.ui.iterm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeSubscriptionTest {
    private val error = "Claude Code can't use your Claude subscription"

    @Test fun billingWithoutRetryPrompt() {
        assertTrue(claudeSubscriptionBlocked("$error, usually because a payment is past due · Pay or renew at https://claude.ai/settings/billing"))
        assertTrue(claudeSubscriptionBlocked("Claude Code can’t use your Claude sub scription https://claude.ai/set tings/billing"))
        assertTrue(claudeSubscriptionBlocked("$error ❯ Once fixed, resend your message"))
    }

    @Test fun ignoreIncidentalAndSupersededMessages() {
        assertFalse(claudeSubscriptionBlocked("https://claude.ai/settings/billing"))
        assertFalse(claudeSubscriptionBlocked("$error payment is past due ❯ Next request"))
        assertFalse(claudeSubscriptionBlocked("Usage limit reached"))
    }
}
