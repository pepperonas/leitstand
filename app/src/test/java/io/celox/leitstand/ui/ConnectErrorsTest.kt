package io.celox.leitstand.ui

import android.security.keystore.UserNotAuthenticatedException
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.R
import androidx.test.core.app.ApplicationProvider
import org.robolectric.annotation.Config
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ui.connect.closedReasonText
import io.celox.leitstand.ui.connect.connectErrorText
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ConnectException

@RunWith(AndroidJUnit4::class)
class ConnectErrorsTest {
    private fun id(e: Throwable) = connectErrorText(e, "mac:22").id

    @Test fun everySshErrorHasItsOwnText() {
        assertEquals(R.string.error_timeout, id(SshError.Timeout()))
        assertEquals(R.string.error_slow, id(SshError.Slow()))
        assertEquals(R.string.error_unreachable, id(SshError.Unreachable("mac")))
        assertEquals(R.string.error_auth_failed, id(SshError.AuthFailed()))
        assertEquals(R.string.error_host_key_rejected, id(SshError.HostKeyRejected(HostKeyDecision.Trusted)))
        assertEquals(R.string.error_disconnected, id(SshError.Disconnected("eof")))
        assertEquals(R.string.error_unreachable, id(ConnectException("refused")))
    }

    @Test fun lockedKeyIsExplainedNotCrashed() {
        assertEquals(R.string.error_key_locked, id(UserNotAuthenticatedException()))
        assertEquals(R.string.error_key_locked, id(IllegalStateException("x", UserNotAuthenticatedException())))
    }

    @Test fun closedReasons() {
        assertEquals(R.string.terminal_closed_remote, closedReasonText(null, "mac").id)
        assertEquals(R.string.error_disconnected, closedReasonText(SshError.Disconnected("eof"), "mac").id)
        assertEquals(R.string.error_timeout, closedReasonText(SshError.Timeout(), "mac").id)
    }

    @Test @Config(qualifiers = "de")
    fun closeReasonIsGermanUnderDeLocale() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("Verbindung getrennt: eof", closedReasonText(SshError.Disconnected("eof"), "mac").resolve(ctx))
        assertEquals("Die entfernte Shell wurde beendet.", closedReasonText(null, "mac").resolve(ctx))
    }
}
