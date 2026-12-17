package io.celox.leitstand.iterm

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Lines taken from mac/tests (the helper's own pinned output). */
@RunWith(RobolectricTestRunner::class)
class BridgeProtocolTest {
    @Test
    fun hello() {
        assertEquals(BridgeEvent.Hello(1, "3.7.4"), BridgeProtocol.parse("""{"op":"hello","version":1,"iterm":"3.7.4"}"""))
    }

    @Test
    fun tabs() {
        val e = BridgeProtocol.parse(
            """{"op":"tabs","tabs":[{"id":"S1","window":0,"tab":0,"title":"claude","cwd":"/Users/m/proj","tool":"claude","status":"done","cols":209,"rows":45},""" +
                """{"id":"S2","window":1,"tab":0,"title":"zsh","cwd":null,"tool":"shell","status":"unknown","cols":100,"rows":30},""" +
                """{"id":"S3","window":1,"tab":1,"title":"x","cwd":"/t","tool":"agy","status":"waiting","cols":80,"rows":24},""" +
                """{"id":"S4","window":1,"tab":2,"title":"y","cwd":"/t","tool":"codex","status":"running","cols":80,"rows":24}]}"""
        ) as BridgeEvent.Tabs
        assertEquals(ItermTab("S1", 0, 0, "claude", "/Users/m/proj", Tool.Claude, Status.Done, 209, 45), e.tabs[0])
        assertEquals(ItermTab("S2", 1, 0, "zsh", null, Tool.Shell, Status.Unknown, 100, 30), e.tabs[1])
        assertEquals(Tool.Agy to Status.Waiting, e.tabs[2].tool to e.tabs[2].status)
        assertEquals(Tool.Codex to Status.Running, e.tabs[3].tool to e.tabs[3].status)
    }

    @Test
    fun frameWithAllRunAttributes() {
        val e = BridgeProtocol.parse(
            """{"op":"frame","id":"S1","cols":209,"rows":45,"cursor":[0,2],"lines":[""" +
                """[{"t":"a","fg":1,"b":true},{"t":"b","fg":"#ff0800","bg":236,"i":true,"u":true,"r":true},{"t":"c"}],[],[{"t":"Grüße ✓ 🙂 ╭─⣽"}]]}"""
        ) as BridgeEvent.FrameEvent
        val f = e.frame
        assertEquals("S1", f.id)
        assertEquals(209 to 45, f.cols to f.rows)
        assertEquals(0 to 2, f.cursorX to f.cursorY)
        assertEquals(Run("a", Color.Palette(1), null, bold = true), f.lines[0][0])
        assertEquals(Run("b", Color.Rgb(0xff0800), Color.Palette(236), italic = true, underline = true, inverse = true), f.lines[0][1])
        assertEquals(Run("c"), f.lines[0][2])
        assertEquals(emptyList<Run>(), f.lines[1])
        assertEquals("Grüße ✓ 🙂 ╭─⣽", f.lines[2][0].text)
    }

    @Test
    fun smallMessages() {
        assertEquals(BridgeEvent.Sent("S2"), BridgeProtocol.parse("""{"op":"sent","id":"S2"}"""))
        assertEquals(BridgeEvent.Resized("S2", 60, 20), BridgeProtocol.parse("""{"op":"resized","id":"S2","cols":60,"rows":20}"""))
        assertEquals(BridgeEvent.Restored, BridgeProtocol.parse("""{"op":"restored"}"""))
        assertEquals(BridgeEvent.Pong, BridgeProtocol.parse("""{"op":"pong"}"""))
        assertEquals(BridgeEvent.TabGone("S2"), BridgeProtocol.parse("""{"op":"tab_gone","id":"S2"}"""))
        assertEquals(
            BridgeEvent.History("S2", listOf(listOf(Run("old")), emptyList())),
            BridgeProtocol.parse("""{"op":"history","id":"S2","lines":[[{"t":"old"}],[]]}"""),
        )
    }

    @Test
    fun errors() {
        assertEquals(
            BridgeEvent.Error("internal", "RuntimeError", "S1"),
            BridgeProtocol.parse("""{"op":"error","code":"internal","message":"RuntimeError","id":"S1"}"""),
        )
        assertEquals(
            BridgeEvent.Error("iterm_unavailable", "connection refused", null),
            BridgeProtocol.parse("""{"op":"error","code":"iterm_unavailable","message":"connection refused"}"""),
        )
    }

    @Test
    fun unknownAndBrokenNeverThrow() {
        assertEquals(BridgeEvent.Unknown("future_op"), BridgeProtocol.parse("""{"op":"future_op","x":1}"""))
        assertEquals(BridgeEvent.Unknown(null), BridgeProtocol.parse("not json"))
        assertEquals(BridgeEvent.Unknown(null), BridgeProtocol.parse("[1,2]"))
        assertEquals(BridgeEvent.Unknown(null), BridgeProtocol.parse("""{"no":"op"}"""))
        // A known op with broken fields is Unknown too, not a crash.
        assertEquals(BridgeEvent.Unknown("frame"), BridgeProtocol.parse("""{"op":"frame","id":"S1"}"""))
        assertEquals(BridgeEvent.Unknown("tabs"), BridgeProtocol.parse("""{"op":"tabs","tabs":[{"id":"S1"}]}"""))
    }

    @Test
    fun unknownToolAndStatusDegrade() {
        val e = BridgeProtocol.parse(
            """{"op":"tabs","tabs":[{"id":"S1","window":0,"tab":0,"title":"t","cwd":null,"tool":"vim","status":"sleeping","cols":80,"rows":24}]}"""
        ) as BridgeEvent.Tabs
        assertEquals(Tool.Shell to Status.Unknown, e.tabs[0].tool to e.tabs[0].status)
    }

    @Test
    fun badColorsAreDefault() {
        val e = BridgeProtocol.parse(
            """{"op":"frame","id":"S","cols":10,"rows":2,"cursor":[0,0],"lines":[[{"t":"x","fg":"red","bg":999}]]}"""
        ) as BridgeEvent.FrameEvent
        assertEquals(Run("x"), e.frame.lines[0][0])
    }

    @Test
    fun encodeRequests() {
        fun obj(r: BridgeRequest) = BridgeProtocol.encode(r).also { assertTrue(it.endsWith("\n")); assertEquals(1, it.count { c -> c == '\n' }) }
            .let { JSONObject(it) }
        assertEquals("list", obj(BridgeRequest.List).getString("op"))
        assertEquals("restore", obj(BridgeRequest.Restore).getString("op"))
        assertEquals("ping", obj(BridgeRequest.Ping).getString("op"))
        obj(BridgeRequest.Watch("S1")).let { assertEquals("watch" to "S1", it.getString("op") to it.getString("id")) }
        obj(BridgeRequest.Unwatch("S1")).let { assertEquals("unwatch", it.getString("op")) }
        obj(BridgeRequest.Send("S1", "Grüße ✓ 🙂\n\u001b[A")).let {
            assertEquals("send", it.getString("op"))
            assertEquals("Grüße ✓ 🙂\n\u001b[A", it.getString("text"))
        }
        obj(BridgeRequest.History("S1", 500)).let { assertEquals(500, it.getInt("lines")) }
        obj(BridgeRequest.Resize("S1", 60, 20)).let { assertEquals(60 to 20, it.getInt("cols") to it.getInt("rows")) }
    }

    @Test
    fun helloNamesTheBackendAndOlderHelpersMeanITerm2() {
        val tmux = BridgeProtocol.parse("""{"op":"hello","version":1,"backend":"tmux","iterm":"","tmux":"tmux 3.4","caps":[]}""") as BridgeEvent.Hello
        assertEquals(Backend.Tmux, tmux.backend)
        assertEquals(Backend.Iterm2, (BridgeProtocol.parse("""{"op":"hello","version":1,"iterm":"3.7"}""") as BridgeEvent.Hello).backend)
        assertEquals(Backend.Iterm2, (BridgeProtocol.parse("""{"op":"hello","version":1,"iterm":"3.7","backend":"wezterm"}""") as BridgeEvent.Hello).backend)
    }

    @Test
    fun helloCaps() {
        assertEquals(
            BridgeEvent.Hello(1, "3.7.4", setOf("dirs", "launch")),
            BridgeProtocol.parse("""{"op":"hello","version":1,"iterm":"3.7.4","caps":["dirs","launch","future"]}""").let {
                (it as BridgeEvent.Hello).copy(caps = it.caps - "future")
            },
        )
        // An older helper sends no caps; junk in caps is ignored.
        assertEquals(emptySet<String>(), (BridgeProtocol.parse("""{"op":"hello","version":1,"iterm":"x"}""") as BridgeEvent.Hello).caps)
        assertEquals(setOf("dirs"), (BridgeProtocol.parse("""{"op":"hello","version":1,"iterm":"x","caps":["dirs",3,null]}""") as BridgeEvent.Hello).caps)
        assertEquals(emptySet<String>(), (BridgeProtocol.parse("""{"op":"hello","version":1,"iterm":"x","caps":"dirs"}""") as BridgeEvent.Hello).caps)
    }

    @Test
    fun dirsLaunchedAndErrorWithReq() {
        assertEquals(
            BridgeEvent.Dirs("r1", "/Users/m", listOf(DirEntry("a b", "/Users/m/a b"), DirEntry("x", "/Users/m/x"))),
            BridgeProtocol.parse("""{"op":"dirs","req":"r1","base":"/Users/m","dirs":[{"name":"a b","path":"/Users/m/a b"},{"name":"x","path":"/Users/m/x"}]}"""),
        )
        assertEquals(
            BridgeEvent.Dirs("r1", "/Users/m", emptyList(), truncated = true),
            BridgeProtocol.parse("""{"op":"dirs","req":"r1","base":"/Users/m","dirs":[],"truncated":true}"""),
        )
        assertEquals(BridgeEvent.Launched("r2", "w0t1p0:ABC"), BridgeProtocol.parse("""{"op":"launched","req":"r2","id":"w0t1p0:ABC"}"""))
        assertEquals(
            BridgeEvent.Error("outside_home", "path is outside", null, "r3"),
            BridgeProtocol.parse("""{"op":"error","code":"outside_home","message":"path is outside","req":"r3"}"""),
        )
        assertEquals(BridgeEvent.Unknown("launched"), BridgeProtocol.parse("""{"op":"launched","req":"r2"}"""))
        assertEquals(BridgeEvent.Unknown("dirs"), BridgeProtocol.parse("""{"op":"dirs","base":"/x","dirs":[{"name":1}]}"""))
    }

    @Test
    fun encodeDirsAndLaunch() {
        val d = JSONObject(BridgeProtocol.encode(BridgeRequest.Dirs("~/claude", "r1")))
        assertEquals(listOf("dirs", "~/claude", "r1"), listOf(d.getString("op"), d.getString("base"), d.getString("req")))
        val line = BridgeProtocol.encode(BridgeRequest.Launch("/Users/m/it's", "claude --x", "r2"))
        assertEquals(1, line.count { it == '\n' })
        val l = JSONObject(line)
        assertEquals(listOf("launch", "/Users/m/it's", "claude --x", "r2"), listOf(l.getString("op"), l.getString("cwd"), l.getString("command"), l.getString("req")))
    }
}
