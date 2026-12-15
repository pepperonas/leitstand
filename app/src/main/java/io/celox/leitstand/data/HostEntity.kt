package io.celox.leitstand.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A saved SSH target. [keyId] points at the key to authenticate with; the foreign key is
 * RESTRICT so the database itself refuses to delete a key a host still uses (the repository
 * checks first to give a readable error, this is the backstop).
 */
@Entity(
    tableName = "hosts",
    foreignKeys = [ForeignKey(
        entity = SshKeyEntity::class,
        parentColumns = ["id"],
        childColumns = ["keyId"],
        onDelete = ForeignKey.RESTRICT,
    )],
    indices = [Index("keyId")],
)
data class HostEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val hostname: String,
    val port: Int = 22,
    val username: String,
    val keyId: Long?,
    val sortOrder: Int = 0,
)
