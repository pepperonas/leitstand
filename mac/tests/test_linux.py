"""Linux: the daemon that ``serve`` starts, processes from ``/proc``, and tmux servers that come and go."""
from __future__ import annotations

import asyncio
import json
import os
import shutil
import signal
import stat
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile
from pathlib import Path

import pytest

from fake_backend import FakeBackend
from leitstand_iterm import linux, procs, updater
from leitstand_iterm.keep import Keeper
from leitstand_iterm.procs import Proc
from leitstand_iterm.recall import Recaller, agent_process, kept_flags, _own_args
from leitstand_iterm.tmux_backend import ORIG_OPTION, OWNERS_OPTION, TmuxBackend, without_faint
from test_recall import A, B, World
from test_server import Harness
from test_tmux import needs_tmux, run


# --- /proc ------------------------------------------------------------------
def fake_proc(root, pid, name, pgrp, tty_nr, tpgid, start, args):
    d = root / str(pid)
    d.mkdir()
    rest = ["S", "1", str(pgrp), "7", str(tty_nr), str(tpgid), *["0"] * 13, str(start), "0"]
    (d / "stat").write_text(f"{pid} ({name}) " + " ".join(rest))
    (d / "cmdline").write_bytes(b"".join(a.encode() + b"\0" for a in args))


def test_processes_from_proc(tmp_path):
    (tmp_path / "stat").write_text("cpu 1 2\nbtime 1000\n")
    pts = (136 << 8) | 3
    fake_proc(tmp_path, 10, "bash", 10, pts, 11, 0, ["-bash"])
    fake_proc(tmp_path, 11, "a) S (b", 11, pts, 11, 100, ["claude", "--model", "opus"])
    (tmp_path / "12").mkdir()       # ended while we were looking
    (tmp_path / "self").mkdir()
    found = {p.pid: p for p in procs.linux_processes(tmp_path)}
    ticks = os.sysconf("SC_CLK_TCK")
    assert found == {10: Proc(10, 10, 11, "pts/3", 1000.0, "-bash"),
                     11: Proc(11, 11, 11, "pts/3", 1000.0 + 100 / ticks, "claude --model opus")}
    assert agent_process(list(found.values()), "/dev/pts/3", "claude").pid == 11
    assert procs.linux_foreground(["10", "12", "99"], tmp_path) == {"10": "claude --model opus"}


def test_terminal_numbers():
    assert procs._tty((136 << 8) | 5) == "pts/5"
    assert procs._tty((137 << 8) | 4) == "pts/260"
    assert procs._tty((136 << 8) | 0x10 | (0x100 << 12)) == "pts/272"
    assert procs._tty((4 << 8) | 1) == "tty1"
    assert procs._tty(0) == "?"


@pytest.mark.skipif(not sys.platform.startswith("linux"), reason="reads the real /proc")
def test_the_real_proc(tmp_path):
    me = next(p for p in procs.processes() if p.pid == os.getpid())
    assert abs(me.started - time.time()) < 3600 and "python" in me.args
    with open(tmp_path / "held", "w"):
        assert str(tmp_path / "held") in procs.open_files(os.getpid())


def test_an_agent_behind_a_launcher_script():
    wrap = Proc(5, 5, 5, "pts/1", 0.0, "node /usr/local/bin/codex --yolo")
    real = Proc(6, 5, 5, "pts/1", 0.0, "/x/vendor/codex/codex --yolo")
    assert agent_process([wrap], "/dev/pts/1", "codex") is wrap
    assert agent_process([wrap, real], "/dev/pts/1", "codex") is real    # its number is in codex' own log
    assert kept_flags("codex", _own_args("codex", ["node", "/usr/local/bin/codex", "--yolo"])) == ["--yolo"]
    assert kept_flags("codex", _own_args("codex", ["codex", "--yolo"])) == ["--yolo"]


