package io.celox.leitstand.keys

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.StorageNames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SealedPasswordsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences(StorageNames.VAULT_PREFS, Context.MODE_PRIVATE)
    private val store = SealedPasswords(prefs)
    private val mac = MacTarget(3, "martin@mac:22")

    @Test fun itBelongsToOneMachineAndUser() {
        store.put(mac, KeyVault.Sealed(byteArrayOf(1, 2), byteArrayOf(-3, 4)))
        val got = store.get(mac)!!
        assertArrayEquals(byteArrayOf(1, 2), got.iv)
        assertArrayEquals(byteArrayOf(-3, 4), got.data)
        assertNull(store.get(mac.copy(address = "martin@other:22")))    // the host entry now points elsewhere
        assertNull(store.get(mac.copy(hostId = 4)))
        store.forget(3)
        assertNull(store.get(mac))
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun aDamagedEntryIsNone() {
        for (bad in listOf("", "x", "a.b", "%%.%%.%%")) {
            prefs.edit().putString("unlock_3", bad).commit()
            assertNull(store.get(mac))
        }
    }

    /** The real store uses the preferences that ManifestTest keeps out of every backup. */
    @Test fun itLiesInThePreferencesNoBackupTakes() {
        val code = File("src/main/java/io/celox/leitstand/keys/MacPasswords.kt").readText()
        assertEquals(1, Regex("getSharedPreferences\\(StorageNames\\.VAULT_PREFS").findAll(code).count())
        assertEquals(1, Regex("getSharedPreferences\\(").findAll(code).count())
    }

    @Test fun nothingPrintsThePassword() {
        assertTrue("geheim" !in LoadedPassword.Text("geheim").toString())
        assertTrue("geheim" !in io.celox.leitstand.iterm.ComputerCommand.Unlock("geheim").toString())
    }
}
