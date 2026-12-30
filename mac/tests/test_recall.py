"""`recall`: what was open before iTerm2 ended, and opening it again."""
from __future__ import annotations

import asyncio
import json
import os
import sqlite3
import stat
import subprocess
import sys

import pytest

from fake_backend import FakeBackend
from leitstand_iterm import procs, protocol, recall
from leitstand_iterm.daemon import Daemon
from leitstand_iterm.iterm_api import ItermUnavailable
from leitstand_iterm.protocol import ProtocolError
from leitstand_iterm.recall import GRACE, KEEP_FOR, Conversations, Entry, Proc, Recaller, command, kept_flags, parse_ps
from test_server import Harness, run

A, B, C = (f"0000000{i}-1111-4222-8333-444444444444" for i in (1, 2, 3))


class Clock:
    now = 1_000_000.0

    def __call__(self):
        return self.now


class Known:
    """Conversations by pid, as the agents' own files would tell."""

    def __init__(self, by_pid):
        self.by_pid = by_pid
        self.missing = set()

    def of(self, tool, proc):
        return self.by_pid.get(proc.pid)

    def exists(self, tool, conv):
        return conv not in self.missing


class World:
    def __init__(self, tmp_path, state=None):
        self.home = tmp_path / "home"
        self.home.mkdir(exist_ok=True)
        self.clock = Clock()
        self.known = Known({})
        self.procs = []
        self.state = state
        self.b = FakeBackend()
        self.r = self.recaller()

    def recaller(self):
        return Recaller(self.state, str(self.home), clock=self.clock, procs=lambda: self.procs,
                        args=lambda pid: next(p.args.split() for p in self.procs if p.pid == pid),
                        conversations=self.known, stagger=0)

    def folder(self, name):
        p = self.home / name
        p.mkdir(exist_ok=True)
        return os.path.realpath(p)

    def agent(self, sid, conv, tool="claude", args=None, cwd=None, **kw):
        n = 100 + len(self.procs)
        args = args or tool
        self.procs.append(Proc(n, n, n, f"ttys{n}", 0.0, args))
        self.known.by_pid[n] = (conv, None) if conv else None
        self.b.add(sid, job=tool, cmd=args, tty=f"/dev/ttys{n}", cwd=cwd or self.folder(sid), **kw)

    def look(self, times=1):
        for _ in range(times):
            asyncio.run(self.r.tick(self.b))
            self.clock.now += 30

    def restart(self):
        """iTerm2 is a new one, without tabs."""
        self.b, self.procs = FakeBackend(), []
        self.look()

    def items(self):
        return self.r.message()["items"]

    def reopen(self, *ids):
        return asyncio.run(self.r.reopen(self.b, list(ids) or [i["id"] for i in self.items()]))


@pytest.fixture
def w(tmp_path):
    return World(tmp_path)


# --- lost or closed? -------------------------------------------------------------

def test_after_a_restart_every_tab_is_offered_in_its_order(w):
    w.agent("S1", A, title="✳ fix")
    w.agent("S2", B, tool="codex", title="docs")
    w.b.add("S3", cwd=w.folder("infra"), title="zsh")
    w.look()
    assert w.items() == []
    w.restart()
    assert [(i["tool"], i["title"], i["exact"]) for i in w.items()] == [
        ("claude", "✳ fix", True), ("codex", "docs", True), ("shell", "zsh", True)]
    assert w.r.message()["seen"] == 1_000_000


def test_a_tab_closed_by_hand_is_not_offered(w):
    w.agent("S1", A)
    w.agent("S2", B)
    w.look()
    w.b.close("S1")
    w.look(int(GRACE / 30) + 2)
    w.restart()
    assert [i["id"] for i in w.items()] and len(w.items()) == 1
    assert w.reopen() == (1, [])
    assert B in w.b.new_tabs[0][1]


