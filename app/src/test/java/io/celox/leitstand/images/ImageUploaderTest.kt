package io.celox.leitstand.images

import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import io.celox.leitstand.ssh.SshError
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.time.LocalDateTime
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ImageUploaderTest {
    private val now = LocalDateTime.of(2026, 12, 14, 18, 5, 9)
    private val files = mutableListOf<File>()

    @After fun cleanup() = files.forEach { it.delete() }

    private fun tempFile(size: Int): File =
        File.createTempFile("upload", ".bin").also { files += it; it.writeBytes(Random(7).nextBytes(size)) }

    private fun uploader(stallMs: Long = 30_000) = ImageUploader({ now }, Random(1), stallMs)
    private val name = RemoteImages.fileName(now, Random(1), UploadName.Jpg)
    private val remotePath = "/home/u/.leitstand/images/$name"

    /** The "remote" answers when stdin EOF arrives, like `cat` ending and the script printing its result. */
    private fun answering(text: String, exit: Int = 0, stderr: String = "") = FakeCommandChannel().also { ch ->
        ch.stderr = stderr
        ch.onEndInput = { ch.remote.write(text.toByteArray()); ch.remoteExit(exit) }
    }

    private fun conn(ch: FakeCommandChannel) = FakeConnection(FakeShellChannel(), commandFactory = { ch })

    @Test fun uploadsBytesAndReturnsRemotePath() = runBlocking {
        val file = tempFile(100_000)
        val ch = answering("$remotePath\n100000\n")
        val c = conn(ch)
        val progress = mutableListOf<Pair<Long, Long>>()
        val r = uploader().upload(c, file, UploadName.Jpg) { s, t -> progress += s to t }
        assertEquals(RemoteImage(remotePath, 100_000), r)
        assertArrayEquals(file.readBytes(), ch.sent)
        assertTrue(ch.inputEnded)
        assertEquals(listOf(RemoteImages.command(name, 100_000)), c.commands)
        assertEquals(100_000L to 100_000L, progress.last())
        assertTrue(progress.size > 1)
        assertTrue(progress.zipWithNext().all { (a, b) -> a.first < b.first })
        assertTrue(ch.isClosed)
        assertNotSame(Thread.currentThread(), ch.closedOnThread)
    }

    @Test fun sizeMismatchFails() = runBlocking {
        val file = tempFile(100_000)
        try {
            uploader().upload(conn(answering("$remotePath\n99999\n")), file, UploadName.Jpg)
            fail("no error")
        } catch (e: ImageUploadError.SizeMismatch) {
            assertEquals(100_000L, e.sent)
            assertEquals(99_999L, e.remote)
        }
    }

    @Test fun remoteFailureCarriesStderr() = runBlocking {
        val file = tempFile(1000)
        try {
            uploader().upload(conn(answering("", exit = 1, stderr = "No space left on device")), file, UploadName.Jpg)
            fail("no error")
        } catch (e: ImageUploadError.RemoteFailed) {
            assertEquals(1, e.exitCode)
            assertEquals("No space left on device", e.stderr)
        }
    }

    @Test fun garbageAnswerFails() = runBlocking {
        val file = tempFile(1000)
        try {
            uploader().upload(conn(answering("hello")), file, UploadName.Jpg)
            fail("no error")
        } catch (e: ImageUploadError.RemoteFailed) {
            assertEquals(0, e.exitCode)
        }
    }

    @Test(timeout = 5_000) fun stallFails() = runBlocking {
        val file = tempFile(100_000)
        val ch = FakeCommandChannel(blockWrites = true)
        val start = System.nanoTime()
        try {
            uploader(stallMs = 200).upload(conn(ch), file, UploadName.Jpg)
            fail("no error")
        } catch (e: ImageUploadError.Stalled) {
            // expected
        }
        assertTrue("took too long", (System.nanoTime() - start) / 1_000_000 < 2_000)
        // On a stall the close runs in the background (it may block on a stuck transport).
        withTimeout(2_000) { while (!ch.isClosed) delay(20) }
    }

    @Test(timeout = 5_000) fun cancelClosesChannel() = runBlocking {
        val file = tempFile(100_000)
        val ch = FakeCommandChannel(blockWrites = true)
        val started = CompletableDeferred<Unit>()
        val job = async(Dispatchers.Default) {
            uploader().upload(conn(ch), file, UploadName.Jpg) { _, _ -> }
        }
        launch { delay(200); started.complete(Unit) }
        started.await()
        job.cancel()
        withTimeout(2_000) { while (!ch.isClosed) delay(20) }
        assertTrue(job.isCancelled)
        assertFalse(ch.inputEnded)
    }

    /** Opens files like the uploader does and counts down [closed] when the stream is closed. */
    private class TrackingOpen {
        val closed = CountDownLatch(1)
        fun open(f: File) = object : FileInputStream(f) {
            override fun close() { super.close(); closed.countDown() }
        }
    }

    @Test(timeout = 5_000) fun stuckWriteThatIgnoresInterruptsStillStalls() = runBlocking {
        val file = tempFile(100_000)
        val release = CountDownLatch(1)
        val ch = FakeCommandChannel(stuckWrites = release)
        val start = System.nanoTime()
        try {
            ImageUploader({ now }, Random(1), stallTimeoutMs = 200).upload(conn(ch), file, UploadName.Jpg)
            fail("no error")
        } catch (e: ImageUploadError.Stalled) {
            // expected
        } finally {
            release.countDown()
        }
        assertTrue("took too long", (System.nanoTime() - start) / 1_000_000 < 1_500)
        withTimeout(2_000) { while (!ch.isClosed) delay(20) }
    }

    @Test(timeout = 5_000) fun cancelDuringAStuckWriteEndsPromptly() = runBlocking {
        val file = tempFile(100_000)
        val release = CountDownLatch(1)
        val ch = FakeCommandChannel(stuckWrites = release)
        try {
            val job = async(Dispatchers.Default) { uploader().upload(conn(ch), file, UploadName.Jpg) }
            assertTrue(ch.writeStuck.await(2, TimeUnit.SECONDS))
            val start = System.nanoTime()
            job.cancel()
            val ended = withTimeout(1_000) { runCatching { job.await() } }
            assertTrue("upload did not end promptly", (System.nanoTime() - start) / 1_000_000 < 1_000)
            assertTrue(ended.exceptionOrNull() is CancellationException)
            withTimeout(2_000) { while (!ch.isClosed) delay(20) }
        } finally {
            release.countDown()
        }
    }

    @Test(timeout = 5_000) fun abandonedWriteStaysQuietAndClosesTheFileWhenReleased() = runBlocking {
        val file = tempFile(100_000)
        val release = CountDownLatch(1)
        val ch = FakeCommandChannel(stuckWrites = release)
        val tracking = TrackingOpen()
        val progress = CopyOnWriteArrayList<Long>()
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
        try {
            try {
                ImageUploader({ now }, Random(1), stallTimeoutMs = 200, openInput = tracking::open)
                    .upload(conn(ch), file, UploadName.Jpg) { s, _ -> progress += s }
                fail("no error")
            } catch (e: ImageUploadError.Stalled) {
                // expected
            }
            val seen = progress.size
            assertEquals("stream closed while the write was still stuck", 1L, tracking.closed.count)
            release.countDown()
            assertTrue("file stream not closed", tracking.closed.await(2, TimeUnit.SECONDS))
            Thread.sleep(100)
            assertEquals("onProgress after upload returned", seen, progress.size)
            assertEquals(emptyList<Throwable>(), uncaught.toList())
        } finally {
            release.countDown()
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }

    @Test fun slowAnswerAfterTheStallLimitIsStillFine() = runBlocking {
        val file = tempFile(1000)
        val ch = FakeCommandChannel()
        ch.onEndInput = {
            Thread {
                Thread.sleep(600)
                ch.remote.write("$remotePath\n1000\n".toByteArray()); ch.remoteExit(0)
            }.apply { isDaemon = true }.start()
        }
        val r = ImageUploader({ now }, Random(1), stallTimeoutMs = 200, answerTimeoutMs = 5_000)
            .upload(conn(ch), file, UploadName.Jpg)
        assertEquals(RemoteImage(remotePath, 1000), r)
    }

    @Test(timeout = 5_000) fun noAnswerWithinTheAnswerLimitIsStalled() = runBlocking {
        val file = tempFile(1000)
        val ch = FakeCommandChannel()
        try {
            ImageUploader({ now }, Random(1), stallTimeoutMs = 200, answerTimeoutMs = 400)
                .upload(conn(ch), file, UploadName.Jpg)
            fail("no error")
        } catch (e: ImageUploadError.Stalled) {
            // expected
        }
        withTimeout(2_000) { while (!ch.isClosed) delay(20) }
    }

    @Test fun missingLocalFileIsLocalFileErrorAndOpensNothing() = runBlocking {
        val c = FakeConnection(FakeShellChannel(), commandFactory = { FakeCommandChannel() })
        try {
            uploader().upload(c, File("/nonexistent/leitstand-nope.jpg"), UploadName.Jpg)
            fail("no error")
        } catch (e: ImageUploadError.LocalFile) {
            assertEquals(java.io.FileNotFoundException::class.java, e.cause.javaClass)
        }
        assertTrue(c.commands.isEmpty())
    }

    @Test fun connectionLostSurfacesAsSshError() = runBlocking {
        val file = tempFile(1000)
        val c = FakeConnection(FakeShellChannel(), commandFactory = { throw SshError.Disconnected("gone") })
        try {
            uploader().upload(c, file, UploadName.Jpg)
            fail("no error")
        } catch (e: SshError.Disconnected) {
            assertEquals("gone", e.reason)
        }
    }
}
