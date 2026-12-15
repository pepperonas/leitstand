package io.celox.leitstand.ssh

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.keys.OpenSshFormat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HostKeyPolicyTest {
    private lateinit var db: LeitstandDatabase
    private lateinit var repo: HostRepository
    private lateinit var policy: HostKeyPolicy

    private fun blob(type: String, seed: Int): ByteArray {
        val t = type.toByteArray(Charsets.US_ASCII)
        return byteArrayOf(0, 0, 0, t.size.toByte()) + t + ByteArray(32) { (it + seed).toByte() }
    }

    private val blobA = blob("ssh-ed25519", 0)
    private val blobB = blob("ssh-ed25519", 100)
    private val blobRsa = blob("ssh-rsa", 7)

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, LeitstandDatabase::class.java)
            .allowMainThreadQueries().build()
        repo = HostRepository(db)
        policy = HostKeyPolicy(repo) { 1234L }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun firstContactIsUnknown() = runTest {
        val d = policy.check("Mac.local", 22, "ssh-ed25519", blobA)
        assertEquals(HostKeyDecision.Unknown("ssh-ed25519", OpenSshFormat.fingerprintSha256(blobA)), d)
    }

    @Test
    fun afterAcceptIsTrusted() = runTest {
        policy.accept("Mac.local", 22, "ssh-ed25519", blobA)
        assertEquals(HostKeyDecision.Trusted, policy.check("mac.local", 22, "ssh-ed25519", blobA))
        assertEquals(1234L, repo.knownHost("mac.local", 22, "ssh-ed25519")!!.firstSeen)
    }

    @Test
    fun mismatchIsRejectedAndNotStored() = runTest {
        policy.accept("mac.local", 22, "ssh-ed25519", blobA)
        val d = policy.check("mac.local", 22, "ssh-ed25519", blobB)
        assertEquals(
            HostKeyDecision.Mismatch(
                "ssh-ed25519", OpenSshFormat.fingerprintSha256(blobA), OpenSshFormat.fingerprintSha256(blobB),
            ),
            d,
        )
        assertEquals(
            OpenSshFormat.fingerprintSha256(blobA),
            repo.knownHost("mac.local", 22, "ssh-ed25519")!!.fingerprintSha256,
        )
    }

    @Test
    fun acceptOverExistingDifferentKeyThrows() = runTest {
        policy.accept("mac.local", 22, "ssh-ed25519", blobA)
        try {
            policy.accept("mac.local", 22, "ssh-ed25519", blobB)
            fail("expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.isNotEmpty())
        }
        assertEquals(
            OpenSshFormat.fingerprintSha256(blobA),
            repo.knownHost("mac.local", 22, "ssh-ed25519")!!.fingerprintSha256,
        )
    }

    @Test
    fun differentKeyTypeOnKnownHostIsOtherKeyType() = runTest {
        policy.accept("mac.local", 22, "ssh-ed25519", blobA)
        val d = policy.check("mac.local", 22, "ssh-rsa", blobRsa)
        assertEquals(
            HostKeyDecision.OtherKeyType("ssh-rsa", OpenSshFormat.fingerprintSha256(blobRsa), listOf("ssh-ed25519")),
            d,
        )
    }

    @Test
    fun acceptAfterOtherKeyTypeThrows() = runTest {
        policy.accept("mac.local", 22, "ssh-ed25519", blobA)
        try {
            policy.accept("mac.local", 22, "ssh-rsa", blobRsa)
            fail("expected IllegalStateException")
        } catch (e: IllegalStateException) {
        }
        assertEquals(null, repo.knownHost("mac.local", 22, "ssh-rsa"))
    }

    @Test
    fun blobTypeMustMatchKeyType() = runTest {
        try {
            policy.check("mac.local", 22, "ssh-rsa", blobA)
            fail("check should throw")
        } catch (e: IllegalArgumentException) {
        }
        try {
            policy.accept("mac.local", 22, "ssh-rsa", blobA)
            fail("accept should throw")
        } catch (e: IllegalArgumentException) {
        }
        assertTrue(repo.knownHostsFor("mac.local", 22).isEmpty())
    }

    @Test
    fun acceptSameKeyTwiceIsNoOp() = runTest {
        policy.accept("mac.local", 22, "ssh-ed25519", blobA)
        val later = HostKeyPolicy(repo) { 9999L }
        later.accept("mac.local", 22, "ssh-ed25519", blobA)
        assertEquals(1234L, repo.knownHost("mac.local", 22, "ssh-ed25519")!!.firstSeen)
    }

    @Test
    fun preferredHostKeyTypesListsTrustedTypes() = runTest {
        assertTrue(policy.preferredHostKeyTypes("mac.local", 22).isEmpty())
        policy.accept("Mac.local", 22, "ssh-ed25519", blobA)
        assertEquals(listOf("ssh-ed25519"), policy.preferredHostKeyTypes("mac.LOCAL", 22))
    }
}
