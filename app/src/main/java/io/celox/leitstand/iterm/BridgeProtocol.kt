package io.celox.leitstand.iterm

import org.json.JSONArray
import org.json.JSONObject

/** What the helper drives on its machine: iTerm2 on a Mac, tmux on Linux. Older helpers say nothing: iTerm2. */
enum class Backend(val wire: String) {
    Iterm2("iterm2"), Tmux("tmux");

    companion object {
        fun of(wire: String?): Backend = entries.firstOrNull { it.wire == wire } ?: Iterm2
    }
}

/** Agent / program a tab runs, as classified by the helper. Unknown values degrade to [Shell]. */
enum class Tool(val wire: String) { Claude("claude"), Codex("codex"), Agy("agy"), Shell("shell") }

/** A tab's agent state; shells are always [Unknown]. Unknown values degrade to [Unknown]. */
enum class Status(val wire: String) { Waiting("waiting"), Running("running"), Done("done"), Unknown("unknown") }

/**
 * One iTerm2 tab. [id] is the iTerm2 session id and the only stable key: [window] is an index into
 * iTerm2's window list and shifts when another window closes.
 */
data class ItermTab(
    val id: String,
    val window: Int,
    val tab: Int,
    val title: String,
    val cwd: String?,
    val tool: Tool,
    val status: Status,
    val cols: Int,
    val rows: Int,
    /** iTerm2's tab colour as 0xRRGGBB; null: no colour. */
    val color: Int? = null,
    val hint: String? = null,
    /** Fire: the helper asks this session once an hour whether everything is done. */
    val keep: Boolean = false,
) {
    /** The agent's turn is over, but a shell or agent it started still works. */
    val inBackground: Boolean get() = status == Status.Done && hint == "background"
}

sealed interface Color {
    /** 0xRRGGBB */
    data class Rgb(val rgb: Int) : Color
    /** xterm palette index 0–255 */
    data class Palette(val index: Int) : Color
}

/** A stretch of cells with one style; null colours are the terminal defaults. */
data class Run(
    val text: String,
    val fg: Color? = null,
    val bg: Color? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false,
    /** Set by [SessionRefs.mark], never sent: the path or link this text belongs to. */
    val ref: SessionRef? = null,
)

/** A screen of a watched tab. Cursor is 0-based. A wide character is one char of [Run.text] but two cells. */
data class Frame(
    val id: String,
    val cols: Int,
    val rows: Int,
    val cursorX: Int,
    val cursorY: Int,
    val lines: List<List<Run>>,
)

/** A sub-folder from `dirs`: its name and full (resolved) path on the Mac. */
data class DirEntry(val name: String, val path: String)

/** Messages from the helper (protocol v1). */
/** A next prompt for a session: [prompt] is what gets copied, [why] says what it is good for. */
data class RecapSuggestion(val title: String, val why: String, val prompt: String)

/** What a session did lately and what makes sense next, written by the AI CLI [by] on the host. */
data class Recap(
    val headline: String,
    val done: List<String>,
    val open: List<String>,
    val assessment: String,
    /** Most sensible first; one to three. */
    val suggestions: List<RecapSuggestion>,
    val by: Tool?,
    /** Only the visible screen was known, not the session's log. */
    val screenOnly: Boolean,
)

/** A tab that was open before iTerm2 ended (the computer restarted); [id] is only good for [BridgeRequest.Recall]. */
data class LostTab(
    val id: String,
    val tool: Tool,
    val title: String,
    val cwd: String,
    /** The agent goes on with its conversation; otherwise it shows its own list to choose from. */
    val exact: Boolean,
)

/** What can be opened again; [seen]: when the tabs were last there (epoch seconds). */
data class LostTabs(val tabs: List<LostTab> = emptyList(), val seen: Long = 0)