def test_tabs_that_die_one_by_one_during_the_shutdown_are_all_offered(w):
    w.agent("S1", A)
    w.agent("S2", B)
    w.look()
    s = w.b.sessions["S1"]          # the agent is ended first, its shell is still there
    s.job = s.cmd = "zsh"
    w.look()
    w.b.close("S2")
    w.look()
    w.restart()
    assert [i["exact"] for i in w.items()] == [True, True]
    assert {i["tool"] for i in w.items()} == {"claude"}


def test_an_agent_that_was_left_becomes_a_shell(w):
    w.agent("S1", A)
    w.look()
    s = w.b.sessions["S1"]
    s.job = s.cmd = "zsh"
    w.look(int(GRACE / 30) + 2)
    w.restart()
    assert [i["tool"] for i in w.items()] == ["shell"]


def test_a_new_connection_to_the_same_iterm_loses_nothing(w):
    w.agent("S1", A)
    w.agent("S2", B)
    w.look()
    w.b.close("S2")
    w.look()
    sessions, w.b = w.b.sessions, FakeBackend()
    w.b.sessions, w.b.window_sizes, w.b.window_order = sessions, {"w1": (80, 24)}, ["w1"]
    w.look()
    assert w.items() == [], "the closed one was closed by hand"


def test_window_restoration_brings_the_tab_back_without_its_agent(w):
    w.agent("S1", A)
    w.look()
    w.b, w.procs = FakeBackend(), []
    w.b.add("S1", cwd=w.folder("S1"))   # same session id, only a shell
    w.look()
    assert [i["tool"] for i in w.items()] == ["claude"]


def test_a_conversation_resumed_by_hand_leaves_the_list(w):
    w.agent("S1", A)
    w.agent("S2", B)
    w.look()
    w.restart()
    w.agent("X", A)
    w.look()
    assert len(w.items()) == 1


def test_a_shell_is_offered_unless_one_is_open_there_or_it_is_home(w):
    w.b.add("S1", cwd=w.folder("a"))
    w.b.add("S2", cwd=str(w.home))
    w.look()
    w.restart()
    assert [os.path.basename(i["cwd"]) for i in w.items()] == ["a"]
    w.b.add("X", cwd=w.folder("a"))
    w.look()
    assert w.items() == []


def test_a_second_restart_keeps_what_was_not_restored_yet(w):
    w.agent("S1", A)
    w.look()
    w.restart()
    w.agent("S2", B)
    w.look()
    w.restart()
    assert len(w.items()) == 2


def test_entries_expire(w):
    w.agent("S1", A)
    w.look()
    w.restart()
    w.clock.now += KEEP_FOR
    w.look()
    assert w.items() == []


def test_a_look_that_fails_changes_nothing(w):
    w.agent("S1", A)
    w.look()
    w.b = FakeBackend()
    w.b.fail_calls = True
    with pytest.raises(ItermUnavailable):
        w.look()
    assert w.items() == []
    w.b.fail_calls = False
    w.look()
    assert len(w.items()) == 1


def test_a_failed_lookup_keeps_the_known_conversation_of_that_process_only(w):
    w.agent("S1", A)
    w.look()
    w.known.by_pid.clear()
    w.look()
    assert w.r._open["S1"].conv == A
    p = w.procs[0]
    w.procs[0] = Proc(999, 999, 999, p.tty, 0.0, p.args)    # another agent in that tab
    w.look()
    assert w.r._open["S1"].conv is None


# --- opening ------------------------------------------------------------------------

def test_reopening_starts_the_agent_in_its_conversation(w):
    w.agent("S1", A, args="claude --dangerously-skip-permissions", color="#aa0000", name="Build")
    w.agent("S2", B, tool="codex", args="codex --yolo")
    w.agent("S3", C, tool="agy")
    w.b.add("S4", cwd=w.folder("infra"))
    w.look()
    w.restart()
    assert w.reopen() == (4, [])
    assert w.b.new_tabs == [
        (w.folder("S1"), f"claude --dangerously-skip-permissions --resume {A}\n"),
        (w.folder("S2"), f"codex --yolo resume {B}\n"),
        (w.folder("S3"), f"agy --conversation {C}\n"),
        (w.folder("infra"), "")]
    first = w.b.sessions["N1"]
    assert (first.color, first.title) == ("#aa0000", "Build")
    assert w.items() == []


