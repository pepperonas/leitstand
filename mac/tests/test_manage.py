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

class _Session:
    def __init__(self, sid):
        self.session_id = sid
        self.names = []
        self.closes = []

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
    async def t():
        s = _Session("S1")
        b = ItermBackend(object(), _App([s]))
        await b.rename_session("S1", "Build")
        assert s.names == ["Build"]
    run(t())


def test_real_backend_closes_without_asking():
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
