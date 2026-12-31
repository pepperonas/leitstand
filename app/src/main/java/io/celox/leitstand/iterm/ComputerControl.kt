package io.celox.leitstand.iterm

import io.celox.leitstand.ssh.CommandChannel
import io.celox.leitstand.ssh.Connection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** What the computer reports. [volume]/[muted] are null when its sound output keeps the volume to itself. */
data class ComputerState(val volume: Int?, val muted: Boolean?, val locked: Boolean, val display: Boolean,
    /** May the app unlock it? null: the computer cannot, or has not said yet. */
    val unlock: Boolean? = null)

sealed interface ComputerCommand {
    data class Volume(val level: Int) : ComputerCommand
    data class Mute(val on: Boolean) : ComputerCommand
    data class Display(val on: Boolean) : ComputerCommand
    data object Lock : ComputerCommand

    /** Not a data class: [text] is the computer's password and must not show in any text of this. */
    class Unlock(val text: String) : ComputerCommand

    /** Shows the question for the permission on the computer's own screen. */
    data object UnlockSetup : ComputerCommand
}

/** [Refused]: typed, but still locked. [NotAllowed]: the permission on the computer is missing. [Lost]: no answer. */
enum class UnlockResult { Done, Refused, NotAllowed, Failed, Lost }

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
    private var unlocking: Pair<Int, CompletableDeferred<UnlockResult>>? = null

    fun send(command: ComputerCommand) {
        put(command, null)
    }

    private fun put(command: ComputerCommand, answer: CompletableDeferred<UnlockResult>?): Boolean {
        synchronized(lock) {
            val out = outgoing ?: return false
            if (reported == null) return false
            val n = ++number
            if (answer != null) unlocking = n to answer
            if (out.trySend(encode(command, n)).isFailure) return false
            pending[n] = command
        }
        show { it.copy(failed = false) }
        return true
    }

    /**
     * Types [text] at the lock screen, once: nothing here tries it again. Waits for the computer first, because the
     * phone's own unlock prompt may have cost us the connection.
     */
    suspend fun unlock(text: String): UnlockResult {
        val state = withTimeoutOrNull(CONNECT_WAIT_MS) { ui.first { it.state != null }.state } ?: return UnlockResult.Lost
        if (!state.locked) return UnlockResult.Done
        val answer = CompletableDeferred<UnlockResult>()
        if (!put(ComputerCommand.Unlock(text), answer)) return UnlockResult.Lost
        return withTimeoutOrNull(UNLOCK_WAIT_MS) { answer.await() } ?: UnlockResult.Lost
    }

    /** Under [lock]. The answer to the unlock request [n] (null: whichever is open). */
    private fun answer(n: Int?, result: UnlockResult) {
        val (number, waiting) = unlocking ?: return
        if (n == null || n == number) { unlocking = null; waiting.complete(result) }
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
                synchronized(lock) { outgoing = null; pending.clear(); reported = null; answer(null, UnlockResult.Lost) }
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
                        unlock = o.opt("unlock") as? Boolean,
                    )
                    unlocking?.first?.let { if (it <= o.optInt("done")) answer(it, UnlockResult.Done) }
                    pending.keys.removeAll { it <= o.optInt("done") }
                }
                show { it.copy(offline = false) }
            }
            "error" -> {
                val result = when (o.optString("code")) {
                    "failed" -> UnlockResult.Failed
                    "unlock_refused" -> UnlockResult.Refused
                    "unlock_permission" -> UnlockResult.NotAllowed
                    else -> return
                }
                val n = o.optInt("n")
                val other = synchronized(lock) {
                    pending.remove(n)
                    (unlocking?.first != n).also { answer(n, result) }
                }
                show { it.copy(failed = other) }    // unlock() says itself what became of it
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
        const val CONNECT_WAIT_MS = 20_000L
        const val UNLOCK_WAIT_MS = 70_000L     // longer than the helper waits for its program

        private suspend fun currentCoroutineIsActive() = kotlin.coroutines.coroutineContext.isActive

        internal fun encode(c: ComputerCommand, n: Int): String = JSONObject().put("n", n).apply {
            when (c) {
                is ComputerCommand.Volume -> put("op", "volume").put("level", c.level.coerceIn(0, 100))
                is ComputerCommand.Mute -> put("op", "mute").put("on", c.on)
                is ComputerCommand.Display -> put("op", "display").put("on", c.on)
                ComputerCommand.Lock -> put("op", "lock")
                is ComputerCommand.Unlock -> put("op", "unlock").put("text", c.text)
                ComputerCommand.UnlockSetup -> put("op", "unlock_setup")
            }
        }.toString()

        /** How the computer will be once [c] is done (louder also unmutes, locking switches the screen off). */
        internal fun expected(s: ComputerState, c: ComputerCommand): ComputerState = when (c) {
            is ComputerCommand.Volume -> s.copy(volume = c.level.coerceIn(0, 100), muted = if (c.level > 0) false else s.muted)
            is ComputerCommand.Mute -> s.copy(muted = c.on)
            is ComputerCommand.Display -> s.copy(display = c.on)
            ComputerCommand.Lock -> s.copy(locked = true, display = false)
            is ComputerCommand.Unlock, ComputerCommand.UnlockSetup -> s     // only what it reports counts
        }
    }
}
