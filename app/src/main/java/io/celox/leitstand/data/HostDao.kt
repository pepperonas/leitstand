package io.celox.leitstand.data

import androidx.room.Dao
import androidx.room.Upsert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HostDao {
    @Query("SELECT * FROM hosts ORDER BY sortOrder ASC, label COLLATE NOCASE ASC, id ASC")
    fun observeAll(): Flow<List<HostEntity>>

    @Upsert
    suspend fun upsert(host: HostEntity): Long

    @Query("DELETE FROM hosts WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM hosts WHERE keyId = :keyId")
    suspend fun countUsingKey(keyId: Long): Int
}
