package io.celox.leitstand.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface KnownHostDao {
    @Query("SELECT * FROM known_hosts WHERE hostname = :hostname AND port = :port AND keyType = :keyType")
    suspend fun find(hostname: String, port: Int, keyType: String): KnownHostEntity?

    @Query("SELECT * FROM known_hosts WHERE hostname = :hostname AND port = :port ORDER BY keyType")
    suspend fun findAll(hostname: String, port: Int): List<KnownHostEntity>

    /** Aborts on an existing (hostname, port, keyType): a trusted key is never overwritten. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(k: KnownHostEntity)
}
