package io.celox.leitstand.keys

/**
 * Seals small secrets (private keys) with a key the app cannot export. Production:
 * [AndroidKeyVault]; tests use an in-memory AES-GCM fake because Robolectric has no Keystore.
 */
interface KeyVault {
    /** AES-GCM output: [iv] (12 bytes) and [data] (ciphertext + tag, plus any vault framing). */
    class Sealed(val iv: ByteArray, val data: ByteArray) {
        override fun toString() = "Sealed(${data.size} bytes)"
    }

    /**
     * Encrypts [plain]. With [requireUserAuth] the key can only be used shortly after the user
     * unlocked with biometrics or device credential.
     */
    fun encrypt(plain: ByteArray, requireUserAuth: Boolean): Sealed

    /** Reverses [encrypt]. Throws (e.g. UserNotAuthenticatedException) if authentication is due. */
    fun decrypt(sealed: Sealed): ByteArray
}
