package io.celox.leitstand.netlog

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import kotlin.random.Random

/** Reads the phone's networks and their DNS servers from Android. */
class PhoneNetwork(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    fun state(): NetState {
        val active = cm.activeNetwork
        val info = active?.let(::info)
        @Suppress("DEPRECATION") // the only way to see what a VPN runs over
        val below = if (info != null && "vpn" in info.transports) cm.allNetworks.filter { it != active }.mapNotNull(::info).filter { "vpn" !in it.transports } else emptyList()
        return NetState(info, below.sortedBy { it.iface })
    }

    /** Tells [log] about every change while the app runs. */
    fun watch(log: ConnectionLog, scope: CoroutineScope) {
        val changes = Channel<Unit>(Channel.CONFLATED)
        scope.launch {
            for (x in changes) {
                delay(SETTLE_MS)     // Android reports one change in several steps
                changes.tryReceive()
                log.networkChanged()
            }
        }
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, p: LinkProperties) { changes.trySend(Unit) }
            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) { changes.trySend(Unit) }
            override fun onLost(network: Network) { changes.trySend(Unit) }
        })
    }

    private fun info(n: Network): NetInfo? {
        val c = cm.getNetworkCapabilities(n) ?: return null
        if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return null
        val p = cm.getLinkProperties(n)
        val private = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && p?.isPrivateDnsActive == true
        return NetInfo(
            transports = TRANSPORTS.filter { c.hasTransport(it.first) }.map { it.second },
            iface = p?.interfaceName,
            dns = p?.dnsServers.orEmpty().mapNotNull { it.hostAddress },
            privateDns = private,
            privateDnsHost = if (private && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) p?.privateDnsServerName else null,
            domains = p?.domains?.ifBlank { null },
            validated = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        )
    }

    private companion object {
        const val SETTLE_MS = 2_000L
        val TRANSPORTS = listOf(
            NetworkCapabilities.TRANSPORT_VPN to "vpn", NetworkCapabilities.TRANSPORT_WIFI to "wifi",
            NetworkCapabilities.TRANSPORT_CELLULAR to "mobile", NetworkCapabilities.TRANSPORT_ETHERNET to "ethernet",
        )
    }
}

/** Asks DNS servers one by one, which Android itself never tells. */
object DnsProbe {
    /** Asked for when the host has no name; reserved for examples, so it says nothing about the user. */
    const val TEST_NAME = "example.com"
    private const val TIMEOUT_MS = 2_500
    private const val PORT = 53

    /**
     * The host's name goes to the phone's own resolver only (it honours private DNS and the VPN's rules);
     * the single servers, asked in the clear, get [TEST_NAME].
     */
    suspend fun check(net: NetState, host: String?): DnsCheck = check(net, host, { lookup(it) }, { s, n -> ask(s, n) })

    internal suspend fun check(
        net: NetState, host: String?, lookup: suspend (String) -> DnsAnswer, ask: suspend (String, String) -> DnsAnswer,
    ): DnsCheck = coroutineScope {
        val name = host?.takeUnless(::isIpAddress) ?: TEST_NAME
        val system = async(Dispatchers.IO) { lookup(name) }
        DnsCheck(name, system.await(), net.dnsServers.take(6).map { async(Dispatchers.IO) { ask(it, TEST_NAME) } }.awaitAll())
    }

    private suspend fun lookup(name: String): DnsAnswer {
        val start = System.nanoTime()
        // getAllByName cannot be interrupted: it is left behind when it takes too long.
        val done = CoroutineScope(Dispatchers.IO).async { runCatching { InetAddress.getAllByName(name) } }
        val r = withTimeoutOrNull(2L * TIMEOUT_MS) { done.await() } ?: return DnsAnswer(SYSTEM, null, "timeout")
        return DnsAnswer(SYSTEM, if (r.isSuccess) since(start) else null, r.exceptionOrNull()?.javaClass?.simpleName)
    }

    internal suspend fun ask(server: String, name: String, port: Int = PORT, timeoutMs: Int = TIMEOUT_MS): DnsAnswer = try {
        runInterruptible {
            DatagramSocket().use { s ->
                s.connect(InetSocketAddress(InetAddress.getByName(server), port))
                val id = Random.nextInt(0x10000)
                val q = query(id, name)
                val start = System.nanoTime()
                s.send(DatagramPacket(q, q.size))
                val buf = ByteArray(1500)
                val p = DatagramPacket(buf, buf.size)
                // One limit for all of it: packets that are not the answer must not prolong the wait.
                do {
                    val left = timeoutMs - since(start)
                    if (left <= 0) throw SocketTimeoutException()
                    s.soTimeout = left.toInt()
                    p.length = buf.size
                    s.receive(p)
                } while (p.length < 12 || buf.int16(0) != id)
                // 0: found, 3: there is no such name. Both are answers; anything else is a refusal.
                val code = buf[3].toInt() and 15
                DnsAnswer(server, since(start), if (code == 0 || code == 3) null else "rcode $code")
            }
        }
    } catch (e: SocketTimeoutException) {
        DnsAnswer(server, null, "timeout")
    } catch (e: java.io.IOException) {
        DnsAnswer(server, null, e.message ?: e.javaClass.simpleName)
    }

    private fun query(id: Int, name: String) = ByteArrayOutputStream().apply {
        write(byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        name.trimEnd('.').split('.').forEach { l -> val b = l.toByteArray().copyOf(minOf(l.length, 63)); write(b.size); write(b) }
        write(byteArrayOf(0, 0, 1, 0, 1))
    }.toByteArray()

    private fun ByteArray.int16(i: Int) = (this[i].toInt() and 255 shl 8) or (this[i + 1].toInt() and 255)
    private fun since(start: Long) = (System.nanoTime() - start) / 1_000_000
    const val SYSTEM = "system"
}
