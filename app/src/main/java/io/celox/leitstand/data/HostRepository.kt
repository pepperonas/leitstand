package io.celox.leitstand.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

class HostRepository(private val db: LeitstandDatabase) {
    private val hostDao = db.hostDao()
    private val keyDao = db.sshKeyDao()
    private val knownDao = db.knownHostDao()

    /** Ordered by sortOrder, then label (case-insensitive), then id. */
    val hosts: Flow<List<HostEntity>> = hostDao.observeAll()

    /** Ordered by name (case-insensitive). */
    val keys: Flow<List<SshKeyEntity>> = keyDao.observeAll()

    /** @throws IllegalArgumentException for a port outside 1..65535 or a blank hostname/username. */
    suspend fun save(host: HostEntity): Long {
        val h = host.copy(hostname = host.hostname.trim(), username = host.username.trim())
        require(h.port in 1..65535) { "Port must be 1..65535, was ${h.port}" }
        require(h.hostname.isNotEmpty()) { "Hostname must not be blank" }
        require(h.username.isNotEmpty()) { "Username must not be blank" }
        return db.withTransaction {
            h.keyId?.let { require(keyDao.count(it) > 0) { "unknown key $it" } }
            hostDao.upsert(h)
        }
    }

    suspend fun delete(id: Long) = hostDao.delete(id)

    suspend fun saveKey(k: SshKeyEntity): Long = keyDao.upsert(k)

    /** Check and delete in one transaction; the foreign key (RESTRICT) is the backstop. */
    suspend fun deleteKey(id: Long) {
        db.withTransaction {
            check(hostDao.countUsingKey(id) == 0) { "Key $id is still used by a host" }
            keyDao.delete(id)
        }
    }

    /** Hostname is matched lowercase and trimmed. */
    suspend fun knownHost(hostname: String, port: Int, keyType: String): KnownHostEntity? =
        knownDao.find(normalize(hostname), port, keyType)

    /** All trusted keys of a host:port, any key type (hostname normalised). */
    suspend fun knownHostsFor(hostname: String, port: Int): List<KnownHostEntity> =
        knownDao.findAll(normalize(hostname), port)

    /**
     * Stores a trusted host key (hostname normalised to lowercase/trimmed). No-op if the same
     * fingerprint is already stored.
     * @throws IllegalStateException if a DIFFERENT fingerprint exists — never silently re-trusts.
     */
    suspend fun trust(k: KnownHostEntity) {
        val n = k.copy(hostname = normalize(k.hostname))
        db.withTransaction {
            val existing = knownDao.find(n.hostname, n.port, n.keyType)
            when {
                existing == null -> knownDao.insert(n)
                existing.fingerprintSha256 == n.fingerprintSha256 -> Unit
                else -> throw IllegalStateException(
                    "Host key for ${n.hostname}:${n.port} (${n.keyType}) differs from the trusted one"
                )
            }
        }
    }

    private fun normalize(hostname: String) = hostname.trim().lowercase()
}
