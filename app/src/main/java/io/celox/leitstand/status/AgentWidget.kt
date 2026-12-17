package io.celox.leitstand.status

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import io.celox.leitstand.R
import io.celox.leitstand.container

/** Home-screen widget: how many agents wait or work, from the last state Leitstand saw. */
class AgentWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val s = context.container.agentStatus.summary.value
        ids.forEach { manager.updateAppWidget(it, views(context, s)) }
    }

    companion object {
        fun push(context: Context, s: AgentSummary) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, AgentWidget::class.java))
            if (ids.isEmpty()) return
            val v = views(context, s)
            ids.forEach { manager.updateAppWidget(it, v) }
        }

        fun views(ctx: Context, s: AgentSummary): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_agents).apply {
            val title = AgentStatusText.title(ctx, s)
            setTextViewText(R.id.widget_title, title)
            setTextViewText(R.id.widget_sub, AgentStatusText.sub(ctx, s))
            setContentDescription(R.id.widget_root, title)
            val pi = PendingIntent.getActivity(
                ctx, REQUEST, AgentStatusText.openIntent(ctx, s),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            setOnClickPendingIntent(R.id.widget_root, pi)
        }

        private const val REQUEST = 7301
    }
}
