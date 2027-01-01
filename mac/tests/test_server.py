import asyncio
import asyncio
import json
import time

import pytest

from leitstand_iterm.iterm_api import ItermUnavailable
from leitstand_iterm import __version__, updater
from leitstand_iterm.server import Server

from fake_backend import FakeBackend


class Harness:
    def __init__(self, backend, **kw):
        self.backend = backend
        self.out: list[dict] = []
        self.reader = asyncio.StreamReader()
        kw.setdefault("poll_interval", 0.05)
        self.server = Server(backend, self._send, **kw)
        self.task = asyncio.ensure_future(self.server.run(self.reader))

    def _send(self, msg):
        # Every message must survive a JSON round trip on one line.
        json.loads(json.dumps(msg, ensure_ascii=False))
        self.out.append(msg)

    def req(self, **msg):
        self.reader.feed_data((json.dumps(msg, ensure_ascii=False) + "\n").encode())

    def raw(self, text):
        self.reader.feed_data(text.encode())

    def ops(self, op):
        return [m for m in self.out if m["op"] == op]

    async def until(self, pred, timeout=2.0):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            if pred():
                return
            await asyncio.sleep(0.01)
        raise AssertionError(f"timeout; got {self.out!r}")

    async def eof(self):
        self.reader.feed_eof()
        return await asyncio.wait_for(self.task, 2)


def run(coro):
    return asyncio.run(asyncio.wait_for(coro, 10))


def two_tabs():
    b = FakeBackend()
    b.add("S1", job="2.1.346", cmd="claude --dangerously-skip-permissions", title="claude",
          cwd="/Users/m/proj", text=["⏺ Hi", "❯ ", "  ? for shortcuts"])
    b.add("S2", window_key="w2", cols=100, rows=30)
    return b


def test_hello_first():
    async def t():
        h = Harness(two_tabs())
        await h.until(lambda: h.out)
        assert h.out[0] == {"op": "hello", "version": 1, "backend": "iterm2", "iterm": "3.7.4", "helper": __version__, "caps": ["dirs", "launch", "mkdir", "rename", "close", "move", "color", "usage", "update", "pace", "recap", "image", "ledger"]}
        assert await h.eof() == 0
    run(t())


def test_list_reports_tabs_and_only_resends_on_change():
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        tabs = h.ops("tabs")[0]["tabs"]
        assert tabs[0] == {"id": "S1", "window": 0, "tab": 0, "title": "claude",
                           "cwd": "/Users/m/proj", "tool": "claude", "status": "done",
                           "cols": 209, "rows": 45, "color": None}
        assert tabs[1]["tool"] == "shell" and tabs[1]["status"] == "unknown"
        assert tabs[1]["window"] == 1 and tabs[1]["cols"] == 100
        await asyncio.sleep(0.3)  # several polls, nothing changed
        assert len(h.ops("tabs")) == 1
        b.change("S1", ["❯ write", "✻ Roosting… (3s)", "  esc to interrupt"])
        await h.until(lambda: len(h.ops("tabs")) == 2)
        assert h.ops("tabs")[1]["tabs"][0]["status"] == "running"
        b.add("S3", window_key="w2")
        await h.until(lambda: len(h.ops("tabs")) == 3)
        assert [x["id"] for x in h.ops("tabs")[2]["tabs"]] == ["S1", "S2", "S3"]
        await h.eof()
    run(t())


def test_tab_title_and_cwd_arrive_composed():
    async def t():
        b = FakeBackend()
        b.add("S1", title="Mu\u0308nchen", cwd="/Users/m/U\u0308bung")
        h = Harness(b)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        tab = h.ops("tabs")[0]["tabs"][0]
        assert tab["title"] == "M\u00fcnchen" and tab["cwd"] == "/Users/m/\u00dcbung"
        await h.eof()
    run(t())


def test_idle_tabs_do_not_refetch_screens_on_every_poll():
    async def t():
        b = two_tabs()
        h = Harness(b, poll_interval=0.02)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        # Let the initial subscription settle once, then count fetches across ~10 idle polls.
        await asyncio.sleep(0.06)
        settled = b.screen_fetches
        await asyncio.sleep(0.22)
        assert b.screen_fetches == settled
        # As soon as S1's screen changes, the very next poll re-classifies it.
        b.change("S1", ["✻ Thinking…", "  esc to interrupt"])
        await h.until(lambda: len(h.ops("tabs")) == 2)
        assert h.ops("tabs")[1]["tabs"][0]["status"] == "running"
        await h.eof()
        assert not b.listeners.get("S1")
    run(t())


