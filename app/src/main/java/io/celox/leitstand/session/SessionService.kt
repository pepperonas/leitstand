package io.celox.leitstand.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.celox.leitstand.MainActivity
import io.celox.leitstand.R
import io.celox.leitstand.container

/**
 * Keeps user-opened SSH shells and active background agent supervision alive (`specialUse` FGS, see
 * `docs/entscheidungen.md`). Starts only while needed and stops immediately when the last open
 * session or running agent finishes.
 */
class SessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val disconnectAll = intent?.action == ACTION_DISCONNECT_ALL
        val count = (intent?.getIntExtra(EXTRA_OPEN_COUNT, 0) ?: 0).coerceAtLeast(0)
        val singleId = intent?.getStringExtra(EXTRA_SINGLE_SESSION_ID)
        val watching = intent?.getBooleanExtra(EXTRA_WATCHING_AGENTS, false) == true
        ensureSessionChannel(this)
        val notification = buildBannerNotification(this, count, singleId, watching)
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                SESSION_NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else 0,
            )
        }.isSuccess
        val shouldStop = synchronized(stateLock) {
            starting = false
            val deferredStop = stopPending
            stopPending = false
            val stop = !started || disconnectAll || deferredStop || (count <= 0 && !watching)
            running = !stop
            stop
        }
        if (disconnectAll) {
            container.sessions.closeAll()
            container.closeBridges()
        }
        if (shouldStop) {
            stopForegroundCompat()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        synchronized(stateLock) {
            running = false
            starting = false
            stopPending = false
        }
        super.onDestroy()
    }

    private fun stopForegroundCompat() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
    }

    companion object {
        private const val SESSION_CHANNEL = "sessions"
        private const val SESSION_NOTIFICATION_ID = 0x1E175B

        const val ACTION_DISCONNECT_ALL = "io.celox.leitstand.DISCONNECT_ALL"
        private const val EXTRA_OPEN_COUNT = "open_count"
        private const val EXTRA_SINGLE_SESSION_ID = "single_session_id"
        private const val EXTRA_WATCHING_AGENTS = "watching_agents"

        private val stateLock = Any()
        private var running = false
        private var starting = false
        private var stopPending = false

        /** Starts, updates or stops [SessionService] according to [banner]. Never crashes if denied by OS. */
        fun sync(context: Context, banner: ServiceBanner) {
            val app = context.applicationContext
            if (!banner.needed) {
                val stopNow = synchronized(stateLock) {
                    when {
                        starting -> {
                            stopPending = true
                            false
                        }
                        running -> {
                            running = false
                            stopPending = false
                            true
                        }
                        else -> false
                    }
                }
                if (stopNow) {
                    runCatching { app.stopService(Intent(app, SessionService::class.java)) }
                }
                return
            }
            val intent = Intent(app, SessionService::class.java)
                .putExtra(EXTRA_OPEN_COUNT, banner.openSshCount)
                .putExtra(EXTRA_SINGLE_SESSION_ID, banner.singleSessionId)
                .putExtra(EXTRA_WATCHING_AGENTS, banner.watchingAgents)
            synchronized(stateLock) {
                stopPending = false
                if (!running) starting = true
            }
            val ok = runCatching { ContextCompat.startForegroundService(app, intent) }.isSuccess
            if (!ok) {
                synchronized(stateLock) {
                    if (!running) {
                        starting = false
                        stopPending = false
                    }
                }
            }
        }

        private fun ensureSessionChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(SESSION_CHANNEL, context.getString(R.string.session_channel_name), NotificationManager.IMPORTANCE_LOW),
            )
        }

        private fun buildBannerNotification(
            context: Context,
            openCount: Int,
            singleSessionId: String?,
            watchingAgents: Boolean,
        ): Notification {
            val title = if (openCount > 0) {
                context.resources.getQuantityString(R.plurals.session_notification_title, openCount, openCount)
            } else {
                context.getString(R.string.session_notification_watching)
            }
            val openIntent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply { if (singleSessionId != null) putExtra(MainActivity.EXTRA_SESSION_ID, singleSessionId) }
            val contentPending = PendingIntent.getActivity(
                context, SESSION_NOTIFICATION_ID, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val disconnectIntent = Intent(context, SessionService::class.java).setAction(ACTION_DISCONNECT_ALL)
            val disconnectPending = PendingIntent.getService(
                context, SESSION_NOTIFICATION_ID + 1, disconnectIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, SESSION_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_leitstand)
                .setContentTitle(title)
                .setContentText(context.getString(R.string.session_notification_body))
                .setContentIntent(contentPending)
                .setOngoing(true)
                .setSilent(true)
                .addAction(0, context.getString(R.string.session_notification_disconnect), disconnectPending)
                .build()
        }
    }
}
