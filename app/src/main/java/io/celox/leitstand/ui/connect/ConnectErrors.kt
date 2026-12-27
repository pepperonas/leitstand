package io.celox.leitstand.ui.connect

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import io.celox.leitstand.R
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ssh.toSshError
import io.celox.leitstand.ui.UiText

/** Readable text for a failed connect. The host key case is shown by [HostKeyDialog] instead. */
fun connectErrorText(e: Throwable, host: String): UiText {
    val chain = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(16)
    if (chain.any { it is UserNotAuthenticatedException }) return UiText(R.string.error_key_locked)
    if (chain.any { it is KeyPermanentlyInvalidatedException }) return UiText(R.string.error_key_invalidated)
    return when (val err = e.toSshError(host)) {
        is SshError.Slow -> UiText(R.string.error_slow, host)
        is SshError.Timeout -> UiText(R.string.error_timeout, host)
        is SshError.Unreachable -> UiText(R.string.error_unreachable, host)
        is SshError.AuthFailed -> UiText(R.string.error_auth_failed)
        is SshError.HostKeyRejected -> UiText(R.string.error_host_key_rejected)
        is SshError.Disconnected -> UiText(R.string.error_disconnected, err.reason)
    }
}

/** Text for a session that has ended: [error] null = clean end, otherwise the same mapping as connect. */
fun closedReasonText(error: SshError?, host: String): UiText =
    if (error == null) UiText(R.string.terminal_closed_remote) else connectErrorText(error, host)
