package io.celox.leitstand.ui

import io.celox.leitstand.ui.hosts.HostForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostEditValidationTest {
    @Test fun emptyHostnameIsAnError() {
        val v = HostForm(hostname = "  ", username = "alex").validate()
        assertTrue(HostForm.Error.HOSTNAME_EMPTY in v.errors)
        assertTrue(!v.ok)
    }

    @Test fun nonNumericPortIsAnError() {
        val v = HostForm(hostname = "mac.local", port = "abc", username = "alex").validate()
        assertTrue(HostForm.Error.PORT_INVALID in v.errors)
    }

    @Test fun portOutOfRangeIsAnError() {
        assertTrue(HostForm.Error.PORT_INVALID in HostForm(hostname = "h", port = "70000", username = "u").validate().errors)
        assertTrue(HostForm.Error.PORT_INVALID in HostForm(hostname = "h", port = "0", username = "u").validate().errors)
    }

    @Test fun pastedUserHostPortIsSplit() {
        val v = HostForm(hostname = "user@host:2200").validate()
        assertEquals("user", v.form.username)
        assertEquals("host", v.form.hostname)
        assertEquals("2200", v.form.port)
        assertTrue(v.errors.toString(), v.ok)
    }

    @Test fun bracketedIpv6WithPortIsSplitAndBareIpv6IsLeftAlone() {
        val a = HostForm(hostname = "pi@[fe80::1]:2222").validate().form
        assertEquals("fe80::1", a.hostname); assertEquals("2222", a.port); assertEquals("pi", a.username)
        val b = HostForm(hostname = "fe80::1", username = "pi").validate()
        assertEquals("fe80::1", b.form.hostname); assertEquals("22", b.form.port)
        assertTrue(b.ok)
    }

    @Test fun emptyUsernameIsAnErrorAndLabelDefaultsToHostname() {
        assertTrue(HostForm.Error.USERNAME_EMPTY in HostForm(hostname = "h").validate().errors)
        val e = HostForm(hostname = "mac.local", username = "alex").validate().form.toEntity()
        assertEquals("mac.local", e.label)
        assertEquals(22, e.port)
    }

    @Test fun whitespaceInHostnameIsAnError() {
        assertTrue(HostForm.Error.HOSTNAME_INVALID in HostForm(hostname = "mac local", username = "u").validate().errors)
    }

    @Test fun typingUserAtDoesNotWipeTheUsername() {
        val f = HostForm(hostname = "alex@", username = "pi").splitHostField()
        assertEquals("alex@", f.hostname)
        assertEquals("pi", f.username)
    }

    @Test fun hostRowShowsEndedSession() {
        val h = io.celox.leitstand.data.HostEntity(id = 1, label = "a", hostname = "a", username = "u", keyId = null)
        val closed = io.celox.leitstand.session.TerminalSession.State.Closed(null)
        val rows = io.celox.leitstand.ui.hosts.hostRows(
            listOf(h),
            listOf(io.celox.leitstand.ui.hosts.SessionInfo("s1", 1, closed)),
            connecting = null,
        )
        assertEquals("s1", rows.single().sessionId)
        assertEquals(closed, rows.single().sessionState)
    }
}
