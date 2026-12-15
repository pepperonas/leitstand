package io.celox.leitstand.session

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the [io.celox.leitstand.ssh.CommandChannel] contract the bridge client will rely on. */
class FakeCommandChannelTest {
    @Test
    fun closedEmitsExitCodeOnce() = runBlocking {
        val ch = FakeCommandChannel()
        ch.remoteExit(3)
        assertEquals(3, ch.closed.first())
        assertEquals(3, ch.closed.first())
    }

    @Test
    fun closedIsNullOnConnectionLoss() = runBlocking {
        val ch = FakeCommandChannel()
        ch.remoteExit(null)
        assertNull(ch.closed.first())
    }

    @Test
    fun connectionOpensConfiguredCommand() = runBlocking {
        val cmd = FakeCommandChannel()
        val c = FakeConnection(FakeShellChannel(), command = cmd)
        val ch = c.openCommand("x")
        ch.stdin.write("hi".toByteArray())
        assertTrue(ch === cmd)
        assertEquals("hi", String(cmd.sent))
        try {
            FakeConnection(FakeShellChannel(), failOpenCommand = true).openCommand("x")
            org.junit.Assert.fail()
        } catch (e: java.io.IOException) { }
    }
}
