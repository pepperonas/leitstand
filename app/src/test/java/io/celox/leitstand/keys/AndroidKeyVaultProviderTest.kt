package io.celox.leitstand.keys

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.security.Provider

class AndroidKeyVaultProviderTest {
    @Suppress("DEPRECATION")
    private class FakeProvider(name: String) : Provider(name, 1.0, "fake")

    @Test
    fun picksAndroidKeyStoreProviderEvenWhenBcIsFirst() {
        val keystore = FakeProvider("AndroidKeyStoreBCWorkaround")
        val picked = pickKeystoreCipherProvider(
            listOf(FakeProvider("BC"), FakeProvider("AndroidOpenSSL"), keystore, FakeProvider("AndroidKeyStore")),
        )
        assertSame(keystore, picked)
    }

    @Test
    fun noKeystoreProviderGivesNull() {
        assertNull(pickKeystoreCipherProvider(listOf(FakeProvider("BC"), FakeProvider("SunJCE"))))
        assertNull(pickKeystoreCipherProvider(emptyList()))
    }
}