# --- faint text -----------------------------------------------------------------
def test_faint_text_is_blanked_and_colour_numbers_are_no_codes():
    assert without_faint(["\x1b[2mhint\x1b[0m x"]) == ["\x1b[2m    \x1b[0m x"]
    assert without_faint(["a\x1b[38;5;2mb\x1b[48;2;2;2;2mc"]) == ["a\x1b[38;5;2mb\x1b[48;2;2;2;2mc"]
    assert without_faint(["\x1b[1;2mab\x1b[22mc"]) == ["\x1b[1;2m  \x1b[22mc"]
    assert without_faint(["\x1b[2mab", "cd\x1b[mef"]) == ["\x1b[2m  ", "  \x1b[mef"]    # over line ends
    assert without_faint(["\x1b[2m\x1b]8;;http://x\x1b\\ab"]) == ["\x1b[2m\x1b]8;;http://x\x1b\\  "]


# --- a tmux server that is another one -----------------------------------------------
class TmuxLike(FakeBackend):
    """Numbers its panes from %0 under every server, as tmux does."""
    server: str | None = "boot:1"

    async def server_id(self):
        return self.server


class TmuxWorld(World):
    def __init__(self, tmp_path, state=None):
        super().__init__(tmp_path, state)
        self.b = TmuxLike()

    def new_server(self, name):
        old, self.b = self.b, self.b     # the daemon keeps its backend
        for sid in list(old.sessions):
            old.close(sid)
        old.server = name

    def titles(self):
        return sorted(i["title"] for i in self.r.message()["items"])


@pytest.fixture
def tw(tmp_path):
    return TmuxWorld(tmp_path)


def test_a_reused_pane_number_does_not_hide_what_was_lost(tw):
    tw.agent("%0", A, title="one")
    tw.agent("%1", B, title="two")
    tw.look()
    tw.new_server("boot:2")
    tw.agent("%0", None, title="new")
    tw.look()
    assert tw.titles() == ["one", "two"]


def test_without_any_server_the_lost_are_offered(tw):
    tw.agent("%0", A, title="one")
    tw.look()
    tw.new_server(None)
    tw.look()
    assert tw.titles() == ["one"]
    tw.look()
    assert tw.titles() == ["one"]


def test_leaving_the_last_shell_is_not_a_loss(tw):
    tw.b.add("%0", job="bash", cmd="-bash", cwd=tw.folder("x"), title="sh")
    tw.look()
    tw.new_server(None)
    tw.look()
    assert tw.titles() == []


def test_after_a_reboot_a_last_shell_is_offered(tmp_path):
    state = tmp_path / "recall.json"
    w = TmuxWorld(tmp_path, state)
    w.b.add("%0", job="bash", cmd="-bash", cwd=w.folder("x"), title="sh")
    w.look()
    w.new_server(None)
    w.r = w.recaller()
    w.look()
    assert w.titles() == ["sh"]


def test_a_new_daemon_under_the_same_server_loses_nothing(tmp_path):
    state = tmp_path / "recall.json"
    w = TmuxWorld(tmp_path, state)
    w.agent("%0", A, title="one")
    w.agent("%1", B, title="two")
    w.look()
    w.b.close("%1")        # closed by hand while no daemon ran
    w.r = w.recaller()
    w.look(10)
    assert w.titles() == []


def test_a_server_that_changes_during_a_look_is_looked_at_again(tw):
    tw.agent("%0", A, title="one")
    tw.look()
    ids = iter(["boot:1", "boot:2"])

    async def flip():
        return next(ids)
    tw.b.server_id = flip
    tw.b.close("%0")
    tw.look()
    assert tw.r._open["%0"].gone is None and tw.titles() == []     # nothing concluded from that look


def test_reopening_starts_the_server_and_offers_nothing_again(tw):
    for n, conv in enumerate((A, B)):
        tw.agent(f"%{n}", conv, title=f"t{n}")
    tw.look()
    tw.new_server(None)
    tw.look()
    real = tw.b.new_tab

    async def starts(cwd, text, **kw):
        tw.b.server = "boot:9"
        return await real(cwd, text)
    tw.b.new_tab = starts
    opened, failed = asyncio.run(tw.r.reopen(tw.b, [i["id"] for i in tw.r.message()["items"]]))
    assert (opened, failed) == (2, [])
    tw.look()       # the agents may still be starting: not lost a second time
    assert tw.titles() == []


