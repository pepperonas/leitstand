package io.celox.leitstand

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.celox.leitstand.update.UpdateScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

class LeitstandApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        val startedAt = System.currentTimeMillis()
        installBouncyCastle()
        // Only leftovers of an earlier process: an image prepared during start-up must survive
        // (2 s slack accounts for filesystems with whole-second mtime resolution).
        val staleCutoffMs = startedAt - 2_000L
        container.processScope.launch(Dispatchers.IO) {
            container.imagePreparer.clearStale(staleCutoffMs)
            container.fileCache.clearStale(staleCutoffMs)
        }
        // The log knows the network it starts with, and every change from then on.
        runCatching { container.phoneNetwork.watch(container.connectionLog, container.processScope) }
        // Keeps the daily update check alive (unless switched off: then nothing is enqueued). Only
        // enqueues work; a WorkManager problem must never stop the app from starting.
        runCatching { UpdateScheduler.ensureScheduled(this) }
        // ProcessLifecycleOwner reports ON_STOP ~700 ms after the last activity stopped (so not on
        // rotation). BackgroundSupervisor keeps open SSH sessions and running agent checks alive
        // via SessionService, restores resized Mac windows after 30 s, and closes idle bridges.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                container.appInFront.value = true
                container.appLock.onForeground()
                container.backgroundSupervisor.onStart()
                container.networkReconnect.onStart()
                container.sessions.retryNow()
            }
            override fun onStop(owner: LifecycleOwner) {
                container.appInFront.value = false
                container.appLock.onBackground()
                container.networkReconnect.onStop()
                container.backgroundSupervisor.onStop()
            }
        })
    }
}

/**
 * Android ships a stripped-down, old provider under the name "BC" (no Ed25519/X25519, no modern
 * key exchange). sshj needs the full one, and it must be asked first: remove the platform copy and
 * insert the bundled provider at position 1 — `addProvider` would fail on the taken name.
 * Must run before the first SSHClient is created (docs/entscheidungen.md, SSH).
 */
fun installBouncyCastle() {
    if (Security.getProviders().firstOrNull() is BouncyCastleProvider) return
    Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
    Security.insertProviderAt(BouncyCastleProvider(), 1)
}

val android.content.Context.container: AppContainer
    get() = (applicationContext as LeitstandApp).container
