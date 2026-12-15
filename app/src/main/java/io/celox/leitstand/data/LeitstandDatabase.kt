package io.celox.leitstand.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import io.celox.leitstand.StorageNames

@Database(
    entities = [HostEntity::class, SshKeyEntity::class, KnownHostEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class LeitstandDatabase : RoomDatabase() {
    abstract fun hostDao(): HostDao
    abstract fun sshKeyDao(): SshKeyDao
    abstract fun knownHostDao(): KnownHostDao

    companion object {
        /** File name comes from [StorageNames] so the backup exclusion rules stay in sync. */
        fun open(context: Context): LeitstandDatabase =
            Room.databaseBuilder(context, LeitstandDatabase::class.java, StorageNames.DATABASE).build()
    }
}
