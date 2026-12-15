package io.celox.leitstand.iterm

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Ends the iTerm2 bridges when the app has stayed in the background for [delayMs]; coming back
 * earlier (a brief screen-off, a glance at another app) cancels it, so the mirror does not flap.
 * Main thread (ProcessLifecycleOwner callbacks).
 */
class BackgroundCloser(private val scope: CoroutineScope, private val delayMs: Long, private val close: () -> Unit) {
    private var job: Job? = null

    fun onStop() {
        job?.cancel()
        job = scope.launch {
            delay(delayMs)
            close()
        }
    }

    fun onStart() {
        job?.cancel()
        job = null
    }

    companion object {
        const val DELAY_MS = 30_000L
    }
}