@pytest.mark.parametrize("tool,args", [
    ("claude", f"claude --dangerously-skip-permissions --resume {A}"), ("codex", f"codex --yolo resume {A}"),
    ("agy", f"agy --conversation {A}")])
def test_a_second_crash_right_after_restoring_loses_nothing(w, tool, args):
    """The agent has noted nothing yet: Claude Code waits at its question about the folder, Codex idles."""
    w.agent("S1", A, tool=tool, args=args, color="#6fa1f1", name="lgp1")
    w.look()
    for _ in range(2):
        w.restart()
        assert [(i["title"], i["exact"]) for i in w.items()] == [("lgp1", True)]
        assert w.reopen() == (1, [])
        sid, typed = next(iter(w.b.sessions)), w.b.new_tabs[-1][1].strip()
        assert typed == args
        w.agent(sid, None, tool=tool, args=typed, cwd=w.folder("S1"), color="#6fa1f1", name="lgp1")
        w.look(2)
        assert (w.r._open[sid].conv, w.r._open[sid].color, w.r._open[sid].name) == (A, "#6fa1f1", "lgp1")


def shown(w):
    return [s.name or s.title for s in sorted(w.b.sessions.values(), key=lambda s: (w.b.window_order.index(s.window_key), s.tab))]


def named(w, *names):
    for n, name in enumerate(names):
        w.agent(f"S{name}", f"0000000{n}-2222-4222-8333-444444444444", name=name)


def test_tabs_come_back_in_their_old_order(w):
    named(w, "a", "b", "c", "d", "e")
    w.look()
    w.b, w.procs = FakeBackend(), []
    w.agent("X", None, name="new")                                        # opened by hand since
    w.agent("Y", "00000003-2222-4222-8333-444444444444", name="d")        # and d went on by hand
    w.look()
    ids = {i["title"]: i["id"] for i in w.items()}
    assert w.reopen(ids["c"], ids["e"]) == (2, [])
    assert shown(w) == ["new", "c", "d", "e"]
    assert w.reopen(ids["b"], ids["a"]) == (2, [])      # the rest later: it still finds its place
    assert shown(w) == ["new", "a", "b", "c", "d", "e"]


def test_the_order_survives_a_restart_of_the_helper(tmp_path):
    w = World(tmp_path, state=tmp_path / "recall.json")
    named(w, "a", "b", "c")
    w.look()
    w.restart()
    ids = {i["title"]: i["id"] for i in w.items()}
    w.reopen(ids["c"])
    w.r = w.recaller()
    w.reopen(ids["a"], ids["b"])
    assert shown(w) == ["a", "b", "c"]


def test_a_tab_that_cannot_be_moved_is_open_all_the_same(w):
    named(w, "a", "b")
    w.look()
    w.restart()
    ids = {i["title"]: i["id"] for i in w.items()}
    w.reopen(ids["b"])

    async def refuse(*_):
        raise RuntimeError
    w.b.move_tab = refuse
    assert w.reopen(ids["a"]) == (1, []) and shown(w) == ["b", "a"]


def test_tmux_windows_stay_in_their_session(w):
    e = Entry(id="1", tool="shell", title="t", cwd="/x", pos=(0, 0))
    w.b.add("S1"), w.b.add("S2")
    w.r._open = {"S1": recall.replace(e, was=(0, 5), group="one"), "S2": recall.replace(e, was=(0, 1), group="two")}
    asyncio.run(w.r._arrange(w.b, ["S2"]))
    assert [w.b.sessions[s].tab for s in ("S1", "S2")] == [0, 1]
    w.r._open["S2"] = recall.replace(w.r._open["S2"], group="one")
    asyncio.run(w.r._arrange(w.b, ["S2"]))
    assert [w.b.sessions[s].tab for s in ("S1", "S2")] == [1, 0]


