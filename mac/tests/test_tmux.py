"""The tmux backend: SGR parsing, argv construction, and the real thing against an isolated
tmux server (``-L leitstand-test-<uuid>``, never the default socket)."""
from __future__ import annotations

import asyncio
import json
import os
import shutil
import subprocess
import time
import uuid

import pytest

from leitstand_iterm import protocol, tmux_backend
from leitstand_iterm.iterm_api import ItermUnavailable, TabGone
from leitstand_iterm.protocol import Style
from leitstand_iterm.server import Server
from leitstand_iterm.tmux_backend import TmuxBackend, parse_cells, parse_lines

TMUX = shutil.which("tmux")
needs_tmux = pytest.mark.skipif(TMUX is None, reason="tmux not installed")


def run(coro, timeout=20):
    return asyncio.run(asyncio.wait_for(coro, timeout))


def cells(s):
    return parse_cells(s)[0]


# --- SGR parser ----------------------------------------------------------------

def test_plain_text_is_one_default_run():
    assert protocol.line(cells("abc")) == [{"t": "abc"}]


def test_sixteen_colours_and_reset():
    line = protocol.line(cells("\x1b[31mr\x1b[42mg\x1b[0mn\x1b[94mB\x1b[103mY"))
    assert line == [{"t": "r", "fg": 1}, {"t": "g", "fg": 1, "bg": 2}, {"t": "n"},
                    {"t": "B", "fg": 12}, {"t": "Y", "fg": 12, "bg": 11}]


def test_256_and_truecolour_semicolon_and_colon_forms():
    line = protocol.line(cells("\x1b[38;5;200ma\x1b[48;2;1;2;255mb\x1b[38:2::10:20:30mc\x1b[48:5:7md"))
    assert line == [{"t": "a", "fg": 200}, {"t": "b", "fg": 200, "bg": "#0102ff"},
                    {"t": "c", "fg": "#0a141e", "bg": "#0102ff"}, {"t": "d", "fg": "#0a141e", "bg": 7}]


def test_attributes_on_and_off():
    line = protocol.line(cells("\x1b[1;3;4;7ma\x1b[22mb\x1b[23mc\x1b[24md\x1b[27me\x1b[4:0mf"))
    assert line == [{"t": "a", "b": True, "i": True, "u": True, "r": True},
                    {"t": "b", "i": True, "u": True, "r": True},
                    {"t": "c", "u": True, "r": True}, {"t": "d", "r": True}, {"t": "ef"}]


def test_default_colours_39_49_and_empty_reset():
    line = protocol.line(cells("\x1b[31;41ma\x1b[39mb\x1b[49mc\x1b[1md\x1b[me"))
    assert line == [{"t": "a", "fg": 1, "bg": 1}, {"t": "b", "bg": 1}, {"t": "c"},
                    {"t": "d", "b": True}, {"t": "e"}]


def test_underline_colour_and_unknown_codes_do_not_leak():
    line = protocol.line(cells("\x1b[58;2;1;2;3;5;9ma\x1b[58:5:3mb"))
    assert line == [{"t": "ab"}]


def test_wide_character_is_one_cell_string():
    # tmux writes a wide character once (no padding cell); like the iTerm2 path it is one
    # run character that the app draws two columns wide.
    assert [c for c, _ in cells("a日本b")] == ["a", "日", "本", "b"]


def test_decomposed_umlaut_becomes_one_composed_cell():
    got = cells("Über é")
    assert [c for c, _ in got] == ["Ü", "b", "e", "r", " ", "é"]


def test_emoji_sequences_stay_in_one_cell():
    family = "\U0001f468‍\U0001f469‍\U0001f467"
    assert [c for c, _ in cells(f"{family}x❤️y")] == [family, "x", "❤️", "y"]


def test_osc_hyperlink_and_other_escapes_are_skipped():
    s = "\x1b]8;;https://e.x\x1b\\link\x1b]8;;\x07!\x1b[2Kz\x1b(B"
    assert "".join(c for c, _ in cells(s)) == "link!z"


