package io.celox.leitstand.ssh

import kotlinx.coroutines.flow.Flow
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/**
 * A long-running remote command without a PTY (raw byte streams, e.g. JSON lines).
 * Unlike [Connection.exec] it streams: write to [stdin], read [stdout] while it runs.
 */
interface CommandChannel : Closeable {
    val stdout: InputStream

    /**
     * The last few KiB (8) of the command's stderr as text. stderr is drained continuously inside
     * the channel into a bounded buffer, so a chatty stderr can never stall stdout (SSH flow
     * control is per channel, not per stream). There is deliberately no stderr InputStream.
     */
    fun stderrTail(): String

    /** Every write is flushed; callers never need flush(). */
    val stdin: OutputStream

    /** Emits once the command has ended — its exit code, or null for a signal / lost connection — then completes. */
    val closed: Flow<Int?>

    /** Ends stdin (EOF for the remote command) but keeps the channel open, so [stdout] stays readable. */
    fun endInput()

    /**
     * Sends stdin EOF first, then (on a background thread) gives the remote up to [CLOSE_GRACE_MS]
     * to exit on its own before the channel is closed, so helpers can clean up on EOF.
     */
    override fun close()

    companion object {
        const val CLOSE_GRACE_MS = 2_000L
    }
}