def test_the_conversation_named_on_the_command_line():
    of = lambda tool, *words: recall.conv_in_args(tool, [tool, *words])
    assert of("claude", "--model", "x", "--resume", A) == of("claude", "-r", A) == of("claude", f"--resume={A}") == A
    assert of("codex", "--yolo", "resume", A) == of("codex", "resume", "--yolo", A) == A
    assert of("agy", "--conversation", A, "--mode", "plan") == A
    # A picker, a new branch of a conversation, a prompt that mentions one, another tool's way.
    assert of("claude", "--resume") is of("claude", "--resume", "name") is of("claude", "--resume", A, "--fork-session") is None
    assert of("claude", f"go on with --resume {A}") is of("claude", "--", "--resume", A) is of("claude", A) is None
    assert of("codex", A) is of("codex", "fork", A) is of("codex", "--yolo", "please resume", A) is None


def test_what_the_agent_noted_counts_more_than_its_command_line(w):
    w.agent("S1", B, args=f"claude --resume {A}")       # /clear or /resume since
    w.look()
    assert w.r._open["S1"].conv == B
    w.known.by_pid.clear()
    w.look()
    assert w.r._open["S1"].conv == B


def test_only_the_chosen_ones_open_and_nothing_twice(w):
    w.agent("S1", A)
    w.agent("S2", B)
    w.look()
    w.restart()
    one = w.items()[1]["id"]
    assert w.reopen(one, one, "unknown") == (1, [])
    assert w.reopen(one) == (0, [])
    assert len(w.b.new_tabs) == 1 and len(w.items()) == 1


def test_a_missing_folder_fails_alone_and_stays(w):
    w.agent("S1", A)
    w.agent("S2", B)
    w.look()
    w.restart()
    os.rmdir(w.home / "S1")
    opened, failed = w.reopen()
    assert opened == 1 and failed == [i["id"] for i in w.items()]


def test_a_lost_connection_keeps_the_rest(w):
    w.agent("S1", A)
    w.agent("S2", B)
    w.look()
    w.restart()
    new_tab = w.b.new_tab

    async def once(cwd, text):
        if w.b.new_tabs:
            raise ItermUnavailable("gone")
        return await new_tab(cwd, text)
    w.b.new_tab = once
    with pytest.raises(ItermUnavailable):
        w.reopen()
    assert len(w.items()) == 1


def entry(**kw):
    return Entry(**{"id": "x", "tool": "claude", "title": "t", "cwd": "/tmp", "pos": (0, 0), **kw})


def test_commands():
    assert command(entry(conv=A), known=False) == "claude", "nothing was said in it yet"
    assert command(entry(), known=False) == "claude --resume", "unknown: the agent's own list"
    assert command(entry(tool="codex"), known=False) == "codex resume"
    assert command(entry(tool="agy"), known=False) == "agy"
    assert command(entry(conv=A, flags=("--model", "claude-x[1m]")), known=True) == f"claude --model 'claude-x[1m]' --resume {A}"


def test_only_known_flags_with_harmless_values_are_kept():
    def kept(line):
        return kept_flags(os.path.basename(line.split()[0]), line.split())
    assert kept("claude --model=opus --resume abc --dangerously-skip-permissions") == [
        "--model", "opus", "--dangerously-skip-permissions"]
    assert kept("/opt/bin/codex --no-daemon --yolo -m gpt-6") == ["--no-daemon", "--yolo", "-m", "gpt-6"]
    assert kept(f"codex resume {A} --yolo") == ["--yolo"]
    assert kept("claude --continue --dangerously-skip-permissions fix it") == ["--dangerously-skip-permissions"]
    assert kept("agy --mode=accept-edits --dangerously-skip-permissions") == [
        "--mode", "accept-edits", "--dangerously-skip-permissions"]
    assert kept("claude --model $(id) --permission-mode --x --effort ;rm") == []


