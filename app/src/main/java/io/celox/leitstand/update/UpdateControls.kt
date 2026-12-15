package io.celox.leitstand.update

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Where a "Check now" stands: waiting for a connection, running, or not at all. */
enum class CheckState { IDLE, WAITING, RUNNING }

/** What the settings screen does with the check. Behind an interface so the screen is testable. */
interface UpdateControls {
    val checking: Flow<CheckState>
    fun setEnabled(enabled: Boolean)
    fun checkNow()
}

/** [UpdateControls] on [UpdateScheduler] and WorkManager's view of the immediate check. */
class WorkManagerUpdateControls(context: Context) : UpdateControls {
    private val context = context.applicationContext

    override val checking: Flow<CheckState> =
        runCatching { WorkManager.getInstance(this.context) }.getOrNull()
            ?.getWorkInfosForUniqueWorkFlow(UpdateScheduler.IMMEDIATE_WORK)
            ?.map { infos ->
                when {
                    infos.any { it.state == WorkInfo.State.RUNNING } -> CheckState.RUNNING
                    infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED } -> CheckState.WAITING
                    else -> CheckState.IDLE
                }
            }
            ?.catch { emit(CheckState.IDLE) }
            ?: flowOf(CheckState.IDLE)

    override fun setEnabled(enabled: Boolean) = UpdateScheduler.setEnabled(context, enabled)

    override fun checkNow() = UpdateScheduler.checkNow(context)
}
