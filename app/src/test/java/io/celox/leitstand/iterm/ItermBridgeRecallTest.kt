package io.celox.leitstand.iterm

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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** `lost`, `recall`, `forget`: tabs from before the computer restarted. */
@RunWith(RobolectricTestRunner::class)
class ItermBridgeRecallTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cmd = FakeCommandChannel()
    private val bridge = ItermBridge(7L, { FakeConnection(FakeShellChannel(), command = cmd) }, scope)

    @After fun tearDown() { runCatching { cmd.remote.close() }; scope.cancel() }

    private fun remote(line: String) { cmd.remote.write((line + "\n").toByteArray()); cmd.remote.flush() }

    private suspend fun request(op: String): JSONObject = withTimeout(5_000) {
        var found: JSONObject? = null
        while (found == null) {
            found = String(cmd.sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }.lastOrNull { it.getString("op") == op }
            if (found == null) delay(10)
        }
        found
    }

    private suspend fun ready(caps: String) {
        remote("""{"op":"hello","version":1,"iterm":"3.7.4","caps":[$caps]}""")
        request("list")
        remote("""{"op":"tabs","tabs":[]}""")
        withTimeout(5_000) { bridge.state.first { it is BridgeState.Ready } }
    }

    @Test fun parsesTheListAndToleratesWhatItDoesNotKnow() {
        val e = BridgeProtocol.parse("""{"op":"lost","seen":5,"items":[
            {"id":"a","tool":"claude","title":"✳ fix","cwd":"/p","exact":true},{"id":"b","tool":"new","title":"x","cwd":"/q"}]}""".replace("\n", ""))
        assertEquals(BridgeEvent.Lost(LostTabs(listOf(
            LostTab("a", Tool.Claude, "fix", "/p", true), LostTab("b", Tool.Shell, "x", "/q", false)), 5)), e)
        assertEquals(BridgeEvent.Unknown("lost"), BridgeProtocol.parse("""{"op":"lost"}"""))
    }

    @Test fun restoresTheChosenOnes() = runBlocking {
        ready(""""recall"""")
        remote("""{"op":"lost","seen":5,"items":[{"id":"a","tool":"claude","title":"t","cwd":"/p","exact":true}]}""")
        assertEquals("a", withTimeout(5_000) { bridge.lost.first { it.tabs.isNotEmpty() } }.tabs.single().id)
        val answer = async { bridge.recall(listOf("a", "b")) }
        val req = request("recall")
        assertEquals("""["a","b"]""", req.getJSONArray("ids").toString())
        remote("""{"op":"recalled","req":"${req.getString("req")}","opened":1,"failed":1}""")
        assertEquals(RecallResult.Ok(1, 1), answer.await())
        remote("""{"op":"lost","seen":0,"items":[]}""")
        assertEquals(0, withTimeout(5_000) { bridge.lost.first { it.tabs.isEmpty() } }.tabs.size)
    }

    @Test fun dismissesAndReportsErrors() = runBlocking {
        ready(""""recall"""")
        val gone = async { bridge.forgetLost() }
        remote("""{"op":"forgotten","req":"${request("forget").getString("req")}"}""")
        assertEquals(TabManageResult.Ok, gone.await())
        val busy = async { bridge.recall(listOf("a")) }
        remote("""{"op":"error","code":"recall_busy","message":"","req":"${request("recall").getString("req")}"}""")
        assertEquals(RecallResult.Failed("recall_busy"), busy.await())
    }

    @Test fun anOlderHelperIsNotAsked() = runBlocking {
        ready(""""keep"""")
        assertEquals(RecallResult.Failed(ItermBridge.CODE_UNAVAILABLE), bridge.recall(listOf("a")))
    }
}
