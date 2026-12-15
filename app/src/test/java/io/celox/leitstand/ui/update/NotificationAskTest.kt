package io.celox.leitstand.ui.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The notification permission is asked once, when an update is first offered (or on switching on by hand). */
class NotificationAskTest {

    @Test
    fun `asked once, on API 33 and newer, when an offer is shown and the permission is missing`() {
        assertTrue(shouldAskNotifications(sdkInt = 33, granted = false, alreadyAsked = false, offerShown = true))
        assertFalse("asked before", shouldAskNotifications(33, granted = false, alreadyAsked = true, offerShown = true))
        assertFalse("already granted", shouldAskNotifications(33, granted = true, alreadyAsked = false, offerShown = true))
        assertFalse("nothing to report", shouldAskNotifications(33, granted = false, alreadyAsked = false, offerShown = false))
        assertFalse("no runtime permission before 33", shouldAskNotifications(32, granted = false, alreadyAsked = false, offerShown = true))
    }
}
