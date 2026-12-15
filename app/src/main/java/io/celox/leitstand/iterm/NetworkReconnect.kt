package io.celox.leitstand.iterm

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper

/**
 * Pure state machine for [ConnectivityManager.NetworkCallback]: ignores the initial `onAvailable`
 * Android delivers for an already-connected network at registration time, and fires [onChanged]
 * whenever the default network switches (Wi-Fi ↔ cellular / VPN) or comes back from offline.
 */
internal class NetworkChangeTracker(private val onChanged: () -> Unit) {
    private var current: Any? = null
    private var primed = false

    fun start(initiallyOnline: Boolean) {
        current = null
        primed = !initiallyOnline
    }

    fun available(network: Any) {
        if (!primed) {
            primed = true
            current = network
            return
        }
        if (current != network) {
            current = network
            onChanged()
        }
    }

    fun lost(network: Any) {
        primed = true
        if (current == network) current = null
    }
}

/**
 * Watches default network transitions while the app is in the foreground (`onStart`..`onStop`) and
 * triggers [onChanged] on the main thread so dropped bridges heal without manual retry.
 */
class NetworkReconnect(context: Context, onChanged: () -> Unit) {
    private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val main = Handler(Looper.getMainLooper())
    private val tracker = NetworkChangeTracker(onChanged)
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun onStart() {
        if (callback != null) return
        val manager = cm ?: return
        val online = runCatching { manager.activeNetwork != null }.getOrDefault(false)
        tracker.start(online)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.post { if (callback === this) tracker.available(network) }
            }

            override fun onLost(network: Network) {
                main.post { if (callback === this) tracker.lost(network) }
            }
        }
        if (runCatching { manager.registerDefaultNetworkCallback(cb) }.isSuccess) {
            callback = cb
        }
    }

    fun onStop() {
        val cb = callback ?: return
        callback = null
        runCatching { cm?.unregisterNetworkCallback(cb) }
    }
}
