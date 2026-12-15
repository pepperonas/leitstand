package io.celox.leitstand.ui.keys

import android.security.keystore.UserNotAuthenticatedException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.celox.leitstand.AppContainer
import io.celox.leitstand.R
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.SshKeyEntity
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.keys.KeyImportException
import io.celox.leitstand.ui.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class KeysViewModel(private val repo: HostRepository, private val factory: KeyFactory) : ViewModel() {
    val keys: StateFlow<List<SshKeyEntity>?> =
        repo.keys.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = Channel<UiText>(Channel.BUFFERED)
    val messages: Flow<UiText> = _messages.receiveAsFlow()

    /** Emits once per finished generate/import, so the dialog can close. */
    private val _done = Channel<Unit>(Channel.CONFLATED)
    val done: Flow<Unit> = _done.receiveAsFlow()

    /**
     * Always without user authentication: an auth-bound key needs BiometricPrompt before every
     * use, which does not exist yet (CLAUDE.md „Offen“). The vault keeps the capability.
     */
    fun generate(name: String) = run(R.string.key_generated) {
        factory.generateEd25519(name.trim().ifEmpty { DEFAULT_NAME }, requireUserAuth = false)
    }

    /** Wipes [passphrase] when done. */
    fun import(name: String, pem: String, passphrase: CharArray?) = run(R.string.key_imported, onFinally = { passphrase?.fill('\u0000') }) {
        factory.import(name.trim().ifEmpty { DEFAULT_NAME }, pem, passphrase?.takeIf { it.isNotEmpty() })
    }

    fun delete(key: SshKeyEntity) {
        viewModelScope.launch {
            try {
                repo.deleteKey(key.id)
            } catch (e: IllegalStateException) {
                _messages.send(UiText(R.string.key_in_use))
            }
        }
    }

    private fun run(okText: Int, onFinally: () -> Unit = {}, block: () -> SshKeyEntity) {
        if (_busy.value) { onFinally(); return }
        _busy.value = true
        viewModelScope.launch {
            try {
                val entity = withContext(Dispatchers.Default) { block() }
                repo.saveKey(entity)
                _messages.send(UiText(okText))
                _done.send(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyImportException) {
                _messages.send(UiText(when (e.reason) {
                    KeyImportException.Reason.WRONG_PASSPHRASE -> R.string.key_error_passphrase
                    KeyImportException.Reason.UNSUPPORTED_TYPE -> R.string.key_error_unsupported
                    KeyImportException.Reason.MALFORMED -> R.string.key_error_malformed
                }))
            } catch (e: UserNotAuthenticatedException) {
                _messages.send(UiText(R.string.error_key_locked))
            } catch (e: Exception) {
                _messages.send(UiText(R.string.key_error_generic))
            } finally {
                onFinally()
                _busy.value = false
            }
        }
    }

    companion object {
        const val DEFAULT_NAME = "leitstand"
        fun factory(c: AppContainer) = viewModelFactory { initializer { KeysViewModel(c.hosts, c.keys) } }
    }
}
