package io.celox.leitstand.ssh

import kotlinx.coroutines.flow.Flow
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/**
 * A running remote shell. [output] carries the PTY's bytes (stdout and stderr merged by the PTY);
 * every write to [input] is sent at once (it flushes itself). Both block, so use them off the main
 * thread.
 */
interface ShellChannel : Closeable {
    val output: InputStream
    val input: OutputStream

    /** Sends an SSH window-change; the remote `stty size` follows. */
    fun resize(cols: Int, rows: Int)

    /** Emits once when the channel has closed (shell exited, [close] or connection lost), then completes. */
    val closed: Flow<Unit>
}
