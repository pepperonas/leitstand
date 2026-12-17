package io.celox.leitstand.status

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.celox.leitstand.R
import io.celox.leitstand.container

/** Quick Settings tile: the same counts as the widget; a tap opens the waiting tab or the app. */
class AgentTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        val s = applicationContext.container.agentStatus.summary.value
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = AgentStatusText.short(this, s)
        tile.contentDescription = AgentStatusText.title(this, s)
        tile.state = if (s.kind == AgentSummary.Kind.Waiting) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val open = {
            val s = applicationContext.container.agentStatus.summary.value
            val intent = AgentStatusText.openIntent(this, s)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 7302, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        if (isLocked) unlockAndRun { open() } else open()
    }

    companion object {
        /** Asks the system to call [onStartListening] again, so an open panel shows the change. */
        fun push(context: Context) {
            runCatching { requestListeningState(context, ComponentName(context, AgentTileService::class.java)) }
        }
    }
}