def test_no_tab_updates_before_list():
    async def t():
        b = two_tabs()
        h = Harness(b)
        await asyncio.sleep(0.2)
        b.add("S3")
        await asyncio.sleep(0.2)
        assert not h.ops("tabs")
        await h.eof()
    run(t())


def test_watch_sends_frame_at_once_and_on_change():
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="watch", id="S1")
        await h.until(lambda: h.ops("frame"))
        f = h.ops("frame")[0]
        assert f["id"] == "S1" and f["cols"] == 209 and f["rows"] == 45
        assert f["cursor"] == [0, 2]
        assert f["lines"][0] == [{"t": "⏺ Hi"}]
        b.change("S1", ["Grüße ✓"])
        await h.until(lambda: len(h.ops("frame")) == 2)
        assert h.ops("frame")[1]["lines"] == [[{"t": "Grüße ✓"}]]
        await h.eof()
    run(t())


def test_watch_unknown_tab():
    async def t():
        h = Harness(two_tabs())
        h.req(op="watch", id="nope")
        await h.until(lambda: h.ops("error"))
        e = h.ops("error")[0]
        assert e["code"] == "no_such_tab" and e["id"] == "nope"
        await h.eof()
    run(t())


def test_unwatch_stops_frames():
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="watch", id="S1")
        await h.until(lambda: h.ops("frame"))
        h.req(op="unwatch", id="S1")
        await h.until(lambda: not b.listeners.get("S1"))
        b.change("S1", ["x"])
        await asyncio.sleep(0.3)
        assert len(h.ops("frame")) == 1
        await h.eof()
    run(t())


def test_frames_are_throttled_and_last_state_wins():
    # 20 changes within 200 ms produce at most 3 frames (≤ 10/s), the last one
    # carrying the final state. The initial frame of `watch` is not counted.
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="watch", id="S1")
        await h.until(lambda: h.ops("frame"))
        await asyncio.sleep(0.15)
        before = len(h.ops("frame"))
        start = time.monotonic()
        for i in range(20):
            delay = start + i * 0.0095 - time.monotonic()
            if delay > 0:
                await asyncio.sleep(delay)
            b.change("S1", [f"step {i}"])
        assert time.monotonic() - start < 0.2
        await asyncio.sleep(0.4)
        frames = h.ops("frame")[before:]
        assert 1 <= len(frames) <= 3, len(frames)
        assert frames[-1]["lines"] == [[{"t": "step 19"}]]
        await h.eof()
    run(t())


def test_send():
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="send", id="S2", text="Grüße ✓\n")
        await h.until(lambda: h.ops("sent"))
        assert h.ops("sent")[0] == {"op": "sent", "id": "S2"}
        assert b.sessions["S2"].sent == ["Grüße ✓\n"]
        assert b.sessions["S1"].sent == []
        h.req(op="send", id="gone", text="x")
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0]["code"] == "no_such_tab"
        await h.eof()
    run(t())


def test_history():
    async def t():
        b = two_tabs()
        b.sessions["S2"].history = [f"old {i}" for i in range(10)]
        b.sessions["S2"].text = ["now"]
        h = Harness(b)
        h.req(op="history", id="S2", lines=3)
        await h.until(lambda: h.ops("history"))
        assert h.ops("history")[0] == {"op": "history", "id": "S2",
                                       "lines": [[{"t": "old 8"}], [{"t": "old 9"}], [{"t": "now"}]]}
        await h.eof()
    run(t())


def test_resize_and_restore_only_touch_that_window():
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="resize", id="S2", cols=60, rows=20)
        await h.until(lambda: h.ops("resized"))
        assert h.ops("resized")[0] == {"op": "resized", "id": "S2", "cols": 60, "rows": 20}
        assert b.window_sizes == {"w1": (209, 45), "w2": (60, 20)}
        # The original size is remembered once per window.
        h.req(op="resize", id="S2", cols=50, rows=10)
        await h.until(lambda: len(h.ops("resized")) == 2)
        h.req(op="restore")
        await h.until(lambda: h.ops("restored"))
        assert b.window_sizes == {"w1": (209, 45), "w2": (100, 30)}
        assert all(c[1] != "w1" for c in b.calls if c[0] == "set_frame")
        assert all(c[1] != "S1" for c in b.calls if c[0] == "set_grid_size")
        # Nothing left to restore.
        n = len([c for c in b.calls if c[0] == "set_frame"])
        h.req(op="restore")
        await h.until(lambda: len(h.ops("restored")) == 2)
        assert len([c for c in b.calls if c[0] == "set_frame"]) == n
        await h.eof()
    run(t())


