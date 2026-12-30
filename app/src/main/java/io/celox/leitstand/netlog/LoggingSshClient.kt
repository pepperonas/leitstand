package io.celox.leitstand.netlog

import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.HostKeyDecision
import io.celox.leitstand.ssh.SshClient
import io.celox.leitstand.ssh.Target
import kotlinx.coroutines.CancellationException

/** Notes every connection of the app that does not come about; all of them go through here. */
class LoggingSshClient(private val client: SshClient, private val log: ConnectionLog) : SshClient {
    override suspend fun connect(target: Target, onHostKey: suspend (HostKeyDecision) -> Boolean): Connection {
        val start = System.nanoTime()
        fun ms() = (System.nanoTime() - start) / 1_000_000
        // Time the user spends on the host key question is no waiting for the network.
        var asked = false
        return try {
            client.connect(target) { asked = true; onHostKey(it) }.also {
                val took = ms()
                if (took > SLOW_MS && !asked) log.problem(LogKind.Slow, target.hostname, null, ms = took)
                else log.connected(target.hostname, took)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.problem(LogKind.Failed, target.hostname, LogCode.of(e), LogCode.detail(e), ms())
            throw e
        }
    }

    companion object {
        const val SLOW_MS = 8_000L
    }
}
