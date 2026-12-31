package io.celox.leitstand.keys

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import io.celox.leitstand.R
import io.celox.leitstand.StorageNames
import io.celox.leitstand.data.HostEntity
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.KeyStore
import java.security.Security
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume

/** Whose password: a host entry that is pointed at another machine or user must not hand it over there. */
data class MacTarget(val hostId: Long, val address: String) {
    constructor(h: HostEntity) : this(h.id, "${h.username}@${h.hostname}:${h.port}")
}

sealed interface LoadedPassword {
    class Text(val value: String) : LoadedPassword     // no data class: toString must not show it
    data object Cancelled : LoadedPassword

    /** Cannot be opened any more (fingerprints or screen lock changed); it has been deleted. */
    data object Gone : LoadedPassword
    data object Failed : LoadedPassword
}

/** The passwords the user chose to keep for unlocking a Mac. Every use asks for the fingerprint or the screen lock. */
interface MacPasswords {
    fun has(target: MacTarget): Boolean
    fun canSave(): Boolean
    suspend fun save(activity: FragmentActivity, target: MacTarget, text: String): Boolean
    suspend fun load(activity: FragmentActivity, target: MacTarget): LoadedPassword
    fun forget(hostId: Long)
}

/** The encrypted passwords, in the preferences that no backup takes along ([StorageNames.VAULT_PREFS]). */
class SealedPasswords(private val prefs: SharedPreferences) {
    fun put(target: MacTarget, sealed: KeyVault.Sealed) = prefs.edit {
        putString("unlock_${target.hostId}", listOf(encode(target.address.toByteArray()), encode(sealed.iv), encode(sealed.data)).joinToString("."))
    }

    fun get(target: MacTarget): KeyVault.Sealed? = runCatching {
        val (address, iv, data) = prefs.getString("unlock_${target.hostId}", null)?.split(".")?.map { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        if (String(address) == target.address) KeyVault.Sealed(iv, data) else null
    }.getOrNull()

    fun forget(hostId: Long) = prefs.edit { remove("unlock_$hostId") }

    private fun encode(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
}

/**
 * AES-256-GCM with one non-exportable key per host in the AndroidKeyStore. The key works for exactly one operation after
 * each unlock prompt: the prompt carries the cipher, so nobody gets past it by drawing over it.
 * Thin on purpose: Robolectric has no AndroidKeyStore.
 */
class AndroidMacPasswords(context: Context) : MacPasswords {
    private val app = context.applicationContext
    private val store = SealedPasswords(app.getSharedPreferences(StorageNames.VAULT_PREFS, Context.MODE_PRIVATE))

    // Before Android 11 the screen lock cannot stand behind a single operation, only a strong biometric.
    private val withScreenLock = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    private val allowed = if (withScreenLock) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_STRONG

    override fun has(target: MacTarget) = store.get(target) != null
    override fun canSave() = BiometricManager.from(app).canAuthenticate(allowed) == BiometricManager.BIOMETRIC_SUCCESS

    override suspend fun save(activity: FragmentActivity, target: MacTarget, text: String): Boolean = try {
        forget(target.hostId)       // a fresh key each time, whatever happened to the old one
        val cipher = cipher().apply { init(Cipher.ENCRYPT_MODE, newKey(alias(target.hostId))) }
        val open = (prompt(activity, R.string.unlock_save_title, cipher) as? Asked.Yes)?.cipher
        if (open != null) {
            open.updateAAD(aad(target))
            store.put(target, KeyVault.Sealed(open.iv, open.doFinal(text.toByteArray())))
        }
        open != null
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        false
    }

    override suspend fun load(activity: FragmentActivity, target: MacTarget): LoadedPassword {
        val sealed = store.get(target) ?: return LoadedPassword.Gone
        return try {
            val key = keys().getKey(alias(target.hostId), null) as? SecretKey ?: return gone(target)
            val cipher = cipher().apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.iv)) }
            when (val asked = prompt(activity, R.string.unlock_use_title, cipher)) {
                is Asked.Yes -> {
                    asked.cipher.updateAAD(aad(target))
                    LoadedPassword.Text(String(asked.cipher.doFinal(sealed.data)))
                }
                Asked.No -> LoadedPassword.Cancelled
                Asked.Broken -> LoadedPassword.Failed
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            gone(target)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            LoadedPassword.Failed
        }
    }

    private fun gone(target: MacTarget): LoadedPassword { forget(target.hostId); return LoadedPassword.Gone }

    override fun forget(hostId: Long) {
        store.forget(hostId)
        runCatching { keys().deleteEntry(alias(hostId)) }
    }

    private sealed interface Asked {
        class Yes(val cipher: Cipher) : Asked
        data object No : Asked
        data object Broken : Asked
    }

    private suspend fun prompt(activity: FragmentActivity, title: Int, cipher: Cipher): Asked = suspendCancellableCoroutine { c ->
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (c.isActive) c.resume(result.cryptoObject?.cipher?.let { Asked.Yes(it) } ?: Asked.Broken)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (c.isActive) c.resume(
                    when (errorCode) {
                        BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_CANCELED -> Asked.No
                        else -> Asked.Broken
                    },
                )
            }
        })
        c.invokeOnCancellation { activity.runOnUiThread { prompt.cancelAuthentication() } }
        val info = BiometricPrompt.PromptInfo.Builder().setTitle(activity.getString(title)).setAllowedAuthenticators(allowed)
            .apply { if (!withScreenLock) setNegativeButtonText(activity.getString(android.R.string.cancel)) }.build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    private fun aad(t: MacTarget) = "${t.hostId}|${t.address}".toByteArray()
    private fun alias(hostId: Long) = "leitstand-unlock-$hostId"
    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    // BouncyCastle comes first in this app and cannot use these keys (see AndroidKeyVault).
    private fun cipher(): Cipher = pickKeystoreCipherProvider(Security.getProviders("Cipher.$AES")?.toList().orEmpty())
        ?.let { Cipher.getInstance(AES, it) } ?: Cipher.getInstance(AES)

    private fun newKey(alias: String): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setUserAuthenticationRequired(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec.build()) }.generateKey()
    }

    private companion object { const val AES = "AES/GCM/NoPadding" }
}
