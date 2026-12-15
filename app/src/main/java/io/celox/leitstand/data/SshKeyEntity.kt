package io.celox.leitstand.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * An SSH key pair. Only the public half is readable here; the private key is stored encrypted
 * ([encryptedPrivateKey] + [iv]). Equality is implemented by hand with `contentEquals` because
 * a data class would compare the ByteArrays by reference.
 */
@Entity(tableName = "ssh_keys")
class SshKeyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** "ssh-ed25519" or "ssh-rsa". */
    val type: String,
    /** OpenSSH one-line public key. */
    val publicKey: String,
    val encryptedPrivateKey: ByteArray,
    val iv: ByteArray,
    val requiresUserAuth: Boolean,
    val createdAt: Long,
) {
    fun copy(
        id: Long = this.id,
        name: String = this.name,
        type: String = this.type,
        publicKey: String = this.publicKey,
        encryptedPrivateKey: ByteArray = this.encryptedPrivateKey,
        iv: ByteArray = this.iv,
        requiresUserAuth: Boolean = this.requiresUserAuth,
        createdAt: Long = this.createdAt,
    ) = SshKeyEntity(id, name, type, publicKey, encryptedPrivateKey, iv, requiresUserAuth, createdAt)

    override fun equals(other: Any?): Boolean =
        this === other || (other is SshKeyEntity && id == other.id && name == other.name &&
            type == other.type && publicKey == other.publicKey &&
            encryptedPrivateKey.contentEquals(other.encryptedPrivateKey) &&
            iv.contentEquals(other.iv) && requiresUserAuth == other.requiresUserAuth &&
            createdAt == other.createdAt)

    override fun hashCode(): Int {
        var h = id.hashCode()
        h = 31 * h + name.hashCode()
        h = 31 * h + type.hashCode()
        h = 31 * h + publicKey.hashCode()
        h = 31 * h + encryptedPrivateKey.contentHashCode()
        h = 31 * h + iv.contentHashCode()
        h = 31 * h + requiresUserAuth.hashCode()
        h = 31 * h + createdAt.hashCode()
        return h
    }

    /** Deliberately omits the key material so it cannot leak into logs. */
    override fun toString() = "SshKeyEntity(id=$id, name=$name, type=$type)"
}
