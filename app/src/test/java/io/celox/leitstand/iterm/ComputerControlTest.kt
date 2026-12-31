package io.celox.leitstand.iterm

import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComputerControlTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val channels = mutableListOf<FakeCommandChannel>()
    private var broken = 0
    private val connections = mutableListOf<FakeConnection>()
    private val control = ComputerControl({
        if (broken-- > 0) null
        else FakeConnection(FakeShellChannel(), command = FakeCommandChannel().also { channels += it }).also { connections += it }
    }, retryMs = 20)

    @After fun tearDown() { scope.cancel(); channels.forEach { runCatching { it.remote.close() } } }

    private fun ui(what: (ComputerUi) -> Boolean) = runBlocking { withTimeout(5_000) { control.ui.first(what) } }
    private fun until(what: () -> Boolean) = runBlocking { withTimeout(5_000) { while (!what()) delay(5) } }
    private fun say(line: String) { channels.last().remote.write((line + "\n").toByteArray()); channels.last().remote.flush() }
    private fun state(done: Int, volume: Any? = 40, muted: Any? = false, locked: Boolean = false, display: Boolean = true) =
        say("""{"op":"control","done":$done,"volume":$volume,"muted":$muted,"locked":$locked,"display":$display}""")
    private fun sent() = String(channels.last().sent)

    @Test fun whatWasTappedHoldsUntilTheComputerNamesItAsDone() {
        scope.launch { control.run() }
        until { channels.size == 1 }
        assertEquals(listOf(ComputerControl.COMMAND), connections.single().commands)
        control.send(ComputerCommand.Lock)      // nothing known yet: nothing is sent blindly
        state(0)
        ui { it.state?.volume == 40 }
        control.send(ComputerCommand.Volume(70))
        control.send(ComputerCommand.Display(false))
        assertEquals(ComputerState(70, false, false, false), control.ui.value.state)
        until { sent().lines().size == 3 }
        assertTrue(sent(), sent().lines()[0].let { "\"volume\"" in it && "70" in it && "\"n\":1" in it })
        state(0, volume = 41)                   // measured before the command: does not jump back
        delay20()
        assertEquals(70, control.ui.value.state?.volume)
        state(1, volume = 69)                   // the computer's own steps: its number counts
        ui { it.state?.volume == 69 && it.state?.display == false }
        state(2, volume = 69, display = true)   // it did not go off: say so
        ui { it.state?.display == true }
    }

    private fun delay20() = runBlocking { delay(60) }

    @Test fun aFailureIsSaidAndForgottenWithTheNextTap() {
        scope.launch { control.run() }
        until { channels.size == 1 }
        state(0)
        ui { it.state != null }
        control.send(ComputerCommand.Mute(true))
        assertEquals(true, control.ui.value.state?.muted)
        say("""{"op":"error","code":"failed","n":1}""")
        assertEquals(false, ui { it.failed }.state?.muted)
        control.send(ComputerCommand.Mute(true))
        assertTrue(!control.ui.value.failed)
    }

    @Test fun anOutputWithoutVolumeAndNonsenseAreHarmless() {
        scope.launch { control.run() }
        until { channels.size == 1 }
        say("nonsense")
        state(0, volume = null, muted = null)
        val s = ui { it.state != null }.state!!
        assertNull(s.volume)
        assertNull(s.muted)
    }

    @Test fun itComesBackByItselfAndEndsWithTheSheet() {
        broken = 1
        val job = scope.launch { control.run() }
        ui { it.offline }
        until { channels.size == 1 }
        state(0)
        ui { !it.offline && it.state != null }
        channels.last().remote.close()
        assertNull(ui { it.offline }.state)
        control.send(ComputerCommand.Lock)      // into nothing: neither shown nor sent later
        assertNull(control.ui.value.state)
        until { channels.size == 2 }
        state(0)
        ui { it.state != null }
        assertEquals("", sent())
        runBlocking { withTimeout(5_000) { job.cancelAndJoin() } }
        assertTrue(channels.last().isClosed)
    }

    private fun unlock(text: String = "ge\"heim") = scope.async { control.unlock(text) }
    private fun <T> kotlinx.coroutines.Deferred<T>.get(): T = runBlocking { withTimeout(5_000) { await() } }

    @Test fun unlockingIsAnsweredByWhatTheComputerSays() {
        scope.launch { control.run() }
        val early = unlock()                        // before the computer has said anything: it waits
        until { channels.size == 1 }
        state(0, locked = true)
        until { "unlock" in sent() }
        assertEquals("ge\"heim", org.json.JSONObject(sent().lines()[0]).getString("text"))
        assertTrue(control.ui.value.state!!.locked)  // not shown as open before it is
        say("""{"op":"error","code":"unlock_refused","n":1}""")
        assertEquals(UnlockResult.Refused, early.get())
        state(1, locked = true)
        assertTrue(!control.ui.value.failed)
        val second = unlock()
        until { sent().lines().size == 3 }
        say("""{"op":"error","code":"unlock_permission","n":2}""")
        assertEquals(UnlockResult.NotAllowed, second.get())
        val third = unlock()
        until { sent().lines().size == 4 }
        state(3, locked = false)
        assertEquals(UnlockResult.Done, third.get())
        assertEquals(UnlockResult.Done, unlock().get())     // open already: nothing is typed
        assertEquals(4, sent().lines().size)
    }

    @Test fun aLostConnectionEndsUnlockingAndNothingIsRepeated() {
        scope.launch { control.run() }
        until { channels.size == 1 }
        state(0, locked = true)
        ui { it.state != null }
        val answer = unlock()
        until { "unlock" in sent() }
        channels.last().remote.close()
        assertEquals(UnlockResult.Lost, answer.get())
        until { channels.size == 2 }
        state(0, locked = true)
        ui { it.state != null }
        delay20()
        assertEquals("", sent())
    }

    @Test fun whetherItMayUnlockIsRead() {
        scope.launch { control.run() }
        until { channels.size == 1 }
        state(0)
        assertNull(ui { it.state != null }.state!!.unlock)
        say("""{"op":"control","done":0,"volume":1,"muted":false,"locked":true,"display":true,"unlock":true}""")
        ui { it.state?.unlock == true }
    }

    @Test fun louderUnmutesAndLockingDarkensTheScreen() {
        val s = ComputerState(10, true, false, true)
        assertEquals(s.copy(volume = 16, muted = false), ComputerControl.expected(s, ComputerCommand.Volume(16)))
        assertEquals(s.copy(volume = 0), ComputerControl.expected(s, ComputerCommand.Volume(0)))
        assertEquals(s.copy(locked = true, display = false), ComputerControl.expected(s, ComputerCommand.Lock))
    }
}