def test_a_session_name_survives_the_state_file_only_if_tmux_allows_it(tmp_path):
    from leitstand_iterm.recall import _entry
    raw = {"id": "a", "tool": "shell", "title": "t", "cwd": "/x", "pos": [0, 0]}
    assert _entry({**raw, "group": "my work"}).group == "my work"
    assert _entry(raw).group is None
    for bad in ("a:b", "a.b", "", "x\x1b", "a\\(b)", 5):
        assert _entry({**raw, "group": bad}) is None


def test_fire_does_not_move_to_another_session_with_the_same_number(tmp_path):
    b = TmuxLike()
    b.add("%0", job="claude", cmd="claude")
    k = Keeper(tmp_path / "keep.json")
    k.set("%0", True)
    asyncio.run(k.tick(b))
    k = Keeper(tmp_path / "keep.json")
    asyncio.run(k.tick(b))
    assert k.on("%0")
    b.server = "boot:2"
    asyncio.run(k.tick(b))
    assert not k.on("%0") and not Keeper(tmp_path / "keep.json").on("%0")


def test_the_phone_never_sees_fire_on_the_wrong_session():
    b = TmuxLike()
    b.add("%0", job="claude", cmd="claude")

    async def t():
        k = Keeper(None)
        h = Harness(b, keeper=k)
        h.req(op="keep", id="%0", on=True, req="1")
        await h.until(lambda: h.ops("kept"))
        b.server = "boot:2"     # restarted within the same second, before the keeper looked itself
        await h.server._snapshot()
        assert not k.on("%0")
        await h.eof()
    asyncio.run(t())


# --- starting the daemon ----------------------------------------------------------------
def test_the_daemons_environment():
    env = linux.daemon_env({"PATH": "/bin", "SSH_CONNECTION": "x", "TMUX": "y", "LC_ALL": "C", "SHELL": "/bin/zsh"})
    assert env == {"PATH": "/bin", "SHELL": "/bin/zsh", "LANG": "C.UTF-8"}
    assert linux.daemon_env({"LANG": "de_DE.UTF-8"}) == {"LANG": "de_DE.UTF-8"}
    assert linux.daemon_env({"LANG": "de_DE.utf8", "LC_ALL": "POSIX"}) == {"LANG": "C.UTF-8"}


@pytest.fixture
def home(monkeypatch):
    # Short: a socket path may have 104 bytes on macOS.
    d = Path(tempfile.mkdtemp(prefix="lsl", dir="/tmp"))
    monkeypatch.setenv("HOME", str(d))
    monkeypatch.setenv("TMUX_TMPDIR", str(d))
    monkeypatch.delenv("TMUX", raising=False)
    monkeypatch.delenv("LEITSTAND_TMUX_SOCKET", raising=False)
    # -I drops PYTHONPATH and the current folder: start the daemon from this source tree.
    src = Path(__file__).resolve().parent.parent

    def spawn(path):
        subprocess.Popen([sys.executable, "-c", f"import sys; sys.path.insert(0, {str(src)!r}); "
                          "from leitstand_iterm.__main__ import main; sys.exit(main(['daemon', '--tmux']))"],
                         stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=open(d / "log", "ab"),
                         cwd=d, env=linux.daemon_env(os.environ), start_new_session=True)
    monkeypatch.setattr(linux, "spawn", spawn)
    linux.state_dir().mkdir(parents=True)
    yield d
    linux.stop(linux.socket_path())
    if shutil.which("tmux"):    # only the server below this test's own folder
        subprocess.run(["tmux", "kill-server"], env={**os.environ, "TMUX_TMPDIR": str(d)}, capture_output=True)
    shutil.rmtree(d, ignore_errors=True)


