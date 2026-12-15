package io.celox.leitstand.keys

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.Provider
import java.security.Security
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM with non-exportable keys in the AndroidKeyStore. Two keys: [ALIAS] for keys that
 * may be used freely, [ALIAS_AUTH] for keys that need a biometric/device-credential unlock in
 * the last [AUTH_TIMEOUT_SECONDS] seconds.
 *
 * [KeyVault.Sealed.data] starts with one byte naming the key (0x01 / 0x02) so [decrypt] knows
 * which one to use; that byte is also bound in as AAD. Nothing is written to disk here — the
 * Keystore holds the keys, the database holds the sealed data.
 *
 * Kept thin on purpose: Robolectric has no AndroidKeyStore, so this class is not unit-tested.
 * Note: creating the auth key fails if the device has no secure lock screen.
 */
class AndroidKeyVault : KeyVault {
    override fun encrypt(plain: ByteArray, requireUserAuth: Boolean): KeyVault.Sealed {
        val tag = if (requireUserAuth) TAG_AUTH else TAG_PLAIN
        val cipher = newCipher()
        cipher.init(Cipher.ENCRYPT_MODE, key(requireUserAuth)) // Keystore picks a random IV.
        cipher.updateAAD(byteArrayOf(tag))
        return KeyVault.Sealed(cipher.iv, byteArrayOf(tag) + cipher.doFinal(plain))
    }

    override fun decrypt(sealed: KeyVault.Sealed): ByteArray {
        require(sealed.data.size > 1) { "sealed data too short" }
        val tag = sealed.data[0]
        val auth = when (tag) {
            TAG_PLAIN -> false
            TAG_AUTH -> true
            else -> throw IllegalArgumentException("unknown vault key tag")
        }
        val cipher = newCipher()
        cipher.init(Cipher.DECRYPT_MODE, key(auth), GCMParameterSpec(TAG_BITS, sealed.iv))
        cipher.updateAAD(byteArrayOf(tag))
        return cipher.doFinal(sealed.data, 1, sealed.data.size - 1)
    }

    /**
     * BouncyCastle sits at provider position 1 (LeitstandApp) and cannot use Keystore keys, so
     * the Keystore cipher is named explicitly instead of trusting JCA's delayed provider selection.
     */
    private fun newCipher(): Cipher {
        val provider = pickKeystoreCipherProvider(Security.getProviders("Cipher.$TRANSFORMATION")?.toList().orEmpty())
            // No AndroidKeyStore* provider registered (should not happen on a real device): let JCA
            // choose, which then fails loudly at init rather than silently using a software key.
            ?: return Cipher.getInstance(TRANSFORMATION)
        return Cipher.getInstance(TRANSFORMATION, provider)
    }

    private fun key(requireUserAuth: Boolean): SecretKey {
        val alias = if (requireUserAuth) ALIAS_AUTH else ALIAS
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }

        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
        if (requireUserAuth) {
            spec.setUserAuthenticationRequired(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                spec.setUserAuthenticationParameters(
                    AUTH_TIMEOUT_SECONDS,
                    KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                )
            } else {
                @Suppress("DEPRECATION")
                spec.setUserAuthenticationValidityDurationSeconds(AUTH_TIMEOUT_SECONDS)
            }
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            .apply { init(spec.build()) }
            .generateKey()
    }

    companion object {
        const val ALIAS = "leitstand-vault"
        const val ALIAS_AUTH = "leitstand-vault-auth"
        const val AUTH_TIMEOUT_SECONDS = 30
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val TAG_PLAIN: Byte = 0x01
        private const val TAG_AUTH: Byte = 0x02
    }
}

/**
 * The first provider whose name starts with "AndroidKeyStore" (on Android the GCM cipher is
 * registered by "AndroidKeyStoreBCWorkaround"), whatever comes before it. Pure, so it is unit-tested.
 */
internal fun pickKeystoreCipherProvider(providers: List<Provider>): Provider? =
    providers.firstOrNull { it.name.startsWith("AndroidKeyStore") }
