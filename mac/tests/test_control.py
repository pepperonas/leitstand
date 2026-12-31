"""Screen, lock and sound of the Mac (control.py), on its own socket."""
import asyncio
import json
import stat
import tempfile
from pathlib import Path

import pytest

from leitstand_iterm import control
from leitstand_iterm.control import Control, MacDriver, parse_volume
from fake_backend import FakeBackend
from test_daemon import Client, start, stop
from test_server import run


class FakeMac:
    """What the driver reads and does; `lag` reads show the old screen after a command."""
    def __init__(self):
        self.volume, self.muted, self.locked, self.display = 40, False, False, True
        self.done, self.fail, self.lag = [], False, 0
        self._screen = (False, True)
        self.can, self.answer = None, "ok"

    async def sound(self):
        return self.volume, self.muted

    def screen(self):
        if self.lag > 0:
            self.lag -= 1
            return self._screen
        self._screen = (self.locked, self.display)
        return self._screen

    async def set_volume(self, level):
        self.done.append(("volume", level))
        if self.fail:
            raise OSError("no")
        self.volume = level
        if level:
            self.muted = False

    async def set_muted(self, on):
        self.done.append(("muted", on)); self.muted = on

    async def set_display(self, on):
        self.done.append(("display", on)); self.display = on

    async def can_unlock(self):
        if self.can is None:
            raise OSError("no such program")
        return self.can

    async def allow_unlock(self):
        self.done.append(("setup",)); await asyncio.sleep(0.05); return True

    async def unlock(self, text):
        self.done.append(("unlock", text))
        if self.answer == "ok":
            self.locked = False
        return self.answer

    async def lock(self):
        self.done.append(("lock",)); self.locked, self.display = True, False


async def talk(mac, *requests, wait=0.0, every=0.03):
    out, reader = [], asyncio.StreamReader()
    task = asyncio.ensure_future(Control(mac, every=every, settle=0.5, look=0.01).run(reader, out.append))
    await asyncio.sleep(0.02)
    for r in requests:
        reader.feed_data((r if isinstance(r, str) else json.dumps(r)).encode() + b"\n")
    await asyncio.sleep(wait or 0.1)
    reader.feed_eof()
    await asyncio.wait_for(task, 2)
    return out


def test_the_state_comes_first_and_again_only_when_something_changed():
    async def t():
        mac = FakeMac()
        out = await talk(mac, wait=0.15)
        assert out == [{"op": "control", "done": 0, "volume": 40, "muted": False, "locked": False, "display": True}]

        async def later():
            await asyncio.sleep(0.05)
            mac.volume = 55     # somebody at the keyboard
        out, _ = await asyncio.gather(talk(mac, wait=0.2), later())
        assert [m["volume"] for m in out] == [40, 55]
    run(t())


def test_every_command_is_done_and_named_in_the_next_state():
    async def t():
        mac = FakeMac()
        mac.muted = True
        out = await talk(mac, {"op": "volume", "level": 70, "n": 1}, {"op": "mute", "on": True, "n": 2},
                         {"op": "display", "on": False, "n": 3}, {"op": "display", "on": True, "n": 4}, {"op": "lock", "n": 5})
        assert mac.done == [("volume", 70), ("muted", True), ("display", False), ("display", True), ("lock",)]
        by = {m["done"]: m for m in out}
        assert by[1]["volume"] == 70 and by[1]["muted"] is False
        assert by[2]["muted"] is True
        assert by[3]["display"] is False and by[4]["display"] is True
        assert by[5]["locked"] is True
    run(t())


def test_the_screen_takes_a_moment_and_is_not_reported_as_it_was():
    async def t():
        mac = FakeMac()
        real = mac.set_display

        async def slow(on):
            await real(on)
            mac.lag = 4
        mac.set_display = slow
        out = await talk(mac, {"op": "display", "on": False, "n": 1}, wait=0.3, every=5)
        assert next(m for m in out if m["done"] == 1)["display"] is False
    run(t())


def test_what_fails_says_so_and_the_next_command_still_works():
    async def t():
        mac = FakeMac()
        mac.fail = True
        out = await talk(mac, {"op": "volume", "level": 70, "n": 1}, {"op": "mute", "on": True, "n": 2})
        assert {"op": "error", "code": "failed", "n": 1} in out
        assert mac.muted and out[-1]["done"] == 2
    run(t())


@pytest.mark.parametrize("bad", ["nonsense", "[]", '{"op":"unlock","n":1}', '{"op":"unlock","n":1,"text":""}', '{"op":"unlock","n":1,"text":"a\\nb"}', '{"op":"unlock","n":1,"text":7}', '{"op":"volume","level":101,"n":1}',
                                 '{"op":"volume","level":true,"n":1}', '{"op":"volume","level":"5\\" & x","n":1}',
                                 '{"op":"mute","on":1,"n":1}', '{"op":"lock"}', '{"op":"lock","n":-1}'])
def test_bad_requests_do_nothing(bad):
    async def t():
        mac = FakeMac()
        out = await talk(mac, bad)
        assert mac.done == []
        assert [m["code"] for m in out if m["op"] == "error"] == ["bad_request"]
    run(t())


