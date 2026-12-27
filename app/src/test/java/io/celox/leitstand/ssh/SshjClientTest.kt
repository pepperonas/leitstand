package io.celox.leitstand.ssh

import io.celox.leitstand.installBouncyCastle
import kotlinx.coroutines.runBlocking
import net.schmizz.sshj.DefaultConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyPairGenerator
import kotlin.concurrent.thread

/** Plain JVM: no sshd needed. */
class SshjClientTest {
    private val noTrust = object : HostKeyTrust {
        override suspend fun check(hostname: String, port: Int, keyType: String, keyBlob: ByteArray) =
            HostKeyDecision.Unknown(keyType, "x")
        override suspend fun accept(hostname: String, port: Int, keyType: String, keyBlob: ByteArray) = Unit
        override suspend fun preferredHostKeyTypes(hostname: String, port: Int) = emptyList<String>()
    }
    private val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    @Before
    fun setUp() = installBouncyCastle()

    @Test
    fun connectToClosedPortFailsFast() = runBlocking {
        val start = System.nanoTime()
        try {
            SshjClient(noTrust).connect(Target("127.0.0.1", 1, "u", keyPair)) { true }
            fail("connected to a closed port")
        } catch (e: SshError.Unreachable) {
            assertEquals("127.0.0.1", e.host)
        }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 11_000)
    }

    @Test
    fun silentServerIsReportedAsSlow() = runBlocking {
        // A host that accepts TCP but never speaks SSH (sleeping Mac behind a proxy, wedged sshd).
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val held = mutableListOf<java.net.Socket>()
        thread(isDaemon = true) { runCatching { while (true) held += server.accept() } }
        val start = System.nanoTime()
        try {
            SshjClient(noTrust, 1_000, 2_000).connect(Target("127.0.0.1", server.localPort, "u", keyPair)) { true }
            fail("connected to a silent server")
        } catch (e: SshError.Slow) {
            // expected
        } finally {
            server.close()
            held.forEach { runCatching { it.close() } }
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms in 1_900..5_000)
    }

    @Test(timeout = 20_000)
    fun serverStallingKeyExchangeTimesOut() = runBlocking {
        // Sends its identification, then nothing: sshj waits in key exchange, where only the
        // watchdog can end it (sshj's own wait is the 5-minute prompt allowance).
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val held = mutableListOf<java.net.Socket>()
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val s = server.accept()
                    held += s
                    s.getOutputStream().apply { write("SSH-2.0-OpenSSH_9.7\r\n".toByteArray()); flush() }
                }
            }
        }
        val start = System.nanoTime()
        try {
            SshjClient(noTrust, 1_000, 2_000).connect(Target("127.0.0.1", server.localPort, "u", keyPair)) { true }
            fail("connected to a stalling server")
        } catch (e: SshError.Slow) {
            // expected
        } finally {
            server.close()
            held.forEach { runCatching { it.close() } }
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms in 1_900..5_000)
    }

    /** Measured on a loaded Mac: sshd's first line took up to 19 s, and the app gave up after 10. */
    @Test(timeout = 40_000)
    fun aServerThatSpeaksLateIsWaitedFor() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { s ->
                    Thread.sleep(12_000)
                    s.getOutputStream().apply { write("SSH-1.0-late\r\n".toByteArray()); flush() }
                    Thread.sleep(2_000)
                }
            }
        }
        val start = System.nanoTime()
        val e = runCatching { SshjClient(noTrust).connect(Target("127.0.0.1", server.localPort, "u", keyPair)) { true } }.exceptionOrNull()
        server.close()
        val ms = (System.nanoTime() - start) / 1_000_000
        // It read the late line (and refused SSH 1) instead of giving up before it came.
        assertTrue("$e", e is SshError.Disconnected)
        assertTrue("took $ms ms", ms >= 11_500)
    }

    @Test
    fun hostKeyAlgorithmsPreferKnownTypes() {
        val configured = DefaultConfig().keyAlgorithms
        val names = SshjClient.orderHostKeyAlgorithms(configured, listOf("ssh-rsa")).map { it.name }
        val rsa = configured.map { it.name }.filter { it.startsWith("rsa-sha2-") || it == "ssh-rsa" }
        assertEquals(rsa, names.take(rsa.size))
        assertEquals(configured.size, names.size)
        assertEquals(configured.map { it.name }.toSet(), names.toSet())
        // rsa-sha2-512 keeps its configured precedence over legacy ssh-rsa.
        assertTrue(names.indexOf("rsa-sha2-512") < names.indexOf("ssh-rsa"))
    }

    @Test
    fun noKnownTypesKeepsConfiguredOrder() {
        val configured = DefaultConfig().keyAlgorithms
        assertEquals(configured, SshjClient.orderHostKeyAlgorithms(configured, emptyList()))
    }
}
