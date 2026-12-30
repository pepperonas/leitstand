"""Renaming and closing an iTerm2 session (`rename`, `close`)."""
import asyncio

import pytest

from leitstand_iterm import protocol
from leitstand_iterm.iterm_api import ItermBackend, TabGone
from leitstand_iterm.protocol import ProtocolError

from fake_backend import FakeBackend
from test_server import Harness, run, two_tabs


def parse(obj):
    import json
    return protocol.parse_request(json.dumps(obj))


# --- protocol -----------------------------------------------------------------

def test_rename_and_close_parse():
    assert parse({"op": "rename", "id": "S1", "name": "Build", "req": "r1"}) == \
        {"op": "rename", "id": "S1", "name": "Build", "req": "r1"}
    assert parse({"op": "close", "id": "S1", "req": "r2"}) == {"op": "close", "id": "S1", "req": "r2"}


@pytest.mark.parametrize("raw,clean", [
    ("  Build  ", "Build"),
    ("a\x1b[31mb\x07c", "a[31mbc"),           # control characters gone
    ("x​y‮z﻿", "xyz"),          # format characters (zero width, bidi) gone
    ("line\nbreak\ttab", "linebreaktab"),
    ("Ünïcødé 🚀 ok", "Ünïcødé 🚀 ok"),
    ("x" * 200, "x" * 80),
])
def test_rename_name_is_cleaned(raw, clean):
    assert parse({"op": "rename", "id": "S1", "name": raw, "req": "r"})["name"] == clean


@pytest.mark.parametrize("obj", [
    {"op": "rename", "id": "S1", "name": "x"},                 # no req
    {"op": "rename", "id": "S1", "name": "x", "req": ""},
    {"op": "rename", "name": "x", "req": "r"},                  # no id
    {"op": "rename", "id": "", "name": "x", "req": "r"},
    {"op": "rename", "id": "S1", "req": "r"},                   # no name
    {"op": "rename", "id": "S1", "name": 3, "req": "r"},
    {"op": "rename", "id": "S1", "name": "   ", "req": "r"},   # empty after cleaning
    {"op": "rename", "id": "S1", "name": "\x1b​", "req": "r"},
    {"op": "close", "id": "S1"},
    {"op": "close", "req": "r"},
    {"op": "close", "id": 5, "req": "r"},
])
def test_bad_rename_and_close(obj):
    with pytest.raises(ProtocolError) as e:
        parse(obj)
    assert e.value.code == "bad_request"
    if isinstance(obj.get("req"), str) and obj["req"]:
        assert e.value.to_message()["req"] == obj["req"]


# --- server -------------------------------------------------------------------

class Recording(FakeBackend):
    def __init__(self):
        super().__init__()
        self.fail_manage = False
        self.vanish_before_act = False

    async def rename_session(self, sid, name):
        self.calls.append(("rename", sid, name))
        if self.fail_manage:
            raise RuntimeError("rpc")
        if self.vanish_before_act:
            raise TabGone(sid)
        await super().rename_session(sid, name)

    async def close_session(self, sid):
        self.calls.append(("close", sid))
        if self.fail_manage:
            raise RuntimeError("rpc")
        if self.vanish_before_act:
            raise TabGone(sid)
        await super().close_session(sid)


def recording():
    b = Recording()
    src = two_tabs()
    b.sessions, b.window_sizes, b.window_order = src.sessions, src.window_sizes, src.window_order
    return b


def test_rename_renames_the_session_and_the_list_shows_it():
    async def t():
        b = recording()
        h = Harness(b)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        h.req(op="rename", id="S1", name="  Build\x07 ", req="r1")
        await h.until(lambda: h.ops("renamed"))
        assert h.ops("renamed")[0] == {"op": "renamed", "req": "r1", "id": "S1", "name": "Build"}
        assert ("rename", "S1", "Build") in b.calls
        await h.until(lambda: any(t["title"] == "Build" for t in h.ops("tabs")[-1]["tabs"]))
        await h.eof()
    run(t())


