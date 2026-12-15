package io.celox.leitstand.data

import androidx.room.Dao
import androidx.room.Upsert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SshKeyDao {
    @Query("SELECT * FROM ssh_keys ORDER BY name COLLATE NOCASE ASC, id ASC")
    fun observeAll(): Flow<List<SshKeyEntity>>

    @Upsert
    suspend fun upsert(key: SshKeyEntity): Long

    @Query("SELECT COUNT(*) FROM ssh_keys WHERE id = :id")
    suspend fun count(id: Long): Int

    @Query("DELETE FROM ssh_keys WHERE id = :id")
    suspend fun delete(id: Long)
}