def test_stdin_eof_restores_sizes():
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="resize", id="S2", cols=60, rows=20)
        await h.until(lambda: h.ops("resized"))
        assert await h.eof() == 0
        assert b.window_sizes["w2"] == (100, 30)
    run(t())


def test_cancel_restores_sizes():
    # SIGTERM/SIGHUP cancel the run task; sizes must still come back.
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="resize", id="S2", cols=60, rows=20)
        await h.until(lambda: h.ops("resized"))
        h.task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await h.task
        assert b.window_sizes["w2"] == (100, 30)
    run(t())


def test_tab_gone_while_watched():
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="watch", id="S2")
        await h.until(lambda: h.ops("frame"))
        b.close("S2")
        await h.until(lambda: h.ops("tab_gone"))
        assert h.ops("tab_gone") == [{"op": "tab_gone", "id": "S2"}]
        await asyncio.sleep(0.2)
        assert len(h.ops("tab_gone")) == 1
        assert not b.listeners.get("S2")
        await h.eof()
    run(t())


def test_bad_lines_do_not_stop_the_server():
    async def t():
        h = Harness(two_tabs())
        h.raw("garbage\n")
        h.raw("\n")
        h.req(op="watch")
        h.req(op="send", id="S1", text="ok")
        await h.until(lambda: h.ops("sent"))
        assert [e["code"] for e in h.ops("error")] == ["bad_request", "bad_request"]
        await h.eof()
    run(t())


def test_iterm_going_away_ends_with_exit_3():
    async def t():
        b = two_tabs()

        async def broken():
            raise ItermUnavailable("connection closed")
        h = Harness(b)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        b.list_tabs = broken
        code = await asyncio.wait_for(h.task, 2)
        assert code == 3
        assert h.ops("error")[-1]["code"] == "iterm_unavailable"
    run(t())


def test_internal_error_is_reported_and_server_continues():
    async def t():
        b = two_tabs()

        async def boom(sid, n):
            raise RuntimeError("kaputt")
        b.history = boom
        h = Harness(b)
        h.req(op="history", id="S1", lines=5)
        await h.until(lambda: h.ops("error"))
        e = h.ops("error")[0]
        assert e == {"op": "error", "code": "internal", "message": "RuntimeError", "id": "S1"}
        h.req(op="send", id="S1", text="x")
        await h.until(lambda: h.ops("sent"))
        await h.eof()
    run(t())


def three_windows():
    b = two_tabs()
    b.add("S3", window_key="w3", cols=120, rows=40)
    return b


def test_second_cancel_during_restore_still_restores_every_window():
    async def t():
        b = three_windows()
        h = Harness(b)
        h.req(op="resize", id="S2", cols=60, rows=20)
        h.req(op="resize", id="S3", cols=60, rows=20)
        await h.until(lambda: len(h.ops("resized")) == 2)
        b.frame_gate = asyncio.Event()
        h.task.cancel()                      # SIGTERM
        await asyncio.sleep(0.05)            # restore now blocks in set_frame
        h.task.cancel()                      # second signal
        await asyncio.sleep(0.05)
        h.task.cancel()
        b.frame_gate.set()
        with pytest.raises(asyncio.CancelledError):
            await asyncio.wait_for(h.task, 2)
        assert b.window_sizes == {"w1": (209, 45), "w2": (100, 30), "w3": (120, 40)}
    run(t())


def test_failed_restore_keeps_the_window_for_the_next_try():
    async def t():
        b = three_windows()
        h = Harness(b)
        h.req(op="resize", id="S2", cols=60, rows=20)
        h.req(op="resize", id="S3", cols=60, rows=20)
        await h.until(lambda: len(h.ops("resized")) == 2)
        b.fail_set_frame = {"w2"}
        h.req(op="restore")
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0]["code"] == "internal" and not h.ops("restored")
        assert b.window_sizes["w3"] == (120, 40) and b.window_sizes["w2"] == (60, 20)
        h.req(op="restore")
        await h.until(lambda: h.ops("restored"))
        assert b.window_sizes["w2"] == (100, 30)
        await h.eof()
    run(t())


