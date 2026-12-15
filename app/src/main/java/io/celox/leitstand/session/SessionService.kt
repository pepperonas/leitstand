package io.celox.leitstand.session

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.celox.leitstand.MainActivity
import io.celox.leitstand.R
import io.celox.leitstand.container
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.ui.iterm.toolName

/**
 * Keeps user-opened SSH shells and active background agent supervision alive (`specialUse` FGS, see
 * `docs/entscheidungen.md`). Starts only while needed and stops immediately when the last open
 * session or running agent finishes.
 */
class SessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT_ALL) {
            container.sessions.closeAll()
            container.closeBridges()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        val count = intent?.getIntExtra(EXTRA_OPEN_COUNT, 0) ?: 0
        val singleId = intent?.getStringExtra(EXTRA_SINGLE_SESSION_ID)
        val watching = intent?.getBooleanExtra(EXTRA_WATCHING_AGENTS, false) == true
        if (count <= 0 && !watching) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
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
        if (!started) stopSelf()
        return START_NOT_STICKY
    }

    private fun stopForegroundCompat() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
    }

    companion object {
        private const val SESSION_CHANNEL = "sessions"
        private const val WAIT_CHANNEL = "agent_wait"
        private const val DONE_CHANNEL = "agent_done"
        private const val SESSION_NOTIFICATION_ID = 0x1E175B
        private const val WAIT_NOTIFICATION_BASE = 0x1E1800
        private const val DONE_NOTIFICATION_BASE = 0x1E2000

        const val ACTION_DISCONNECT_ALL = "io.celox.leitstand.DISCONNECT_ALL"
        private const val EXTRA_OPEN_COUNT = "open_count"
        private const val EXTRA_SINGLE_SESSION_ID = "single_session_id"
        private const val EXTRA_WATCHING_AGENTS = "watching_agents"

        private var running = false

        /** Starts, updates or stops [SessionService] according to [banner]. Never crashes if denied by OS. */
        fun sync(context: Context, banner: ServiceBanner) {
            val app = context.applicationContext
            if (!banner.needed) {
                if (running) {
                    running = false
                    runCatching { app.stopService(Intent(app, SessionService::class.java)) }
                }
                return
            }
            val intent = Intent(app, SessionService::class.java)
                .putExtra(EXTRA_OPEN_COUNT, banner.openSshCount)
                .putExtra(EXTRA_SINGLE_SESSION_ID, banner.singleSessionId)
                .putExtra(EXTRA_WATCHING_AGENTS, banner.watchingAgents)
            val ok = runCatching { ContextCompat.startForegroundService(app, intent) }.isSuccess
            if (ok) running = true
        }

        /** Local notification when a running agent transitions to `Waiting` while the app is in background. */
        fun notifyAgentWaiting(context: Context, hostId: Long, tab: ItermTab) = notifyAgentEvent(
            context = context,
            channelId = WAIT_CHANNEL,
            channelNameRes = R.string.agent_wait_channel_name,
            titleRes = R.string.agent_wait_notification_title,
            idBase = WAIT_NOTIFICATION_BASE,
            hostId = hostId,
            tab = tab,
        )

        /** Local notification when a running agent finishes (`Running` → `Done`) while in background. */
        fun notifyAgentDone(context: Context, hostId: Long, tab: ItermTab) = notifyAgentEvent(
            context = context,
            channelId = DONE_CHANNEL,
            channelNameRes = R.string.agent_done_channel_name,
            titleRes = R.string.agent_done_notification_title,
            idBase = DONE_NOTIFICATION_BASE,
            hostId = hostId,
            tab = tab,
        )

        @SuppressLint("MissingPermission")
        private fun notifyAgentEvent(
            context: Context,
            channelId: String,
            channelNameRes: Int,
            titleRes: Int,
            idBase: Int,
            hostId: Long,
            tab: ItermTab,
        ) {
            val app = context.applicationContext
            if (!mayNotify(app)) return
            app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(channelId, app.getString(channelNameRes), NotificationManager.IMPORTANCE_DEFAULT),
            )
            val toolLabel = app.getString(toolName(tab.tool))
            val body = tab.title.ifBlank { tab.cwd ?: toolLabel }
            val openIntent = Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_MIRROR_HOST_ID, hostId)
                .putExtra(MainActivity.EXTRA_MIRROR_TAB_ID, tab.id)
            val id = idBase + ((hostId.hashCode() * 31 + tab.id.hashCode()) and 0x7FF)
            val pending = PendingIntent.getActivity(
                app, id, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val n = NotificationCompat.Builder(app, channelId)
                .setSmallIcon(R.drawable.ic_stat_leitstand)
                .setContentTitle(app.getString(titleRes, toolLabel))
                .setContentText(body)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
            runCatching { NotificationManagerCompat.from(app).notify(id, n) }
        }

        private fun mayNotify(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return false
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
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
