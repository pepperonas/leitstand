package io.celox.leitstand.ssh

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hierynomus.sshj.key.KeyAlgorithms
import com.hierynomus.sshj.userauth.keyprovider.OpenSSHKeyV1KeyFile
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.installBouncyCastle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.Factory
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.security.KeyPair
import java.security.PublicKey

/**
 * Against the test sshd (test-infra/sshd, started with the public half of the key below).
 * Skipped unless LEITSTAND_SSHD=host:port is set. LEITSTAND_SSHD_USER overrides the login user
 * (default `leitstand`), e.g. when running against a throwaway local sshd as the current user. LEITSTAND_SSHD_KEY may point to the private
 * key; default is the TEST ONLY fixture fixtures/keys/ed25519.
 */
@RunWith(RobolectricTestRunner::class)
class SshjClientIntegrationTest {
    private lateinit var db: LeitstandDatabase
    private lateinit var policy: HostKeyPolicy
    private lateinit var client: SshjClient
    private lateinit var host: String
    private var port = 0
    private val user = System.getenv("LEITSTAND_SSHD_USER") ?: "leitstand"

    @Before
    fun setUp() {
        val sshd = System.getenv("LEITSTAND_SSHD")
        assumeTrue("LEITSTAND_SSHD not set — integration tests skipped", !sshd.isNullOrBlank())
        host = sshd!!.substringBeforeLast(':')
        port = sshd.substringAfterLast(':').toInt()
        installBouncyCastle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, LeitstandDatabase::class.java).allowMainThreadQueries().build()
        policy = HostKeyPolicy(HostRepository(db)) { 1L }
        client = SshjClient(policy)
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
    }

    private fun loadKey(text: String): KeyPair {
        val f = OpenSSHKeyV1KeyFile()
        f.init(StringReader(text), null, null)
        return KeyPair(f.public, f.private)
    }

    private fun authorizedKey(): KeyPair {
        val path = System.getenv("LEITSTAND_SSHD_KEY")
        val text = if (!path.isNullOrBlank()) File(path).readText()
        else checkNotNull(javaClass.getResource("/fixtures/keys/ed25519")).readText()
        return loadKey(text)
    }

    private fun target(kp: KeyPair = authorizedKey()) = Target(host, port, user, kp)

    private suspend fun connectTrusting() = client.connect(target()) { true }

    /** Reads until EOF on a helper thread; fails after [ms] instead of hanging the suite. */
    private fun readToEof(s: InputStream, ms: Long = 10_000): String {
        val out = java.io.ByteArrayOutputStream()
        val t = Thread { runCatching { s.copyTo(out) } }.apply { isDaemon = true; start() }
        t.join(ms)
        assertTrue("no EOF within $ms ms, got: ${out.toString(Charsets.UTF_8)}", !t.isAlive)
        return out.toString(Charsets.UTF_8)
    }

    @Test
    fun execEchoes() = runBlocking {
        connectTrusting().use { c ->
            assertTrue(c.isConnected)
            assertEquals(ExecResult(0, "hello\n", ""), c.exec("echo hello"))
            assertEquals(ExecResult(3, "out\n", "err\n"), c.exec("echo out; echo err >&2; exit 3"))
        }
    }

    @Test
    fun commandChannelStreamsBothWays() = runBlocking {
        connectTrusting().use { c ->
            val ch = c.openCommand("cat")
            ch.stdin.write("one\n".toByteArray())
            ch.stdin.write("zwei ä\n".toByteArray())
            val r = ch.stdout.bufferedReader(Charsets.UTF_8)
            val lines = withTimeout(10_000) { kotlinx.coroutines.withContext(Dispatchers.IO) { listOf(r.readLine(), r.readLine()) } }
            assertEquals(listOf("one", "zwei ä"), lines)
            ch.close()
            assertEquals(0, withTimeout(10_000) { ch.closed.first() })
            Unit
        }
    }

    @Test
    fun stdinEofReachesRemote() = runBlocking {
        connectTrusting().use { c ->
            val ch = c.openCommand("cat; echo done >&2")
            ch.stdin.close()
            assertEquals(0, withTimeout(10_000) { ch.closed.first() })
            withTimeout(10_000) { while (!ch.stderrTail().contains("done")) delay(50) }
            ch.close()
            Unit
        }
    }

    @Test
    fun closeGivesRemoteTimeToFinishAfterEof() = runBlocking {
        // The marker lives on the REMOTE machine (the sshd may be a container): look for it there.
        val marker = "/tmp/leitstand-close-${System.nanoTime()}.txt"
        connectTrusting().use { c ->
            try {
                val ch = c.openCommand("cat >/dev/null; sleep 0.5; echo restored > $marker")
                ch.close()
                withTimeout(10_000) { while (c.exec("test -f $marker").exitCode != 0) delay(50) }
                assertTrue(c.exec("cat $marker").stdout.contains("restored"))
            } finally { c.exec("rm -f $marker") }
        }
    }

    @Test
    fun heavyStderrDoesNotBlockStdout() = runBlocking {
        connectTrusting().use { c ->
            val ch = c.openCommand("head -c 3000000 /dev/zero | tr '\\0' E >&2; echo out")
            val line = withTimeout(20_000) {
                kotlinx.coroutines.withContext(Dispatchers.IO) { ch.stdout.bufferedReader().readLine() }
            }
            assertEquals("out", line)
            assertTrue(ch.stderrTail().length in 1..8192)
            ch.close()
            Unit
        }
    }

    @Test
    fun commandChannelRequestsUtf8Locale() = runBlocking {
        connectTrusting().use { c ->
            val ch = c.openCommand("echo \$LANG")
            val out = ch.stdout.bufferedReader().readText().trim()
            assumeTrue("sshd refused env LANG (AcceptEnv): got '$out'", out.isNotEmpty())
            assertEquals("C.UTF-8", out)
            ch.close()
            Unit
        }
    }

    @Test
    fun execTimeoutIsTimeout() = runBlocking {
        connectTrusting().use { c ->
            try {
                c.exec("sleep 5", timeoutMs = 500)
                fail("no timeout")
            } catch (e: SshError.Timeout) {
                // expected
            }
            assertTrue("connection survives a command timeout", c.isConnected)
        }
    }

    @Test
    fun unknownHostKeyAskedOnceThenTrusted() = runBlocking {
        val asked = mutableListOf<HostKeyDecision>()
        client.connect(target()) { asked += it; true }.close()
        assertEquals(1, asked.size)
        assertTrue(asked.single() is HostKeyDecision.Unknown)
        client.connect(target()) { asked += it; true }.close()
        assertEquals("second connect must not ask again", 1, asked.size)
    }

    @Test
    fun rejectedHostKeyFails() = runBlocking {
        try {
            client.connect(target()) { false }
            fail("connected after the user declined the host key")
        } catch (e: SshError.HostKeyRejected) {
            assertTrue(e.decision is HostKeyDecision.Unknown)
        }
        assertEquals(emptyList<String>(), policy.preferredHostKeyTypes(host, port))
    }

    @Test
    fun changedHostKeyIsRejectedEvenIfConfirmed() = runBlocking {
        // A different ed25519 key is on record → Mismatch. Shown, but "true" must not let it through.
        val t = "ssh-ed25519".toByteArray()
        val fake = byteArrayOf(0, 0, 0, t.size.toByte()) + t + byteArrayOf(0, 0, 0, 32) + ByteArray(32) { 7 }
        policy.accept(host, port, "ssh-ed25519", fake)
        val asked = mutableListOf<HostKeyDecision>()
        try {
            client.connect(target()) { asked += it; true }
            fail("connected despite a changed host key")
        } catch (e: SshError.HostKeyRejected) {
            assertTrue(e.decision is HostKeyDecision.Mismatch)
        }
        assertEquals(1, asked.size)
        assertTrue(asked.single() is HostKeyDecision.Mismatch)
    }

    @Test
    fun knownHostNegotiatesTrustedKeyType() = runBlocking {
        // Read the server's RSA host key with a client that offers only RSA, and trust only that.
        val rsaOnly = DefaultConfig().apply {
            keyAlgorithms = keyAlgorithms.filter { (it as KeyAlgorithms.Factory).keyType.toString() == "ssh-rsa" }
                as List<Factory.Named<com.hierynomus.sshj.key.KeyAlgorithm>>
        }
        var rsaBlob: ByteArray? = null
        SSHClient(rsaOnly).use { raw ->
            raw.addHostKeyVerifier(object : HostKeyVerifier {
                override fun verify(h: String, p: Int, key: PublicKey): Boolean {
                    rsaBlob = Buffer.PlainBuffer().putPublicKey(key).compactData
                    return true
                }
                override fun findExistingAlgorithms(h: String, p: Int) = emptyList<String>()
            })
            raw.connect(host, port)
        }
        policy.accept(host, port, "ssh-rsa", checkNotNull(rsaBlob))

        val asked = mutableListOf<HostKeyDecision>()
        client.connect(target()) { asked += it; false }.use { c ->
            assertEquals("ok\n", c.exec("echo ok").stdout)
        }
        assertEquals("server also has ed25519; the trusted rsa key must be negotiated", emptyList<HostKeyDecision>(), asked)
    }

    @Test
    fun slowHostKeyPromptDoesNotTimeOut() = runBlocking {
        // The user reading a fingerprint for 11 s must not count against the 10 s handshake budget.
        client.connect(target()) { delay(11_000); true }.use { c ->
            assertEquals("ok\n", c.exec("echo ok").stdout)
        }
    }

    @Test
    fun shellRequestsUtf8AndXterm256() = runBlocking {
        connectTrusting().use { c ->
            val shell = c.openShell(80, 24)
            shell.input.write("printf '%s|%s\\n' \"\$TERM\" \"ä\"; printf 'charmap=%s\\n' \"\$(locale charmap 2>/dev/null || echo \"\$LANG\")\"; exit\n".toByteArray(Charsets.UTF_8))
            val out = readToEof(shell.output)
            assertTrue(out, out.contains("xterm-256color|ä"))
            assertTrue("effective locale must be UTF-8: $out", Regex("charmap=\\S*UTF-?8", RegexOption.IGNORE_CASE).containsMatchIn(out))
            withTimeout(5_000) { shell.closed.first() }
            shell.close()
        }
    }

    @Test
    fun resizeIsVisible() = runBlocking {
        connectTrusting().use { c ->
            val shell = c.openShell(80, 24)
            shell.resize(100, 30)
            shell.input.write("stty size; exit\n".toByteArray())
            val out = readToEof(shell.output)
            assertTrue(out, out.contains("30 100"))
            shell.close()
        }
    }

    @Test
    fun wrongKeyIsAuthFailed() = runBlocking {
        val wrong = loadKey(checkNotNull(javaClass.getResource("/fixtures/keys/rsa3072")).readText())
        try {
            client.connect(target(wrong)) { true }
            fail("authenticated with a key that is not authorised")
        } catch (e: SshError.AuthFailed) {
            // expected
        }
    }

    /** No flush(): ShellChannel.input must deliver each write on its own. */
    @Test
    fun singleWriteWithoutFlushReachesShell() = runBlocking {
        connectTrusting().use { c ->
            val shell = c.openShell(80, 24)
            shell.input.write("echo mark-\$((40+2)); exit\n".toByteArray())
            val out = readToEof(shell.output)
            assertTrue(out, out.contains("mark-42"))
            shell.close()
        }
    }

    private fun verifierThreads() = Thread.getAllStackTraces().filter { (_, st) ->
        st.any { it.className.contains("PolicyVerifier") }
    }.keys

    private fun assertNoVerifierThreadLeft() {
        val until = System.nanoTime() + 2_000_000_000L
        while (verifierThreads().isNotEmpty() && System.nanoTime() < until) Thread.sleep(50)
        assertEquals("threads still blocked in the host key verifier", emptySet<Thread>(), verifierThreads())
    }

    @Test
    fun hostKeyPromptThatNeverAnswersIsRejected() = runBlocking {
        val bounded = SshjClient(policy, promptMaxMs = 500)
        val start = System.nanoTime()
        try {
            bounded.connect(target()) { awaitCancellation() }
            fail("connected without an answer to the host key prompt")
        } catch (e: SshError.HostKeyRejected) {
            assertTrue(e.decision is HostKeyDecision.Unknown)
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 5_000)
        assertNoVerifierThreadLeft()
        assertEquals(emptyList<String>(), policy.preferredHostKeyTypes(host, port))
    }

    @Test
    fun cancellingConnectDisconnectsPromptly() = runBlocking {
        val reached = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) {
            client.connect(target()) { reached.complete(Unit); awaitCancellation() }
        }
        withTimeout(10_000) { reached.await() }
        val start = System.nanoTime()
        job.cancel()
        val joined = withTimeoutOrNull(2_000) { job.join(); true } ?: false
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("connect job did not finish within 2 s after cancel ($ms ms)", joined)
        assertTrue(job.isCancelled)
        assertNoVerifierThreadLeft()
    }

    @Test
    fun uploadImageRoundTrip() = runBlocking {
        val file = File.createTempFile("leitstand-upload", ".jpg")
        try {
            file.writeBytes(java.util.Random(3).let { r -> ByteArray(300 * 1024).also { r.nextBytes(it) } })
            connectTrusting().use { c ->
                val r = io.celox.leitstand.images.ImageUploader().upload(c, file, io.celox.leitstand.images.UploadName.Jpg)
                assertEquals(300L * 1024, r.bytes)
                assertEquals("${300 * 1024}\n", c.exec("wc -c < ${r.path}").stdout.trim() + "\n")
                assertEquals("600", c.exec("stat -c %a ${r.path}").stdout.trim())
                assertEquals("700", c.exec("stat -c %a ${r.path.substringBeforeLast('/')}").stdout.trim())
                val sum = c.exec("cksum < ${r.path}").stdout.trim()
                assertTrue(sum, sum.startsWith(cksum(file.readBytes()).toString() + " "))
            }
        } finally { file.delete() }
        Unit
    }

    /** CRC as `cksum` (POSIX) computes it: CRC-32/CKSUM over the data followed by its length. */
    private fun cksum(data: ByteArray): Long {
        var crc = 0L
        fun upd(b: Int) {
            crc = crc xor (b.toLong() shl 24)
            repeat(8) { crc = if (crc and 0x80000000L != 0L) (crc shl 1) xor 0x04C11DB7L else crc shl 1; crc = crc and 0xFFFFFFFFL }
        }
        data.forEach { upd(it.toInt() and 0xff) }
        var n = data.size.toLong()
        while (n != 0L) { upd((n and 0xff).toInt()); n = n shr 8 }
        return crc.inv() and 0xFFFFFFFFL
    }

    @Test
    fun cleanupLeavesForeignAndYoungFiles() = runBlocking {
        val file = File.createTempFile("leitstand-upload", ".png")
        try {
            file.writeBytes(ByteArray(2048) { it.toByte() })
            connectTrusting().use { c ->
                val d = "\$HOME/.leitstand/images"
                c.exec("mkdir -p $d && touch -t 202001010000 $d/leitstand-old.png $d/notes.txt && touch $d/leitstand-young.png")
                io.celox.leitstand.images.ImageUploader().upload(c, file, io.celox.leitstand.images.UploadName.Png)
                assertEquals("gone", c.exec("test -e $d/leitstand-old.png && echo present || echo gone").stdout.trim())
                assertEquals("present", c.exec("test -e $d/notes.txt && echo present || echo gone").stdout.trim())
                assertEquals("present", c.exec("test -e $d/leitstand-young.png && echo present || echo gone").stdout.trim())
                c.exec("rm -f $d/notes.txt $d/leitstand-young.png")
            }
        } finally { file.delete() }
        Unit
    }

    /** „Trennen“ must really end the remote shell (sshd side), not just the local view. */
    @Test
    fun userCloseEndsRemoteShell() = runBlocking {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
        val backends = io.celox.leitstand.session.FakeBackendFactory()
        val manager = io.celox.leitstand.session.SessionManager(client, scope, backends, releaseOnMain = { it.run() })
        val hostEntity = io.celox.leitstand.data.HostEntity(id = 1, label = "sshd", hostname = host, port = port,
            username = user, keyId = 1)
        try {
            val session = manager.open(hostEntity, authorizedKey()) { true }
            session.write("echo PID=\$\$\r".toByteArray())
            val pid = withTimeout(10_000) {
                var found: String? = null
                while (found == null) {
                    found = Regex("PID=(\\d+)").find(String(backends.created.last().fed))?.groupValues?.get(1)
                    if (found == null) delay(50)
                }
                found
            }
            val probe = connectTrusting()
            try {
                fun alive() = runBlocking { probe.exec("kill -0 $pid 2>/dev/null && echo up || echo gone") }.stdout.trim()
                assertEquals("up", alive())
                manager.close(session.id)
                val gone = withTimeoutOrNull(10_000) { while (alive() != "gone") delay(100); true } ?: false
                assertTrue("remote shell $pid still running after close", gone)
            } finally {
                probe.close()
            }
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    /** The server's process for the connection is killed, as a dropped network would: same tmux, same shell. */
    @Test
    fun aBrokenConnectionReturnsToTheSameTmuxSession() = runBlocking {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
        val backends = io.celox.leitstand.session.FakeBackendFactory()
        val manager = io.celox.leitstand.session.SessionManager(
            client, scope, backends, releaseOnMain = { it.run() }, keyOf = { authorizedKey() },
        )
        val entity = io.celox.leitstand.data.HostEntity(id = 1, label = "t", hostname = host, port = port, username = user, keyId = 1)
        val probe = connectTrusting()
        try {
            val session = manager.open(entity, authorizedKey(), tmux = true) { true }
            fun screen() = String(backends.created.single().fed)
            suspend fun waitFor(what: String, cond: () -> Boolean) =
                assertTrue("$what: ${screen().takeLast(500)}", withTimeoutOrNull(20_000) { while (!cond()) delay(50); true } ?: false)
            val states = java.util.concurrent.CopyOnWriteArrayList<Any>()
            scope.launch { session.state.collect { states += it } }
            session.write("KEPT=42; echo ready-\$KEPT\r".toByteArray())
            waitFor("first shell") { "ready-42" in screen() }

            probe.exec("pkill -9 -f '[l]eitstand@pts'")
            waitFor("break noticed") { io.celox.leitstand.session.TerminalSession.State.Connecting in states }
            waitFor("open again") { session.state.value == io.celox.leitstand.session.TerminalSession.State.Open }
            session.write("echo again-\$KEPT\r".toByteArray())
            waitFor("same shell") { "again-42" in screen() }
            manager.close(session.id)
        } finally {
            runCatching { probe.exec("tmux kill-session -t leitstand") }
            probe.close()
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }
}
