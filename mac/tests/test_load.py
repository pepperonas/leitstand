"""How much the helper asks of iTerm2. Behind a locked screen macOS leaves iTerm2 little processor time, and
iTerm2 turns every answer into text for its script console: too many requests and it stops answering at all."""
import asyncio
import json
import time
from types import SimpleNamespace as NS

import pytest

from leitstand_iterm import daemon, iterm_api
from leitstand_iterm.iterm_api import ItermBackend
from fake_backend import FakeBackend
from test_server import Harness, run

VARS = {"jobName": "node", "commandLine": "claude", "path": "/w"}


class _App:
    def __init__(self, tabs):
        self.connection = object()
        self.theme = "dark"
        self.terminal_windows = [NS(window_id="w1", tabs=[
            NS(sessions=[NS(session_id=s, grid_size=NS(width=80, height=24))]) for s in tabs])]

    async def async_refresh(self):
        pass

    async def async_get_variable(self, name):
        return self.theme


@pytest.fixture
def rpc(monkeypatch):
    iterm2 = pytest.importorskip("iterm2")
    seen = []

    async def variable(conn, session_id=None, sets=None, gets=None, tab_id=None, window_id=None):
        seen.append(("vars", session_id))
        if session_id == "gone":
            return NS(variable_response=NS(status=1, values=[]))
        known = {**VARS, "tab.title": f"T {session_id}"}
        return NS(variable_response=NS(status=0, values=[json.dumps(known.get(g)) for g in gets]))

    async def profile(conn, sid, keys):
        seen.append(("colour", sid))
        return NS(get_profile_property_response=NS(properties=[]))

    monkeypatch.setattr(iterm2.rpc, "async_variable", variable)
    monkeypatch.setattr(iterm2.rpc, "async_get_profile", profile)
    return seen


def test_one_request_per_session_and_colours_only_now_and_then(rpc):
    async def t():
        now = [100.0]
        b = ItermBackend(object(), _App(["S1", "S2"]), clock=lambda: now[0])
        tabs = await b.list_tabs()
        assert [(x.id, x.title, x.job_name, x.command_line, x.cwd, x.tab) for x in tabs] == [
            ("S1", "T S1", "node", "claude", "/w", 0), ("S2", "T S2", "node", "claude", "/w", 1)]
        assert sorted(rpc) == [("colour", "S1"), ("colour", "S2"), ("vars", "S1"), ("vars", "S2")]
        rpc.clear()
        now[0] += 1
        await b.list_tabs()
        assert rpc == [("vars", "S1"), ("vars", "S2")]
        rpc.clear()
        now[0] += iterm_api.COLOR_EVERY
        await b.list_tabs()
        assert ("colour", "S1") in rpc
        rpc.clear()
        b._app.theme = "light"      # the other set of colours applies at once
        await b.list_tabs()
        assert ("colour", "S1") in rpc
    run(t())


def test_a_session_that_just_closed_does_not_spoil_the_list(rpc):
    async def t():
        b = ItermBackend(object(), _App(["S1", "gone"]))
        assert [x.id for x in await b.list_tabs()] == ["S1"]
    run(t())


def test_a_colour_set_from_the_phone_shows_at_once(rpc):
    async def t():
        app = _App(["S1"])
        session = NS(session_id="S1")

        async def change(props):
            pass
        session.async_set_profile_properties = change
        app.get_session_by_id = lambda sid: session
        b = ItermBackend(object(), app)
        await b.list_tabs()
        rpc.clear()
        await b.set_tab_color("S1", "#ff0000")
        await b.list_tabs()
        assert ("colour", "S1") in rpc
    run(t())


def agent(b, sid, text):
    return b.add(sid, job="node", cmd="claude", title=sid, text=text)


RUNNING = ["✻ Working… (12s · esc to interrupt)", "> "]


def test_a_working_agent_is_looked_at_less_often_than_it_draws():
    async def t():
        b = FakeBackend()
        agent(b, "S1", RUNNING)
        h = Harness(b, poll_interval=0.01, running_gap=0.3)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        assert h.ops("tabs")[0]["tabs"][0]["status"] == "running"
        start, before = time.monotonic(), b.screen_fetches
        while time.monotonic() - start < 0.65:
            b.change("S1", RUNNING)
            await asyncio.sleep(0.01)
        assert 1 <= b.screen_fetches - before <= 3
        # its end is still noticed, although nothing is drawn any more
        b.change("S1", ["done", "> "])
        await h.until(lambda: h.ops("tabs")[-1]["tabs"][0]["status"] != "running")
        await h.eof()
    run(t())


def test_a_slow_list_is_answered_with_the_last_known_tabs_first():
    async def t():
        known = {}
        b = FakeBackend()
        b.add("S1", title="one")
        h = Harness(b, known=known)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        await h.eof()
        gate, real = asyncio.Event(), b.list_tabs

        async def slow():
            await gate.wait()
            return await real()
        b.list_tabs = slow
        b.sessions["S1"].title = "two"
        h = Harness(b, known=known, slow_after=0.05)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        assert h.ops("tabs")[0]["tabs"][0]["title"] == "one"
        gate.set()
        await h.until(lambda: h.ops("tabs")[-1]["tabs"][0]["title"] == "two")
        await h.eof()
        # nothing known yet: nothing is made up
        gate.clear()
        h = Harness(b, known={}, slow_after=0.02)
        h.req(op="list")
        await asyncio.sleep(0.1)
        assert not h.ops("tabs")
        gate.set()
        await h.until(lambda: h.ops("tabs"))
        await h.eof()
    run(t())


def test_a_slow_iterm2_is_waited_for():
    # A connection given up is built up again with AppleScript: more work for the one that cannot keep up.
    assert iterm_api.CALL_TIMEOUT >= 40
    assert iterm_api.CONNECT_TIMEOUT >= 30
    assert daemon.CONNECT_WAIT < 20     # the app gives up after 20 s


def test_the_daemon_keeps_the_last_tabs_for_the_next_client_until_iterm2_ends(tmp_path, monkeypatch):
    from test_daemon import Client, start, stop
    from leitstand_iterm import server
    import tempfile
    from pathlib import Path
    monkeypatch.setattr(server.Server.__init__, "__kwdefaults__",
                        {**server.Server.__init__.__kwdefaults__, "slow_after": 0.05})

    async def t(path):
        first = FakeBackend()
        first.add("S1", title="old")
        now = [first]

        async def connect():
            return now[0]
        d, task = await start(path, connect)
        c = await Client.open(path)
        c.req(op="list")
        await c.until("tabs")
        gate = asyncio.Event()

        def slow(b):
            real = b.list_tabs

            async def list_tabs():
                await gate.wait()
                return await real()
            b.list_tabs = list_tabs
        slow(first)
        c = await Client.open(path)
        c.req(op="list")
        assert (await c.until("tabs"))[0]["tabs"][0]["title"] == "old"
        # iTerm2 ends and another one starts: the old tabs are not shown for it
        second = FakeBackend()
        second.add("S2", title="new")
        slow(second)
        now[0] = second
        first.dead = True
        for _ in range(200):
            if d._backend is second:
                break
            await asyncio.sleep(0.01)
        c = await Client.open(path)
        c.req(op="list")
        await asyncio.sleep(0.2)
        gate.set()
        assert (await c.until("tabs"))[0]["tabs"][0]["title"] == "new"
        await stop(d, task)
    with tempfile.TemporaryDirectory(dir="/tmp") as folder:
        run(t(Path(folder) / "i.sock"))