def test_close_closes_the_session_and_it_leaves_the_list():
    async def t():
        b = recording()
        h = Harness(b)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        h.req(op="watch", id="S2")
        await h.until(lambda: h.ops("frame"))
        h.req(op="close", id="S2", req="c1")
        await h.until(lambda: h.ops("closed"))
        assert h.ops("closed")[0] == {"op": "closed", "req": "c1", "id": "S2"}
        assert ("close", "S2") in b.calls and "S2" not in b.sessions
        await h.until(lambda: [t["id"] for t in h.ops("tabs")[-1]["tabs"]] == ["S1"])
        await h.until(lambda: h.ops("tab_gone"))
        assert h.ops("tab_gone")[0]["id"] == "S2"
        await h.eof()
    run(t())


@pytest.mark.parametrize("msg", [
    {"op": "rename", "id": "nope", "name": "x", "req": "q1"},
    {"op": "close", "id": "nope", "req": "q1"},
])
def test_an_unknown_session_is_never_touched(msg):
    async def t():
        b = recording()
        h = Harness(b)
        h.req(**msg)
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0] == {"op": "error", "code": "no_such_tab", "message": "no such tab",
                                     "id": "nope", "req": "q1"}
        assert not [c for c in b.calls if c[0] in ("rename", "close")]
        assert set(b.sessions) == {"S1", "S2"}
        await h.eof()
    run(t())


@pytest.mark.parametrize("msg", [
    {"op": "rename", "id": "S1", "name": "x", "req": "q2"},
    {"op": "close", "id": "S1", "req": "q2"},
])
def test_backend_failure_is_internal_with_req(msg):
    async def t():
        b = recording()
        b.fail_manage = True
        h = Harness(b)
        h.req(**msg)
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0] == {"op": "error", "code": "internal", "message": "RuntimeError",
                                     "id": "S1", "req": "q2"}
        await h.eof()
    run(t())


@pytest.mark.parametrize("msg", [
    {"op": "rename", "id": "S1", "name": "x", "req": "q3"},
    {"op": "close", "id": "S1", "req": "q3"},
])
def test_a_session_gone_meanwhile_is_no_such_tab_with_req(msg):
    async def t():
        b = recording()
        b.vanish_before_act = True
        h = Harness(b)
        h.req(**msg)
        await h.until(lambda: h.ops("error"))
        e = h.ops("error")[0]
        assert e["code"] == "no_such_tab" and e["req"] == "q3" and e["id"] == "S1"
        await h.eof()
    run(t())


# --- the real backend against a stand-in of the iterm2 library ----------------

class _Tab:
    def __init__(self):
        self.titles = []

    async def async_set_title(self, title):
        self.titles.append(title)


class _Session:
    def __init__(self, sid):
        self.session_id = sid
        self.names = []
        self.closes = []
        self.tab = _Tab()

    async def async_set_name(self, name):
        self.names.append(name)

    async def async_close(self, force=False):
        self.closes.append(force)


class _App:
    def __init__(self, sessions):
        self.sessions = {s.session_id: s for s in sessions}

    def get_session_by_id(self, sid):
        return self.sessions.get(sid)


def test_real_backend_sets_the_session_name():
    pytest.importorskip("iterm2")
    async def t():
        s = _Session("S1")
        b = ItermBackend(object(), _App([s]))
        await b.rename_session("S1", "Build")
        assert s.names == ["Build"]
        # The tab shows the name alone, not iTerm2's "Build (claude)".
        assert s.tab.titles == ["Build"]
    run(t())


def test_real_backend_closes_without_asking():
    pytest.importorskip("iterm2")
    async def t():
        s = _Session("S1")
        b = ItermBackend(object(), _App([s]))
        await b.close_session("S1")
        assert s.closes == [True]
    run(t())


def test_real_backend_reports_a_missing_session():
    async def t():
        b = ItermBackend(object(), _App([]))
        with pytest.raises(TabGone):
            await b.rename_session("x", "n")
        with pytest.raises(TabGone):
            await b.close_session("x")
    run(t())


def test_tab_title_is_literal():
    from leitstand_iterm.iterm_api import tab_title_literal
    assert tab_title_literal("Build") == "Build"
    # An interpolation like \(user.x) must not run; the backslash is doubled.
    assert tab_title_literal("a \\(session.name) b") == "a \\\\(session.name) b"