def test_style_carries_over_line_ends():
    lines, text = parse_lines(["\x1b[31mred", "still red\x1b[0m", "plain"])
    assert lines == [[{"t": "red", "fg": 1}], [{"t": "still red", "fg": 1}], [{"t": "plain"}]]
    assert text == ["red", "still red", "plain"]


def test_trailing_default_blanks_are_dropped_but_coloured_ones_kept():
    assert protocol.line(cells("ab   ")) == [{"t": "ab"}]
    assert protocol.line(cells("a\x1b[41m  \x1b[49m  ")) == [{"t": "a"}, {"t": "  ", "bg": 1}]


# --- argv, never a shell -----------------------------------------------------------

class Recording(TmuxBackend):
    def __init__(self):
        super().__init__("tmux", ["-L", "x"])
        self.calls: list[tuple] = []
        self.looks = 0

    async def _run(self, *args, sid=None):
        self.calls.append(args)
        if args[0] == "list-sessions":
            return "5 $1\n9 $2\n"
        if args[0] in ("new-window", "new-session"):
            return "%7\n"
        if args[0] == "capture-pane":
            self.looks += 1
            return "$ \n" if self.looks > 2 else "\n"
        return ""


def test_argv_puts_socket_args_first_and_is_a_list():
    b = TmuxBackend("/opt/tmux", ["-L", "sock"])
    assert b.argv("kill-pane", "-t", "%1") == ["/opt/tmux", "-u", "-L", "sock", "kill-pane", "-t", "%1"]


