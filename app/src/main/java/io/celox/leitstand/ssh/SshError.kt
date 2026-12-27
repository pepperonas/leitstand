package io.celox.leitstand.ssh

import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.userauth.UserAuthException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

/** Everything [SshClient] and [Connection] throw. UI code only has to handle these five cases. */
sealed class SshError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** No answer in time: TCP connect, handshake, or a command ran past its limit. */
    open class Timeout(cause: Throwable? = null) : SshError("Timed out", cause)

    /** The machine took the TCP connection but its SSH server said nothing in time: awake, but too busy. */
    class Slow(cause: Throwable? = null) : Timeout(cause)

    /** Connection refused, no route, unknown host name. [host] is null when the caller did not say. */
    class Unreachable(val host: String?, cause: Throwable? = null) :
        SshError("Cannot reach ${host ?: "host"}", cause)

    /** The server refused our key. */
    class AuthFailed(cause: Throwable? = null) : SshError("Authentication failed", cause)

    /** The host key was declined by the user, or it changed ([HostKeyDecision.Mismatch]/[HostKeyDecision.OtherKeyType]). */
    class HostKeyRejected(val decision: HostKeyDecision) : SshError("Host key rejected: $decision")

    /** The transport died or the server closed it; [reason] is for display. */
    class Disconnected(val reason: String, cause: Throwable? = null) : SshError("Disconnected: $reason", cause)
}

/**
 * Maps whatever sshj or the socket layer threw to an [SshError]. sshj wraps socket errors in
 * [TransportException], so the cause chain is searched for the most specific known type first.
 */
fun Throwable.toSshError(host: String? = null): SshError {
    if (this is SshError) return this
    val chain = generateSequence(this) { it.cause.takeIf { c -> c !== it } }.take(16).toList()
    for (t in chain) {
        when (t) {
            is SshError -> return t
            is SocketTimeoutException, is TimeoutException -> return SshError.Timeout(this)
            is ConnectException, is NoRouteToHostException, is UnknownHostException, is PortUnreachableException ->
                return SshError.Unreachable(host, this)
            is UserAuthException -> return SshError.AuthFailed(this)
        }
    }
    val reason = when (this) {
        is TransportException -> listOfNotNull(disconnectReason?.name, message).joinToString(": ")
        is IOException -> message ?: javaClass.simpleName
        else -> message ?: javaClass.simpleName
    }
    return SshError.Disconnected(reason.ifBlank { javaClass.simpleName }, this)
}