def test_change_between_first_frame_and_subscription_is_not_lost():
    async def t():
        b = two_tabs()
        orig = b.watch_screen

        async def late(sid, on_change):
            b.sessions[sid].text = ["changed before subscribe"]  # nobody listening yet
            await orig(sid, on_change)
        b.watch_screen = late
        h = Harness(b)
        h.req(op="watch", id="S1")
        await h.until(lambda: len(h.ops("frame")) == 2)
        assert h.ops("frame")[1]["lines"] == [[{"t": "changed before subscribe"}]]
        await h.eof()
    run(t())


def test_unexpected_watch_failure_reports_and_drops_the_watch():
    async def t():
        b = two_tabs()

        async def broken(sid, on_change):
            raise RuntimeError("secret screen text")
        b.watch_screen = broken
        h = Harness(b)
        h.req(op="watch", id="S1")
        await h.until(lambda: h.ops("error"))
        assert h.ops("error") == [{"op": "error", "code": "internal",
                                   "message": "RuntimeError", "id": "S1"}]
        b.change("S1", ["x"])
        await asyncio.sleep(0.3)
        assert len(h.ops("frame")) == 1
        assert "S1" not in h.server._watches
        await h.eof()
    run(t())


def test_failing_restore_does_not_mask_the_cancellation(capsys):
    async def t():
        b = two_tabs()
        h = Harness(b)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))

        async def broken():
            raise RuntimeError("secret")
        h.server._restore_all = broken
        h.task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await asyncio.wait_for(h.task, 2)
    run(t())
    err = capsys.readouterr().err
    assert "RuntimeError" in err and "secret" not in err


def test_failing_restore_on_eof_still_ends_normally():
    async def t():
        h = Harness(two_tabs())
        await h.until(lambda: h.out)

        async def broken():
            raise RuntimeError("x")
        h.server._restore_all = broken
        assert await h.eof() == 0
    run(t())


class FakeClock:
    def __init__(self):
        self.now = 1000.0

    def __call__(self):
        return self.now


def test_ping_answers_pong():
    async def t():
        h = Harness(two_tabs())
        h.req(op="ping")
        await h.until(lambda: h.ops("pong"))
        assert h.ops("pong") == [{"op": "pong"}]
        assert not h.ops("error")
        await h.eof()
    run(t())


def test_silence_restores_resized_windows_after_the_idle_limit():
    async def t():
        b = two_tabs()
        clock = FakeClock()
        h = Harness(b, clock=clock, idle_restore_after=45.0, watchdog_interval=0.01)
        h.req(op="resize", id="S2", cols=60, rows=20)
        await h.until(lambda: h.ops("resized"))
        # Pings keep the resize alive.
        for _ in range(3):
            clock.now += 30
            n = len(h.ops("pong"))
            h.req(op="ping")
            await h.until(lambda: len(h.ops("pong")) > n)
            await asyncio.sleep(0.05)
            assert b.window_sizes["w2"] == (60, 20)
        # The phone goes silent: 44 s is not enough, 45 s is.
        clock.now += 44
        await asyncio.sleep(0.05)
        assert b.window_sizes["w2"] == (60, 20)
        assert not h.ops("restored")
        clock.now += 1
        await h.until(lambda: h.ops("restored"))
        assert b.window_sizes["w2"] == (100, 30)
        # Nothing resized any more: silence does nothing.
        clock.now += 1000
        await asyncio.sleep(0.05)
        assert len(h.ops("restored")) == 1
        await h.eof()
    run(t())


def test_any_request_counts_as_a_sign_of_life():
    async def t():
        b = two_tabs()
        clock = FakeClock()
        h = Harness(b, clock=clock, idle_restore_after=45.0, watchdog_interval=0.01)
        h.req(op="resize", id="S2", cols=60, rows=20)
        await h.until(lambda: h.ops("resized"))
        clock.now += 40
        h.req(op="send", id="S2", text="x")
        await h.until(lambda: h.ops("sent"))
        clock.now += 40
        await asyncio.sleep(0.05)
        assert b.window_sizes["w2"] == (60, 20)
        await h.eof()
    run(t())


