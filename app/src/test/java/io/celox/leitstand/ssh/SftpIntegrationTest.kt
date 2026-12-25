package io.celox.leitstand.ssh

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hierynomus.sshj.userauth.keyprovider.OpenSSHKeyV1KeyFile
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.installBouncyCastle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.StringReader
import java.security.KeyPair
import java.security.MessageDigest

/**
 * SFTP against the test sshd (test-infra/sshd); skipped unless LEITSTAND_SSHD=host:port is set,
 * like [SshjClientIntegrationTest] (same LEITSTAND_SSHD_USER / LEITSTAND_SSHD_KEY overrides).
 */
@RunWith(RobolectricTestRunner::class)
class SftpIntegrationTest {
    private lateinit var db: LeitstandDatabase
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
        client = SshjClient(HostKeyPolicy(HostRepository(db)) { 1L })
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
    }

    private fun key(): KeyPair {
        val path = System.getenv("LEITSTAND_SSHD_KEY")
        val text = if (!path.isNullOrBlank()) File(path).readText()
        else checkNotNull(javaClass.getResource("/fixtures/keys/ed25519")).readText()
        val f = OpenSSHKeyV1KeyFile()
        f.init(StringReader(text), null, null)
        return KeyPair(f.public, f.private)
    }

    private suspend fun connect() = client.connect(Target(host, port, user, key())) { true }

    /** A small tree in a fresh folder below home; returns its absolute path. */
    private suspend fun tree(c: Connection): String {
        val dir = "leitstand-sftp-" + System.nanoTime()
        val r = c.exec(
            "set -e; cd ~; mkdir -p $dir/sub $dir/locked; printf 'hallo' > $dir/a.txt; " +
                "head -c 300000 /dev/urandom > $dir/big.bin; ln -s sub $dir/link; chmod 000 $dir/locked; cd $dir; pwd",
        )
        assertEquals(r.stderr, 0, r.exitCode)
        return r.stdout.trim()
    }

    private suspend fun cleanUp(c: Connection, root: String) {
        c.exec("chmod 700 '$root/locked'; rm -rf '$root'")
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun listsStatsAndDownloads() = runBlocking {
        connect().use { c ->
            val root = tree(c)
            try {
                c.openFiles().use { f ->
                    assertTrue(root.startsWith(f.home()))
                    val entries = f.list(root).associateBy { it.name }
                    assertEquals(setOf("sub", "locked", "a.txt", "big.bin", "link"), entries.keys)
                    assertTrue(entries.getValue("sub").isDir)
                    // A symlink to a folder opens like one.
                    assertTrue(entries.getValue("link").isDir)
                    assertTrue(entries.getValue("link").isLink)
                    assertEquals(5L, entries.getValue("a.txt").size)
                    assertTrue(entries.getValue("a.txt").mtime > 0)
                    assertEquals(5L, f.stat("$root/a.txt").size)

                    val out = ByteArrayOutputStream()
                    var progress = 0L
                    f.download("$root/big.bin", out) { progress = it }
                    assertEquals(300_000, out.size())
                    assertEquals(300_000L, progress)
                    // sha256sum on Linux, shasum on macOS.
                    val remote = c.exec("(sha256sum '$root/big.bin' 2>/dev/null || shasum -a 256 '$root/big.bin') | cut -d' ' -f1").stdout.trim()
                    assertEquals(remote, sha256(out.toByteArray()))
                }
            } finally {
                cleanUp(c, root)
            }
        }
    }

    @Test
    fun uploadsWithoutOverwritingUnlessAskedAndLeavesNoTemporaryFile() = runBlocking {
        connect().use { c ->
            val root = tree(c)
            try {
                c.openFiles().use { f ->
                    val data = ByteArray(200_000) { (it % 251).toByte() }
                    var progress = 0L
                    f.upload("$root/neu.bin", data.inputStream(), replace = false) { progress = it }
                    assertEquals(200_000L, progress)
                    val remote = c.exec("(sha256sum '$root/neu.bin' 2>/dev/null || shasum -a 256 '$root/neu.bin') | cut -d' ' -f1").stdout.trim()
                    assertEquals(sha256(data), remote)

                    try {
                        f.upload("$root/a.txt", "x".byteInputStream(), replace = false)
                        fail("overwrote without being asked")
                    } catch (_: Exception) {
                    }
                    assertEquals("hallo", c.exec("cat '$root/a.txt'").stdout)

                    f.upload("$root/a.txt", "neu".byteInputStream(), replace = true)
                    assertEquals("neu", c.exec("cat '$root/a.txt'").stdout)

                    try {
                        f.upload("$root/locked/x.txt", "x".byteInputStream(), replace = false)
                        fail("wrote into a folder without rights")
                    } catch (_: RemoteFileError.NoAccess) {
                    }
                    assertEquals("", c.exec("ls -A '$root' | grep leitstand-part || true").stdout.trim())
                }
            } finally {
                cleanUp(c, root)
            }
        }
    }

    @Test
    fun reportsMissingAndForbiddenPaths() = runBlocking {
        connect().use { c ->
            val root = tree(c)
            try {
                c.openFiles().use { f ->
                    try { f.list("$root/nope"); fail("listed a missing folder") } catch (_: RemoteFileError.NotFound) {}
                    try { f.list("$root/locked"); fail("listed a folder without rights") } catch (_: RemoteFileError.NoAccess) {}
                    try { f.stat("$root/nope.txt"); fail("stat of a missing file") } catch (_: RemoteFileError.NotFound) {}
                }
            } finally {
                cleanUp(c, root)
            }
        }
    }

    @Test
    fun cancellingADownloadReturnsAtOnceAndKeepsTheSession() = runBlocking {
        connect().use { c ->
            val root = tree(c)
            try {
                c.exec("head -c 40000000 /dev/urandom > '$root/huge.bin'")
                c.openFiles().use { f ->
                    val started = CompletableDeferred<Unit>()
                    val job = launch(Dispatchers.IO) {
                        f.download("$root/huge.bin", object : OutputStream() {
                            override fun write(b: Int) {}
                            override fun write(b: ByteArray, off: Int, len: Int) { started.complete(Unit) }
                        })
                    }
                    withTimeout(10_000) { started.await() }
                    val t0 = System.nanoTime()
                    job.cancel()
                    job.join()
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    assertTrue("cancel took $ms ms", ms < 2_000)
                    assertTrue(f.list(root).any { it.name == "a.txt" })
                }
            } finally {
                cleanUp(c, root)
            }
        }
    }

    /** The server hands a freed handle to the next open file: a handle closed twice hit that one. */
    @Test
    fun theNextActionAfterACancelledDownloadIsNeverHit() = runBlocking {
        connect().use { c ->
            val root = tree(c)
            try {
                c.exec("head -c 8000000 /dev/urandom > '$root/huge.bin'")
                c.openFiles().use { f ->
                    val failures = (1..40).mapNotNull { round ->
                        val started = CompletableDeferred<Unit>()
                        val job = launch(Dispatchers.IO) {
                            f.download("$root/huge.bin", object : OutputStream() {
                                override fun write(b: Int) {}
                                override fun write(b: ByteArray, off: Int, len: Int) { started.complete(Unit) }
                            })
                        }
                        withTimeout(10_000) { started.await() }
                        job.cancel(); job.join()
                        runCatching { repeat(5) { assertTrue(f.list(root).any { it.name == "a.txt" }) } }
                            .exceptionOrNull()?.let { "round $round: $it" }
                    }
                    assertEquals(emptyList<String>(), failures)
                }
            } finally {
                cleanUp(c, root)
            }
        }
    }

    /** Same for uploads: a cancelled one must neither close nor write into the file of the next one. */
    @Test
    fun theNextUploadAfterACancelledOneArrivesIntact() = runBlocking {
        connect().use { c ->
            val root = tree(c)
            try {
                val next = ByteArray(300_000) { (it * 7).toByte() }
                c.openFiles().use { f ->
                    val failures = (1..40).mapNotNull { round ->
                        val started = CompletableDeferred<Unit>()
                        val endless = object : java.io.InputStream() {
                            override fun read() = 0
                            override fun read(b: ByteArray, off: Int, len: Int): Int { b.fill(0, off, off + len); return len }
                        }
                        val job = launch(Dispatchers.IO) {
                            f.upload("$root/cancelled.bin", endless, replace = false) { if (it > 200_000) started.complete(Unit) }
                        }
                        withTimeout(10_000) { started.await() }
                        job.cancel(); job.join()
                        runCatching {
                            f.upload("$root/next.bin", next.inputStream(), replace = true) {}
                            val back = ByteArrayOutputStream()
                            f.download("$root/next.bin", back)
                            assertEquals(sha256(next), sha256(back.toByteArray()))
                        }.exceptionOrNull()?.let { "round $round: $it" }
                    }
                    assertEquals(emptyList<String>(), failures)
                    withTimeout(10_000) {
                        while (f.list(root).any { it.name.endsWith("leitstand-part") || it.name == "cancelled.bin" }) kotlinx.coroutines.delay(50)
                    }
                }
            } finally {
                cleanUp(c, root)
            }
        }
    }
}
