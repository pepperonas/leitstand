package io.celox.leitstand.iterm

import io.celox.leitstand.BuildConfig
import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The helper's version against the one the app was built with, and `update`. */
@RunWith(RobolectricTestRunner::class)
class HelperVersionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cmd = FakeCommandChannel()
    private val conn = FakeConnection(FakeShellChannel(), command = cmd)

    @After fun tearDown() { runCatching { cmd.remote.close() }; scope.cancel() }

    @Test fun stateFromTheVersions() {
        assertEquals(HelperState.Outdated, helperState("0.7.0", "0.8.0", connected = true))
        assertEquals(HelperState.Current, helperState("0.8.0", "0.8.0", connected = true))
        assertEquals(HelperState.Current, helperState("0.10.0", "0.9.0", connected = true)) // numbers, not text
        assertEquals(HelperState.Current, helperState("0.9.1", "0.9.0", connected = true)) // newer: no downgrade
        assertEquals(HelperState.Outdated, helperState(null, "0.8.0", connected = true)) // too old to say
        assertEquals(HelperState.Outdated, helperState("garbage", "0.8.0", connected = true))
        assertEquals(HelperState.Unknown, helperState("0.8.0", "0.8.0", connected = false))
    }

    @Test fun theAppExpectsTheHelperOfThisRepository() {
        val root = File("..").takeIf { File(it, "mac").exists() } ?: File(".")
        val init = File(root, "mac/leitstand_iterm/__init__.py").readText()
        assertEquals(Regex("""__version__ = "([^"]+)"""").find(init)!!.groupValues[1], BuildConfig.EXPECTED_HELPER)
        assertEquals("v" + BuildConfig.VERSION_NAME, ItermBridge.releaseTag())
    }

    private fun remote(line: String) { cmd.remote.write((line + "\n").toByteArray(Charsets.UTF_8)); cmd.remote.flush() }

    private fun sent(op: String): List<JSONObject> =
        String(cmd.sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }.filter { it.getString("op") == op }

    private suspend fun ready(b: ItermBridge, caps: String, helper: String? = "0.7.0") {
        val h = helper?.let { ""","helper":"$it"""" } ?: ""
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"$h,"caps":[$caps]}""")
        remote("""{"op":"tabs","tabs":[]}""")
        withTimeout(5_000) { b.state.first { it is BridgeState.Ready } }
    }

    private suspend fun awaitUpdateRequest(): JSONObject = withTimeout(5_000) {
        while (sent("update").isEmpty()) delay(10)
        sent("update").single()
    }

    @Test fun helloCarriesTheVersion() = runBlocking {
        val b = ItermBridge(7L, { conn }, scope)
        ready(b, "\"update\"", helper = "0.8.0")
        assertEquals("0.8.0", b.helper.value)
        b.close()
    }

    @Test fun updateIsAnswered() = runBlocking {
        val b = ItermBridge(7L, { conn }, scope)
        ready(b, "\"update\"")
        val r = async { b.update("v0.9.0") }
        val req = awaitUpdateRequest()
        assertEquals("v0.9.0", req.getString("tag"))
        remote("""{"op":"updated","req":"${req.getString("req")}","version":"0.8.0"}""")
        assertEquals(UpdateResult.Done("0.8.0"), r.await())
        b.close()
    }

    @Test fun updateThatFails() = runBlocking {
        val b = ItermBridge(7L, { conn }, scope)
        ready(b, "\"update\"")
        val r = async { b.update("v0.9.0") }
        val req = awaitUpdateRequest()
        remote("""{"op":"error","code":"update_failed","message":"checksum does not match","req":"${req.getString("req")}"}""")
        assertEquals(UpdateResult.Failed("checksum does not match"), r.await())
        b.close()
    }

    /** The daemon ends right after installing: a connection that drops may well mean success. */
    @Test fun connectionDropsDuringUpdate() = runBlocking {
        val b = ItermBridge(7L, { conn }, scope)
        ready(b, "\"update\"")
        val r = async { b.update("v0.9.0") }
        awaitUpdateRequest()
        cmd.remoteExit(0) // the daemon ended after installing
        assertEquals(UpdateResult.Dropped, withTimeout(5_000) { r.await() })
        b.close()
    }

    @Test fun olderHelperCannotUpdate() = runBlocking {
        val b = ItermBridge(7L, { conn }, scope)
        ready(b, "\"usage\"", helper = null)
        assertEquals(UpdateResult.TooOld, b.update("v0.9.0"))
        assertTrue(sent("update").isEmpty())
        assertEquals(null, b.helper.value)
        b.close()
    }
}
