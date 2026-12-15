package io.celox.leitstand.ui.hosts

import io.celox.leitstand.data.HostEntity

/** The host editor's fields as typed. [validate] normalises and checks them; pure, no Android. */
data class HostForm(
    val id: Long = 0,
    val label: String = "",
    val hostname: String = "",
    val port: String = "22",
    val username: String = "",
    val keyId: Long? = null,
    val sortOrder: Int = 0,
    val tmux: Boolean = false,
) {
    enum class Error { HOSTNAME_EMPTY, HOSTNAME_INVALID, PORT_INVALID, USERNAME_EMPTY }

    class Validation(val form: HostForm, val errors: Set<Error>) {
        val ok get() = errors.isEmpty()
    }

    /**
     * Splits a pasted `user@host:port` (also `user@[v6]:port`) out of the hostname field. A bare
     * IPv6 address (several colons, no brackets) is left alone. Fields the paste does not carry
     * keep their values. Text ending in '@' is left unchanged.
     */
    fun splitHostField(): HostForm {
        var rest = hostname.trim()
        var user = username
        var p = port
        val at = rest.lastIndexOf('@')
        // „alex@“ while typing is not a paste yet: split only once a host follows the '@'.
        if (at >= 0 && at == rest.length - 1) return this
        if (at > 0) {
            user = rest.substring(0, at)
            rest = rest.substring(at + 1)
        }
        if (rest.startsWith("[")) {
            val close = rest.indexOf(']')
            if (close > 0) {
                val after = rest.substring(close + 1)
                if (after.startsWith(":") && after.length > 1) p = after.substring(1)
                rest = rest.substring(1, close)
            }
        } else if (rest.count { it == ':' } == 1) {
            val colon = rest.indexOf(':')
            val maybePort = rest.substring(colon + 1)
            if (maybePort.isNotEmpty()) p = maybePort
            rest = rest.substring(0, colon)
        }
        return copy(hostname = rest, username = user, port = p)
    }

    fun validate(): Validation {
        val f = splitHostField().let { it.copy(label = it.label.trim(), username = it.username.trim(), port = it.port.trim()) }
        val errors = buildSet {
            when {
                f.hostname.isEmpty() -> add(Error.HOSTNAME_EMPTY)
                f.hostname.any { it.isWhitespace() || it == '@' || it == '/' } -> add(Error.HOSTNAME_INVALID)
            }
            if (f.port.toIntOrNull()?.takeIf { it in 1..65535 } == null) add(Error.PORT_INVALID)
            if (f.username.isEmpty()) add(Error.USERNAME_EMPTY)
        }
        return Validation(f, errors)
    }

    /** Only after a successful [validate]. Label falls back to the hostname. */
    fun toEntity() = HostEntity(
        id = id,
        label = label.ifBlank { hostname },
        hostname = hostname,
        port = port.toInt(),
        username = username,
        keyId = keyId,
        sortOrder = sortOrder,
    )

    companion object {
        fun from(h: HostEntity, tmux: Boolean = false) =
            HostForm(h.id, h.label, h.hostname, h.port.toString(), h.username, h.keyId, h.sortOrder, tmux)
    }
}
