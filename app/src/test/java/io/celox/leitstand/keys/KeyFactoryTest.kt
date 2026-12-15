package io.celox.leitstand.keys

import io.celox.leitstand.installBouncyCastle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.security.Signature
import java.util.Base64

class KeyFactoryTest {
    private lateinit var vault: FakeKeyVault
    private lateinit var keys: KeyFactory

    @Before
    fun setUp() {
        installBouncyCastle()
        vault = FakeKeyVault()
        keys = KeyFactory(vault)
    }

    private fun fixture(name: String) =
        checkNotNull(javaClass.getResource("/fixtures/keys/$name")) { name }.readText()

    private fun importFails(text: String, passphrase: CharArray?): KeyImportException.Reason {
        try {
            keys.import("x", text, passphrase)
        } catch (e: KeyImportException) {
            return e.reason
        }
        fail("expected KeyImportException")
        error("unreachable")
    }

    private fun assertSigns(entity: io.celox.leitstand.data.SshKeyEntity, algorithm: String) {
        val kp = keys.loadKeyPair(entity)
        val data = "leitstand".toByteArray()
        val sig = Signature.getInstance(algorithm).run { initSign(kp.private); update(data); sign() }
        val ok = Signature.getInstance(algorithm).run { initVerify(kp.public); update(data); verify(sig) }
        assertTrue(ok)
        assertEquals(entity.publicKey, OpenSshFormat.publicKeyLine(kp, entity.name))
    }

    @Test
    fun generatedKeyPublicLineStartsWithSshEd25519() {
        val e = keys.generateEd25519("phone", requireUserAuth = false)
        assertTrue(e.publicKey.startsWith("ssh-ed25519 "))
        assertTrue(e.publicKey.endsWith(" phone"))
        assertEquals("ssh-ed25519", e.type)
        assertFalse(e.requiresUserAuth)
        assertEquals(12, e.iv.size)
        assertSigns(e, "Ed25519")
    }

    @Test
    fun generatedKeyRemembersUserAuthFlag() {
        assertTrue(keys.generateEd25519("phone", requireUserAuth = true).requiresUserAuth)
    }

    @Test
    fun importUnencryptedEd25519RoundTrips() {
        val e = keys.import("test-ed25519", fixture("ed25519"), null)
        assertEquals(fixture("ed25519.pub").trim(), e.publicKey)
        assertEquals("ssh-ed25519", e.type)
        assertSigns(e, "Ed25519")
    }

    @Test
    fun importEncryptedWithRightPassphraseWorks() {
        val e = keys.import("test-ed25519-enc", fixture("ed25519_encrypted"), "test-passphrase".toCharArray())
        assertEquals(fixture("ed25519_encrypted.pub").trim(), e.publicKey)
        assertSigns(e, "Ed25519")
    }

    @Test
    fun importEncryptedWithWrongPassphraseFails() {
        assertEquals(
            KeyImportException.Reason.WRONG_PASSPHRASE,
            importFails(fixture("ed25519_encrypted"), "wrong-passphrase".toCharArray()),
        )
    }

    @Test
    fun importEncryptedWithoutPassphraseFails() {
        assertEquals(KeyImportException.Reason.WRONG_PASSPHRASE, importFails(fixture("ed25519_encrypted"), null))
    }

    @Test
    fun importRsaWorks() {
        val e = keys.import("test-rsa", fixture("rsa3072"), null)
        assertEquals(fixture("rsa3072.pub").trim(), e.publicKey)
        assertEquals("ssh-rsa", e.type)
        assertSigns(e, "SHA256withRSA")
    }

    @Test
    fun importEcdsaIsUnsupported() {
        assertEquals(KeyImportException.Reason.UNSUPPORTED_TYPE, importFails(fixture("ecdsa"), null))
    }

    @Test
    fun loadKeyPairSurvivesRename() {
        val e = keys.import("test-ed25519", fixture("ed25519"), null)
        val renamed = e.copy(name = "other", publicKey = e.publicKey.replace(" test-ed25519", " other"))
        keys.loadKeyPair(renamed)
        keys.loadKeyPair(e.copy(name = "other")) // name changed, stored line untouched
    }

    @Test
    fun loadKeyPairRejectsForeignPublicKey() {
        val a = keys.import("test-ed25519", fixture("ed25519"), null)
        val b = keys.generateEd25519("b", requireUserAuth = false)
        try {
            keys.loadKeyPair(a.copy(publicKey = b.publicKey))
            fail("expected IllegalStateException")
        } catch (expected: IllegalStateException) {
        }
    }

    @Test
    fun importSmallRsaIsUnsupported() {
        assertEquals(KeyImportException.Reason.UNSUPPORTED_TYPE, importFails(fixture("rsa1024"), null))
    }

    @Test
    fun encryptedKeyWithUnknownKdfIsUnsupported() {
        val crafted = patchHeader(fixture("ed25519_encrypted"), "bcrypt", "scrypt")
        assertEquals(KeyImportException.Reason.UNSUPPORTED_TYPE, importFails(crafted, "test-passphrase".toCharArray()))
    }

    @Test
    fun encryptedKeyWithUnknownCipherIsUnsupported() {
        val crafted = patchHeader(fixture("ed25519_encrypted"), "aes256-ctr", "aes999-ctr")
        assertEquals(KeyImportException.Reason.UNSUPPORTED_TYPE, importFails(crafted, "test-passphrase".toCharArray()))
    }