@needs_tmux
def test_one_daemon_is_started_reused_and_replaced_after_an_update(home, monkeypatch):
    path = linux.socket_path()
    assert linux.ensure_daemon(path, linux.spawn)
    first = linux.running(path)
    assert first and stat.S_IMODE(os.stat(path).st_mode) == 0o600
    assert linux.ensure_daemon(path, linux.spawn) and linux.running(path) == first
    linux.spawn(path)       # two connections at once
    time.sleep(1)
    assert linux.running(path) == first
    noted = json.loads(path.with_suffix(".version").read_text())
    path.with_suffix(".version").write_text(json.dumps({**noted, "version": "0.0.1"}))
    assert linux.ensure_daemon(path, linux.spawn)
    second = linux.running(path)
    assert second not in (None, first)
    os.kill(second, signal.SIGKILL)     # leaves its socket behind
    time.sleep(0.2)
    assert linux.running(path) is None
    assert linux.ensure_daemon(path, linux.spawn) and linux.running(path) not in (None, first, second)
    assert linux.stop(path) and linux.running(path) is None and linux.stop(path)


def test_a_daemon_that_does_not_come_up(home):
    assert linux.ensure_daemon(linux.socket_path(), lambda p: None, wait=0.2) is False

    def boom(p):
        raise OSError
    assert linux.ensure_daemon(linux.socket_path(), boom) is False


@needs_tmux
def test_the_whole_way_over_a_killed_tmux(home):
    """serve → daemon → tmux: a shell in a folder, tmux ends, the phone brings it back in its session."""
    path = linux.socket_path()
    env = {**os.environ, "TMUX_TMPDIR": str(home)}
    work = home / "wörk"
    work.mkdir()

    def tmux(*a):
        return subprocess.run(["tmux", "-u", *a], env=env, capture_output=True, text=True).stdout
    tmux("new-session", "-d", "-s", "api", "-c", str(work), "/bin/sh")
    tmux("new-window", "-t", "api:", "-c", str(work), "-n", "named", "/bin/sh")
    assert linux.ensure_daemon(path, linux.spawn)

    async def talk():
        async def client():
            r, w = await asyncio.open_unix_connection(str(path))

            async def until(op):
                while True:
                    m = json.loads(await asyncio.wait_for(r.readline(), 20))
                    if m["op"] == op:
                        return m

            def say(**m):
                w.write((json.dumps(m) + "\n").encode())
            return until, say
        until, say = await client()
        hello = await until("hello")
        assert {"keep", "recall"} <= set(hello["caps"]) and hello["backend"] == "tmux"
        say(op="list")
        assert len((await until("tabs"))["tabs"]) == 2
        for _ in range(100):
            state = home / ".local/share/leitstand/recall.json"
            if state.exists() and len(json.loads(state.read_text())["open"]) == 2:
                break
            await asyncio.sleep(0.1)
        tmux("kill-server")
        linux.stop(path)        # as a reboot does: both are gone
        assert linux.ensure_daemon(path, linux.spawn)
        until, say = await client()
        await until("hello")
        say(op="list")
        lost = (await until("lost"))["items"]
        assert [i["title"] for i in lost][1] == "named"
        say(op="recall", ids=[i["id"] for i in lost], req="1")
        assert (await until("recalled"))["opened"] == 2
    asyncio.run(asyncio.wait_for(talk(), 60))
    out = tmux("list-panes", "-a", "-F", "#{session_name}|#{pane_current_path}|#{window_name}").splitlines()
    assert len(out) == 2 and all(o.startswith("api|") and "wörk" in o for o in out) and out[1].endswith("|named")


# --- tmux ------------------------------------------------------------------------------
@pytest.fixture
def server():
    name = f"leitstand-test-{uuid.uuid4().hex[:8]}"
    b = TmuxBackend(socket_args=["-L", name, "-f", "/dev/null"])
    yield b
    subprocess.run([*b.argv("kill-server")], capture_output=True)


@needs_tmux
def test_the_server_id_changes_with_the_server(server):
    async def t():
        assert await server.server_id() is None
        await server.new_tab("/tmp", "")
        one = await server.server_id()
        assert one and await server.server_id() == one
        await server._run("kill-server")
        for _ in range(50):
            if await server.server_id() is None:
                break
            await asyncio.sleep(0.05)
        await server.new_tab("/tmp", "")
        assert await server.server_id() not in (None, one)
    run(t())


