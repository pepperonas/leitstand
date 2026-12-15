package io.celox.leitstand.ssh

/** Outcome of checking a presented SSH host key against the trusted ones. */
sealed interface HostKeyDecision {
    /** The presented key matches the stored one. */
    data object Trusted : HostKeyDecision

    /** First contact for this host/port/key type; the user must confirm [fingerprint]. */
    data class Unknown(val keyType: String, val fingerprint: String) : HostKeyDecision

    /**
     * The host is known, but only under other key types: the server now offers a type we never
     * saw. Treated like [Mismatch] (key-type downgrade is a MITM vector); never a plain first contact.
     */
    data class OtherKeyType(val keyType: String, val fingerprint: String, val knownTypes: List<String>) : HostKeyDecision

    /** A different key is stored for this host/port/key type. The connection must be refused. */
    data class Mismatch(val keyType: String, val expected: String, val actual: String) : HostKeyDecision
}
