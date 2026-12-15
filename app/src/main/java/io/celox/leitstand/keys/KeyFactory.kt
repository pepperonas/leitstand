package io.celox.leitstand.keys

import com.hierynomus.sshj.userauth.keyprovider.OpenSSHKeyV1KeyFile
import io.celox.leitstand.data.SshKeyEntity
import net.schmizz.sshj.userauth.password.PasswordFinder
import net.schmizz.sshj.userauth.password.Resource
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.AsymmetricKeyParameter
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.util.PrivateKeyFactory
import java.io.CharArrayReader
import java.security.KeyPair
import java.security.SecureRandom
import java.util.Base64

/**
 * Why an import was refused. Deliberately carries no cause and no text from the key file, so
 * nothing of the key can end up in a log or crash report.
 */
class KeyImportException(val reason: Reason) : Exception("SSH key import failed: $reason") {
    enum class Reason { WRONG_PASSPHRASE, UNSUPPORTED_TYPE, MALFORMED }
}

/**
 * Creates and imports SSH keys. The private key is kept only as an unencrypted `openssh-key-v1`
 * file sealed by the [KeyVault]; [loadKeyPair] opens it with the same sshj parser the import
 * uses, so a stored key and an imported key take exactly one code path.
 *
 * The public line's comment is the key's [SshKeyEntity.name] (the comment inside an encrypted
 * key file is unreadable before decryption, so the name is the one source that always exists).
 */
class KeyFactory(
    private val vault: KeyVault,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun generateEd25519(name: String, requireUserAuth: Boolean): SshKeyEntity {
        val gen = Ed25519KeyPairGenerator().apply { init(Ed25519KeyGenerationParameters(SecureRandom())) }
        return seal(name, gen.generateKeyPair().private, requireUserAuth)
    }

    /**
     * Imports an OpenSSH private key (`-----BEGIN OPENSSH PRIVATE KEY-----`, Ed25519 or RSA).
     * The caller still owns [passphrase] and should wipe it afterwards.
     */
    fun import(
        name: String,
        openSshPrivateKey: String,
        passphrase: CharArray?,
        requireUserAuth: Boolean = false,
    ): SshKeyEntity {
        if (OpenSshFormat.isOtherPemPrivateKey(openSshPrivateKey)) fail(KeyImportException.Reason.UNSUPPORTED_TYPE)
        val envelope = try {
            OpenSshFormat.readEnvelope(openSshPrivateKey)
        } catch (e: OpenSshFormat.FormatException) {
            fail(KeyImportException.Reason.MALFORMED)
        }
        classify(envelope)?.let(::fail)
        // An encrypted body only fails to parse for two reasons: the passphrase, or damage. The
        // cleartext header already parsed, so the passphrase is by far the likelier one.
        val parseFailure =
            if (envelope.encrypted) KeyImportException.Reason.WRONG_PASSPHRASE else KeyImportException.Reason.MALFORMED
        if (envelope.encrypted && (passphrase == null || passphrase.isEmpty())) fail(parseFailure)

        val chars = openSshPrivateKey.toCharArray()
        val pair = try {
            parse(chars, passphrase)
        } catch (e: Exception) {
            fail(parseFailure)
        } finally {
            chars.fill('\u0000')
        }
        // Decrypting with a wrong passphrase can, in principle, yield bytes that still parse.
        // The cleartext public key in the header is the independent check.
        if (!OpenSshFormat.publicKeyBlob(pair.public).contentEquals(envelope.publicKeyBlob)) fail(parseFailure)

        val encoded = pair.private.encoded
        val private = try {
            PrivateKeyFactory.createKey(encoded)
        } catch (e: Exception) {
            fail(KeyImportException.Reason.UNSUPPORTED_TYPE)
        } finally {
            encoded.fill(0)
        }
        return seal(name, private, requireUserAuth)
    }

    /** Decrypts the stored key; may throw the vault's user-authentication exception. */
    fun loadKeyPair(entity: SshKeyEntity): KeyPair {
        val plain = vault.decrypt(KeyVault.Sealed(entity.iv, entity.encryptedPrivateKey))
        val chars = CharArray(plain.size) { plain[it].toInt().toChar() } // ASCII PEM
        plain.fill(0)
        val pair = try {
            parse(chars, null)
        } catch (e: Exception) {
            throw IllegalStateException("stored key ${entity.id} cannot be read")
        } finally {
            chars.fill('\u0000')
        }
        // Compare the key blobs, not the whole line: the comment is the name, and renaming a key
        // must not make it unloadable.
        val storedBlob = runCatching {
            Base64.getDecoder().decode(entity.publicKey.trim().split(Regex("\\s+"))[1])
        }.getOrElse { throw IllegalStateException("stored key ${entity.id} has an unreadable public key") }
        check(OpenSshFormat.publicKeyBlob(pair.public).contentEquals(storedBlob)) {
            "stored key ${entity.id} does not match its public key"
        }
        return pair
    }

    private fun seal(name: String, private: AsymmetricKeyParameter, requireUserAuth: Boolean): SshKeyEntity {
        val pem = OpenSshFormat.encodeUnencryptedPrivateKey(private, name)
        try {
            // Re-read our own output: the public line comes from the same parser loadKeyPair uses.
            val chars = CharArray(pem.size) { pem[it].toInt().toChar() }
            val pair = try { parse(chars, null) } finally { chars.fill('\u0000') }
            val blob = OpenSshFormat.publicKeyBlob(pair.public)
            val sealed = vault.encrypt(pem, requireUserAuth)
            return SshKeyEntity(
                name = name,
                type = OpenSshFormat.blobType(blob),
                publicKey = OpenSshFormat.publicKeyLine(blob, name),
                encryptedPrivateKey = sealed.data,
                iv = sealed.iv,
                requiresUserAuth = requireUserAuth,
                createdAt = clock(),
            )
        } finally {
            pem.fill(0)
        }
    }

    private fun parse(chars: CharArray, passphrase: CharArray?): KeyPair {
        val file = OpenSSHKeyV1KeyFile()
        file.init(CharArrayReader(chars), null, passphrase?.let(::OneShotPassword))
        return KeyPair(file.public, file.private)
    }

    /** Hands sshj a copy of the passphrase once; never asks the user again. */
    private class OneShotPassword(private val passphrase: CharArray) : PasswordFinder {
        override fun reqPassword(resource: Resource<*>?): CharArray = passphrase.copyOf()
        override fun shouldRetry(resource: Resource<*>?) = false
    }

    private fun fail(reason: KeyImportException.Reason): Nothing = throw KeyImportException(reason)

    companion object {
        /**
         * Refusals that follow from the cleartext header alone, before any passphrase is tried:
         * unknown key type, RSA below [OpenSshFormat.MIN_RSA_BITS], or a cipher/KDF sshj cannot
         * decrypt (otherwise such a key would be reported as a wrong passphrase). Null = go on.
         */
        fun classify(envelope: OpenSshFormat.Envelope): KeyImportException.Reason? = when {
            envelope.type !in OpenSshFormat.SUPPORTED_TYPES -> KeyImportException.Reason.UNSUPPORTED_TYPE
            !envelope.encryptionSupported -> KeyImportException.Reason.UNSUPPORTED_TYPE
            (envelope.rsaBits ?: Int.MAX_VALUE) < OpenSshFormat.MIN_RSA_BITS -> KeyImportException.Reason.UNSUPPORTED_TYPE
            else -> null
        }
    }
}