def test_send_text_is_hex_bytes_in_chunks():
    b = Recording()
    text = "a\r\x1b[200~ü\x00" + "x" * 3000
    run(b.send_text("%3", text))
    data = text.encode()
    sent = b"".join(bytes(int(h, 16) for h in c[4:]) for c in b.calls)
    assert sent == data
    assert all(c[:4] == ("send-keys", "-t", "%3", "-H") for c in b.calls)
    assert len(b.calls) == -(-len(data) // tmux_backend.SEND_CHUNK)


def test_new_tab_targets_the_most_recent_session_escapes_hash_and_types_enter():
    b = Recording()
    sid = run(b.new_tab("/home/m/a #{x} 'q\"", "claude\n"))
    assert sid == "%7"
    assert b.calls[1] == ("new-window", "-t", "$2:", "-c", "/home/m/a ##{x} 'q\"", "-P", "-F", "#{pane_id}")
    # Nothing is typed before the shell shows its prompt: some would throw it away.
    assert [c[0] for c in b.calls[2:]] == ["capture-pane"] * 3 + ["send-keys"]
    assert b.calls[-1] == ("send-keys", "-t", "%7", "-H", *("%02x" % c for c in b"claude\r"))


def test_rename_escapes_formats():
    b = Recording()
    run(b.rename_session("%1", "a#{pane_id}"))
    assert b.calls == [("rename-window", "-t", "%1", "a##{pane_id}")]


def test_subprocess_is_exec_not_shell(monkeypatch):
    seen = {}

    async def fake_exec(*argv, **kw):
        seen["argv"] = argv
        seen["kw"] = kw
        raise FileNotFoundError

    monkeypatch.setattr(asyncio, "create_subprocess_exec", fake_exec)
    with pytest.raises(ItermUnavailable, match="tmux is not installed"):
        run(TmuxBackend("tmux", ["-L", "s"]).version())
    assert seen["argv"] == ("tmux", "-u", "-L", "s", "-V")
    assert "shell" not in seen["kw"]


def test_connect_without_tmux_is_unavailable():
    with pytest.raises(ItermUnavailable, match="tmux is not installed"):
        run(TmuxBackend.connect(tmux="/nonexistent/tmux-xyz"))


def test_title_prefers_a_given_name_then_the_program_title():
    base = {"automatic-rename": "1", "window_name": "zsh", "pane_title": "host", "host": "host.lan",
            "host_short": "host"}
    assert TmuxBackend._title(base) == "zsh"
    assert TmuxBackend._title({**base, "pane_title": "✳ Claude Code"}) == "✳ Claude Code"
    assert TmuxBackend._title({**base, "pane_title": "✳ Claude Code", "automatic-rename": "0",
                               "window_name": "api"}) == "api"


# --- against a real, isolated tmux server --------------------------------------------

SHELL = "env -i PATH=/usr/bin:/bin HOME=/tmp LC_ALL=en_US.UTF-8 PS1='$ ' ENV= /bin/sh"


@pytest.fixture
def tmux_server():
    """An isolated tmux server; killed afterwards. Yields its socket args."""
    name = f"leitstand-test-{uuid.uuid4().hex[:12]}"
    args = ["-L", name, "-f", "/dev/null"]
    try:
        yield args
    finally:
        subprocess.run([TMUX, "-L", name, "kill-server"], capture_output=True)
        sock = os.path.join(os.environ.get("TMUX_TMPDIR", "/tmp"), f"tmux-{os.getuid()}", name)
        if os.path.basename(sock).startswith("leitstand-test-"):
            try:
                os.unlink(sock)  # kill-server leaves the socket file behind
            except OSError:
                pass


def tm(args, *cmd):
    return subprocess.run([TMUX, *args, *cmd], capture_output=True, text=True, check=True).stdout


def start(args, command=SHELL, cols=60, rows=10, name="t"):
    pid = tm(args, "new-session", "-d", "-s", name, "-x", str(cols), "-y", str(rows),
             "-P", "-F", "#{pane_id}", command).strip()
    for _ in range(60):     # a shell may throw away what is typed before its prompt
        if command != SHELL:
            break
        if tm(args, "capture-pane", "-p", "-t", pid).strip():
            time.sleep(0.2)
            break
        time.sleep(0.05)
    return pid


def needs_size(args, cols=60, rows=10):
    """Rocky Linux' tmux 3.2a ignores -x/-y of a detached session (resizing a window works)."""
    if tm(args, "list-windows", "-a", "-F", "#{window_width} #{window_height}").split() != [str(cols), str(rows)]:
        pytest.skip("this tmux does not start a session in a given size")


async def wait_for(pred, timeout=5.0):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        got = await pred()
        if got:
            return got
        await asyncio.sleep(0.05)
    raise AssertionError("timeout")


async def screen_has(b, sid, needle):
    async def check():
        s = await b.screen(sid)
        return s if any(needle in t for t in s.text) else None
    return await wait_for(check)


@needs_tmux
def test_list_tabs_sees_the_pane(tmux_server):
    pid = start(tmux_server)
    needs_size(tmux_server)

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        tabs = await b.list_tabs()
        assert [x.id for x in tabs] == [pid]
        tab = tabs[0]
        assert (tab.window, tab.tab, tab.cols, tab.rows) == (0, 0, 60, 10)
        assert tab.window_key.startswith("@")
        assert tab.cwd and tab.job_name and tab.command_line
    run(t())


@needs_tmux
def test_list_tabs_without_a_server_is_empty(tmux_server):
    assert run(TmuxBackend(TMUX, tmux_server).list_tabs()) == []


@needs_tmux
def test_screen_shows_colours_umlauts_and_the_cursor(tmux_server):
    pid = start(tmux_server)
    needs_size(tmux_server)

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        await b.send_text(pid, "printf '\\033[1;31mRED\\033[0m U\\314\\210ber 日本\\n'\r")
        # "RED" alone is on the screen as soon as the command is typed: wait for its output and
        # for the prompt after it.
        async def printed():
            text = (await b.screen(pid)).text
            row = next((k for k, line in enumerate(text) if line.startswith("RED")), None)
            return row is not None and row + 1 < len(text) and text[row + 1].startswith("$")
        await wait_for(printed)
        s = await b.screen(pid)
        i = next(k for k, line in enumerate(s.text) if line.startswith("RED"))
        assert s.lines[i][0] == {"t": "RED", "fg": 1, "b": True}
        assert "".join(r["t"] for r in s.lines[i]) == "RED Über 日本"
        assert (s.cols, s.rows) == (60, 10) and len(s.lines) == 10
        assert s.cursor == (2, i + 1)  # after "$ " on the next prompt line
    run(t())


@needs_tmux
def test_send_text_delivers_the_exact_bytes(tmux_server, tmp_path):
    out = tmp_path / "bytes"
    payload = "\x1b[200~ä\r\x03\x7f\x1b[201~\t\nA\x00Z"
    n = len(payload.encode())
    pid = start(tmux_server, f"/bin/sh -c 'stty raw -echo; head -c {n} > {out}'")

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        await asyncio.sleep(0.3)  # stty must run before the bytes arrive
        await b.send_text(pid, payload)
        await wait_for(lambda: _done(out, n))
    run(t())
    assert out.read_bytes() == payload.encode()


async def _done(path, n):
    return path.exists() and path.stat().st_size >= n


@needs_tmux
def test_carriage_return_runs_the_command(tmux_server):
    pid = start(tmux_server)

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        await b.send_text(pid, "echo $((6*7))\r")
        await screen_has(b, pid, "42")
    run(t())


@needs_tmux
def test_history_includes_scrollback(tmux_server):
    pid = start(tmux_server, rows=5)

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        await b.send_text(pid, "for i in 1 2 3 4 5 6 7 8 9; do echo line$i; done\r")
        await screen_has(b, pid, "line9")
        hist = await b.history(pid, 40)
        text = ["".join(r["t"] for r in line) for line in hist]
        assert "line1" in text and "line9" in text
        assert len(await b.history(pid, 3)) == 3
    run(t())


@needs_tmux
def test_new_tab_starts_in_an_awkward_folder(tmux_server, tmp_path):
    folder = tmp_path / "a b 'q' \"d\" #{pane_id} ##"
    folder.mkdir()
    start(tmux_server)

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        sid = await b.new_tab(str(folder), "echo DONE-$((40+2))\n")
        # The typed command ran (only its output has the 42) …
        await screen_has(b, sid, "DONE-42")
        # … and tmux reports the pane's folder exactly (no format expansion of '#').
        tab = next(x for x in await b.list_tabs() if x.id == sid)
        assert os.path.realpath(tab.cwd) == os.path.realpath(folder)
    run(t())


@needs_tmux
def test_new_tab_without_any_session_creates_one(tmux_server, tmp_path):
    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        sid = await b.new_tab(str(tmp_path), "")
        tabs = await b.list_tabs()
        assert [x.id for x in tabs] == [sid]
    run(t())
    assert tm(tmux_server, "list-sessions", "-F", "#{session_name}").split() == ["leitstand"]


@needs_tmux
def test_rename_and_close(tmux_server):
    pid = start(tmux_server)

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        other = await b.new_tab("/tmp", "")
        await b.rename_session(pid, "api #{pane_id}")
        tabs = {x.id: x for x in await b.list_tabs()}
        assert tabs[pid].title == "api #{pane_id}"
        await b.close_session(other)
        assert [x.id for x in await b.list_tabs()] == [pid]
        with pytest.raises(TabGone):
            await b.close_session(other)
    run(t())


@needs_tmux
def test_killed_pane_raises_tab_gone_and_ends_the_watch(tmux_server):
    pid = start(tmux_server)
    start(tmux_server, name="keep")  # the server stays up

    async def t():
        b = TmuxBackend(TMUX, tmux_server, watch_interval=0.05)
        changes = []
        watch = asyncio.ensure_future(b.watch_screen(pid, lambda: changes.append(1)))
        await wait_for(lambda: _true(changes))
        await b.send_text(pid, "echo hi\r")
        await wait_for(lambda: _true(len(changes) >= 2))
        tm(tmux_server, "kill-pane", "-t", pid)
        with pytest.raises(TabGone):
            await asyncio.wait_for(watch, 5)
        for op in (b.screen(pid), b.send_text(pid, "x"), b.history(pid, 5), b.window_key(pid)):
            with pytest.raises(TabGone):
                await op
    run(t())


async def _true(v):
    return bool(v)


@needs_tmux
def test_watch_is_cancellable(tmux_server):
    pid = start(tmux_server)

    async def t():
        b = TmuxBackend(TMUX, tmux_server, watch_interval=0.05)
        watch = asyncio.ensure_future(b.watch_screen(pid, lambda: None))
        await asyncio.sleep(0.2)
        watch.cancel()
        with pytest.raises(asyncio.CancelledError):
            await watch
    run(t())


@needs_tmux
def test_resize_and_restore(tmux_server):
    pid = start(tmux_server, cols=60, rows=10)
    needs_size(tmux_server)

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        key = await b.window_key(pid)
        frame = await b.get_frame(key)
        assert frame == (60, 10, None)
        await b.set_grid_size(pid, 40, 6)
        s = await b.screen(pid)
        assert (s.cols, s.rows) == (40, 6)
        # A second helper asking now still gets the original size.
        assert await TmuxBackend(TMUX, tmux_server).get_frame(key) == (60, 10, None)
        await b.set_frame(key, frame)
        s = await b.screen(pid)
        assert (s.cols, s.rows) == (60, 10)
        assert tm(tmux_server, "show-options", "-w", "-q", "-v", "-t", key, "window-size").strip() == ""
        assert tm(tmux_server, "show-options", "-w", "-q", "-v", "-t", key, "@leitstand-orig").strip() == ""
        await b.set_frame("@999", frame)  # a window that is gone: nothing to do
    run(t())


@needs_tmux
def test_server_on_tmux_says_hello_and_lists_the_pane(tmux_server):
    pid = start(tmux_server)
    needs_size(tmux_server)

    async def t():
        b = await TmuxBackend.connect(TMUX, tmux_server)
        out: list[dict] = []
        reader = asyncio.StreamReader()
        server = Server(b, lambda m: out.append(json.loads(json.dumps(m))), poll_interval=0.05)
        task = asyncio.ensure_future(server.run(reader))
        reader.feed_data(b'{"op":"list"}\n')
        await wait_for(lambda: _true([m for m in out if m["op"] == "tabs"]))
        reader.feed_data(json.dumps({"op": "watch", "id": pid}).encode() + b"\n")
        await wait_for(lambda: _true([m for m in out if m["op"] == "frame"]))
        reader.feed_data(json.dumps({"op": "resize", "id": pid, "cols": 30, "rows": 5}).encode() + b"\n")
        await wait_for(lambda: _true([m for m in out if m["op"] == "resized"]))
        reader.feed_eof()
        assert await asyncio.wait_for(task, 5) == 0
        hello = out[0]
        assert hello["op"] == "hello" and hello["backend"] == "tmux" and hello["iterm"] == ""
        assert hello["tmux"].startswith("tmux ")
        tabs = [m for m in out if m["op"] == "tabs"][0]["tabs"]
        assert [x["id"] for x in tabs] == [pid] and tabs[0]["tool"] == "shell"
        # EOF restored the window.
        assert (await b.screen(pid)).cols == 60
    run(t())


@needs_tmux
def test_serve_tmux_entry_point(tmux_server):
    """`serve --tmux` as a process: hello on stdout, list answers, EOF ends it."""
    start(tmux_server)
    path = tmux_server[1]
    env = {**os.environ, "LEITSTAND_TMUX_SOCKET": _socket_path(path)}
    p = subprocess.run([os.sys.executable, "-m", "leitstand_iterm", "serve", "--tmux"],
                       input=b'{"op":"list"}\n', capture_output=True, env=env, timeout=20,
                       cwd=os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    msgs = [json.loads(line) for line in p.stdout.decode().splitlines()]
    assert p.returncode == 0
    assert msgs[0]["backend"] == "tmux"
    assert any(m["op"] == "tabs" and len(m["tabs"]) == 1 for m in msgs)


def _socket_path(name):
    return tm(["-L", name], "display-message", "-p", "#{socket_path}").strip()


# --- entry point ---------------------------------------------------------------------

def test_serve_off_macos_runs_tmux_in_process(monkeypatch):
    from leitstand_iterm import __main__ as entry, linux
    monkeypatch.setattr(linux, "ensure_daemon", lambda path: False)
    seen = []

    async def fake_serve(connect=None):
        seen.append(connect)
        return 0

    monkeypatch.setattr(entry, "_serve_direct", fake_serve)
    monkeypatch.setattr(entry, "proxy", lambda path: pytest.fail("no daemon proxy off macOS"))
    monkeypatch.setattr(entry.sys, "platform", "linux")
    assert entry.main(["serve"]) == 0
    assert entry.main(["serve", "--tmux"]) == 0
    assert seen == [entry._connect_tmux, entry._connect_tmux]


def test_the_tmux_daemon_keeps_its_notes_apart_from_iterm2s_on_a_mac(tmp_path):
    from leitstand_iterm import __main__ as entry
    assert entry._tmux_state(tmp_path, "linux") == (tmp_path / "keep.json", tmp_path / "recall.json")
    assert entry._tmux_state(tmp_path, "darwin") == (tmp_path / "keep-tmux.json", tmp_path / "recall-tmux.json")


def test_no_test_sees_the_real_home():
    import pwd
    from leitstand_iterm import daemon, linux
    real = pwd.getpwuid(os.getuid()).pw_dir + "/.local"
    assert not str(linux.socket_path()).startswith(real)
    assert not str(daemon.socket_path()).startswith(real)


def test_serve_on_macos_still_pipes_to_the_daemon(monkeypatch):
    from leitstand_iterm import __main__ as entry
    monkeypatch.setattr(entry, "proxy", lambda path: 7)
    monkeypatch.setattr(entry.sys, "platform", "darwin")
    assert entry.main(["serve"]) == 7


def test_serve_tmux_without_tmux_answers_unavailable_and_exits_3():
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    p = subprocess.run([os.sys.executable, "-m", "leitstand_iterm", "serve", "--tmux"],
                       input=b"", capture_output=True, timeout=20, cwd=root,
                       env={"PATH": "/nonexistent", "HOME": os.environ.get("HOME", "/tmp")})
    assert p.returncode == 3
    assert json.loads(p.stdout.decode().splitlines()[0]) == {
        "op": "error", "code": "iterm_unavailable", "message": "tmux is not installed"}


def test_nothing_imports_iterm2_at_import_time():
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    code = ("import sys, leitstand_iterm.__main__, leitstand_iterm.daemon, leitstand_iterm.server;"
            "print('iterm2' in sys.modules, 'websockets' in sys.modules)")
    out = subprocess.run([os.sys.executable, "-c", code], capture_output=True, text=True,
                         cwd=root, check=True).stdout
    assert out.split() == ["False", "False"]


@needs_tmux
def test_move_reorders_windows(tmux_server):
    first = start(tmux_server)

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        second = await b.new_tab("/tmp", "")
        def order(tabs):
            return [x.id for x in sorted(tabs, key=lambda x: (x.window, x.tab))]
        assert order(await b.list_tabs()) == [first, second]
        await b.move_tab(second, first, before=True)
        assert order(await b.list_tabs()) == [second, first]
        await b.move_tab(second, first, before=False)
        assert order(await b.list_tabs()) == [first, second]
    run(t())


@needs_tmux
def test_tab_color_is_kept_on_the_window(tmux_server):
    pid = start(tmux_server)

    async def t():
        b = TmuxBackend(TMUX, tmux_server)
        assert (await b.list_tabs())[0].color is None
        await b.set_tab_color(pid, "#ebaf5a")
        assert (await b.list_tabs())[0].color == "#ebaf5a"
        assert "bg=#ebaf5a" in tm(tmux_server, "show-options", "-w", "-t", pid, "window-status-style")
        await b.set_tab_color(pid, None)
        assert (await b.list_tabs())[0].color is None
    run(t())