def test_volume_settings_of_macos():
    assert parse_volume("output volume:80, input volume:63, alert volume:100, output muted:false") == (80, False)
    assert parse_volume("output volume:0, input volume:63, alert volume:100, output muted:true") == (0, True)
    # a display or an amplifier that has its own volume
    assert parse_volume("output volume:missing value, input volume:63, alert volume:100, output muted:missing value") == (None, None)
    assert parse_volume("") == (None, None)


def test_the_commands_of_macos():
    async def t():
        ran = []

        async def go(argv):
            ran.append(argv)
            return "output volume:5, output muted:false"
        d = MacDriver(run=go)
        await d.set_volume(30); await d.set_volume(0); await d.set_muted(True)
        await d.set_display(False); await d.set_display(True); await d.lock()
        assert await d.sound() == (5, False)
        text = [" ".join(a) for a in ran]
        assert "set volume output volume 30" in text[0] and "output muted false" in text[0]     # louder also unmutes
        assert "output muted" not in text[1]
        assert "set volume output muted true" in text[2]
        assert text[3].endswith("pmset displaysleepnow") and "caffeinate -u" in text[4]
        assert "SACLockScreenImmediate" in text[5] and text[6].endswith("pmset displaysleepnow")
        assert all(a[0].startswith("/") for a in ran)
    run(t())


def test_it_works_through_the_daemon_while_iterm2_is_silent():
    async def t(path):
        async def never():
            await asyncio.Event().wait()
        mac = FakeMac()
        d, task = await start(path, never, control=lambda: Control(mac, every=0.05))
        side = control.control_path(path)
        assert stat.S_IMODE(side.stat().st_mode) == 0o600
        c = await Client.open(side)
        assert (await c.until("control"))[0]["volume"] == 40
        c.req(op="volume", level=10, n=1)
        assert (await c.until("control", 2))[1]["volume"] == 10
        await stop(d, task)
        assert not side.exists()
    with tempfile.TemporaryDirectory(dir="/tmp") as folder:
        run(t(Path(folder) / "i.sock"))


def test_only_ssh_may_use_it_and_the_app_is_told_that_it_exists():
    async def t(path):
        b = FakeBackend()

        async def connect():
            return b
        mac = FakeMac()
        d, task = await start(path, connect, control=lambda: Control(mac), allow_peer=lambda pid: False)
        c = await Client.open(control.control_path(path))
        assert (await c.until("error"))[0]["code"] == "forbidden"
        await stop(d, task)
        d, task = await start(path, connect, control=lambda: Control(mac))
        c = await Client.open(path)
        assert "control" in (await c.until("hello"))[0]["caps"]
        await stop(d, task)
        d, task = await start(path, connect)
        assert not control.control_path(path).exists()
        c = await Client.open(path)
        assert "control" not in (await c.until("hello"))[0]["caps"]
        await stop(d, task)
    with tempfile.TemporaryDirectory(dir="/tmp") as folder:
        run(t(Path(folder) / "i.sock"))


def test_unlocking_and_what_the_app_is_told():
    async def t():
        mac = FakeMac()
        mac.locked, mac.can = True, True
        out = await talk(mac, {"op": "unlock", "text": "pä ss", "n": 1})
        assert mac.done == [("unlock", "pä ss")]
        assert out[-1]["done"] == 1 and out[-1]["locked"] is False and out[-1]["unlock"] is True
        assert not [m for m in out if m["op"] == "error"]
        assert "pä" not in json.dumps(out, ensure_ascii=False)
        for answer, code in (("still_locked", "unlock_refused"), ("no_permission", "unlock_permission"), ("failed", "failed")):
            mac = FakeMac()
            mac.locked, mac.can, mac.answer = True, True, answer
            out = await talk(mac, {"op": "unlock", "text": "x", "n": 1})
            assert {"op": "error", "code": code, "n": 1} in out
            assert len(mac.done) == 1       # never tried again by itself
            assert out[-1]["locked"] is True and out[-1]["unlock"] is (answer != "no_permission")
    run(t())


def test_the_permission_is_asked_for_while_the_sheet_goes_on():
    async def t():
        mac = FakeMac()
        mac.can = False
        out = await talk(mac, {"op": "unlock_setup", "n": 1}, {"op": "volume", "level": 9, "n": 2}, wait=0.3)
        assert sorted(mac.done) == [("setup",), ("volume", 9)]
        assert next(m for m in out if m.get("volume") == 9)["unlock"] is False
        assert out[-1]["unlock"] is True
    run(t())


def test_the_permission_is_looked_up_once_and_forgotten_when_it_is_gone(monkeypatch):
    async def t():
        monkeypatch.setattr(MacDriver, "_allowed", False)
        asked, answers = [], ["no_permission", "ok", "no_permission", "ok"]

        async def ask(what, text=None):
            asked.append(what); return answers.pop(0)
        assert await MacDriver(ask=ask).can_unlock() is False
        assert await MacDriver(ask=ask).can_unlock() is True
        assert await MacDriver(ask=ask).can_unlock() is True
        assert asked == ["check", "check"]
        assert await MacDriver(ask=ask).unlock("x") == "no_permission"
        assert await MacDriver(ask=ask).can_unlock() is True
        assert asked == ["check", "check", "unlock", "check"]
    run(t())
