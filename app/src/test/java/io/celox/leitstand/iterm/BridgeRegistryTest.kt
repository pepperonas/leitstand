package io.celox.leitstand.iterm

import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.ssh.SshError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeRegistryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val host = HostEntity(id = 5, label = "mac", hostname = "mac", username = "m", keyId = 1)
    private var now = 1_000_000L
    private var fail = true
    private var opened = 0
    private val registry = BridgeRegistry({ h, _ ->
        opened++
        val failing = fail
        ItermBridge(h.id, { if (failing) throw SshError.Unreachable("mac", null) else awaitCancellation() }, scope)
    }, clock = { now })

    @After fun tearDown() { registry.closeAll(); scope.cancel() }

    private fun failed(b: ItermBridge) = runBlocking { withTimeout(5_000) { b.state.first { it is BridgeState.Unavailable } } }

    @Test fun liveBridgeIsShared() {
        fail = false
        val a = registry.ensure(host)!!
        assertSame(a, registry.ensure(host))
        assertSame(a, registry.ensure(host, force = true))
        assertEquals(1, opened)
    }

    @Test fun automaticRetriesBackOffAndForcedOnesWaitAMinimumGap() {
        failed(registry.ensure(host)!!)
        assertNull("not right after a failure", registry.ensure(host))
        now += BridgeRegistry.backoffMs(1) - 1
        assertNull(registry.ensure(host))
        now += 1
        failed(registry.ensure(host)!!)
        assertEquals(2, opened)
        // Second failure: the wait doubles.
        now += BridgeRegistry.backoffMs(1)
        assertNull(registry.ensure(host))
        now += BridgeRegistry.backoffMs(2) - BridgeRegistry.backoffMs(1)
        failed(registry.ensure(host)!!)
        assertEquals(3, opened)
        // The retry button: only the short gap.
        assertNull(registry.ensure(host, force = true))
        now += BridgeRegistry.MIN_GAP_MS
        fail = false
        assertTrue(registry.ensure(host, force = true) != null)
        assertEquals(4, opened)
    }

    @Test fun backoffIsCapped() {
        assertEquals(0, BridgeRegistry.backoffMs(0))
        assertEquals(5_000, BridgeRegistry.backoffMs(1))
        assertEquals(10_000, BridgeRegistry.backoffMs(2))
        assertEquals(BridgeRegistry.MAX_BACKOFF_MS, BridgeRegistry.backoffMs(50))
    }

    @Test fun closeAllOpensAtOnceButKeepsTheFailureCount() {
        failed(registry.ensure(host)!!)
        registry.closeAll()
        assertTrue(registry.bridges.value.isEmpty())
        // Closed by the app (background), not failed: the next ensure opens at once …
        failed(registry.ensure(host)!!)
        assertEquals(2, opened)
        // … but this is the second failure in a row, so the wait is the doubled one.
        now += BridgeRegistry.backoffMs(1)
        assertNull(registry.ensure(host))
        now += BridgeRegistry.backoffMs(2) - BridgeRegistry.backoffMs(1)
        assertTrue(registry.ensure(host) != null)
    }

    @Test fun closeAllIsDelayedAndCancelledWhenTheAppReturns() = kotlinx.coroutines.test.runTest {
        fail = false
        registry.ensure(host)!!
        val closer = BackgroundCloser(this, BackgroundCloser.DELAY_MS) { registry.closeAll() }
        closer.onStop()
        testScheduler.advanceTimeBy(BackgroundCloser.DELAY_MS - 1)
        testScheduler.runCurrent()
        assertTrue("brief screen-off keeps the bridge", registry.bridges.value.isNotEmpty())
        closer.onStart()
        testScheduler.advanceTimeBy(BackgroundCloser.DELAY_MS * 2)
        testScheduler.runCurrent()
        assertTrue(registry.bridges.value.isNotEmpty())
        closer.onStop()
        testScheduler.advanceTimeBy(BackgroundCloser.DELAY_MS + 1)
        testScheduler.runCurrent()
        assertTrue(registry.bridges.value.isEmpty())
    }

    @Test fun networkChangeClearsBackoffAndImmediatelyReopensUnreachableBridges() {
        val first = registry.ensure(host)!!
        failed(first)
        assertNull("in backoff before network change", registry.ensure(host))

        fail = false
        registry.onNetworkChanged()
        assertEquals(2, opened)
        val reopened = registry.bridge(host.id)
        assertTrue(reopened != null && reopened !== first)
    }

    @Test fun networkChangeDoesNotHammerAuthFailures() {
        val authHost = HostEntity(id = 9, label = "auth", hostname = "auth", username = "m", keyId = 1)
        var authOpens = 0
        val reg = BridgeRegistry({ h, _ ->
            authOpens++
            ItermBridge(h.id, { throw SshError.AuthFailed() }, scope)
        }, clock = { now })
        try {
            failed(reg.ensure(authHost)!!)
            assertEquals(1, authOpens)
            reg.onNetworkChanged()
            assertEquals("auth failure is not a network drop", 1, authOpens)
        } finally {
            reg.closeAll()
        }
    }

    @Test fun networkChangeTrackerIgnoresInitialOnlineCallbackButFiresOnHandoffAndOfflineRecovery() {
        var changes = 0
        val tracker = NetworkChangeTracker { changes++ }

        // Already online when registered: initial callback primes without firing.
        tracker.start(initiallyOnline = true)
        tracker.available("wifi")
        assertEquals(0, changes)
        tracker.available("wifi") // duplicate callback for same network
        assertEquals(0, changes)
        tracker.available("cell") // Wi-Fi -> 5G handoff
        assertEquals(1, changes)
        tracker.lost("cell")
        assertEquals(1, changes)
        tracker.available("cell") // came back online after complete loss
        assertEquals(2, changes)

        // Started offline (airplane mode): the very first available network fires at once.
        tracker.start(initiallyOnline = false)
        tracker.available("wifi")
        assertEquals(3, changes)
    }
}