def test_a_flag_that_is_only_mentioned_gives_no_rights():
    bypass = "--dangerously-skip-permissions"
    assert kept_flags("claude", ["claude", f"what does {bypass} do?"]) == []
    assert kept_flags("claude", ["claude", "explain", bypass]) == []
    assert kept_flags("claude", ["claude", "--", bypass]) == []
    assert kept_flags("claude", ["claude", "--append-system-prompt", "x", bypass]) == []
    assert kept_flags("claude", ["claude", "--append-system-prompt", f"never use {bypass}", "--model", "opus"]) == []
    assert kept_flags("claude", ["claude", "--model", bypass]) == []


def test_next_to_an_unknown_option_the_agent_asks_as_usual():
    bypass = "--dangerously-skip-permissions"
    for rest in (["--disallowedTools", "Bash"], ["--settings=x.json"], ["go", "--disallowedTools", "Bash"],
                 ["--permission-mode", "$(x)"], ["--permission-mode", "bypassPermissions", "--x"]):
        assert kept_flags("claude", ["claude", "--model", "opus", bypass, *rest]) == ["--model", "opus"], rest
        if rest[0] != "go":
            assert bypass not in kept_flags("claude", ["claude", *rest, bypass]), rest
    assert kept_flags("codex", ["codex", "--yolo", "-c", "sandbox=x"]) == []
    # What held it back stays.
    assert kept_flags("codex", ["codex", "-s", "read-only", "-a", "untrusted", "-c", "a=b"]) == ["-s", "read-only", "-a", "untrusted"]
    assert kept_flags("codex", ["codex", "-s", "danger-full-access", "-a", "never", "-c", "a=b"]) == []
    assert kept_flags("claude", ["claude", "--permission-mode", "plan", "--tools", "Read"]) == ["--permission-mode", "plan"]


def test_a_folder_iterm_would_evaluate_is_never_opened(w):
    w.agent("S1", A, cwd=w.folder("a\\(user.x)"))
    w.agent("S2", B)
    os.symlink(w.folder("b\\(x)"), w.home / "link")
    w.agent("S3", C, cwd=str(w.home / "link"))
    w.look()
    w.restart()
    opened, failed = w.reopen()
    assert (opened, len(failed)) == (1, 2) and [t[0] for t in w.b.new_tabs] == [w.folder("S2")]


def test_the_backend_refuses_it_too():
    from leitstand_iterm.iterm_api import ItermBackend
    backend = ItermBackend(None, None, object())
    with pytest.raises(ValueError):
        asyncio.run(backend.new_tab("/tmp/a\\(x)", ""))


def test_real_arguments_keep_their_boundaries():
    raw = (3).to_bytes(4, sys.byteorder) + b"/bin/x\0\0\0\0claude\0a --yolo b\0--model\0HOME=/x\0"
    assert recall.split_procargs(raw) == ["claude", "a --yolo b", "--model"]
    child = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(20)", "two words", "--yolo"])
    try:
        for _ in range(100):        # until the new program has replaced the fork
            args = recall.real_args(child.pid)
            if args and args[-1] == "--yolo":
                break
            recall.time.sleep(0.02)
        assert args[1:] == ["-c", "import time; time.sleep(20)", "two words", "--yolo"]
    finally:
        child.kill()
        child.wait()
    assert not recall.real_args(child.pid)


# --- the state file -------------------------------------------------------------------

def test_the_state_survives_and_is_private(tmp_path):
    w = World(tmp_path, tmp_path / "recall.json")
    w.agent("S1", A, args="claude --model opus")
    w.look()
    assert stat.S_IMODE(w.state.stat().st_mode) == 0o600
    w.r = w.recaller()              # the Mac restarted, and the helper with it
    w.restart()
    assert len(w.items()) == 1
    w.r = w.recaller()
    assert w.reopen()[0] == 1
    assert w.b.new_tabs[0][1] == f"claude --model opus --resume {A}\n"
    w.r = w.recaller()
    assert w.items() == []