sealed interface BridgeEvent {
    /** What was open before iTerm2 ended; sent when it changes. */
    data class Lost(val lost: LostTabs) : BridgeEvent
    /** Reply to [BridgeRequest.Recall]. */
    data class Recalled(val req: String, val opened: Int, val failed: Int) : BridgeEvent
    /** Reply to [BridgeRequest.Forget]. */
    data class Forgotten(val req: String) : BridgeEvent
    /** [caps]: requests added after the first v1 helper (`dirs`, `launch`); empty for older helpers. */
    data class Hello(
        val version: Int,
        val iterm: String,
        val caps: Set<String> = emptySet(),
        val backend: Backend = Backend.Iterm2,
        /** The helper's own version (since helper 0.6.0 … 0.8.0 sends it); null from older ones. */
        val helper: String? = null,
    ) : BridgeEvent
    data class Tabs(val tabs: List<ItermTab>) : BridgeEvent
    data class FrameEvent(val frame: Frame) : BridgeEvent
    data class Sent(val id: String) : BridgeEvent
    data class History(val id: String, val lines: List<List<Run>>) : BridgeEvent
    data class Resized(val id: String, val cols: Int, val rows: Int) : BridgeEvent
    data object Restored : BridgeEvent
    data object Pong : BridgeEvent
    data class TabGone(val id: String) : BridgeEvent
    /** Reply to [BridgeRequest.Dirs]; [base] is the resolved folder; [truncated]: more than the helper's limit. */
    data class Dirs(val req: String?, val base: String, val dirs: List<DirEntry>, val truncated: Boolean = false) : BridgeEvent
    /** Reply to [BridgeRequest.Launch]: [id] is the new tab's session id. */
    data class Launched(val req: String, val id: String) : BridgeEvent
    /** Reply to [BridgeRequest.Mkdir]: [path] is the resolved path of the created folder. */
    data class Mkdir(val req: String, val path: String) : BridgeEvent
    /** Reply to [BridgeRequest.Rename]: the session [id] now carries [name] (as cleaned by the helper). */
    data class Renamed(val req: String, val id: String, val name: String) : BridgeEvent
    /** Reply to [BridgeRequest.Close]: the session [id] was closed. */
    data class Closed(val req: String, val id: String) : BridgeEvent
    /** Reply to [BridgeRequest.Move]: the tab of session [id] was moved. */
    data class Moved(val req: String, val id: String) : BridgeEvent
    /** Reply to [BridgeRequest.SetColor]: the tab of session [id] has its colour. */
    data class Colored(val req: String, val id: String) : BridgeEvent
    /** Reply to [BridgeRequest.Keep]: Fire is [on] or off for session [id]. */
    data class Kept(val req: String, val id: String, val on: Boolean) : BridgeEvent
    /** Reply to [BridgeRequest.Image]: [path] is a copy of the picture on the computer. */
    data class Image(val req: String, val id: String, val path: String) : BridgeEvent
    /** Reply to [BridgeRequest.Recap]. */
    data class Recapped(val req: String, val id: String, val recap: Recap) : BridgeEvent
    /** Reply to [BridgeRequest.Update]: [version] is installed. */
    data class Updated(val req: String, val version: String) : BridgeEvent
    /** Reply to [BridgeRequest.Ledger]: what was used day by day. */
    data class Ledger(val req: String, val page: io.celox.leitstand.ledger.LedgerPage) : BridgeEvent
    /** Reply to [BridgeRequest.Usage]: the AI tools' limits on that machine. */
    data class Usage(val req: String, val providers: List<ProviderUsage>) : BridgeEvent
    /**
     * [code]: bad_request, no_such_tab, no_such_dir, outside_home, iterm_unavailable, internal (or a
     * future code). [req] names the `dirs`/`launch`/`mkdir`/`rename`/`close` request it answers.
     */
    data class Error(val code: String, val message: String, val id: String?, val req: String? = null) : BridgeEvent
    /** Unknown op ([op] set), or a line that is not a valid message ([op] null, or a known op with broken fields). */
    data class Unknown(val op: String?) : BridgeEvent
}