@pytest.mark.parametrize("message", ["no server running on /x", "error connecting to /x (No such file)",
                                     "server exited unexpectedly", "lost server"])
def test_a_server_that_is_ending_counts_as_none(tmp_path, message):
    fake = tmp_path / "tmux"
    fake.write_text(f"#!/bin/sh\necho '{message}' >&2\nexit 1\n")
    fake.chmod(0o755)
    b = TmuxBackend(str(fake))
    assert run(b.server_id()) is None and run(b.list_tabs()) == []


@needs_tmux
def test_a_group_is_joined_or_created(server):
    async def t():
        await server.new_tab("/tmp", "", group="a#b c")
        await server.new_tab("/tmp", "", group="other")
        await server.new_tab("/tmp", "", group="a#b c")
        assert [(x.group, x.tab) for x in await server.list_tabs()] == [("a#b c", 0), ("a#b c", 1), ("other", 0)]
    run(t())


@needs_tmux
def test_prompt_text_and_terminals(server):
    async def t():
        sid = await server.new_tab("/tmp", "")
        await server.send_text(sid, "clear; printf '> \\033[2mTry this\\033[0m typed'; sleep 9\r")
        for _ in range(100):
            text, typed = await server.prompt_text(sid)
            if any("Try this typed" in l and "printf" not in l for l in text):
                break
            await asyncio.sleep(0.05)
        line = next(l for l in typed if l.startswith(">"))
        assert "Try" not in line and line.split() == [">", "typed"]
        tty, name = (await server.terminals())[sid]
        assert tty.startswith("/dev/") and name is None
        await server.rename_session(sid, "mine")
        assert (await server.terminals())[sid][1] == "mine"
    run(t())


@needs_tmux
def test_umlauts_without_a_locale(server, monkeypatch):
    for k in ("LANG", "LC_ALL", "LC_CTYPE"):
        monkeypatch.delenv(k, raising=False)

    async def t():
        sid = await server.new_tab("/tmp", "")
        await server.rename_session(sid, "Größe ✓")
        assert (await server.list_tabs())[0].title == "Größe ✓"
    run(t())


@needs_tmux
def test_a_window_left_small_gets_its_size_back(server):
    async def t():
        sid = await server.new_tab("/tmp", "")
        key = await server.window_key(sid)
        frame = await server.get_frame(key)
        await server.set_grid_size(sid, 40, 20)
        await server.restore_orphans()
        assert (await server.list_tabs())[0].cols == 40     # its owner (this process) is alive
        dead = subprocess.Popen(["true"])
        dead.wait()
        await server._run("set-option", "-w", "-t", key, OWNERS_OPTION, str(dead.pid))
        await server.restore_orphans()
        assert (await server.list_tabs())[0].cols == frame[0] != 40
        assert not (await server._run("show-options", "-w", "-q", "-v", "-t", key, ORIG_OPTION)).strip()
    run(t())


# --- updating without pip --------------------------------------------------------------
def wheel(path, names):
    with zipfile.ZipFile(path, "w") as z:
        for n in names:
            z.writestr(n, "new")
    return path


def test_unpacking_replaces_the_package_whole(tmp_path):
    site = tmp_path / "site"
    (site / "leitstand_iterm").mkdir(parents=True)
    (site / "leitstand_iterm/gone.py").write_text("old")
    updater.unpack(wheel(tmp_path / "w.whl", ["leitstand_iterm/__main__.py", "leitstand_iterm-1.dist-info/RECORD"]), site)
    assert [p.name for p in site.rglob("*")] == ["leitstand_iterm", "__main__.py"]


@pytest.mark.parametrize("names", [["other/x.py"], ["leitstand_iterm/__main__.py", "leitstand_iterm/../../x"]])
def test_a_wrong_package_changes_nothing(tmp_path, names):
    site = tmp_path / "site"
    (site / "leitstand_iterm").mkdir(parents=True)
    (site / "leitstand_iterm/old.py").write_text("old")
    with pytest.raises(updater.UpdateError):
        updater.unpack(wheel(tmp_path / "w.whl", names), site)
    assert (site / "leitstand_iterm/old.py").exists() and not (tmp_path / "x").exists()