def test_a_broken_or_forged_state_file_starts_nothing(tmp_path):
    good = {"id": "a", "tool": "claude", "title": "t", "cwd": "/tmp", "pos": [0, 0], "conv": A, "flags": []}
    path = tmp_path / "recall.json"
    bad = [{**good, "conv": "x; rm -rf ~"}, {**good, "flags": ["--model", "$(id)"]}, {**good, "flags": ["--x"]},
           {**good, "tool": "bash"}, {**good, "cwd": 5}, {**good, "color": "red"}, {**good, "pos": []}, 7]
    path.write_text(json.dumps({"seen": 1, "open": {}, "lost": [good, *bad]}))
    assert len(Recaller(path, str(tmp_path)).message()["items"]) == 1
    for text in ("", "[]", "{", '{"seen":1}'):
        path.write_text(text)
        assert Recaller(path, str(tmp_path)).message()["items"] == []


def crashed(tmp_path, damage):
    """Two looks, then the Mac crashes and leaves the state file in this condition."""
    w = World(tmp_path, tmp_path / "recall.json")
    w.agent("S1", A)
    w.look()
    w.agent("S2", B)
    w.look()
    damage(w.state)
    w.r = w.recaller()
    return w


@pytest.mark.parametrize("damage", [
    lambda p: p.write_bytes(b""), lambda p: p.write_bytes(b"\0" * p.stat().st_size),
    lambda p: p.write_bytes(p.read_bytes()[:40]), lambda p: p.unlink()])
def test_a_state_file_damaged_by_a_crash_falls_back_to_the_one_before(tmp_path, damage, capfd):
    w = crashed(tmp_path, damage)
    assert "the state before it" in capfd.readouterr().err
    w.restart()
    assert [i["exact"] for i in w.items()] == [True]


def test_a_damaged_state_file_never_replaces_the_good_copy(tmp_path):
    w = crashed(tmp_path, lambda p: p.write_bytes(b""))
    w.look()                                    # saved again, once
    w.state.write_bytes(b"")                    # and the next crash
    w.r = w.recaller()
    w.restart()
    assert w.items()


def test_a_state_that_cannot_be_read_is_reported(tmp_path, capfd):
    path = tmp_path / "recall.json"
    Recaller(path, str(tmp_path))
    assert capfd.readouterr().err == ""         # the first start: nothing to report
    path.write_text("")
    Recaller(path, str(tmp_path))
    assert "cannot be read" in capfd.readouterr().err


def test_the_state_is_on_the_disk_before_it_takes_the_place_of_the_old_one(tmp_path, monkeypatch):
    done = []
    flush, move = recall._to_disk, os.replace
    monkeypatch.setattr(recall, "_to_disk", lambda fd: (done.append(("disk", os.fstat(fd).st_size > 0)), flush(fd)))
    monkeypatch.setattr(recall.os, "replace", lambda a, b: (done.append(("move", os.path.basename(b))), move(a, b)))
    w = World(tmp_path, tmp_path / "recall.json")
    w.agent("S1", A)
    w.look()
    assert done[:2] == [("disk", True), ("move", "recall.json")]


def test_a_state_file_deleted_meanwhile_is_written_again(tmp_path):
    w = World(tmp_path, tmp_path / "recall.json")
    w.agent("S1", A)
    w.look()
    w.state.unlink()
    w.agent("S2", B)
    w.look()
    assert len(json.loads(w.state.read_text())["open"]) == 2


def test_an_older_state_never_overwrites_a_newer_one(tmp_path):
    r = Recaller(tmp_path / "recall.json", str(tmp_path))
    r._write(2, '{"n": 2}')
    r._write(1, '{"n": 1}')
    assert json.loads((tmp_path / "recall.json").read_text()) == {"n": 2}


def test_unchanged_tabs_are_not_written_every_time(tmp_path):
    w = World(tmp_path, tmp_path / "recall.json")
    w.agent("S1", A)
    w.look()
    before = w.state.stat().st_mtime_ns
    w.look(3)
    assert w.state.stat().st_mtime_ns == before


# --- which conversation is it? ------------------------------------------------------------