def test_failing_idle_restore_backs_off_and_logs_once(capsys):
    async def t():
        b = two_tabs()
        clock = FakeClock()
        h = Harness(b, clock=clock, idle_restore_after=45.0, watchdog_interval=0.01)
        h.req(op="resize", id="S2", cols=60, rows=20)
        await h.until(lambda: h.ops("resized"))
        b.always_fail_set_frame = {"w2"}
        clock.now += 45

        def attempts():
            return sum(1 for c in b.calls if c[0] == "set_frame")

        await h.until(lambda: attempts() == 1)
        await asyncio.sleep(0.1)  # ten watchdog ticks: no hammering
        assert attempts() == 1
        clock.now += 2  # first backoff step
        await h.until(lambda: attempts() == 2)
        clock.now += 2  # not yet: the backoff doubled
        await asyncio.sleep(0.1)
        assert attempts() == 2
        clock.now += 2
        await h.until(lambda: attempts() == 3)
        # Logged once, not on every attempt.
        assert capsys.readouterr().err.count("restoring a window failed") == 1
        # It works again: restored, and the backoff is reset.
        b.always_fail_set_frame = set()
        clock.now += 8
        await h.until(lambda: h.ops("restored"))
        assert b.window_sizes["w2"] == (100, 30)
        await h.eof()
    run(t())


# --- two clients on one window (shared registry, as in the daemon) -----------

from leitstand_iterm.server import WindowRegistry  # noqa: E402


def test_stale_client_cannot_leave_the_window_phone_sized():
    # Phone reconnects while its old SSH session still hangs: A (old) and B (new) both
    # resize w2. A's idle restore must not reset B's size, and when B ends the window
    # gets its real (desktop) size back — not the phone size B found there.
    async def t():
        b = two_tabs()
        reg = WindowRegistry()
        clock = FakeClock()
        a = Harness(b, registry=reg, clock=clock, idle_restore_after=45.0, watchdog_interval=0.01)
        bb = Harness(b, registry=reg)
        a.req(op="resize", id="S2", cols=60, rows=20)
        await a.until(lambda: a.ops("resized"))
        bb.req(op="resize", id="S2", cols=50, rows=18)
        await bb.until(lambda: bb.ops("resized"))
        clock.now += 46  # A is silent: it gives up its claim only
        await asyncio.sleep(0.1)
        assert b.window_sizes["w2"] == (50, 18)
        assert not a.ops("restored") and not bb.ops("restored")
        assert await bb.eof() == 0  # B ends: last owner → the true original
        assert b.window_sizes["w2"] == (100, 30)
        await a.until(lambda: a.ops("restored"))  # A had resized it: told as well
        await a.eof()
    run(t())


def test_first_owner_leaving_does_not_resize_and_the_last_one_restores_for_all():
    async def t():
        b = two_tabs()
        reg = WindowRegistry()
        a = Harness(b, registry=reg)
        bb = Harness(b, registry=reg)
        a.req(op="resize", id="S2", cols=60, rows=20)
        await a.until(lambda: a.ops("resized"))
        bb.req(op="resize", id="S2", cols=50, rows=18)
        await bb.until(lambda: bb.ops("resized"))
        n = len([c for c in b.calls if c[0] == "set_frame"])
        assert await a.eof() == 0
        assert b.window_sizes["w2"] == (50, 18)
        assert len([c for c in b.calls if c[0] == "set_frame"]) == n
        bb.req(op="restore")
        await bb.until(lambda: bb.ops("restored"))
        assert b.window_sizes["w2"] == (100, 30)
        assert len(bb.ops("restored")) == 1  # the reply, not a second notice
        await bb.eof()
    run(t())


def test_explicit_restore_by_one_of_two_only_releases_and_tells_the_other_later():
    async def t():
        b = two_tabs()
        reg = WindowRegistry()
        a = Harness(b, registry=reg)
        bb = Harness(b, registry=reg)
        a.req(op="resize", id="S2", cols=60, rows=20)
        await a.until(lambda: a.ops("resized"))
        bb.req(op="resize", id="S2", cols=50, rows=18)
        await bb.until(lambda: bb.ops("resized"))
        a.req(op="restore")
        await a.until(lambda: a.ops("restored"))
        assert b.window_sizes["w2"] == (50, 18)
        bb.req(op="restore")
        await bb.until(lambda: bb.ops("restored"))
        assert b.window_sizes["w2"] == (100, 30)
        await a.until(lambda: len(a.ops("restored")) == 2)  # the actual restore
        await a.eof()
        await bb.eof()
    run(t())