# --- move -------------------------------------------------------------------------

def test_move_parse():
    assert parse({"op": "move", "id": "S2", "to": "S1", "place": "before", "req": "m1"}) == \
        {"op": "move", "id": "S2", "to": "S1", "place": "before", "req": "m1"}


@pytest.mark.parametrize("obj", [
    {"op": "move", "id": "S2", "to": "S1", "place": "before"},            # no req
    {"op": "move", "id": "S2", "place": "after", "req": "m"},              # no target
    {"op": "move", "id": "S2", "to": "S1", "place": "up", "req": "m"},     # bad place
    {"op": "move", "id": "", "to": "S1", "place": "after", "req": "m"},
])
def test_bad_move(obj):
    with pytest.raises(ProtocolError):
        parse(obj)


def test_move_reorders_and_the_list_shows_it():
    async def t():
        b = recording()
        h = Harness(b)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        h.req(op="move", id="S2", to="S1", place="before", req="m1")
        await h.until(lambda: h.ops("moved"))
        assert h.ops("moved")[0] == {"op": "moved", "req": "m1", "id": "S2"}
        def order():
            tabs = h.ops("tabs")[-1]["tabs"]
            return [t["id"] for t in sorted(tabs, key=lambda t: (t["window"], t["tab"]))]
        await h.until(lambda: order() == ["S2", "S1"])
        await h.eof()
    run(t())


def test_move_of_an_unknown_tab_is_refused():
    async def t():
        b = recording()
        h = Harness(b)
        h.req(op="move", id="S9", to="S1", place="after", req="m2")
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0]["code"] == "no_such_tab"
        await h.eof()
    run(t())


class _ITab:
    def __init__(self, tid, sessions=()):
        self.tab_id = tid


class _IWindow:
    def __init__(self, tabs):
        self.tabs = tabs
        self.set = []

    async def async_set_tabs(self, tabs):
        self.set.append([t.tab_id for t in tabs])
        self.now = list(tabs)       # the library learns it with the next refresh


class _IApp:
    def __init__(self, sessions, windows):
        self.sessions = {s.session_id: s for s in sessions}
        self.windows = windows

    async def async_refresh(self):
        for w in self.windows:
            w.tabs = getattr(w, "now", w.tabs)

    def get_session_by_id(self, sid):
        return self.sessions.get(sid)

    def get_window_for_tab(self, tid):
        return next((w for w in self.windows if any(t.tab_id == tid for t in w.tabs)), None)


def test_real_backend_moves_the_tab_within_its_window():
    pytest.importorskip("iterm2")
    async def t():
        a, b_, c = _ITab("A"), _ITab("B"), _ITab("C")
        w = _IWindow([a, b_, c])
        s1, s3 = _Session("S1"), _Session("S3")
        s1.tab, s3.tab = a, c
        be = ItermBackend(object(), _IApp([s1, s3], [w]))
        await be.move_tab("S3", "S1", before=True)
        assert w.set[-1] == ["C", "A", "B"]
        await be.move_tab("S3", "S1", before=False)
        assert w.set[-1] == ["A", "C", "B"]
        await be.move_tab("S1", "S1", before=True)  # same tab: nothing
        assert len(w.set) == 2
    run(t())


def test_moves_in_quick_succession_do_not_undo_each_other():
    pytest.importorskip("iterm2")
    async def t():
        tabs = [_ITab(x) for x in "ABC"]
        w = _IWindow(tabs)
        sessions = [_Session(f"S{x.tab_id}") for x in tabs]
        for s, x in zip(sessions, tabs):
            s.tab = x
        be = ItermBackend(object(), _IApp(sessions, [w]))
        await be.move_tab("SC", "SA", before=True)
        await be.move_tab("SB", "SC", before=True)
        assert w.set[-1] == ["B", "C", "A"]
    run(t())


def test_real_backend_moves_a_tab_into_the_target_window():
    pytest.importorskip("iterm2")
    async def t():
        a, b_ = _ITab("A"), _ITab("B")
        w1, w2 = _IWindow([a]), _IWindow([b_])
        s1, s2 = _Session("S1"), _Session("S2")
        s1.tab, s2.tab = a, b_
        be = ItermBackend(object(), _IApp([s1, s2], [w1, w2]))
        await be.move_tab("S1", "S2", before=False)
        assert w2.set[-1] == ["B", "A"]
    run(t())