/** Requests to the helper (protocol v1). */
sealed interface BridgeRequest {
    data object List : BridgeRequest
    data class Watch(val id: String) : BridgeRequest
    data class Unwatch(val id: String) : BridgeRequest
    /** [text] is sent as if typed (control characters and escape sequences allowed). */
    data class Send(val id: String, val text: String) : BridgeRequest
    data class History(val id: String, val lines: Int) : BridgeRequest
    data class Resize(val id: String, val cols: Int, val rows: Int) : BridgeRequest
    data object Restore : BridgeRequest
    /** Sign of life while a window is resized; the helper restores sizes after 45 s of silence. */
    data object Ping : BridgeRequest
    /** Sub-folders of [base] (`~` allowed) inside the Mac user's home; needs cap `dirs`. */
    data class Dirs(val base: String, val req: String) : BridgeRequest
    /** Opens a new tab, changes into [cwd] and types [command]; needs cap `launch`. */
    data class Launch(val cwd: String, val command: String, val req: String) : BridgeRequest
    /** Creates sub-folder [name] inside [parent] (within user's home); needs cap `mkdir`. */
    data class Mkdir(val parent: String, val name: String, val req: String) : BridgeRequest
    /** Sets the name of session [id] in iTerm2; needs cap `rename`. */
    data class Rename(val id: String, val name: String, val req: String) : BridgeRequest
    /** Closes session [id] in iTerm2 without iTerm2's own confirmation; needs cap `close`. */
    data class Close(val id: String, val req: String) : BridgeRequest
    /** Moves the tab holding session [id] right before ([before]) or after the tab holding [to]. */
    data class Move(val id: String, val to: String, val before: Boolean, val req: String) : BridgeRequest
    /** Sets the tab colour of session [id] to 0xRRGGBB [color], or removes it (null). */
    data class SetColor(val id: String, val color: Int?, val req: String) : BridgeRequest
    /** Fire for session [id] [on] or off; the helper asks in [lang] (`de`, else English). Needs cap `keep`. */
    data class Keep(val id: String, val on: Boolean, val lang: String, val req: String) : BridgeRequest
    /** What the agents used, as far as it changed after [since]. Needs cap `ledger`. */
    data class Ledger(val since: Long, val req: String) : BridgeRequest
    /** The usage limits of Claude Code, Codex and Antigravity on the machine. */
    data class Usage(val req: String) : BridgeRequest
    /** Summarise session [id]; [tools] is the order in which the host's AI CLIs are tried. */
    /** The picture behind `[Image #number]` in session [id]. */
    data class Image(val id: String, val number: Int, val req: String) : BridgeRequest
    data class Recap(val id: String, val lang: String, val tools: kotlin.collections.List<Tool>, val req: String) : BridgeRequest
    /** Opens the lost tabs [ids] again, each agent in its conversation. Needs cap `recall`. */
    data class Recall(val ids: kotlin.collections.List<String>, val req: String) : BridgeRequest
    /** Stops offering the lost tabs; their conversations stay on the computer. */
    data class Forget(val req: String) : BridgeRequest
    /** Install the helper of Leitstand release [tag] (`vX.Y.Z`). */
    data class Update(val tag: String, val req: String) : BridgeRequest

    /** Whether the app is in front: the helper polls fast then, slowly otherwise. */
    data class Pace(val live: Boolean) : BridgeRequest
}

/** A tab name as the helper accepts it (the same rule as `clean_name` in mac/leitstand_iterm/protocol.py). */
/** Tab colours on the wire: "#rrggbb" or null. */
object TabColor {
    private val HEX = Regex("#[0-9a-fA-F]{6}")

    fun parse(raw: String?): Int? = raw?.takeIf { HEX.matches(it) }?.substring(1)?.toInt(16)

    fun format(rgb: Int): String = "#%06x".format(rgb and 0xFFFFFF)
}

object TabName {
    /** Code points, not UTF-16 units. */
    const val MAX = 80

