package io.celox.leitstand.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** awaitExec must honour timeoutMs even when the channel's streams never reach EOF. */
class ExecAwaitTest {
    /** A stdout that blocks forever (until released), like a stalled channel. */
    private class Stuck : InputStream() {
        val release = CountDownLatch(1)
        override fun read(): Int { release.await(); return -1 }
    }

    private fun empty() = ByteArrayInputStream(ByteArray(0))

    @Test(timeout = 5_000)
    fun streamThatNeverEndsStillTimesOut() {
        val stuck = Stuck()
        val aborted = AtomicBoolean(false)
        val start = System.nanoTime()
        try {
            awaitExec(stuck, empty(), 300, join = { }, exitStatus = { 0 },
                abort = { aborted.set(true); stuck.release.countDown() },
                onJoinFailure = { SshError.Timeout(it) })
            fail("no timeout")
        } catch (e: SshError.Timeout) {
            // expected
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 300 + 500)
        assertTrue("channel aborted", aborted.get())
    }

    @Test(timeout = 5_000)
    fun joinTimeoutReturnsWithinBound() {
        val stuck = Stuck()
        val start = System.nanoTime()
        try {
            awaitExec(stuck, Stuck(), 300,
                join = { ms -> Thread.sleep(ms); throw TimeoutException() },
                exitStatus = { null }, abort = { }, onJoinFailure = { SshError.Timeout(it) })
            fail("no timeout")
        } catch (e: SshError.Timeout) {
            // expected
        }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 300 + 500)
    }

    @Test
    fun normalRunReturnsOutput() {
        val r = awaitExec("out".byteInputStream(), "err".byteInputStream(), 1_000, join = { },
            exitStatus = { 3 }, abort = { fail("aborted") }, onJoinFailure = { SshError.Timeout(it) })
        assertEquals(ExecResult(3, "out", "err"), r)
    }
}
