package io.celox.leitstand.ledger

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

/** One answer of the helper (`ledger`). [rows] carry no machine yet; [rev] is the last one's. */
data class LedgerPage(
    val machine: String,
    val store: String,
    val rows: List<DayUse>,
    val rev: Long?,
    val more: Boolean,
    val scanning: Boolean,
    val progress: Int,
)

/**
 * The counts of all computers. For one computer and one day exactly one source counts: a file without project names and the
 * computer itself would otherwise both be added up.
 */
class LedgerStore(private val db: LedgerDatabase) {
    private val dao = db.dao()
    val days: Flow<List<DayUse>> = dao.all()
    val machines: Flow<List<Machine>> = dao.machines()

    suspend fun link(hostId: Long): HostLink? = dao.link(hostId)
    suspend fun link(link: HostLink, label: String) = db.withTransaction { dao.put(link); dao.put(Machine(link.machine, label)) }
    suspend fun unlink(hostId: Long) = dao.unlink(hostId)
    /** A computer known from a file; one that is known already keeps its name. */
    suspend fun add(machine: Machine) = dao.add(machine)

    /** How many days of [rows] would say more about [machine] than what is here. */
    suspend fun news(machine: String, rows: List<DayUse>): Int {
        val days = rows.groupBy { it.day }
        val old = days.keys.chunked(500).flatMap { dao.of(machine, it) }.groupBy { it.day }
        return days.count { (day, now) -> weight(now) > weight(old[day].orEmpty()) }
    }

    /**
     * Takes in [rows] of [machine] from [source]. [whole]: the rows are all there is of their days. False, and nothing
     * is changed, if they are not and a day also has rows from somewhere else: then the caller asks for everything.
     * [news]: only days that say more than what is here, so that the same file twice, or an old one, changes nothing.
     */
    suspend fun take(machine: String, source: String, rows: List<DayUse>, whole: Boolean, news: Boolean = false): Boolean = db.withTransaction {
        val days = rows.groupBy { it.day }
        val old = days.keys.chunked(500).flatMap { dao.of(machine, it) }.groupBy { it.day }
        val foreign = old.filterValues { r -> r.any { it.source != source } }.keys
        if (!whole && foreign.isNotEmpty()) return@withTransaction false
        for ((day, now) in days) {
            // Logs get deleted, files get old: of two sources the one that knows more of the day is right.
            if (day in foreign && weight(now) < weight(old.getValue(day))) continue
            if (news && weight(now) <= weight(old[day].orEmpty())) continue
            if (whole) dao.clear(machine, day)
            dao.put(now.map { it.copy(machine = machine, source = source) })
        }
        true
    }

    private fun weight(rows: List<DayUse>) = rows.sumOf { it.input + it.cacheRead + it.cache5m + it.cache1h + it.output + it.added + it.removed }
}
