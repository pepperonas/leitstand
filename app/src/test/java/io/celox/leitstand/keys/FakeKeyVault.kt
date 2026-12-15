package io.celox.leitstand.keys

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM with an in-memory key: Robolectric has no AndroidKeyStore. */
class FakeKeyVault : KeyVault {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    var lastPlainSeen: ByteArray? = null
        private set

    override fun encrypt(plain: ByteArray, requireUserAuth: Boolean): KeyVault.Sealed {
        lastPlainSeen = plain.copyOf()
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return KeyVault.Sealed(iv, cipher.doFinal(plain))
    }

    override fun decrypt(sealed: KeyVault.Sealed): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.iv))
        return cipher.doFinal(sealed.data)
    }
}
