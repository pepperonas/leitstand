package io.celox.leitstand.session

import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.keys.FakeKeyVault
import io.celox.leitstand.keys.KeyFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundSupervisorTest {
    private val host = HostEntity(id = 7, label = "mac", hostname = "mac", username = "m", keyId = 1)
    private val key = KeyFactory(FakeKeyVault()).run { testKeyPair() }

    /**
     * The app's process scope runs on Dispatchers.Main.immediate, so the collector starts INSIDE
     * the constructor. 0.4.0 read a field declared after `init` there and crashed on every start.
     */
    @Test
    fun constructingOnAnImmediateDispatcherDoesNotCrash() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val failures = mutableListOf<Throwable>()
        val guarded = CoroutineScope(scope.coroutineContext +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> failures += e })
        val banners = mutableListOf<ServiceBanner>()
        try {
            BackgroundSupervisor(
                scope = guarded,
                sessions = SessionManager(FakeSshClient(), guarded, FakeBackendFactory(), releaseOnMain = { it.run() }),
                registryProvider = { null },
                onServiceState = { banners += it },
                onAgentWaiting = { _, _ -> },
            )
            assertEquals(emptyList<Throwable>(), failures)
            assertEquals(ServiceBanner(0, null, false), banners.last())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun openSshSessionDrivesServiceBannerAndStopsWhenClosed() = runTest {
        val client = FakeSshClient()
        val sessions = SessionManager(client, backgroundScope, FakeBackendFactory(), releaseOnMain = { it.run() })
        val banners = mutableListOf<ServiceBanner>()
        val sup = BackgroundSupervisor(
            scope = backgroundScope,
            sessions = sessions,
            registryProvider = { null },
            onServiceState = { banners += it },
            onAgentWaiting = { _, _ -> },
        )
        runCurrent()
        assertEquals(ServiceBanner(0, null, false), banners.last())

        val s1 = sessions.open(host, key) { true }
        runCurrent()
        assertEquals(ServiceBanner(1, s1.id, false), banners.last())
        assertTrue(banners.last().needed)

        val s2 = sessions.open(host, key) { true }
        runCurrent()
        assertEquals(ServiceBanner(2, null, false), banners.last())

        sessions.close(s1.id)
        runCurrent()
        assertEquals(ServiceBanner(1, s2.id, false), banners.last())

        sessions.close(s2.id)
        runCurrent()
        assertEquals(ServiceBanner(0, null, false), banners.last())
        assertFalse(banners.last().needed)
        sup.onStart()
    }

    /** Without the service Android would freeze the app before the connection is back. */
    @Test
    fun aSessionThatIsComingBackKeepsTheService() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val client = FakeSshClient()
            val sessions = SessionManager(client, scope, FakeBackendFactory(), releaseOnMain = { it.run() },
                keyOf = { testKeyPair() }, retry = RetryPlan(listOf(60_000L)))
            val banners = java.util.concurrent.CopyOnWriteArrayList<ServiceBanner>()
            BackgroundSupervisor(scope, sessions, { null }, onServiceState = { banners += it }, onAgentWaiting = { _, _ -> })
            fun waitFor(what: String, cond: () -> Boolean) {
                val end = System.currentTimeMillis() + 5_000
                while (!cond()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(5) }
            }
            val s = kotlinx.coroutines.runBlocking { sessions.open(host, testKeyPair()) { true } }
            waitFor("open") { banners.lastOrNull()?.openSshCount == 1 }
            client.lastShell.remoteFail("abort")
            waitFor("connecting") { s.state.value == TerminalSession.State.Connecting }
            Thread.sleep(100)
            assertEquals(1, banners.last().openSshCount)
            sessions.close(s.id)
            waitFor("service stops") { !banners.last().needed }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun runningAgentStaysSupervisedInBackgroundNotifiesOnWaitingAndClosesOnceDone() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val helpers = mutableListOf<FakeCommandChannel>()
        val registry = BridgeRegistry({ h, _ ->
            val ch = FakeCommandChannel().also { helpers += it }
            ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = ch) }, ioScope)
        })
        try {
            val sessions = SessionManager(FakeSshClient(), testScope.backgroundScope, FakeBackendFactory(), releaseOnMain = { it.run() })
            val banners = mutableListOf<ServiceBanner>()
            val waitingNotified = mutableListOf<Pair<Long, String>>()
            val doneNotified = mutableListOf<Pair<Long, String>>()
            val sup = BackgroundSupervisor(
                scope = testScope.backgroundScope,
                sessions = sessions,
                registryProvider = { registry },
                closeDelayMs = 30_000L,
                maxAgentWatchMs = 600_000L,
                onServiceState = { banners += it },
                onAgentWaiting = { hId, tab -> waitingNotified += hId to tab.id },
                onAgentDone = { hId, tab -> doneNotified += hId to tab.id },
            )
            sup.attachRegistry(registry)
            val bridge = registry.ensure(host)!!
            val helper = helpers.single()
            fun remote(line: String) {
                helper.remote.write((line + "\n").toByteArray(Charsets.UTF_8))
                helper.remote.flush()
            }
            remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
            // t1 was ALREADY waiting before backgrounding; t2 and t3 are running.
            remote(
                """{"op":"tabs","tabs":[
                    {"id":"t1","window":0,"tab":0,"title":"already","cwd":null,"tool":"claude","status":"waiting","cols":80,"rows":24},
                    {"id":"t2","window":0,"tab":1,"title":"worker","cwd":null,"tool":"codex","status":"running","cols":80,"rows":24},
                    {"id":"t3","window":0,"tab":2,"title":"yolo","cwd":null,"tool":"agy","status":"running","cols":80,"rows":24}
                ]}""".replace("\n", ""),
            )
            val deadline = System.currentTimeMillis() + 5_000
            while (bridge.state.value !is BridgeState.Ready && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            assertTrue(bridge.state.value is BridgeState.Ready)
            testScope.runCurrent()

            // App goes to background: running agent keeps service watching even past 30 s grace.
            sup.onStop()
            testScope.runCurrent()
            assertTrue(banners.last().watchingAgents)
            assertTrue(waitingNotified.isEmpty())
            assertTrue(doneNotified.isEmpty())

            testScope.advanceTimeBy(31_000L)
            testScope.runCurrent()
            assertTrue("bridge kept alive while t2/t3 are running", registry.bridges.value.isNotEmpty())

            // t2 transitions Running -> Waiting, t3 transitions Running -> Done: both notify once,
            // and since no agent is Running any more, the background bridge closes and service stops!
            remote(
                """{"op":"tabs","tabs":[
                    {"id":"t1","window":0,"tab":0,"title":"already","cwd":null,"tool":"claude","status":"waiting","cols":80,"rows":24},
                    {"id":"t2","window":0,"tab":1,"title":"worker","cwd":null,"tool":"codex","status":"waiting","cols":80,"rows":24},
                    {"id":"t3","window":0,"tab":2,"title":"yolo","cwd":null,"tool":"agy","status":"done","cols":80,"rows":24}
                ]}""".replace("\n", ""),
            )
            val waitDeadline = System.currentTimeMillis() + 5_000
            while ((bridge.state.value as? BridgeState.Ready)?.tabs?.none { it.status.wire == "running" } != true &&
                System.currentTimeMillis() < waitDeadline
            ) {
                Thread.sleep(10)
            }
            testScope.runCurrent()
            assertEquals(listOf(host.id to "t2"), waitingNotified)
            assertEquals(listOf(host.id to "t3"), doneNotified)
            assertTrue("no agent running any more: bridge closed", registry.bridges.value.isEmpty())
            assertFalse(banners.last().needed)
        } finally {
            registry.closeAll()
            helpers.forEach { runCatching { it.remote.close() } }
            ioScope.cancel()
        }
    }

    /** An answer from a notification needs the bridge in the background, past the grace period. */
    @Test
    fun aHoldKeepsTheBridgeOpenInTheBackgroundAndLeavingWaitingIsReported() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val helpers = mutableListOf<FakeCommandChannel>()
        val registry = BridgeRegistry({ h, _ ->
            val ch = FakeCommandChannel().also { helpers += it }
            ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = ch) }, ioScope)
        })
        try {
            val sessions = SessionManager(FakeSshClient(), testScope.backgroundScope, FakeBackendFactory(), releaseOnMain = { it.run() })
            val left = mutableListOf<String>()
            val summaries = mutableListOf<io.celox.leitstand.status.AgentSummary>()
            val sup = BackgroundSupervisor(
                scope = testScope.backgroundScope,
                sessions = sessions,
                registryProvider = { registry },
                closeDelayMs = 30_000L,
                maxAgentWatchMs = 600_000L,
                onServiceState = {},
                onAgentWaiting = { _, _ -> },
                onAgentLeftWaiting = { _, tab -> left += tab.id },
                onSummary = { summaries += it },
            )
            sup.attachRegistry(registry)
            sup.onStop()
            testScope.advanceTimeBy(31_000L)
            testScope.runCurrent()

            // A notification button: hold, then reconnect.
            val release = sup.hold()
            val bridge = registry.ensure(host, force = true)!!
            val helper = helpers.single()
            fun tabs(status: String) {
                helper.remote.write(("""{"op":"tabs","tabs":[{"id":"t1","window":0,"tab":0,"title":"q","cwd":null,"tool":"claude","status":"$status","cols":80,"rows":24}]}""" + "\n").toByteArray())
                helper.remote.flush()
            }
            helper.remote.write("{\"op\":\"hello\",\"version\":1,\"iterm\":\"3\"}\n".toByteArray())
            tabs("waiting")
            val deadline = System.currentTimeMillis() + 5_000
            while (bridge.state.value !is BridgeState.Ready && System.currentTimeMillis() < deadline) Thread.sleep(10)
            testScope.runCurrent()
            assertTrue("held: nothing runs, yet the bridge stays", registry.bridges.value.isNotEmpty())
            val waiting = summaries.last()
            assertEquals(io.celox.leitstand.status.AgentSummary.Kind.Waiting, waiting.kind)
            assertEquals(host.id to "t1", waiting.onlyWaiting)

            tabs("running") // the answer went through, the agent works again
            val d2 = System.currentTimeMillis() + 5_000
            while ((bridge.state.value as? BridgeState.Ready)?.tabs?.singleOrNull()?.status?.wire != "running" && System.currentTimeMillis() < d2) Thread.sleep(10)
            testScope.runCurrent()
            assertEquals(listOf("t1"), left)

            tabs("waiting")
            val d3 = System.currentTimeMillis() + 5_000
            while ((bridge.state.value as? BridgeState.Ready)?.tabs?.singleOrNull()?.status?.wire != "waiting" && System.currentTimeMillis() < d3) Thread.sleep(10)
            testScope.runCurrent()
            assertTrue(registry.bridges.value.isNotEmpty())
            release()
            release() // twice releases once
            testScope.runCurrent()
            assertTrue("released, nothing running: closed", registry.bridges.value.isEmpty())
            assertEquals("closed bridges are not watching", io.celox.leitstand.status.AgentSummary.Kind.Offline, summaries.last().kind)
        } finally {
            registry.closeAll()
            helpers.forEach { runCatching { it.remote.close() } }
            ioScope.cancel()
        }
    }

    /**
     * Regression for 0.19.1: when the last running agent transitions to Done after the 30 s grace
     * period, a hold taken inside [BackgroundSupervisor.onAgentDone] (to fetch `history` for the
     * notification excerpt) must prevent `closeAll()` until that fetch releases the hold.
     */
    @Test
    fun holdAcquiredInsideOnAgentDoneKeepsBridgeAliveUntilExcerptFinishes() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val helpers = mutableListOf<FakeCommandChannel>()
        val registry = BridgeRegistry({ h, _ ->
            val ch = FakeCommandChannel().also { helpers += it }
            ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = ch) }, ioScope)
        })
        try {
            val sessions = SessionManager(FakeSshClient(), testScope.backgroundScope, FakeBackendFactory(), releaseOnMain = { it.run() })
            var pendingRelease: (() -> Unit)? = null
            var bridgeOpenInDoneCallback = false
            lateinit var sup: BackgroundSupervisor
            sup = BackgroundSupervisor(
                scope = testScope.backgroundScope,
                sessions = sessions,
                registryProvider = { registry },
                closeDelayMs = 30_000L,
                maxAgentWatchMs = 600_000L,
                onServiceState = {},
                onAgentWaiting = { _, _ -> },
                onAgentDone = { hId, _ ->
                    pendingRelease = sup.hold()
                    bridgeOpenInDoneCallback = registry.bridge(hId) != null
                },
            )
            sup.attachRegistry(registry)
            val bridge = registry.ensure(host)!!
            val helper = helpers.single()
            fun remote(line: String) {
                helper.remote.write((line + "\n").toByteArray(Charsets.UTF_8))
                helper.remote.flush()
            }
            remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
            remote("""{"op":"tabs","tabs":[{"id":"t1","window":0,"tab":0,"title":"leitstand","cwd":null,"tool":"agy","status":"running","cols":80,"rows":24}]}""")
            val deadline = System.currentTimeMillis() + 5_000
            while (bridge.state.value !is BridgeState.Ready && System.currentTimeMillis() < deadline) Thread.sleep(10)
            testScope.runCurrent()

            sup.onStop()
            testScope.advanceTimeBy(31_000L)
            testScope.runCurrent()
            assertTrue(registry.bridges.value.isNotEmpty())

            // Last running agent finishes: hold taken inside onAgentDone must keep bridge open.
            remote("""{"op":"tabs","tabs":[{"id":"t1","window":0,"tab":0,"title":"leitstand","cwd":null,"tool":"agy","status":"done","cols":80,"rows":24}]}""")
            val doneDeadline = System.currentTimeMillis() + 5_000
            while ((bridge.state.value as? BridgeState.Ready)?.tabs?.singleOrNull()?.status?.wire != "done" &&
                System.currentTimeMillis() < doneDeadline
            ) Thread.sleep(10)
            testScope.runCurrent()

            assertTrue(bridgeOpenInDoneCallback)
            assertTrue("bridge must stay open while excerpt hold is active", registry.bridges.value.isNotEmpty())

            // Once excerpt reading finishes and releases the hold, the bridge closes automatically.
            pendingRelease?.invoke()
            testScope.runCurrent()
            assertTrue("bridge closes once excerpt hold is released", registry.bridges.value.isEmpty())
        } finally {
            registry.closeAll()
            helpers.forEach { runCatching { it.remote.close() } }
            ioScope.cancel()
        }
    }

    @Test
    fun closingAWaitingTabOrReconnectingAfterItMovedOnFiresOnAgentLeftWaiting() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val helpers = mutableListOf<FakeCommandChannel>()
        val registry = BridgeRegistry({ h, _ ->
            val ch = FakeCommandChannel().also { helpers += it }
            ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = ch) }, ioScope)
        })
        try {
            val sessions = SessionManager(FakeSshClient(), testScope.backgroundScope, FakeBackendFactory(), releaseOnMain = { it.run() })
            val left = mutableListOf<String>()
            val sup = BackgroundSupervisor(
                scope = testScope.backgroundScope,
                sessions = sessions,
                registryProvider = { registry },
                onServiceState = {},
                onAgentWaiting = { _, _ -> },
                onAgentLeftWaiting = { _, tab -> left += tab.id },
            )
            sup.attachRegistry(registry)
            val bridge1 = registry.ensure(host)!!
            val helper1 = helpers.last()
            fun remote(ch: FakeCommandChannel, line: String) {
                ch.remote.write((line + "\n").toByteArray(Charsets.UTF_8))
                ch.remote.flush()
            }
            remote(helper1, """{"op":"hello","version":1,"iterm":"3.7.4"}""")
            remote(
                helper1,
                """{"op":"tabs","tabs":[
                    {"id":"t1","window":0,"tab":0,"title":"one","cwd":null,"tool":"claude","status":"waiting","cols":80,"rows":24},
                    {"id":"t2","window":0,"tab":1,"title":"two","cwd":null,"tool":"codex","status":"waiting","cols":80,"rows":24}
                ]}""".replace("\n", ""),
            )
            val d1 = System.currentTimeMillis() + 5_000
            while (bridge1.state.value !is BridgeState.Ready && System.currentTimeMillis() < d1) Thread.sleep(10)
            testScope.runCurrent()

            // t1 is closed on the Mac while bridge1 is connected -> dismisses t1's waiting notification.
            remote(
                helper1,
                """{"op":"tabs","tabs":[
                    {"id":"t2","window":0,"tab":1,"title":"two","cwd":null,"tool":"codex","status":"waiting","cols":80,"rows":24}
                ]}""".replace("\n", ""),
            )
            val d2 = System.currentTimeMillis() + 5_000
            while ((bridge1.state.value as? BridgeState.Ready)?.tabs?.size != 1 && System.currentTimeMillis() < d2) Thread.sleep(10)
            testScope.runCurrent()
            assertEquals(listOf("t1"), left)

            // Bridge closes in background, then reconnects later after t2 finished on the Mac -> dismisses t2 too.
            registry.closeAll()
            testScope.runCurrent()
            val bridge2 = registry.ensure(host, force = true)!!
            val helper2 = helpers.last()
            remote(helper2, """{"op":"hello","version":1,"iterm":"3.7.4"}""")
            remote(
                helper2,
                """{"op":"tabs","tabs":[
                    {"id":"t2","window":0,"tab":1,"title":"two","cwd":null,"tool":"codex","status":"done","cols":80,"rows":24}
                ]}""".replace("\n", ""),
            )
            val d3 = System.currentTimeMillis() + 5_000
            while (bridge2.state.value !is BridgeState.Ready && System.currentTimeMillis() < d3) Thread.sleep(10)
            testScope.runCurrent()
            assertEquals(listOf("t1", "t2"), left)
        } finally {
            registry.closeAll()
            helpers.forEach { runCatching { it.remote.close() } }
            ioScope.cancel()
        }
    }
}
