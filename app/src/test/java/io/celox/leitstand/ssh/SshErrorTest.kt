package io.celox.leitstand.ssh

import net.schmizz.sshj.common.DisconnectReason
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.userauth.UserAuthException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class SshErrorTest {
    @Test
    fun socketTimeoutIsTimeout() {
        assertTrue(SocketTimeoutException("connect timed out").toSshError("mac") is SshError.Timeout)
    }

    @Test
    fun connectExceptionIsUnreachableWithHost() {
        val e = ConnectException("Connection refused").toSshError("mac.local")
        assertTrue(e is SshError.Unreachable)
        assertEquals("mac.local", (e as SshError.Unreachable).host)
    }

    @Test
    fun unknownHostIsUnreachable() {
        assertTrue(UnknownHostException("nope").toSshError("nope") is SshError.Unreachable)
    }

    @Test
    fun userAuthExceptionIsAuthFailed() {
        assertTrue(UserAuthException("Exhausted available authentication methods").toSshError() is SshError.AuthFailed)
    }

    @Test
    fun transportExceptionIsDisconnectedWithReason() {
        val e = TransportException(DisconnectReason.CONNECTION_LOST, "Broken pipe").toSshError()
        assertTrue(e is SshError.Disconnected)
        assertTrue((e as SshError.Disconnected).reason, e.reason.contains("CONNECTION_LOST"))
        assertTrue(e.reason, e.reason.contains("Broken pipe"))
    }

    @Test
    fun transportExceptionWrappingSocketErrorUsesTheCause() {
        // sshj wraps socket errors in TransportException; the specific cause must win.
        assertTrue(TransportException(SocketTimeoutException("Read timed out")).toSshError() is SshError.Timeout)
        assertTrue(TransportException(ConnectException("refused")).toSshError("h") is SshError.Unreachable)
    }

    @Test
    fun sshErrorPassesThrough() {
        val e = SshError.AuthFailed()
        assertSame(e, e.toSshError())
    }
}