    /**
     * [raw] without the symbols a program puts in front of its title: Claude Code writes „✳ “
     * (and spinning Braille dots while it works). The app shows the tool's own coloured logo
     * instead. A title that is nothing but symbols stays as it is.
     */
    fun withoutMark(raw: String): String {
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val type = Character.getType(cp).toByte()
            val mark = Character.isWhitespace(cp) || cp == 0xFE0F || type == Character.OTHER_SYMBOL ||
                type == Character.MATH_SYMBOL || type == Character.MODIFIER_SYMBOL || type == Character.SURROGATE
            if (!mark) break
            i += Character.charCount(cp)
        }
        return if (i < raw.length) raw.substring(i) else raw
    }

    /** Without control and format characters (escape sequences, zero-width and bidi marks), trimmed, at most [MAX]. */
    fun clean(raw: String): String {
        val kept = StringBuilder()
        raw.codePoints().forEach { cp ->
            when (Character.getType(cp).toByte()) {
                Character.CONTROL, Character.FORMAT, Character.SURROGATE,
                Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> Unit
                else -> kept.appendCodePoint(cp)
            }
        }
        val trimmed = kept.toString().trim()
        if (trimmed.codePointCount(0, trimmed.length) <= MAX) return trimmed
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, MAX)).trim()
    }
}

object BridgeProtocol {
    const val VERSION = 1

    /** Never throws: anything it cannot read becomes [BridgeEvent.Unknown]. */
    fun parse(line: String): BridgeEvent {
        val o = try { JSONObject(line) } catch (e: Exception) { return BridgeEvent.Unknown(null) }
        val op = o.opt("op") as? String ?: return BridgeEvent.Unknown(null)
        return try {
            when (op) {
                "hello" -> BridgeEvent.Hello(
                    o.int("version"), o.optString("iterm", ""), caps(o.opt("caps")),
                    Backend.of(o.optString("backend", "").ifEmpty { null }),
                    o.optString("helper", "").ifEmpty { null },
                )
                "tabs" -> BridgeEvent.Tabs(o.getJSONArray("tabs").objects().map(::tab))
                "frame" -> BridgeEvent.FrameEvent(frame(o))
                "sent" -> BridgeEvent.Sent(o.str("id"))
                "history" -> BridgeEvent.History(o.str("id"), lines(o.getJSONArray("lines")))
                "resized" -> BridgeEvent.Resized(o.str("id"), o.int("cols"), o.int("rows"))
                "restored" -> BridgeEvent.Restored
                "pong" -> BridgeEvent.Pong
                "tab_gone" -> BridgeEvent.TabGone(o.str("id"))
                "dirs" -> BridgeEvent.Dirs(
                    o.opt("req") as? String, o.str("base"),
                    o.getJSONArray("dirs").objects().map { DirEntry(it.str("name"), it.str("path")) },
                    o.opt("truncated") == true,
                )
                "launched" -> BridgeEvent.Launched(o.str("req"), o.str("id"))
                "mkdir" -> BridgeEvent.Mkdir(o.str("req"), o.str("path"))
                "renamed" -> BridgeEvent.Renamed(o.str("req"), o.str("id"), o.str("name"))
                "closed" -> BridgeEvent.Closed(o.str("req"), o.str("id"))
                "moved" -> BridgeEvent.Moved(o.str("req"), o.str("id"))
                "colored" -> BridgeEvent.Colored(o.str("req"), o.str("id"))
                "kept" -> BridgeEvent.Kept(o.str("req"), o.str("id"), o.getBoolean("on"))
                "image" -> BridgeEvent.Image(o.str("req"), o.str("id"), o.str("path"))
                "recap" -> BridgeEvent.Recapped(o.str("req"), o.str("id"), recap(o))
                "updated" -> BridgeEvent.Updated(o.str("req"), o.str("version"))
                "ledger" -> BridgeEvent.Ledger(o.str("req"), ledgerPage(o))
                "usage" -> BridgeEvent.Usage(o.str("req"), UsageWire.providers(o.optJSONArray("providers")))
                "lost" -> BridgeEvent.Lost(LostTabs(o.getJSONArray("items").objects().map(::lostTab), o.optLong("seen", 0)))
                "recalled" -> BridgeEvent.Recalled(o.str("req"), o.int("opened"), o.int("failed"))
                "forgotten" -> BridgeEvent.Forgotten(o.str("req"))
                "error" -> BridgeEvent.Error(o.str("code"), o.optString("message", ""), o.opt("id") as? String, o.opt("req") as? String)
                else -> BridgeEvent.Unknown(op)
            }
        } catch (e: Exception) {
            BridgeEvent.Unknown(op)
        }
    }