    @Test
    fun classifierRules() {
        val blob = Base64.getDecoder().decode(fixture("ed25519.pub").trim().split(" ")[1])
        fun env(cipher: String, kdf: String) = OpenSshFormat.Envelope(cipher, kdf, blob)
        assertEquals(null, KeyFactory.classify(env("none", "none")))
        assertEquals(null, KeyFactory.classify(env("aes256-ctr", "bcrypt")))
        assertEquals(null, KeyFactory.classify(env("aes256-gcm@openssh.com", "bcrypt")))
        assertEquals(KeyImportException.Reason.UNSUPPORTED_TYPE, KeyFactory.classify(env("aes256-ctr", "pbkdf2")))
        assertEquals(KeyImportException.Reason.UNSUPPORTED_TYPE, KeyFactory.classify(env("twofish-cbc", "bcrypt")))
        assertEquals(KeyImportException.Reason.UNSUPPORTED_TYPE, KeyFactory.classify(env("none", "bcrypt")))
        val rsaSmall = Base64.getDecoder().decode(fixture("rsa1024.pub").trim().split(" ")[1])
        val rsaOk = Base64.getDecoder().decode(fixture("rsa3072.pub").trim().split(" ")[1])
        assertEquals(KeyImportException.Reason.UNSUPPORTED_TYPE, KeyFactory.classify(OpenSshFormat.Envelope("none", "none", rsaSmall)))
        assertEquals(null, KeyFactory.classify(OpenSshFormat.Envelope("none", "none", rsaOk)))
    }

    /** Swaps an equally long ASCII string inside the cleartext header of an OpenSSH key file. */
    private fun patchHeader(text: String, from: String, to: String): String {
        require(from.length == to.length)
        val raw = Base64.getDecoder().decode(text.lines().filterNot { it.startsWith("-----") }.joinToString(""))
        val needle = from.toByteArray()
        val at = (0..raw.size - needle.size).first { i -> needle.indices.all { raw[i + it] == needle[it] } }
        to.toByteArray().copyInto(raw, at)
        val body = Base64.getMimeEncoder(70, "\n".toByteArray()).encodeToString(raw)
        return "-----BEGIN OPENSSH PRIVATE KEY-----\n$body\n-----END OPENSSH PRIVATE KEY-----\n"
    }

    @Test
    fun importGarbageIsMalformed() {
        assertEquals(KeyImportException.Reason.MALFORMED, importFails("not a key at all", null))
        assertEquals(
            KeyImportException.Reason.MALFORMED,
            importFails("-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA\n-----END OPENSSH PRIVATE KEY-----\n", null),
        )
        // A valid header with the body cut in half.
        val half = fixture("ed25519").lines().let { it.take(it.size / 2) }.joinToString("\n")
        assertEquals(KeyImportException.Reason.MALFORMED, importFails(half, null))
    }

    @Test
    fun exceptionMessageCarriesNoKeyMaterial() {
        try {
            keys.import("x", fixture("ed25519_encrypted"), "nope".toCharArray())
            fail()
        } catch (e: KeyImportException) {
            assertEquals(null, e.cause)
            assertFalse(e.message.orEmpty().contains("BEGIN"))
        }
    }

    @Test
    fun privateKeyIsNeverStoredInPlain() {
        val text = fixture("ed25519")
        val e = keys.import("test-ed25519", text, null)
        // The raw 32-byte Ed25519 seed sits inside the OpenSSH private section.
        val seed = ed25519Seed(text)
        assertFalse(containsSubArray(e.encryptedPrivateKey, seed))
        assertFalse(containsSubArray(e.encryptedPrivateKey, text.toByteArray()))
        assertFalse(String(e.encryptedPrivateKey, Charsets.ISO_8859_1).contains("OPENSSH"))
        assertFalse(e.toString().contains(String(e.encryptedPrivateKey, Charsets.ISO_8859_1)))
        // What the vault was handed is the plain OpenSSH form; what is stored differs from it.
        val plain = checkNotNull(vault.lastPlainSeen)
        assertTrue(containsSubArray(plain, "OPENSSH PRIVATE KEY".toByteArray()))
        assertFalse(plain.contentEquals(e.encryptedPrivateKey))
        assertArrayEquals(plain, vault.decrypt(KeyVault.Sealed(e.iv, e.encryptedPrivateKey)))
    }

    /** Pulls the Ed25519 seed out of an unencrypted openssh-key-v1 file (test-side parser). */
    private fun ed25519Seed(text: String): ByteArray {
        val b64 = text.lines().filterNot { it.startsWith("-----") }.joinToString("")
        val buf = java.nio.ByteBuffer.wrap(Base64.getDecoder().decode(b64))
        buf.position("openssh-key-v1\u0000".length)
        fun str(): ByteArray = ByteArray(buf.int).also { buf.get(it) }
        str(); str(); str() // cipher, kdf, kdf options
        buf.int // number of keys
        str() // public key blob
        val priv = java.nio.ByteBuffer.wrap(str())
        fun pstr(): ByteArray = ByteArray(priv.int).also { priv.get(it) }
        priv.int; priv.int // check ints
        pstr(); pstr() // type, public key
        return pstr().copyOf(32)
    }

    private fun containsSubArray(hay: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }
}
