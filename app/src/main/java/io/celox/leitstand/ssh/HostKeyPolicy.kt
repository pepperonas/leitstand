package io.celox.leitstand.ssh

import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.KnownHostEntity
import io.celox.leitstand.keys.OpenSshFormat

/** What [SshjClient] needs from the trust store; [HostKeyPolicy] is the implementation. */
interface HostKeyTrust {
    suspend fun check(hostname: String, port: Int, keyType: String, keyBlob: ByteArray): HostKeyDecision
    suspend fun accept(hostname: String, port: Int, keyType: String, keyBlob: ByteArray)
    suspend fun preferredHostKeyTypes(hostname: String, port: Int): List<String>
}

/** Trust on first use. There is deliberately no API to overwrite or extend a known host's keys. */
class HostKeyPolicy(private val repo: HostRepository, private val clock: () -> Long) : HostKeyTrust {

    /** @throws IllegalArgumentException if [keyType] differs from the type inside [keyBlob]. */
    override suspend fun check(hostname: String, port: Int, keyType: String, keyBlob: ByteArray): HostKeyDecision {
        requireTypeMatches(keyType, keyBlob)
        val actual = OpenSshFormat.fingerprintSha256(keyBlob)
        val all = repo.knownHostsFor(hostname, port)
        val exact = all.firstOrNull { it.keyType == keyType }
        return when {
            exact != null ->
                if (exact.fingerprintSha256 == actual) HostKeyDecision.Trusted
                else HostKeyDecision.Mismatch(keyType, exact.fingerprintSha256, actual)
            all.isNotEmpty() -> HostKeyDecision.OtherKeyType(keyType, actual, all.map { it.keyType })
            else -> HostKeyDecision.Unknown(keyType, actual)
        }
    }

    /**
     * Stores the key after the user confirmed an [HostKeyDecision.Unknown]. Legal only when no
     * key at all is known for host:port; a no-op if this very key is already trusted.
     * In Phase 1 [HostKeyDecision.OtherKeyType] is rejected like [HostKeyDecision.Mismatch]; a
     * later "Host vergessen" feature is the only way to re-trust.
     * @throws IllegalStateException for a Mismatch or OtherKeyType situation.
     * @throws IllegalArgumentException if [keyType] differs from the type inside [keyBlob].
     */
    override suspend fun accept(hostname: String, port: Int, keyType: String, keyBlob: ByteArray) {
        when (val d = check(hostname, port, keyType, keyBlob)) {
            HostKeyDecision.Trusted -> return
            is HostKeyDecision.Unknown -> repo.trust(
                KnownHostEntity(hostname, port, keyType, d.fingerprint, clock())
            )
            is HostKeyDecision.Mismatch, is HostKeyDecision.OtherKeyType ->
                throw IllegalStateException("Refusing to trust a changed host key for $hostname:$port ($keyType)")
        }
    }

    /** Trusted key types of this host first-class: pass to sshj so it offers exactly these first. */
    override suspend fun preferredHostKeyTypes(hostname: String, port: Int): List<String> =
        repo.knownHostsFor(hostname, port).map { it.keyType }

    private fun requireTypeMatches(keyType: String, blob: ByteArray) {
        val t = OpenSshFormat.blobType(blob)
        require(t == keyType) { "Key type $keyType does not match the key blob ($t)" }
    }
}
