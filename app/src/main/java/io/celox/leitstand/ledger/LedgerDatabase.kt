package io.celox.leitstand.ledger

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import io.celox.leitstand.StorageNames
import kotlinx.coroutines.flow.Flow

/**
 * What one tool's model used in one project on one day on one computer. [source]: who said so, the helper's own
 * count or an imported file. The suffixes `@long` and `@fast` of [model] mark requests that cost more.
 */
@Entity(tableName = "days", primaryKeys = ["machine", "day", "tool", "model", "project"])
data class DayUse(
    val machine: String,
    val day: String,
    val tool: String,
    val model: String,
    val project: String,
    val input: Long = 0,
    val cacheRead: Long = 0,
    val cache5m: Long = 0,
    val cache1h: Long = 0,
    val output: Long = 0,
    val requests: Long = 0,
    val added: Long = 0,
    val changed: Long = 0,
    val removed: Long = 0,
    val source: String = "",
)

/** A computer, known beyond the host entries that lead to it: two entries for one Mac are one computer. */
@Entity(tableName = "machines")
data class Machine(@PrimaryKey val machine: String, val label: String)

/** Where the count of the host entry [hostId] stands: [store] is the helper's book, [rev] the last change read from it. */
@Entity(tableName = "links")
data class HostLink(@PrimaryKey val hostId: Long, val machine: String, val store: String, val rev: Long)

@Dao
interface LedgerDao {
    @Query("SELECT * FROM days") fun all(): Flow<List<DayUse>>
    @Query("SELECT * FROM days WHERE machine = :machine AND day IN (:days)") suspend fun of(machine: String, days: List<String>): List<DayUse>
    @Query("DELETE FROM days WHERE machine = :machine AND day = :day") suspend fun clear(machine: String, day: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(rows: List<DayUse>)
    @Query("SELECT * FROM machines") fun machines(): Flow<List<Machine>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(machine: Machine)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(machine: Machine)
    @Query("SELECT * FROM links WHERE hostId = :hostId") suspend fun link(hostId: Long): HostLink?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(link: HostLink)
    @Query("DELETE FROM links WHERE hostId = :hostId") suspend fun unlink(hostId: Long)
}

/** Apart from the database with the keys, so that nothing here ever touches that one. */
@Database(entities = [DayUse::class, Machine::class, HostLink::class], version = 1, exportSchema = true)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun dao(): LedgerDao

    companion object {
        fun open(context: Context): LedgerDatabase = Room.databaseBuilder(context, LedgerDatabase::class.java, StorageNames.LEDGER).build()
    }
}
