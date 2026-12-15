package io.celox.leitstand.keys

import org.bouncycastle.crypto.params.AsymmetricKeyParameter
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.RSAKeyParameters
import org.bouncycastle.crypto.params.RSAPrivateCrtKeyParameters
import org.bouncycastle.crypto.util.OpenSSHPublicKeyUtil
import org.bouncycastle.crypto.util.PublicKeyFactory
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.BufferUnderflowException
import java.security.KeyPair
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.util.Base64

/**
 * The OpenSSH text formats Leitstand reads and writes: the one-line public key, the
 * `ssh-keygen -l` fingerprint and the `openssh-key-v1` private key container.
 */
object OpenSshFormat {
    const val TYPE_ED25519 = "ssh-ed25519"
    const val TYPE_RSA = "ssh-rsa"
    val SUPPORTED_TYPES = setOf(TYPE_ED25519, TYPE_RSA)

    private const val PEM_BEGIN = "-----BEGIN OPENSSH PRIVATE KEY-----"
    private const val PEM_END = "-----END OPENSSH PRIVATE KEY-----"
    private val MAGIC = "openssh-key-v1\u0000".toByteArray(Charsets.US_ASCII)

    /** `<type> <base64 blob> <comment>` — the line that goes into `authorized_keys`. */
    fun publicKeyLine(kp: KeyPair, comment: String): String = publicKeyLine(publicKeyBlob(kp.public), comment)

    fun publicKeyLine(blob: ByteArray, comment: String): String {
        val base = "${blobType(blob)} ${Base64.getEncoder().encodeToString(blob)}"
        return if (comment.isBlank()) base else "$base ${comment.trim()}"
    }

    /** SSH wire encoding of a public key (works for any provider's X.509-encoded key). */
    fun publicKeyBlob(key: PublicKey): ByteArray =
        OpenSSHPublicKeyUtil.encodePublicKey(PublicKeyFactory.createKey(key.encoded))

