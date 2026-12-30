package io.celox.leitstand.netlog

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.LeitstandApp
import io.celox.leitstand.R
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.BridgeTrace
import io.celox.leitstand.iterm.UnavailableReason
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeSshClient
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ssh.Target
import io.celox.leitstand.ui.netlog.ConnectionLogScreen
import io.celox.leitstand.ui.theme.LeitstandTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.KeyPairGenerator
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class ConnectionLogTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<LeitstandApp>()
    private val wifi = NetInfo(listOf("wifi"), "wlan0", listOf("192.168.178.105"))
    private val tailscale = NetInfo(listOf("vpn"), "tun0", listOf("100.100.100.100"), domains = "example.ts.net")
    private var net: NetState? = NetState(tailscale, listOf(wifi))
    private var time = 1_000L
    private var asked = 0
    private val silent = DnsCheck("example.com", DnsAnswer("system", null, "timeout"), listOf(DnsAnswer("100.100.100.100", null, "timeout")))
    private val fine = DnsCheck("example.com", DnsAnswer("system", 9), listOf(DnsAnswer("192.168.178.105", 3)))
    private var dns = silent

    private fun log() = ConnectionLog(tmp.root.resolve("log.json"), CoroutineScope(Dispatchers.Unconfined), { net }, { _, _ -> asked++; dns }, { time })
    private val pair by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    private fun target(host: String) = Target(host, 22, "me", pair)

    private fun client(error: Throwable?) = object : SshClient {
        override suspend fun connect(target: Target, onHostKey: suspend (HostKeyDecision) -> Boolean): Connection {
            if (error != null) throw error
            return FakeSshClient().connect(target, onHostKey)
        }
    }

    @Test fun `a failed connection is noted with the network and the DNS servers, and survives a restart`() = runBlocking {
        val log = log()
        val err = SshError.Timeout(SocketTimeoutException("connect timed out"))
        assertEquals(err, runCatching { LoggingSshClient(client(err), log).connect(target("100.64.0.9")) { true } }.exceptionOrNull())
        val e = log.events.value.single()
        assertEquals(LogKind.Failed, e.kind)
        assertEquals("100.64.0.9", e.host)
        assertEquals(LogCode.TIMEOUT, e.code)
        assertEquals("SocketTimeoutException: connect timed out", e.detail)
        assertEquals(net, e.net)
        assertEquals(silent, e.dns)
        assertEquals(listOf("100.100.100.100", "192.168.178.105"), e.net!!.dnsServers)
        assertEquals(log.events.value, log().also { it.load() }.events.value)
    }

    @Test fun `the same problem again only counts, and DNS is not asked every time`() {
        val log = log()
        repeat(5) { time += 1_000; log.problem(LogKind.Failed, "h", LogCode.TIMEOUT) }
        assertEquals(5, log.events.value.single().count)
        assertEquals(2_000L to 6_000L, log.events.value.single().let { it.at to it.until })
        assertEquals(1, asked)
        time += 61_000; dns = fine
        log.problem(LogKind.Failed, "h", LogCode.TIMEOUT)
        assertEquals(fine, log.events.value.single().dns)
        net = NetState(wifi)
        log.problem(LogKind.Failed, "h", LogCode.TIMEOUT)
        assertEquals(2, log.events.value.size)
    }

    @Test fun `connected again is noted once, and only after a problem`() {
        val log = log()
        log.connected("h", 5)
        assertTrue(log.events.value.isEmpty())
        log.problem(LogKind.Lost, "h", LogCode.DISCONNECTED)
        log.connected("other", 5)
        log.connected("h", 5); log.connected("h", 5)
        assertEquals(listOf(LogKind.Lost, LogKind.Back), log.events.value.map { it.kind })
    }

    @Test fun `a change of the network is noted once, with its DNS servers`() {
        val log = log()
        log.networkChanged(); log.networkChanged()
        net = NetState(wifi.copy(dns = listOf("1.1.1.1")))
        log.networkChanged()
        net = NetState(null)
        log.networkChanged()
        assertEquals(listOf(listOf("100.100.100.100", "192.168.178.105"), listOf("1.1.1.1"), emptyList()), log.events.value.map { it.net!!.dnsServers })
        assertEquals(listOf(LogHint.NoNetwork), hints(log.events.value.last()))
    }

    @Test fun `it keeps the newest only, and a broken file starts it anew`() {
        tmp.root.resolve("log.json").writeText("{broken")
        val log = log()
        repeat(ConnectionLog.MAX + 7) { log.problem(LogKind.Failed, "h$it", null) }
        assertEquals(ConnectionLog.MAX, log.events.value.size)
        assertEquals("h${ConnectionLog.MAX + 6}", log.events.value.last().host)
        log.clear()
        assertTrue(log().also { it.load() }.events.value.isEmpty())
    }

    @Test fun `a shell that breaks is noted, one that the user closes is not`() {
        val log = log()
        val ssh = FakeSshClient()
        val m = SessionManager(ssh, CoroutineScope(Dispatchers.Unconfined), FakeBackendFactory(), { it.run() }, log = log)
        val host = HostEntity(id = 1, label = "Mac", hostname = "h", port = 22, username = "me", keyId = 1)
        runBlocking { m.open(host, pair) { true } }.close()
        assertTrue(log.events.value.isEmpty())
        runBlocking { m.open(host, pair) { true } }
        ssh.lastShell.remoteFail("Broken pipe")
        compose.waitUntil(5_000) { log.events.value.isNotEmpty() }
        log.events.value.single().let { assertEquals(LogKind.Lost to "h", it.kind to it.host); assertTrue("Broken pipe" in it.detail!!) }
    }

    @Test fun `the helper - slow, gone, never there`() {
        val log = log()
        var ms = 0L
        fun trace(host: String) = BridgeTrace(host, log) { ms }
        trace("unreached").on(BridgeState.Unavailable(UnavailableReason.Unreachable))      // the SSH client noted that
        assertTrue(log.events.value.isEmpty())
        val slow = trace("slow").apply { connected() }
        ms += 20_000
        slow.on(BridgeState.Ready(emptyList())); slow.on(BridgeState.Ready(emptyList()))
        slow.on(BridgeState.Unavailable(UnavailableReason.Unreachable))
        trace("none").apply { connected(); on(BridgeState.Unavailable(UnavailableReason.NotInstalled)) }
        assertEquals(
            listOf(Triple(LogKind.Slow, "slow", 20_000L), Triple(LogKind.Lost, "slow", null), Triple(LogKind.Helper, "none", 0L)),
            log.events.value.map { Triple(it.kind, it.host, it.ms) },
        )
        assertEquals(1, log.events.value.first().count)
    }

    @Test fun `what an error is called`() {
        assertEquals(LogCode.REFUSED, LogCode.of(ConnectException("Connection refused")))
        assertEquals(LogCode.UNKNOWN_HOST, LogCode.of(UnknownHostException("h")))
        assertEquals(LogCode.SLOW, LogCode.of(SshError.Slow()))
        assertEquals(LogCode.DISCONNECTED, LogCode.of(SshError.Disconnected("eof")))
    }

    private fun failed(host: String?, code: String?, d: DnsCheck? = fine, n: NetState? = net, kind: LogKind = LogKind.Failed) =
        hints(LogEvent(1, kind, host, code, net = n, dns = d))

    @Test fun `DNS is blamed only when the connection needed it`() {
        assertEquals(listOf(LogHint.Away, LogHint.DnsOtherApps), failed("100.64.0.9", LogCode.TIMEOUT, silent))
        assertEquals(listOf(LogHint.DnsIsTheCause), failed("mac.example.ts.net", LogCode.UNKNOWN_HOST, silent))
        assertEquals(listOf(LogHint.DnsOtherApps), failed(null, null, silent, kind = LogKind.Network))
        assertEquals(listOf(LogHint.Away), failed("100.64.0.9", LogCode.TIMEOUT))
        val partly = fine.copy(servers = fine.servers + DnsAnswer("10.0.0.1", null, "timeout"))
        assertEquals(listOf(LogHint.Busy, LogHint.DnsPartly), failed("100.64.0.9", LogCode.SLOW, partly))
    }

    @Test fun `a Tailscale address without VPN, and other causes`() {
        assertEquals(listOf(LogHint.VpnOff), failed("100.64.0.9", LogCode.TIMEOUT, n = NetState(wifi)))
        assertEquals(listOf(LogHint.VpnOff), failed("mac.example.ts.net", LogCode.UNKNOWN_HOST, n = NetState(wifi)))
        assertEquals(listOf(LogHint.Away), failed("100.200.0.9", LogCode.NO_ROUTE, n = NetState(wifi)))
        assertEquals(listOf(LogHint.Refused), failed("10.0.0.2", LogCode.REFUSED))
        assertEquals(listOf(LogHint.Busy), failed("10.0.0.2", null, kind = LogKind.Slow))
    }

    @Test fun `asking a DNS server - an answer, a refusal, silence`() {
        var code = 0
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { s ->
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val p = DatagramPacket(ByteArray(500), 500); s.receive(p)
                        if (code < 0) continue
                        val b = p.data.copyOf(p.length); b[2] = 0x81.toByte(); b[3] = code.toByte()
                        s.send(DatagramPacket(byteArrayOf(9, 9) + ByteArray(12), 14, p.socketAddress))   // not ours
                        s.send(DatagramPacket(b, b.size, p.socketAddress))
                    }
                }
            }
            suspend fun ask() = DnsProbe.ask("127.0.0.1", "example.com", s.localPort, 600)
            runBlocking {
                ask().let { assertTrue(it.toString(), it.ms != null && it.error == null) }
                code = 5
                assertEquals("rcode 5", ask().error)
                code = -1
                assertEquals(DnsAnswer("127.0.0.1", null, "timeout"), ask())
            }
        }
    }

    @Test fun `the name of the computer goes to the phone's resolver only`() = runBlocking {
        val asked = mutableListOf<Pair<String, String>>()
        val d = DnsProbe.check(net!!, "mac.example.ts.net", { DnsAnswer("system", 1) }, { s, n -> synchronized(asked) { asked += s to n }; DnsAnswer(s, 1) })
        assertEquals("mac.example.ts.net", d.name)
        assertEquals(setOf("100.100.100.100" to "example.com", "192.168.178.105" to "example.com"), asked.toSet())
    }

    @Test fun `foreign packets do not prolong the wait for a DNS server`() {
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { s ->
            thread(isDaemon = true) {
                runCatching {
                    val p = DatagramPacket(ByteArray(500), 500); s.receive(p)
                    val wrong = p.data.copyOf(12).also { it[0] = (it[0] + 1).toByte() }
                    repeat(40) { s.send(DatagramPacket(wrong, 12, p.socketAddress)); Thread.sleep(100) }
                }
            }
            val start = System.nanoTime()
            assertEquals("timeout", runBlocking { DnsProbe.ask("127.0.0.1", "example.com", s.localPort, 500) }.error)
            assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000)
        }
    }

    @Test fun `the screen tells what it was, and the shared text has the DNS servers`() {
        val log = log()
        log.problem(LogKind.Failed, "100.64.0.9", LogCode.TIMEOUT)
        compose.setContent { LeitstandTheme { ConnectionLogScreen(log) {} } }
        compose.onNodeWithText(app.getString(R.string.netlog_failed)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.netlog_hint_dnsotherapps)).assertIsDisplayed()
        compose.onNode(hasText("100.100.100.100", substring = true)).assertIsDisplayed()
        val text = logText(log.events.value, "test")
        assertTrue(text, "DNS server 100.100.100.100: no answer, timeout" in text && "below: wifi · wlan0 · DNS 192.168.178.105" in text)
        compose.onNodeWithContentDescription(app.getString(R.string.netlog_clear)).performClick()
        compose.onNodeWithText(app.getString(R.string.netlog_clear)).performClick()
        compose.onNodeWithText(app.getString(R.string.netlog_empty)).assertIsDisplayed()
        assertFalse(log.events.value.any())
    }
}