def proc(pid=42, args="claude", started=1000.0):
    return Proc(pid, pid, pid, "ttys001", started, args)


def test_claude_names_its_conversation(tmp_path):
    d = tmp_path / ".claude/sessions"
    d.mkdir(parents=True)
    c = Conversations(tmp_path)
    assert c.of("claude", proc()) is None
    (d / "42.json").write_text(json.dumps({"pid": 42, "sessionId": A, "cwd": "/p"}))
    assert c.of("claude", proc()) == (A, "/p")
    (d / "42.json").write_text(json.dumps({"pid": 42, "sessionId": "../x", "cwd": "/p"}))
    assert c.of("claude", proc()) is None
    assert not c.exists("claude", A)
    (tmp_path / ".claude/projects/-p").mkdir(parents=True)
    (tmp_path / f".claude/projects/-p/{A}.jsonl").write_text("")
    assert c.exists("claude", A)


def codex_home(tmp_path):
    (tmp_path / ".codex/sessions/2026/12/29").mkdir(parents=True)
    db = sqlite3.connect(tmp_path / ".codex/logs_2.sqlite")
    db.execute("create table logs (id integer primary key autoincrement, ts integer, thread_id text, process_uuid text)")
    db.commit()

    def log(ts, thread, pid=42):
        db.execute("insert into logs (ts, thread_id, process_uuid) values (?,?,?)", (ts, thread, f"pid:{pid}:u"))
        db.commit()

    def rollout(thread, source="cli", cwd="/p"):
        (tmp_path / f".codex/sessions/2026/12/29/rollout-2026-12-29T10-00-00-{thread}.jsonl").write_text(
            json.dumps({"type": "session_meta", "payload": {"id": thread, "cwd": cwd, "source": source}}) + "\n")
    return log, rollout


def test_codex_conversation_comes_from_its_log(tmp_path):
    log, rollout = codex_home(tmp_path)
    c = Conversations(tmp_path)
    p = proc(args="codex")
    assert c.of("codex", p) is None
    log(1010, A)
    assert c.of("codex", p) == (A, None) and not c.exists("codex", A), "nothing said yet: a fresh one will do"
    rollout(A)
    log(1020, B, pid=43)
    assert c.of("codex", p) == (A, "/p")
    log(1030, B)                        # a sub-agent of the same process
    rollout(B, source={"subagent": {}})
    assert c.of("codex", p) == (A, "/p")
    log(1040, C)                        # /new, and nothing said yet
    assert c.of("codex", p) == (A, "/p")
    rollout(C, cwd="/q")
    assert c.of("codex", p) == (C, "/q")
    assert c.of("codex", proc(args="codex", started=5000.0)) is None, "an earlier process with that number"


def test_agy_conversation_is_the_database_it_holds_open(tmp_path, monkeypatch):
    monkeypatch.setattr(procs.sys, "platform", "darwin")    # by lsof; Linux reads /proc
    d = tmp_path / ".gemini/antigravity-cli/conversations"
    d.mkdir(parents=True)
    for i, conv in enumerate((A, B)):
        (d / f"{conv}.db").write_text("")
        os.utime(d / f"{conv}.db", (i + 1, i + 1))
    out = f"p42\nn/dev/null\nn{d}/{A}.db-wal\nn{d}/{B}.db\nn{d}/other.db\n"
    monkeypatch.setattr(procs.subprocess, "run", lambda *a, **k: subprocess.CompletedProcess(a, 0, out.encode()))
    c = Conversations(tmp_path)
    assert c.of("agy", proc(args="agy")) == (B, None)
    out = f"n{tmp_path}/.gemini/antigravity-cli/presence/{A}.lock\nn{d}/{B}.db\n"
    assert c.of("agy", proc(args="agy")) == (A, None), "the lock names the one on the screen"
    out = "n/dev/null\n"
    assert c.of("agy", proc(args="agy")) is None
    assert c.exists("agy", A) and not c.exists("agy", C)