# --- tab colour -----------------------------------------------------------------

def test_color_parse():
    assert parse({"op": "color", "id": "S1", "color": "#EBAF5A", "req": "c1"}) == \
        {"op": "color", "id": "S1", "color": "#ebaf5a", "req": "c1"}
    assert parse({"op": "color", "id": "S1", "color": None, "req": "c2"})["color"] is None


@pytest.mark.parametrize("obj", [
    {"op": "color", "id": "S1", "color": "#ebaf5a"},                 # no req
    {"op": "color", "id": "S1", "color": "red", "req": "c"},
    {"op": "color", "id": "S1", "color": "#ebaf5", "req": "c"},
    {"op": "color", "id": "S1", "color": "#ebaf5a;x", "req": "c"},
    {"op": "color", "color": "#ebaf5a", "req": "c"},
])
def test_bad_color(obj):
    with pytest.raises(ProtocolError):
        parse(obj)


def test_color_sets_it_and_the_list_shows_it():
    async def t():
        b = recording()
        h = Harness(b)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        h.req(op="color", id="S1", color="#ebaf5a", req="c1")
        await h.until(lambda: h.ops("colored"))
        assert h.ops("colored")[0] == {"op": "colored", "req": "c1", "id": "S1", "color": "#ebaf5a"}
        await h.until(lambda: any(t["id"] == "S1" and t["color"] == "#ebaf5a" for t in h.ops("tabs")[-1]["tabs"]))
        h.req(op="color", id="S1", color=None, req="c2")
        await h.until(lambda: any(t["id"] == "S1" and t["color"] is None for t in h.ops("tabs")[-1]["tabs"]))
        await h.eof()
    run(t())


def _color(r, g, b):
    import json
    return json.dumps({"Red Component": r, "Green Component": g, "Blue Component": b, "Color Space": "P3"})


def test_the_shown_tab_color_is_read_from_the_profile():
    from leitstand_iterm.iterm_api import tab_color_from_profile
    assert tab_color_from_profile({"Use Tab Color": "1", "Tab Color": _color(1, 0.5, 0)}, dark=True) == "#ff8000"
    assert tab_color_from_profile({"Use Tab Color": "0", "Tab Color": _color(1, 0, 0)}, dark=True) is None
    assert tab_color_from_profile({}, dark=False) is None
    separate = {"Use Separate Colors for Light and Dark Mode": "1",
                "Use Tab Color": "1", "Tab Color": _color(1, 0, 0),
                "Use Tab Color (Dark)": "1", "Tab Color (Dark)": _color(0, 0, 1),
                "Use Tab Color (Light)": "0", "Tab Color (Light)": _color(0, 1, 0)}
    assert tab_color_from_profile(separate, dark=True) == "#0000ff"
    assert tab_color_from_profile(separate, dark=False) is None
    assert tab_color_from_profile({"Use Tab Color": "1", "Tab Color": "garbage"}, dark=True) is None


def test_real_backend_sets_and_clears_the_tab_color():
    pytest.importorskip("iterm2")
    async def t():
        s = _Session("S1")
        changes = []

        async def set_props(change):
            changes.append(dict(change.values))
        s.async_set_profile_properties = set_props
        b = ItermBackend(object(), _App([s]))
        await b.set_tab_color("S1", "#ff8000")
        on = changes[-1]
        for k in ("Use Tab Color", "Use Tab Color (Light)", "Use Tab Color (Dark)"):
            assert on[k] == "true"
        import json
        for k in ("Tab Color", "Tab Color (Light)", "Tab Color (Dark)"):
            c = json.loads(on[k])
            assert (c["Red Component"], round(c["Green Component"] * 255), c["Blue Component"]) == (1.0, 128, 0.0)
        await b.set_tab_color("S1", None)
        off = changes[-1]
        assert off["Use Tab Color"] == "false" and off["Use Tab Color (Dark)"] == "false"
        assert "Tab Color" not in off
    run(t())
