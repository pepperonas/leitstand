package io.celox.leitstand.data

import androidx.room.Entity

/** A trusted host key, one row per (hostname, port, key type). */
@Entity(tableName = "known_hosts", primaryKeys = ["hostname", "port", "keyType"])
data class KnownHostEntity(
    val hostname: String,
    val port: Int,
    val keyType: String,
    val fingerprintSha256: String,
    val firstSeen: Long,
)
