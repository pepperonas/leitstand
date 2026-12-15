package io.celox.leitstand.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AndroidInstallGatewayTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val packageInstaller get() = context.packageManager.packageInstaller

    @Test
    fun `a session whose file cannot be written is abandoned, not left behind`() {
        val gateway = AndroidInstallGateway(context)
        val missing = File(tmp.root, "gone.apk")
        assertTrue(runCatching { gateway.install(missing, {}) }.isFailure)
        assertEquals(emptyList<Any>(), packageInstaller.allSessions)
        assertFalse(SelfUpdateMarker.consume(context))
    }

    @Test
    fun `a committed session can be abandoned, and a kept confirmation is dropped with it`() {
        val gateway = AndroidInstallGateway(context)
        val id = gateway.install(tmp.newFile("leitstand-v9.9.9.apk").apply { writeBytes(ByteArray(10)) }, {})
        assertEquals(1, packageInstaller.allSessions.size)
        gateway.keepConfirm(id, android.content.Intent("confirm"))
        assertTrue(gateway.confirmPending(id))
        gateway.abandon(id)
        assertFalse(gateway.confirmPending(id))
        assertEquals(emptyList<Any>(), packageInstaller.allSessions)
    }

    @Test
    fun `a session abandoned during the copy is never committed`() {
        val gateway = AndroidInstallGateway(context)
        val apk = tmp.newFile("leitstand-v9.9.9.apk").apply { writeBytes(ByteArray(10)) }
        val r = runCatching { gateway.install(apk, { id -> gateway.abandon(id) }) }
        assertTrue(r.exceptionOrNull() is InstallAbandonedException)
        assertEquals(emptyList<Any>(), packageInstaller.allSessions)
        assertFalse(SelfUpdateMarker.consume(context))
        // The same through the installer's flag, checked right before the commit.
        val r2 = runCatching { gateway.install(apk, {}, cancelled = { true }) }
        assertTrue(r2.exceptionOrNull() is InstallAbandonedException)
        assertEquals(emptyList<Any>(), packageInstaller.allSessions)
    }

    @Test
    fun `abandoning or finishing an old session leaves the new one's confirmation`() {
        val gateway = AndroidInstallGateway(context)
        val old = gateway.install(tmp.newFile("a.apk").apply { writeBytes(ByteArray(10)) }, {})
        gateway.abandon(old)
        val new = gateway.install(tmp.newFile("b.apk").apply { writeBytes(ByteArray(10)) }, {})
        gateway.keepConfirm(new, android.content.Intent("confirm"))
        gateway.abandon(old)
        gateway.finished(old)
        gateway.keepConfirm(old, android.content.Intent("stale"))
        assertTrue(gateway.confirmPending(new))
        assertFalse(gateway.confirmPending(old))
        // The new session's own confirmation is the one shown, not the stale one.
        assertTrue(gateway.launchConfirm(new))
        assertEquals("confirm", org.robolectric.Shadows.shadowOf(context as android.app.Application).nextStartedActivity.action)
        assertEquals(1, packageInstaller.allSessions.size)
    }
}
