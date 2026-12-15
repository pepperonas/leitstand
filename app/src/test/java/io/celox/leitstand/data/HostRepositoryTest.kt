package io.celox.leitstand.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.fail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Suspend-friendly assertThrows (no kotlin-test dependency, no runBlocking inside runTest). */
private suspend inline fun <reified T : Throwable> assertFailsWith(block: () -> Unit) {
    try {
        block()
    } catch (e: Throwable) {
        if (e is T) return
        throw e
    }
    fail("Expected ${T::class.java.simpleName}")
}

@RunWith(RobolectricTestRunner::class)
class HostRepositoryTest {
    private lateinit var db: LeitstandDatabase
    private lateinit var repo: HostRepository

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, LeitstandDatabase::class.java)
            .allowMainThreadQueries().build()
        repo = HostRepository(db)
    }

    @After
    fun tearDown() = db.close()

    private fun host(label: String, sortOrder: Int = 0, keyId: Long? = null, port: Int = 22) =
        HostEntity(label = label, hostname = "h-$label.local", port = port, username = "alex",
            keyId = keyId, sortOrder = sortOrder)

    private fun key(name: String) = SshKeyEntity(
        name = name, type = "ssh-ed25519", publicKey = "ssh-ed25519 AAAA $name",
        encryptedPrivateKey = byteArrayOf(1, 2, 3), iv = byteArrayOf(9, 8), requiresUserAuth = false,
        createdAt = 1L,
    )

    @Test
    fun savedHostAppearsInFlow() = runTest {
        val id = repo.save(HostEntity(label = "Mac", hostname = "mac.local", username = "alex", keyId = null))
        val h = repo.hosts.first().single()
        assertEquals(id, h.id)
        assertEquals("Mac", h.label)
        assertEquals("mac.local", h.hostname)
        assertEquals(22, h.port)
        assertEquals("alex", h.username)
    }

    @Test
    fun hostsAreOrderedBySortOrderThenLabel() = runTest {
        repo.save(host("zeta", 1))
        repo.save(host("beta", 0))
        repo.save(host("Alpha", 0))
        assertEquals(listOf("Alpha", "beta", "zeta"), repo.hosts.first().map { it.label })
    }

    @Test
    fun deletingKeyInUseFails() = runTest {
        val keyId = repo.saveKey(key("k"))
        repo.save(host("a", keyId = keyId))
        assertFailsWith<IllegalStateException> { repo.deleteKey(keyId) }
        assertEquals(1, repo.keys.first().size)
    }

    @Test
    fun deletingUnusedKeyWorks() = runTest {
        val keyId = repo.saveKey(key("k"))
        repo.deleteKey(keyId)
        assertEquals(0, repo.keys.first().size)
    }

    @Test
    fun knownHostLookupIsPerPortAndType() = runTest {
        repo.trust(KnownHostEntity("mac.local", 22, "ssh-ed25519", "SHA256:aaa", 1L))
        repo.trust(KnownHostEntity("mac.local", 2222, "ssh-ed25519", "SHA256:bbb", 2L))
        assertEquals("SHA256:aaa", repo.knownHost("mac.local", 22, "ssh-ed25519")?.fingerprintSha256)
        assertEquals("SHA256:bbb", repo.knownHost("mac.local", 2222, "ssh-ed25519")?.fingerprintSha256)
        assertNull(repo.knownHost("mac.local", 22, "ssh-rsa"))
        assertNotNull(repo.knownHost("mac.local", 2222, "ssh-ed25519"))
    }

    @Test
    fun validationRejectsBadPort() = runTest {
        for (p in listOf(0, 65536, -1)) {
            assertFailsWith<IllegalArgumentException> { repo.save(host("x", port = p)) }
        }
        repo.save(host("ok1", port = 1))
        repo.save(host("ok2", port = 65535))
    }

    @Test
    fun validationRejectsBlankHostnameAndUsername() = runTest {
        assertFailsWith<IllegalArgumentException> { repo.save(host("x").copy(hostname = " ")) }
        assertFailsWith<IllegalArgumentException> { repo.save(host("x").copy(username = "")) }
    }

    @Test
    fun keyArraysCompareByContent() {
        assertEquals(key("a"), key("a"))
        assertEquals(key("a").hashCode(), key("a").hashCode())
    }

    @Test
    fun trustDoesNotOverwriteDifferentFingerprint() = runTest {
        repo.trust(KnownHostEntity("mac.local", 22, "ssh-ed25519", "SHA256:aaa", 1L))
        assertFailsWith<IllegalStateException> {
            repo.trust(KnownHostEntity("mac.local", 22, "ssh-ed25519", "SHA256:evil", 2L))
        }
        assertEquals("SHA256:aaa", repo.knownHost("mac.local", 22, "ssh-ed25519")?.fingerprintSha256)
    }

    @Test
    fun trustSameFingerprintTwiceIsNoOp() = runTest {
        repo.trust(KnownHostEntity("mac.local", 22, "ssh-ed25519", "SHA256:aaa", 1L))
        repo.trust(KnownHostEntity("mac.local", 22, "ssh-ed25519", "SHA256:aaa", 99L))
        assertEquals(1L, repo.knownHost("mac.local", 22, "ssh-ed25519")?.firstSeen)
    }

    @Test
    fun knownHostLookupIgnoresCase() = runTest {
        repo.trust(KnownHostEntity(" Mac.Local ", 22, "ssh-ed25519", "SHA256:aaa", 1L))
        assertEquals("mac.local", repo.knownHost("MAC.local", 22, "ssh-ed25519")?.hostname)
    }

    @Test
    fun saveWithUnknownKeyIdFails() = runTest {
        assertFailsWith<IllegalArgumentException> { repo.save(host("a", keyId = 4242)) }
        assertEquals(0, repo.hosts.first().size)
    }

    @Test
    fun saveTrimsHostnameAndUsername() = runTest {
        repo.save(host("a").copy(hostname = "  x.local ", username = " me "))
        val h = repo.hosts.first().single()
        assertEquals("x.local", h.hostname)
        assertEquals("me", h.username)
    }
}