def test_ps_output_and_the_foreground_agent():
    procs = parse_ps("  10  10  12 ttys001 01-02:03:04 -zsh\n  12  12  12 ttys001 05:06 claude --model opus\n"
                     "  11  11  12 ttys001 00:01 claude -p x\n  14 14 14 ttys002 00:01 claude\nrubbish\n", 200_000.0)
    assert len(procs) == 4 and procs[0].started == 200_000.0 - 93784 and procs[1].started == 200_000.0 - 306
    assert recall.agent_process(procs, "/dev/ttys001", "claude").pid == 12
    assert recall.agent_process(procs, "/dev/ttys001", "codex") is None
    assert recall.agent_process(procs, None, "claude") is None


@pytest.mark.skipif(sys.platform != "darwin", reason="ps as macOS has it")
def test_the_real_ps_is_understood():
    me = next(p for p in recall.processes() if p.pid == os.getpid())
    assert abs(me.started - recall.time.time()) < 86400 and me.args


# --- protocol, server, daemon -----------------------------------------------------------------

def test_requests():
    ok = protocol.parse_request('{"op":"recall","ids":["a"],"req":"r"}')
    assert ok == {"op": "recall", "ids": ["a"], "req": "r"}
    assert protocol.parse_request('{"op":"forget","req":"r"}') == {"op": "forget", "req": "r"}
    for bad in ('{"op":"recall","ids":["a"]}', '{"op":"recall","ids":[],"req":"r"}', '{"op":"recall","ids":[1],"req":"r"}',
                '{"op":"recall","ids":"a","req":"r"}', '{"op":"forget"}'):
        with pytest.raises(ProtocolError):
            protocol.parse_request(bad)


def test_the_phone_sees_the_list_restores_and_dismisses(w):
    w.agent("S1", A)
    w.agent("S2", B)
    w.look()
    w.restart()

    async def t():
        h = Harness(w.b, recaller=w.r)
        h.req(op="list")
        await h.until(lambda: h.ops("lost"))
        assert "recall" in h.out[0]["caps"]
        ids = [i["id"] for i in h.ops("lost")[0]["items"]]
        h.req(op="recall", ids=ids[:1], req="r1")
        await h.until(lambda: h.ops("recalled") and len(h.ops("lost")[-1]["items"]) == 1)
        assert h.ops("recalled") == [{"op": "recalled", "req": "r1", "opened": 1, "failed": 0}]
        h.req(op="forget", req="r2")
        await h.until(lambda: h.ops("forgotten") and h.ops("lost")[-1]["items"] == [])
        n = len(h.ops("lost"))
        await asyncio.sleep(0.2)
        assert len(h.ops("lost")) == n, "only when it changed"
        await h.eof()
    run(t())


def test_nothing_is_said_without_lost_tabs_or_without_the_daemon(w):
    async def t():
        for kw in ({"recaller": w.r}, {}):
            h = Harness(w.b, **kw)
            h.req(op="list")
            await h.until(lambda: h.ops("tabs"))
            await asyncio.sleep(0.15)
            assert h.ops("lost") == []
            h.req(op="recall", ids=["x"], req="r")
            await h.until(lambda: h.ops("recalled") or h.ops("error"))
            assert bool(h.ops("error")) is (not kw) and ("recall" in h.out[0]["caps"]) is bool(kw)
            await h.eof()
    run(t())


def test_the_daemon_looks_at_a_new_connection_right_away(w):
    async def t():
        async def connect():
            return w.b
        d = Daemon(connect, check_interval=0.01, recaller=w.r, recall_interval=60)
        w.agent("S1", A)
        d._backend = w.b
        loop = asyncio.ensure_future(d._recall_loop())
        for _ in range(100):
            await asyncio.sleep(0.01)
            if w.r._open:
                break
        w.b, w.procs = FakeBackend(), []
        d._backend = w.b
        for _ in range(100):
            await asyncio.sleep(0.01)
            if w.items():
                break
        loop.cancel()
        assert len(w.items()) == 1
    run(t())
