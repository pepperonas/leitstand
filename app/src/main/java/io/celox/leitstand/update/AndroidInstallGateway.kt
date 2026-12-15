package io.celox.leitstand.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.edit
import io.celox.leitstand.container
import java.io.File

/**
 * [InstallGateway] on Android's [PackageInstaller]: one session per update, result by broadcast.
 * Keeps the session id and Android's confirmation screen until the final result, so the app can
 * show the confirmation again (Android may block it in the background) or abandon the session.
 */
class AndroidInstallGateway(context: Context) : InstallGateway {
    private val context = context.applicationContext

    private val lock = Any()

    /** The newest session (created, maybe not yet committed) and its confirmation screen. */
    private var sessionId: Int? = null
    private var confirm: Intent? = null

    /** Sessions given up before their commit: the copy checks this before committing. */
    private val abandoned = HashSet<Int>()

    /** Sessions created and not yet committed (their copy runs). */
    private val copying = HashSet<Int>()

    override fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    override fun install(apk: File, onSession: (Int) -> Unit, cancelled: () -> Boolean): Int {
        val installer = context.packageManager.packageInstaller
        // USER_ACTION_NOT_REQUIRED is not requested: it only works with
        // UPDATE_PACKAGES_WITHOUT_USER_ACTION, which this app never requests (ManifestTest).
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        synchronized(lock) {
            sessionId = id
            confirm = null
            copying += id
        }
        try {
            onSession(id)
            installer.openSession(id).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        input.copyTo(out)
                        session.fsync(out)
                    }
                }
                val callback = PendingIntent.getBroadcast(
                    context, id,
                    Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName),
                    // Mutable: the installer fills in the status extras.
                    PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0),
                )
                // Cancelled during the copy: never committed, so Android shows no confirmation.
                synchronized(lock) {
                    if (id in abandoned || cancelled()) throw InstallAbandonedException()
                    copying -= id
                    // Lets the new version tell a self-update apart from a manual install afterwards.
                    SelfUpdateMarker.set(context)
                    session.commit(callback.intentSender)
                }
            }
            return id
        } catch (e: Exception) {
            // Writing failed (missing file, no space, …) or cancelled: no half-written session stays behind.
            runCatching { installer.abandonSession(id) }
            synchronized(lock) {
                abandoned -= id
                copying -= id
                if (sessionId == id) {
                    sessionId = null
                    confirm = null
                    SelfUpdateMarker.clear(context)
                }
            }
            throw e
        }
    }

    /** Whether [session] is the newest one (its result decides about the self-update marker). */
    fun isCurrent(session: Int): Boolean = synchronized(lock) { sessionId == session }

    /** Called by the receiver with Android's confirmation screen; kept only for the newest session. */
    fun keepConfirm(session: Int, intent: Intent) = synchronized(lock) {
        if (sessionId == session) confirm = intent
    }

    override fun confirmPending(session: Int): Boolean = synchronized(lock) { sessionId == session && confirm != null }

    override fun launchConfirm(session: Int): Boolean {
        val intent = synchronized(lock) { if (sessionId == session) confirm else null } ?: return false
        return runCatching { context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    override fun abandon(session: Int) {
        val stillCopying = synchronized(lock) {
            if (sessionId == session) {
                sessionId = null
                confirm = null
                SelfUpdateMarker.clear(context)
            }
            (session in copying).also { if (it) abandoned += session }
        }
        // Still copying: the copy sees the mark before its commit and abandons the session itself.
        // Committed already: Android ends it now.
        if (!stillCopying) runCatching { context.packageManager.packageInstaller.abandonSession(session) }
    }

    override fun finished(session: Int) = synchronized(lock) {
        if (sessionId == session) {
            sessionId = null
            confirm = null
        }
    }
}

/**
 * Receives the installer's status. [PackageInstaller.STATUS_PENDING_USER_ACTION] carries Android's
 * confirmation screen, which the app has to start; everything else is the final outcome.
 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = context.container
        val installer = container.updateInstaller
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (confirm == null) return installer.onInstallResult(session, InstallOutcome.FAILED)
            // Kept until the final result: if Android blocks it now (app in the background), the
            // app shows it again when it comes to the front.
            container.installGateway.keepConfirm(session, confirm)
            installer.onConfirmPending(session)
            return
        }
        // Only the newest session's end clears the marker; a late end of an old one does not.
        if (outcomeOf(status) != InstallOutcome.SUCCESS && container.installGateway.isCurrent(session)) {
            SelfUpdateMarker.clear(context)
        }
        installer.onInstallResult(session, outcomeOf(status))
    }

    companion object {
        fun outcomeOf(status: Int): InstallOutcome = when (status) {
            PackageInstaller.STATUS_SUCCESS -> InstallOutcome.SUCCESS
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallOutcome.CANCELLED
            else -> InstallOutcome.FAILED
        }
    }
}

/** A one-shot flag: "the next package replacement is our own update". Plain prefs: read in a receiver. */
object SelfUpdateMarker {
    const val PREFS = "leitstand_self_update"
    private const val KEY = "pending"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun set(c: Context) = prefs(c).edit { putBoolean(KEY, true) }

    fun clear(c: Context) = prefs(c).edit { remove(KEY) }

    fun consume(c: Context): Boolean {
        val pending = prefs(c).getBoolean(KEY, false)
        if (pending) clear(c)
        return pending
    }
}
