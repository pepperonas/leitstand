package io.celox.leitstand.status

import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import io.celox.leitstand.MainActivity
import io.celox.leitstand.R
import java.util.Date

/** The words widget and tile share, so both say the same thing. */
object AgentStatusText {
    fun title(ctx: Context, s: AgentSummary): String = when (s.kind) {
        AgentSummary.Kind.Offline -> ctx.getString(R.string.status_offline)
        AgentSummary.Kind.Waiting -> ctx.resources.getQuantityString(R.plurals.status_waiting, s.waiting, s.waiting)
        AgentSummary.Kind.Running -> ctx.resources.getQuantityString(R.plurals.status_running, s.running, s.running)
        AgentSummary.Kind.Quiet -> ctx.getString(R.string.status_quiet)
    }

    /** Short form for the tile's second line. */
    fun short(ctx: Context, s: AgentSummary): String = when (s.kind) {
        AgentSummary.Kind.Offline -> ctx.getString(R.string.status_short_offline)
        AgentSummary.Kind.Waiting -> ctx.resources.getQuantityString(R.plurals.status_short_waiting, s.waiting, s.waiting)
        AgentSummary.Kind.Running -> ctx.resources.getQuantityString(R.plurals.status_short_running, s.running, s.running)
        AgentSummary.Kind.Quiet -> ctx.getString(R.string.status_short_quiet)
    }

    fun sub(ctx: Context, s: AgentSummary): String = when {
        s.kind == AgentSummary.Kind.Offline -> ctx.getString(R.string.status_offline_hint)
        s.kind == AgentSummary.Kind.Waiting && s.running > 0 ->
            ctx.resources.getQuantityString(R.plurals.status_also_running, s.running, s.running, time(ctx, s.at))
        else -> ctx.getString(R.string.status_as_of, time(ctx, s.at))
    }

    private fun time(ctx: Context, at: Long) = DateFormat.getTimeFormat(ctx).format(Date(at))

    /** Opens the one waiting tab, or the app. The app lock applies either way. */
    fun openIntent(ctx: Context, s: AgentSummary): Intent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        s.onlyWaiting?.let { (host, tab) ->
            i.putExtra(MainActivity.EXTRA_MIRROR_HOST_ID, host).putExtra(MainActivity.EXTRA_MIRROR_TAB_ID, tab)
        }
        return i
    }
}