# --- update -------------------------------------------------------------------

def test_update_rejects_bad_tags():
    async def t():
        h = Harness(two_tabs(), updater=lambda tag: "0.8.0")
        for tag in ("latest", "v1.0.0/../x"):
            h.req(op="update", tag=tag, req="u")
        await h.until(lambda: len(h.ops("error")) >= 2)
        assert [e["code"] for e in h.ops("error")] == ["bad_request", "bad_request"]
        assert await h.eof() == 0
    run(t())


def test_update_replies_before_restarting():
    events = []

    async def t():
        h = Harness(two_tabs(), updater=lambda tag: events.append(("update", tag)) or "9.9.9",
                    on_updated=lambda: events.append(("restart", len(h.ops("updated")))))
        h.req(op="update", tag="v0.9.0", req="u1")
        await h.until(lambda: ("restart", 1) in events)
        assert h.ops("updated") == [{"op": "updated", "req": "u1", "version": "9.9.9"}]
        assert events == [("update", "v0.9.0"), ("restart", 1)]
        await h.eof()
    run(t())


def test_update_failure_does_not_restart():
    restarted = []

    def fail(tag):
        raise updater.UpdateError("checksum does not match")

    async def t():
        h = Harness(two_tabs(), updater=fail, on_updated=lambda: restarted.append(1))
        h.req(op="update", tag="v0.9.0", req="u1")
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0] == {"op": "error", "code": "update_failed", "message": "checksum does not match", "req": "u1"}
        assert restarted == []
        await h.eof()
    run(t())


def test_second_update_while_one_runs_is_busy():
    gate = __import__("threading").Event()

    def slow(tag):
        gate.wait(5)
        return "0.8.0"

    async def t():
        h = Harness(two_tabs(), updater=slow)
        h.req(op="update", tag="v0.9.0", req="a")
        h.req(op="update", tag="v0.9.0", req="b")
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0]["code"] == "update_failed" and h.ops("error")[0]["req"] == "b"
        h.req(op="ping")
        await h.until(lambda: h.ops("pong"))  # the connection is not blocked meanwhile
        gate.set()
        await h.until(lambda: h.ops("updated"))
        await h.eof()
    run(t())


def test_update_to_the_running_version_does_not_restart():
    restarted = []

    async def t():
        h = Harness(two_tabs(), updater=lambda tag: __version__, on_updated=lambda: restarted.append(1))
        h.req(op="update", tag="v0.9.0", req="u1")
        await h.until(lambda: h.ops("updated"))
        await asyncio.sleep(0.5)  # longer than the pause before a restart
        assert restarted == []
        await h.eof()
    run(t())


def test_pace_idle_polls_slowly_and_live_catches_up_at_once():
    async def t():
        b = two_tabs()
        h = Harness(b, live_interval=0.05, idle_interval=5.0)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        h.req(op="pace", live=False)
        await asyncio.sleep(0.15)  # the idle pace is now in force
        b.change("S1", ["❯ write", "✻ Roosting… (3s)", "  esc to interrupt"])
        await asyncio.sleep(0.4)  # many live polls would have passed: idle waits
        assert len(h.ops("tabs")) == 1
        h.req(op="pace", live=True)  # the app is back in front: no waiting out the idle pause
        await h.until(lambda: len(h.ops("tabs")) == 2, timeout=0.5)
        assert h.ops("tabs")[1]["tabs"][0]["status"] == "running"
        await h.eof()
    run(t())


def test_pace_live_polls_faster_than_the_default():
    async def t():
        b = two_tabs()
        h = Harness(b, poll_interval=5.0, live_interval=0.05)
        h.req(op="list")
        await h.until(lambda: h.ops("tabs"))
        h.req(op="pace", live=True)
        await asyncio.sleep(0.1)
        b.change("S1", ["❯ write", "✻ Roosting… (3s)", "  esc to interrupt"])
        await h.until(lambda: len(h.ops("tabs")) == 2, timeout=0.5)
        await h.eof()
    run(t())


def test_pace_needs_a_boolean():
    async def t():
        h = Harness(two_tabs())
        h.req(op="pace", live="yes")
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0]["code"] == "bad_request"
        h.req(op="ping")
        await h.until(lambda: h.ops("pong"))  # still serving
        await h.eof()
    run(t())