    /** One JSON line, `\n`-terminated. */
    fun encode(req: BridgeRequest): String {
        val o = JSONObject()
        when (req) {
            BridgeRequest.List -> o.put("op", "list")
            BridgeRequest.Restore -> o.put("op", "restore")
            BridgeRequest.Ping -> o.put("op", "ping")
            is BridgeRequest.Watch -> o.put("op", "watch").put("id", req.id)
            is BridgeRequest.Unwatch -> o.put("op", "unwatch").put("id", req.id)
            is BridgeRequest.Send -> o.put("op", "send").put("id", req.id).put("text", req.text)
            is BridgeRequest.History -> o.put("op", "history").put("id", req.id).put("lines", req.lines)
            is BridgeRequest.Resize -> o.put("op", "resize").put("id", req.id).put("cols", req.cols).put("rows", req.rows)
            is BridgeRequest.Dirs -> o.put("op", "dirs").put("base", req.base).put("req", req.req)
            is BridgeRequest.Launch -> o.put("op", "launch").put("cwd", req.cwd).put("command", req.command).put("req", req.req)
            is BridgeRequest.Mkdir -> o.put("op", "mkdir").put("parent", req.parent).put("name", req.name).put("req", req.req)
            is BridgeRequest.Rename -> o.put("op", "rename").put("id", req.id).put("name", req.name).put("req", req.req)
            is BridgeRequest.Close -> o.put("op", "close").put("id", req.id).put("req", req.req)
            is BridgeRequest.Move -> o.put("op", "move").put("id", req.id).put("to", req.to)
                .put("place", if (req.before) "before" else "after").put("req", req.req)
            is BridgeRequest.Usage -> o.put("op", "usage").put("req", req.req)
            is BridgeRequest.Update -> o.put("op", "update").put("tag", req.tag).put("req", req.req)
            is BridgeRequest.Pace -> o.put("op", "pace").put("live", req.live)
            is BridgeRequest.Keep -> o.put("op", "keep").put("id", req.id).put("on", req.on)
                .put("lang", req.lang).put("req", req.req)
            is BridgeRequest.Recall -> o.put("op", "recall").put("ids", JSONArray(req.ids)).put("req", req.req)
            is BridgeRequest.Forget -> o.put("op", "forget").put("req", req.req)
            is BridgeRequest.Ledger -> o.put("op", "ledger").put("since", req.since).put("req", req.req)
            is BridgeRequest.Image -> o.put("op", "image").put("id", req.id).put("number", req.number).put("req", req.req)
            is BridgeRequest.Recap -> o.put("op", "recap").put("id", req.id).put("lang", req.lang)
                .put("tools", JSONArray(req.tools.map { it.wire })).put("req", req.req)
            is BridgeRequest.SetColor -> o.put("op", "color").put("id", req.id)
                .put("color", req.color?.let(TabColor::format) ?: JSONObject.NULL).put("req", req.req)
        }
        // org.json escapes control characters and line separators, so the line holds no raw '\n'.
        return o.toString() + "\n"
    }

    private fun recap(o: JSONObject): Recap {
        val list = o.getJSONArray("suggestions")
        val suggestions = (0 until list.length()).map { i ->
            val s = list.getJSONObject(i)
            RecapSuggestion(s.optString("title"), s.optString("why"), s.str("prompt"))
        }
        require(suggestions.isNotEmpty())
        return Recap(o.str("headline"), texts(o.opt("done")), texts(o.opt("open")), o.optString("assessment"), suggestions,
            by = Tool.entries.firstOrNull { it.wire == o.opt("by") }, screenOnly = o.opt("source") == "screen")
    }