    /** Same string `ssh-keygen -lf` prints: "SHA256:" + unpadded base64 of SHA-256(blob). */
    fun fingerprintSha256(publicKeyBlob: ByteArray): String =
        "SHA256:" + Base64.getEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(publicKeyBlob))

    /** The key type string at the start of a public key blob. */
    fun blobType(blob: ByteArray): String = String(SshReader(blob).string(), Charsets.US_ASCII)

    /** Smallest RSA modulus we accept; shorter keys are refused as unsupported. */
    const val MIN_RSA_BITS = 2048

    /** Private-key ciphers sshj's `OpenSSHKeyV1KeyFile` can decrypt (checked against 0.41.2). */
    val SUPPORTED_CIPHERS = setOf(
        "3des-cbc", "aes128-cbc", "aes192-cbc", "aes256-cbc", "aes128-ctr", "aes192-ctr", "aes256-ctr",
        "aes128-gcm@openssh.com", "aes256-gcm@openssh.com",
    )

    /** The unencrypted header of an `openssh-key-v1` file. */
    class Envelope(val cipher: String, val kdf: String, val publicKeyBlob: ByteArray) {
        val encrypted: Boolean get() = cipher != "none"
        val type: String get() = blobType(publicKeyBlob)

        /** True if sshj can decrypt this container (or it is not encrypted at all). */
        val encryptionSupported: Boolean
            get() = if (encrypted) cipher in SUPPORTED_CIPHERS && kdf == "bcrypt" else kdf == "none"

        /** RSA modulus size in bits, or null for other key types. */
        val rsaBits: Int?
            get() = (OpenSSHPublicKeyUtil.parsePublicKey(publicKeyBlob) as? RSAKeyParameters)?.modulus?.bitLength()
    }

    /** Thrown for anything that is not a readable `openssh-key-v1` container. */
    class FormatException(message: String) : Exception(message)

    /** True if the text looks like some PEM private key other than the OpenSSH container. */
    fun isOtherPemPrivateKey(text: String): Boolean {
        val t = text.trim()
        return !t.startsWith(PEM_BEGIN) && Regex("^-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----").containsMatchIn(t)
    }

    /** Reads the cleartext part of an `openssh-key-v1` file without decrypting anything. */
    fun readEnvelope(text: String): Envelope {
        val raw = decodePem(text)
        try {
            if (raw.size < MAGIC.size || !raw.copyOf(MAGIC.size).contentEquals(MAGIC)) {
                throw FormatException("not an openssh-key-v1 container")
            }
            val r = SshReader(raw, MAGIC.size)
            val cipher = String(r.string(), Charsets.US_ASCII)
            val kdf = String(r.string(), Charsets.US_ASCII)
            r.string() // kdf options
            if (r.uint32() != 1L) throw FormatException("exactly one key expected")
            val blob = r.string()
            val privateSection = r.string()
            if (privateSection.isEmpty() || privateSection.size % 8 != 0) {
                throw FormatException("bad private section length")
            }
            blobType(blob)
            return Envelope(cipher, kdf, blob)
        } catch (e: BufferUnderflowException) {
            throw FormatException("truncated")
        } catch (e: IllegalArgumentException) {
            throw FormatException("bad length")
        }
    }

    private fun decodePem(text: String): ByteArray {
        val t = text.trim()
        val begin = t.indexOf(PEM_BEGIN)
        val end = t.indexOf(PEM_END)
        if (begin < 0 || end < begin) throw FormatException("no OpenSSH private key armour")
        val body = t.substring(begin + PEM_BEGIN.length, end).filterNot { it.isWhitespace() }
        return try {
            Base64.getDecoder().decode(body)
        } catch (e: IllegalArgumentException) {
            throw FormatException("bad base64")
        }
    }

    /**
     * Writes an unencrypted `openssh-key-v1` file (ASCII bytes, PEM-armoured). The result holds
     * the plain private key: hand it straight to the vault and wipe it afterwards.
     */
    fun encodeUnencryptedPrivateKey(private: AsymmetricKeyParameter, comment: String): ByteArray {
        val section = WipingBuffer()
        val outer = WipingBuffer()
        try {
            val check = SecureRandom().nextInt()
            section.uint32(check); section.uint32(check)
            val pubBlob: ByteArray
            when (private) {
                is Ed25519PrivateKeyParameters -> {
                    val pub = private.generatePublicKey()
                    pubBlob = OpenSSHPublicKeyUtil.encodePublicKey(pub)
                    val seed = private.encoded
                    val pubRaw = pub.encoded
                    val both = seed + pubRaw
                    section.string(TYPE_ED25519.toByteArray())
                    section.string(pubRaw)
                    section.string(both)
                    seed.fill(0); both.fill(0)
                }
                is RSAPrivateCrtKeyParameters -> {
                    pubBlob = OpenSSHPublicKeyUtil.encodePublicKey(
                        RSAKeyParameters(false, private.modulus, private.publicExponent),
                    )
                    section.string(TYPE_RSA.toByteArray())
                    section.mpint(private.modulus)
                    section.mpint(private.publicExponent)
                    section.mpint(private.exponent)
                    section.mpint(private.qInv)
                    section.mpint(private.p)
                    section.mpint(private.q)
                }
                else -> throw IllegalArgumentException("unsupported key type")
            }
            section.string(comment.toByteArray(Charsets.UTF_8))
            var pad = 1
            while (section.size() % 8 != 0) section.write(pad++)

            outer.write(MAGIC)
            outer.string("none".toByteArray()); outer.string("none".toByteArray()); outer.string(ByteArray(0))
            outer.uint32(1)
            outer.string(pubBlob)
            outer.uint32(section.size()); section.writeTo(outer)

            val raw = outer.toByteArray()
            val b64 = Base64.getMimeEncoder(70, byteArrayOf('\n'.code.toByte())).encode(raw)
            raw.fill(0)
            val result = (PEM_BEGIN + "\n").toByteArray() + b64 + ("\n" + PEM_END + "\n").toByteArray()
            b64.fill(0)
            return result
        } finally {
            section.wipe(); outer.wipe()
        }
    }

    private class WipingBuffer : ByteArrayOutputStream() {
        fun wipe() = buf.fill(0)
        fun uint32(v: Int) = write(ByteBuffer.allocate(4).putInt(v).array())
        fun string(b: ByteArray) { uint32(b.size); write(b) }
        fun mpint(v: BigInteger) = string(v.toByteArray())
    }

    private class SshReader(bytes: ByteArray, offset: Int = 0) {
        private val buf = ByteBuffer.wrap(bytes).also { it.position(offset) }
        fun uint32(): Long = buf.int.toLong() and 0xffffffffL
        fun string(): ByteArray {
            val n = uint32()
            require(n <= buf.remaining()) { "length beyond buffer" }
            return ByteArray(n.toInt()).also { buf.get(it) }
        }
    }
}
