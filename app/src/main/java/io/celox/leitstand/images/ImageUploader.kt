package io.celox.leitstand.images

import io.celox.leitstand.ssh.CommandChannel
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.toSshError
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed class ImageUploadError(message: String) : Exception(message) {
    class Stalled : ImageUploadError("no progress")
    class SizeMismatch(val sent: Long, val remote: Long) : ImageUploadError("size mismatch")
    class RemoteFailed(val exitCode: Int?, val stderr: String) : ImageUploadError("remote failed")
    class LocalFile(override val cause: IOException) : ImageUploadError("local file error")
}

/** Puts one local file on the remote machine over an exec channel of an existing connection. */
class ImageUploader(
    private val clock: () -> LocalDateTime = LocalDateTime::now,
    private val random: Random = Random.Default,
    private val stallTimeoutMs: Long = 30_000,
    private val answerTimeoutMs: Long = 120_000,
    private val openInput: (File) -> InputStream = { it.inputStream() },
) {
    /**
     * Cancellable. Connection failures surface as SshError (unchanged), problems with [file] as
     * [ImageUploadError.LocalFile]. [onProgress] is called on an IO thread, once per written chunk.
     */
    suspend fun upload(
        conn: Connection,
        file: File,
        ext: UploadName,
        onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> },
    ): RemoteImage = send(conn, file, { RemoteImages.command(RemoteImages.fileName(clock(), random, ext), it) }, RemoteImages::parseResult, onProgress)

    /** [upload] with another remote script: [command] gets the size, [parse] reads the script's answer. */
    suspend fun send(
        conn: Connection,
        file: File,
        command: (Long) -> String,
        parse: (String) -> RemoteImage?,
        onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> },
    ): RemoteImage {
        val total = file.length()
        val input = try { openInput(file) } catch (e: IOException) { throw ImageUploadError.LocalFile(e) }
        val ch = try {
            conn.openCommand(command(total))
        } catch (e: Throwable) {
            runCatching { input.close() }
            throw e
        }
        /** Set when [upload] has returned or thrown: an abandoned worker must not report progress. */
        val over = AtomicBoolean(false)
        val closing = AtomicBoolean(false)
        val lastProgress = AtomicLong(System.nanoTime())
        /** Nanotime after which the remote answer is overdue; 0 while still sending. */
        val answerDeadline = AtomicLong(0)
        val stallNanos = stallTimeoutMs * 1_000_000
        val answerNanos = answerTimeoutMs * 1_000_000
        // Closing writes to the network (sshj), so it always runs on IO, off the calling path, once.
        // It can block on the same transport lock as a stuck write, so nobody waits for it except
        // the paths where the worker has already ended.
        fun closeInBackground(): Job? =
            if (closing.compareAndSet(false, true)) background.launch { runCatching { ch.close() } } else null

        // Not a child of the caller: a write stuck in a plain socket write wakes neither on an
        // interrupt nor on a close, and joining it would hang Cancel and the stall limit with it.
        val work = background.async {
            try {
                // Interruptible: sshj's write waits for window space holding the stream's monitor,
                // where closing the channel cannot reach it; only an interrupt wakes it.
                runInterruptible {
                    transfer(ch, input, total, lastProgress, { isActive && !over.get() }) { sent, all ->
                        if (!over.get()) onProgress(sent, all)
                    }
                }
                answerDeadline.set(System.nanoTime() + answerNanos)
                val out = runInterruptible { ch.stdout.readBytes().toString(Charsets.UTF_8) }
                finish(ch, out, total, answerTimeoutMs, parse)
            } catch (e: IOException) {
                // Closing the channel on cancellation is what broke the write: stay a cancellation.
                if (!isActive) throw CancellationException("upload cancelled", e)
                throw e.toSshError()
            }
        }
        // However the worker ends — even long after upload gave up on it — the file is closed.
        work.invokeOnCompletion { runCatching { input.close() } }

        var workEnded = false
        try {
            val tick = (stallTimeoutMs / 4).coerceIn(20L, 1_000L)
            while (true) {
                // Cancellable wait that never joins the worker.
                val result = withTimeoutOrNull(tick) { work.await() }
                if (result != null) {
                    workEnded = true
                    return result
                }
                val now = System.nanoTime()
                val deadline = answerDeadline.get()
                val overdue = if (deadline != 0L) now > deadline else now - lastProgress.get() > stallNanos
                if (overdue) throw ImageUploadError.Stalled()
            }
        } catch (e: Throwable) {
            if (work.isCompleted) workEnded = true
            throw e
        } finally {
            over.set(true)
            work.cancel()
            val close = closeInBackground()
            // A finished worker holds no lock, so its close returns; wait for it then.
            if (workEnded && close != null) withContext(NonCancellable) { close.join() }
        }
    }

    private fun transfer(
        ch: CommandChannel, input: InputStream, total: Long, lastProgress: AtomicLong,
        active: () -> Boolean, onProgress: (Long, Long) -> Unit,
    ) {
        var sent = 0L
        input.use {
            val buf = ByteArray(CHUNK)
            while (true) {
                if (!active()) throw CancellationException("upload abandoned")
                val n = try { it.read(buf) } catch (e: IOException) { throw ImageUploadError.LocalFile(e) }
                if (n < 0) break
                ch.stdin.write(buf, 0, n)
                sent += n
                lastProgress.set(System.nanoTime())
                onProgress(sent, total)
            }
        }
        if (total == 0L) onProgress(0, 0)
        if (!active()) throw CancellationException("upload abandoned")
        ch.endInput()
        lastProgress.set(System.nanoTime())
    }

    private suspend fun finish(ch: CommandChannel, out: String, total: Long, waitMs: Long, parse: (String) -> RemoteImage?): RemoteImage {
        val exit = withTimeoutOrNull(waitMs) { ch.closed.first() }
        val stderr = ch.stderrTail().trim()
        if (exit != 0) throw ImageUploadError.RemoteFailed(exit, stderr)
        val result = parse(out) ?: throw ImageUploadError.RemoteFailed(exit, stderr)
        if (result.bytes != total) throw ImageUploadError.SizeMismatch(total, result.bytes)
        return result
    }

    /** Runs the transfer workers and channel closes; never a child of an upload's caller. */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private companion object {
        const val CHUNK = 32 * 1024
    }
}