    private fun texts(v: Any?): List<String> =
        (v as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } } ?: emptyList()

    private fun caps(v: Any?): Set<String> =
        (v as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String }.toSet() } ?: emptySet()

    private fun tab(o: JSONObject) = ItermTab(
        id = o.str("id"),
        window = o.int("window"),
        tab = o.int("tab"),
        title = TabName.withoutMark(o.optString("title", "")),
        cwd = o.opt("cwd") as? String,
        tool = Tool.entries.firstOrNull { it.wire == o.opt("tool") } ?: Tool.Shell,
        status = Status.entries.firstOrNull { it.wire == o.opt("status") } ?: Status.Unknown,
        cols = o.int("cols"),
        rows = o.int("rows"),
        hint = o.opt("hint") as? String,
        keep = o.opt("keep") == true,
        color = TabColor.parse(o.opt("color") as? String),
    )

    private val LEDGER_DAY = Regex("20\\d\\d-\\d\\d-\\d\\d")

    /** A row: day, tool, model, project, nine numbers in the order of [io.celox.leitstand.ledger.DayUse], rev. */
    private fun ledgerPage(o: JSONObject): io.celox.leitstand.ledger.LedgerPage {
        val raw = o.getJSONArray("rows")
        var rev: Long? = null
        if (raw.length() > 5_000) throw org.json.JSONException("too many rows")
        val rows = (0 until raw.length()).mapNotNull { i ->
            val r = raw.optJSONArray(i)?.takeIf { it.length() == 14 } ?: return@mapNotNull null
            rev = r.getLong(13)
            val n = (4..12).map { r.getLong(it).coerceIn(0, 1_000_000_000_000_000) }
            if (!LEDGER_DAY.matches(r.getString(0))) return@mapNotNull null
            io.celox.leitstand.ledger.DayUse("", r.getString(0), r.getString(1).take(20), r.getString(2).take(100), r.getString(3).take(100),
                n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8])
        }
        return io.celox.leitstand.ledger.LedgerPage(o.optString("machine"), o.getString("store"), rows, rev, o.optBoolean("more"),
            o.optBoolean("scanning"), o.optInt("progress").coerceIn(0, 100))
    }

    private fun lostTab(o: JSONObject) = LostTab(
        id = o.str("id"),
        tool = Tool.entries.firstOrNull { it.wire == o.opt("tool") } ?: Tool.Shell,
        title = TabName.withoutMark(o.optString("title", "")),
        cwd = o.str("cwd"),
        exact = o.opt("exact") == true,
    )

    private fun frame(o: JSONObject): Frame {
        val cursor = o.getJSONArray("cursor")
        return Frame(
            id = o.str("id"),
            cols = o.int("cols"),
            rows = o.int("rows"),
            cursorX = cursor.getInt(0),
            cursorY = cursor.getInt(1),
            lines = lines(o.getJSONArray("lines")),
        )
    }

    private fun lines(a: JSONArray): List<List<Run>> = List(a.length()) { i -> a.getJSONArray(i).objects().map(::run) }

    private fun run(o: JSONObject) = Run(
        text = o.str("t"),
        fg = color(o.opt("fg")),
        bg = color(o.opt("bg")),
        bold = o.optBoolean("b", false),
        italic = o.optBoolean("i", false),
        underline = o.optBoolean("u", false),
        inverse = o.optBoolean("r", false),
    )

    private val HEX = Regex("#[0-9a-fA-F]{6}")

    private fun color(v: Any?): Color? = when {
        v is String && HEX.matches(v) -> Color.Rgb(v.substring(1).toInt(16))
        v is Int && v in 0..255 -> Color.Palette(v)
        v is Long && v in 0..255 -> Color.Palette(v.toInt())
        else -> null
    }

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

    /** Strict: a string, not a coerced number or null. */
    private fun JSONObject.str(name: String): String = get(name) as? String ?: throw IllegalArgumentException(name)

    /** Strict: an integral number, not a coerced string or bool. */
    private fun JSONObject.int(name: String): Int = when (val v = get(name)) {
        is Int -> v
        is Long -> if (v in Int.MIN_VALUE..Int.MAX_VALUE) v.toInt() else throw IllegalArgumentException(name)
        else -> throw IllegalArgumentException(name)
    }
}
