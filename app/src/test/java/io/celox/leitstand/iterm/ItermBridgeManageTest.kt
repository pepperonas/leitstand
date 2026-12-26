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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** `rename` / `close`: renaming and closing an iTerm2 session from the phone. */
@RunWith(RobolectricTestRunner::class)
class ItermBridgeManageTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cmd = FakeCommandChannel()
    private val conn = FakeConnection(FakeShellChannel(), command = cmd)

    @After fun tearDown() { runCatching { cmd.remote.close() }; scope.cancel() }

    private fun bridge() = ItermBridge(7L, { conn }, scope)

    private fun remote(line: String) { cmd.remote.write((line + "\n").toByteArray(Charsets.UTF_8)); cmd.remote.flush() }

    private fun requests(): List<JSONObject> =
        String(cmd.sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }

    private suspend fun awaitRequests(op: String, n: Int = 1): List<JSONObject> = withTimeout(5_000) {
        while (true) {
            val got = requests().filter { it.getString("op") == op }
            if (got.size >= n) return@withTimeout got
            delay(10)
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private suspend fun ready(b: ItermBridge, caps: String = ""","caps":["dirs","launch","mkdir","rename","close"]""") {
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"$caps}""")
        awaitRequests("list")
        remote("""{"op":"tabs","tabs":[{"id":"S1","window":0,"tab":0,"title":"claude","cwd":null,"tool":"claude","status":"done","cols":80,"rows":24}]}""")
        withTimeout(5_000) { b.state.first { it is BridgeState.Ready } }
    }

    // --- protocol ---------------------------------------------------------------

    @Test fun parsesRenamedAndClosed() {
        assertEquals(BridgeEvent.Renamed("r1", "S1", "Build"), BridgeProtocol.parse("""{"op":"renamed","req":"r1","id":"S1","name":"Build"}"""))
        assertEquals(BridgeEvent.Closed("r2", "S1"), BridgeProtocol.parse("""{"op":"closed","req":"r2","id":"S1"}"""))
        assertEquals(BridgeEvent.Unknown("renamed"), BridgeProtocol.parse("""{"op":"renamed","id":"S1"}"""))
        assertEquals(BridgeEvent.Unknown("closed"), BridgeProtocol.parse("""{"op":"closed","req":5,"id":"S1"}"""))
    }

    @Test fun encodesRenameAndClose() {
        val r = JSONObject(BridgeProtocol.encode(BridgeRequest.Rename("S1", "Build", "r1")))
        assertEquals("rename", r.getString("op"))
        assertEquals("S1", r.getString("id"))
        assertEquals("Build", r.getString("name"))
        assertEquals("r1", r.getString("req"))
        val c = JSONObject(BridgeProtocol.encode(BridgeRequest.Close("S1", "r2")))
        assertEquals(mapOf("op" to "close", "id" to "S1", "req" to "r2"), c.keys().asSequence().associateWith { c.getString(it) })
    }

    @Test fun namesAreCleanedLikeTheHelperDoes() {
        assertEquals("Build", TabName.clean("  Build  "))
        assertEquals("a[31mbc", TabName.clean("a\u001b[31mb\u0007c"))
        assertEquals("xyz", TabName.clean("x​y‮z﻿"))
        assertEquals("linebreaktab", TabName.clean("line\nbreak\ttab"))
        assertEquals("Ünïcødé 🚀 ok", TabName.clean("Ünïcødé 🚀 ok"))
        assertEquals("x".repeat(80), TabName.clean("x".repeat(200)))
        // 80 code points, a surrogate pair is never split.
        assertEquals("🚀".repeat(80), TabName.clean("🚀".repeat(90)))
        assertEquals("", TabName.clean(" \u001b​ "))
    }

    // --- bridge -----------------------------------------------------------------

    @Test fun renameSendsTheCleanedNameAndWaitsForTheReply() = runBlocking {
        val b = bridge()
        ready(b)
        val r = async { b.rename("S1", " Build\u0007 ") }
        val req = awaitRequests("rename").single()
        assertEquals("S1", req.getString("id"))
        assertEquals("Build", req.getString("name"))
        remote("""{"op":"renamed","req":"${req.getString("req")}","id":"S1","name":"Build"}""")
        assertEquals(TabManageResult.Ok, withTimeout(5_000) { r.await() })
        b.close()
    }

    @Test fun closeSendsCloseAndWaitsForTheReply() = runBlocking {
        val b = bridge()
        ready(b)
        val r = async { b.closeTab("S1") }
        val req = awaitRequests("close").single()
        assertEquals("S1", req.getString("id"))
        remote("""{"op":"closed","req":"${req.getString("req")}","id":"S1"}""")
        assertEquals(TabManageResult.Ok, withTimeout(5_000) { r.await() })
        b.close()
    }

    @Test fun anUnknownSessionFailsOnlyThatRequestAndKeepsTheWatch() = runBlocking {
        val b = bridge()
        ready(b)
        val updates = mutableListOf<WatchUpdate>()
        val w = scope.async { b.watch("S1").collect { updates += it } }
        awaitRequests("watch")
        val r = async { b.closeTab("S1") }
        val req = awaitRequests("close").single().getString("req")
        remote("""{"op":"error","code":"no_such_tab","message":"no such tab","id":"S1","req":"$req"}""")
        assertEquals(TabManageResult.Failed("no_such_tab"), withTimeout(5_000) { r.await() })
        delay(100)
        assertTrue(updates.none { it is WatchUpdate.Ended })
        w.cancel()
        b.close()
    }

    @Test fun anOldHelperIsNeverAsked() = runBlocking {
        val b = bridge()
        ready(b, caps = ""","caps":["dirs","launch"]""")
        assertEquals(TabManageResult.HelperTooOld, b.rename("S1", "x"))
        assertEquals(TabManageResult.HelperTooOld, b.closeTab("S1"))
        delay(100)
        assertTrue(requests().none { it.getString("op") in setOf("rename", "close") })
        b.close()
    }

    @Test fun anEmptyNameIsRefusedWithoutAsking() = runBlocking {
        val b = bridge()
        ready(b)
        assertEquals(TabManageResult.Failed("bad_request"), b.rename("S1", " ​ "))
        delay(100)
        assertTrue(requests().none { it.getString("op") == "rename" })
        b.close()
    }

    @Test fun noReplyTimesOut() = runBlocking {
        val b = bridge()
        ready(b)
        assertEquals(TabManageResult.Timeout, b.closeTab("S1", timeoutMs = 200))
        b.close()
    }

    // --- move -------------------------------------------------------------------

    @Test fun moveIsEncodedAndItsReplyParsed() {
        val m = JSONObject(BridgeProtocol.encode(BridgeRequest.Move("S2", "S1", before = true, req = "m1")))
        assertEquals(mapOf("op" to "move", "id" to "S2", "to" to "S1", "place" to "before", "req" to "m1"),
            m.keys().asSequence().associateWith { m.getString(it) })
        assertEquals("after", JSONObject(BridgeProtocol.encode(BridgeRequest.Move("S2", "S1", false, "m2"))).getString("place"))
        assertEquals(BridgeEvent.Moved("m1", "S2"), BridgeProtocol.parse("""{"op":"moved","req":"m1","id":"S2"}"""))
    }

    @Test fun moveWaitsForTheReply() = runBlocking {
        val b = bridge()
        ready(b, ""","caps":["rename","close","move"]""")
        val r = async { b.moveTab("S1", "S2", before = false) }
        val req = awaitRequests("move").single()
        remote("""{"op":"moved","req":"${req.getString("req")}","id":"S1"}""")
        assertEquals(TabManageResult.Ok, withTimeout(5_000) { r.await() })
        b.close()
    }

    @Test fun anOlderHelperCannotMove() = runBlocking {
        val b = bridge()
        ready(b)
        assertEquals(TabManageResult.HelperTooOld, b.moveTab("S1", "S2", before = true))
        assertTrue(requests().none { it.getString("op") == "move" })
        b.close()
    }

    /** Claude Code's „✳ “ and spinner dots are not shown; the coloured tool logo stands for it. */
    @Test fun theTitleMarkOfAProgramIsLeftOut() {
        assertEquals("leitstand", TabName.withoutMark("✳ leitstand"))
        assertEquals("fix tests", TabName.withoutMark("⠐ fix tests"))
        assertEquals("Release", TabName.withoutMark("🚀 Release"))
        assertEquals("-zsh", TabName.withoutMark("-zsh"))
        assertEquals("a ✳ b", TabName.withoutMark("a ✳ b"))
        assertEquals("✳", TabName.withoutMark("✳"))
        assertEquals("", TabName.withoutMark(""))
        val t = BridgeProtocol.parse("""{"op":"tabs","tabs":[{"id":"S1","window":0,"tab":0,"title":"✳ leitstand","cwd":null,"tool":"claude","status":"done","cols":80,"rows":24}]}""")
        assertEquals("leitstand", (t as BridgeEvent.Tabs).tabs.single().title)
    }

    // --- tab colour --------------------------------------------------------------

    @Test fun tabColourTravelsBothWays() {
        val t = BridgeProtocol.parse("""{"op":"tabs","tabs":[
            {"id":"S1","window":0,"tab":0,"title":"a","cwd":null,"tool":"claude","status":"done","cols":80,"rows":24,"color":"#ebaf5a"},
            {"id":"S2","window":0,"tab":1,"title":"b","cwd":null,"tool":"claude","status":"done","cols":80,"rows":24,"color":null},
            {"id":"S3","window":0,"tab":2,"title":"c","cwd":null,"tool":"claude","status":"done","cols":80,"rows":24,"color":"red"},
            {"id":"S4","window":0,"tab":3,"title":"d","cwd":null,"tool":"claude","status":"done","cols":80,"rows":24}]}""".replace("\n", ""))
        assertEquals(listOf(0xEBAF5A, null, null, null), (t as BridgeEvent.Tabs).tabs.map { it.color })
        val set = JSONObject(BridgeProtocol.encode(BridgeRequest.SetColor("S1", 0x0012A5, "c1")))
        assertEquals(mapOf("op" to "color", "id" to "S1", "color" to "#0012a5", "req" to "c1"), set.keys().asSequence().associateWith { set.getString(it) })
        val clear = JSONObject(BridgeProtocol.encode(BridgeRequest.SetColor("S1", null, "c2")))
        assertTrue(clear.has("color") && clear.isNull("color"))
        assertEquals(BridgeEvent.Colored("c1", "S1"), BridgeProtocol.parse("""{"op":"colored","req":"c1","id":"S1","color":"#0012a5"}"""))
    }

    @Test fun setTabColourWaitsForTheReplyAndNeedsANewHelper() = runBlocking {
        val old = bridge()
        ready(old)
        assertEquals(TabManageResult.HelperTooOld, old.setTabColor("S1", 0xE5484D))
        old.close()
    }

    @Test fun setTabColourSendsAndCompletes() = runBlocking {
        val b = bridge()
        ready(b, ""","caps":["rename","close","move","color"]""")
        val r = async { b.setTabColor("S1", 0xE5484D) }
        val req = awaitRequests("color").single()
        assertEquals("#e5484d", req.getString("color"))
        remote("""{"op":"colored","req":"${req.getString("req")}","id":"S1","color":"#e5484d"}""")
        assertEquals(TabManageResult.Ok, withTimeout(5_000) { r.await() })
        b.close()
    }

    // --- Fire --------------------------------------------------------------------

    @Test fun fireTravelsBothWaysAndNeedsANewHelper() = runBlocking {
        val t = BridgeProtocol.parse("""{"op":"tabs","tabs":[{"id":"S1","window":0,"tab":0,"title":"a","cwd":null,"tool":"claude","status":"done","cols":80,"rows":24,"keep":true},{"id":"S2","window":0,"tab":1,"title":"b","cwd":null,"tool":"claude","status":"done","cols":80,"rows":24}]}""")
        assertEquals(listOf(true, false), (t as BridgeEvent.Tabs).tabs.map { it.keep })
        val old = bridge()
        ready(old)
        assertEquals(TabManageResult.HelperTooOld, old.setKeep("S1", true))
        old.close()
    }

    @Test fun fireSendsAndCompletes() = runBlocking {
        val b = bridge()
        ready(b, ""","caps":["keep"]""")
        val r = async { b.setKeep("S1", true) }
        val req = awaitRequests("keep").single()
        assertEquals("S1", req.getString("id"))
        assertEquals(true, req.getBoolean("on"))
        assertEquals(java.util.Locale.getDefault().language, req.getString("lang"))
        remote("""{"op":"kept","req":"${req.getString("req")}","id":"S1","on":true}""")
        assertEquals(TabManageResult.Ok, withTimeout(5_000) { r.await() })
        b.close()
    }

    // --- the session's summary ---------------------------------------------------

    @Test fun aRecapTravelsBothWays() = runBlocking {
        val b = bridge()
        ready(b, ""","caps":["recap"]""")
        val r = async { b.recap("S1", listOf(Tool.Codex, Tool.Claude)) }
        val req = awaitRequests("recap").single()
        assertEquals("S1", req.getString("id"))
        assertEquals("[\"codex\",\"claude\"]", req.getJSONArray("tools").toString())
        assertEquals(java.util.Locale.getDefault().language, req.getString("lang"))
        remote("""{"op":"recap","req":"${req.getString("req")}","id":"S1","headline":"Ready","done":["a","b"],"open":[],"assessment":"Fine.","suggestions":[{"title":"T","why":"W","prompt":"line 1\nline 2"}],"by":"codex","source":"screen"}""")
        assertEquals(
            RecapResult.Ok(Recap("Ready", listOf("a", "b"), emptyList(), "Fine.",
                listOf(RecapSuggestion("T", "W", "line 1\nline 2")), Tool.Codex, screenOnly = true)),
            withTimeout(5_000) { r.await() },
        )
        val failed = async { b.recap("S1", emptyList()) }
        val second = awaitRequests("recap", 2).last()
        remote("""{"op":"error","code":"no_cli","message":"none","id":"S1","req":"${second.getString("req")}"}""")
        assertEquals(RecapResult.Failed("no_cli"), withTimeout(5_000) { failed.await() })
        b.close()
    }

    @Test fun aRecapNeedsANewHelper() = runBlocking {
        val old = bridge()
        ready(old)
        assertEquals(RecapResult.HelperTooOld, old.recap("S1", emptyList()))
        old.close()
    }

    @Test fun aPastedPictureIsAskedForByNumber() = runBlocking {
        val b = bridge()
        ready(b, ""","caps":["image"]""")
        val r = async { b.image("S1", 20) }
        val req = awaitRequests("image").single()
        assertEquals(20, req.getInt("number"))
        assertEquals("S1", req.getString("id"))
        remote("""{"op":"image","req":"${req.getString("req")}","id":"S1","path":"/Users/a/.cache/leitstand/images/x/image-20.png"}""")
        assertEquals(ImageResult.Ok("/Users/a/.cache/leitstand/images/x/image-20.png"), withTimeout(5_000) { r.await() })
        val failed = async { b.image("S1", 21) }
        val second = awaitRequests("image", 2).last()
        remote("""{"op":"error","code":"no_image","message":"","id":"S1","req":"${second.getString("req")}"}""")
        assertEquals(ImageResult.Failed("no_image"), withTimeout(5_000) { failed.await() })
    }
}
