package io.celox.leitstand.iterm

import io.celox.leitstand.ssh.CommandChannel
import io.celox.leitstand.ssh.Connection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What the computer reports. [volume]/[muted] are null when its sound output keeps the volume to itself. */
data class ComputerState(val volume: Int?, val muted: Boolean?, val locked: Boolean, val display: Boolean)

sealed interface ComputerCommand {
    data class Volume(val level: Int) : ComputerCommand
    data class Mute(val on: Boolean) : ComputerCommand
    data class Display(val on: Boolean) : ComputerCommand
    data object Lock : ComputerCommand
}

/** [state] is null until the computer has answered. [failed]: the last command did not work. */
data class ComputerUi(val state: ComputerState? = null, val offline: Boolean = false, val failed: Boolean = false)

/**
 * Screen, lock and sound of a computer, over a command channel of its own (`serve --control`): it works while iTerm2 is
 * silent. [run] keeps the channel while the sheet shows. What was tapped is shown at once and held until the computer
 * names that command as done; then only what it reports counts.
 */
class ComputerControl(
    private val connect: suspend () -> Connection?,
    private val retryMs: Long = RETRY_MS,
) {
    private val _ui = MutableStateFlow(ComputerUi())
    val ui: StateFlow<ComputerUi> = _ui.asStateFlow()

    private val lock = Any()
    private var reported: ComputerState? = null
    private var number = 0
    private val pending = LinkedHashMap<Int, ComputerCommand>()
    private var outgoing: Channel<String>? = null

    fun send(command: ComputerCommand) {
        synchronized(lock) {
            val out = outgoing ?: return
            if (reported == null) return
            val n = ++number
            if (out.trySend(encode(command, n)).isFailure) return
            pending[n] = command
        }
        show { it.copy(failed = false) }
    }

    suspend fun run() {
        while (currentCoroutineIsActive()) {
            val ch = try {
                withContext(Dispatchers.IO) { connect()?.openCommand(COMMAND) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (ch != null) try {
                use(ch)
            } finally {
                synchronized(lock) { outgoing = null; pending.clear(); reported = null }
                withContext(NonCancellable + Dispatchers.IO) { runCatching { ch.close() } }
            }
            _ui.update { it.copy(state = null, offline = true) }
            delay(retryMs)
        }
    }

    private suspend fun use(ch: CommandChannel) = coroutineScope {
        val out = Channel<String>(Channel.UNLIMITED)
        synchronized(lock) { outgoing = out; number = 0 }
        val writer = launch(Dispatchers.IO) {
            try {
                for (line in out) ch.stdin.write((line + "\n").toByteArray())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // the reader sees the end of the channel
            }
        }
        try {
            // Closing the channel ends a read that does not listen to the interrupt.
            val closer = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                try { kotlinx.coroutines.awaitCancellation() } finally {
                    withContext(NonCancellable + Dispatchers.IO) { runCatching { ch.close() } }
                }
            }
            runInterruptible(Dispatchers.IO) { ItermBridge.readLines(ch.stdout, ::onLine) }
            closer.cancel()
        } catch (_: java.io.IOException) {
            // connection lost
        } finally {
            writer.cancel()
        }
    }

    internal fun onLine(line: String) {
        val o = runCatching { JSONObject(line) }.getOrNull() ?: return
        when (o.optString("op")) {
            "control" -> {
                synchronized(lock) {
                    reported = ComputerState(
                        volume = (o.opt("volume") as? Int)?.takeIf { it in 0..100 },
                        muted = o.opt("muted") as? Boolean,
                        locked = o.optBoolean("locked"), display = o.optBoolean("display", true),
                    )
                    pending.keys.removeAll { it <= o.optInt("done") }
                }
                show { it.copy(offline = false) }
            }
            "error" -> if (o.optString("code") == "failed") {
                synchronized(lock) { pending.remove(o.optInt("n")) }
                show { it.copy(failed = true) }
            }
        }
    }

    private fun show(change: (ComputerUi) -> ComputerUi) = synchronized(lock) {
        val state = reported?.let { pending.values.fold(it, ::expected) }
        _ui.update { change(it).copy(state = state) }
    }

    companion object {
        const val COMMAND = "\"\$HOME/.local/bin/leitstand-iterm\" serve --control"
        const val RETRY_MS = 3_000L

        private suspend fun currentCoroutineIsActive() = kotlin.coroutines.coroutineContext.isActive

        internal fun encode(c: ComputerCommand, n: Int): String = JSONObject().put("n", n).apply {
            when (c) {
                is ComputerCommand.Volume -> put("op", "volume").put("level", c.level.coerceIn(0, 100))
                is ComputerCommand.Mute -> put("op", "mute").put("on", c.on)
                is ComputerCommand.Display -> put("op", "display").put("on", c.on)
                ComputerCommand.Lock -> put("op", "lock")
            }
        }.toString()

        /** How the computer will be once [c] is done (louder also unmutes, locking switches the screen off). */
        internal fun expected(s: ComputerState, c: ComputerCommand): ComputerState = when (c) {
            is ComputerCommand.Volume -> s.copy(volume = c.level.coerceIn(0, 100), muted = if (c.level > 0) false else s.muted)
            is ComputerCommand.Mute -> s.copy(muted = c.on)
            is ComputerCommand.Display -> s.copy(display = c.on)
            ComputerCommand.Lock -> s.copy(locked = true, display = false)
        }
    }
}
