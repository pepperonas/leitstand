"""Project folders (`dirs`) and starting a command in a new tab (`launch`)."""
import asyncio
import os
import stat
import subprocess
import sys
from types import SimpleNamespace

import pytest

from leitstand_iterm import paths
from leitstand_iterm.iterm_api import ItermBackend
from leitstand_iterm.protocol import ProtocolError

from fake_backend import FakeBackend
from test_server import Harness, run


@pytest.fixture
def home(tmp_path):
    h = tmp_path / "home"
    h.mkdir()
    return h


def code_of(fn, *a):
    with pytest.raises(ProtocolError) as e:
        fn(*a)
    return e.value.code


# --- paths ------------------------------------------------------------------

def test_tilde_and_symlinks_are_resolved_inside_home(home):
    (home / "claude").mkdir()
    real = os.path.realpath(home)
    assert paths.resolve_dir("~", str(home)) == real
    assert paths.resolve_dir("~/claude", str(home)) == os.path.join(real, "claude")
    assert paths.resolve_dir(str(home / "claude" / ".." / "claude"), str(home)) == os.path.join(real, "claude")


def test_outside_home_is_refused(home, tmp_path):
    (tmp_path / "elsewhere").mkdir()
    assert code_of(paths.resolve_dir, str(tmp_path / "elsewhere"), str(home)) == "outside_home"
    assert code_of(paths.resolve_dir, "~/..", str(home)) == "outside_home"
    assert code_of(paths.resolve_dir, "/", str(home)) == "outside_home"
    # A sibling whose name starts like home is not inside it.
    (tmp_path / "home2").mkdir()
    assert code_of(paths.resolve_dir, str(tmp_path / "home2"), str(home)) == "outside_home"


def test_symlink_inside_home_pointing_outside_is_refused(home, tmp_path):
    (tmp_path / "secret").mkdir()
    os.symlink(tmp_path / "secret", home / "escape")
    assert code_of(paths.resolve_dir, "~/escape", str(home)) == "outside_home"
    # ...and it is not listed.
    _, entries, _ = paths.list_dirs("~", str(home))
    assert [n for n, _ in entries] == []


def test_missing_or_file_is_no_such_dir(home):
    (home / "file.txt").write_text("x")
    assert code_of(paths.resolve_dir, "~/nope", str(home)) == "no_such_dir"
    assert code_of(paths.resolve_dir, "~/file.txt", str(home)) == "no_such_dir"


@pytest.mark.parametrize("bad", ["", "relative/path", "~other/x", "~/a\x00b", "~/a\nb", "~/a\x15b", "~/a\x1bb",
                                 "~/a\u202eb", "~/a\u200bb", "~/a\udcffb", "~/a\ud800b"])
def test_malformed_paths_are_bad_requests(home, bad):
    assert code_of(paths.resolve_dir, bad, str(home)) == "bad_request"


def test_non_string_path_is_bad_request(home):
    assert code_of(paths.resolve_dir, 5, str(home)) == "bad_request"


def test_awkward_but_printable_names_are_accepted(home):
    for n in ["with space", "a'; rm -rf ~; '", 'dq"x', "$HOME", "semi;colon", "-dash", "Ünïcødé ✓", "`id`"]:
        (home / n).mkdir()
        assert paths.resolve_dir(str(home / n), str(home)) == os.path.join(os.path.realpath(home), n)


def test_list_only_direct_visible_dirs_sorted_case_insensitively(home):
    for d in ["beta", "Alpha", "gamma", ".hidden", "zeta/inner"]:
        (home / d).mkdir(parents=True)
    (home / "file").write_text("x")
    os.symlink(home / "gamma", home / "Link")
    base, entries, truncated = paths.list_dirs("~", str(home))
    real = os.path.realpath(home)
    assert base == real
    assert entries == [(n, os.path.join(real, n)) for n in ["Alpha", "beta", "gamma", "Link", "zeta"]]
    assert truncated is False


@pytest.mark.skipif(not hasattr(os, "chflags"), reason="BSD file flags only")
def test_finder_hidden_dirs_are_left_out(home):
    (home / "Library").mkdir()
    (home / "Projects").mkdir()
    os.chflags(home / "Library", stat.UF_HIDDEN)
    _, entries, _ = paths.list_dirs("~", str(home))
    assert [n for n, _ in entries] == ["Projects"]


def test_names_with_control_or_format_characters_are_not_listed(home):
    (home / "ok").mkdir()
    (home / "two\nlines").mkdir()
    (home / "kill\x15line").mkdir()
    (home / "evil\u202etxt.exe").mkdir()
    (home / "zero\u200bwidth").mkdir()
    _, entries, _ = paths.list_dirs("~", str(home))
    assert [n for n, _ in entries] == ["ok"]


def test_at_most_500_dirs(home):
    for i in range(510):
        (home / f"d{i:04d}").mkdir()
    _, entries, truncated = paths.list_dirs("~", str(home))
    assert truncated is True
    assert len(entries) == 500
    assert entries[0][0] == "d0000" and entries[-1][0] == "d0499"


def test_exactly_500_is_not_truncated(home):
    for i in range(500):
        (home / f"d{i:04d}").mkdir()
    _, entries, truncated = paths.list_dirs("~", str(home))
    assert len(entries) == 500 and truncated is False


def test_typed_text_is_only_the_command():
    assert paths.typed_text("claude --dangerously-skip-permissions") == "claude --dangerously-skip-permissions\n"
    assert paths.typed_text("") == ""
    assert paths.typed_text("   ") == ""


@pytest.mark.parametrize("cmd", ["x" * 501, "claude\n", "a\rb", "a\x1b[2Jb", "a\x03", "a\x7f", "a\x85b"])
def test_command_rules(cmd):
    with pytest.raises(ProtocolError) as e:
        paths.check_command(cmd)
    assert e.value.code == "bad_request"


def test_command_limit_is_inclusive():
    assert paths.check_command("x" * 500) == "x" * 500
    assert paths.check_command("") == ""


def test_create_dir_creates_single_and_nested_folders_inside_home(home):
    real = os.path.realpath(home)
    created = paths.create_dir("~", "claude/new-app", str(home))
    assert created == os.path.join(real, "claude", "new-app")
    assert os.path.isdir(created)
    # Idempotent when the directory already exists.
    assert paths.create_dir("~/claude", "new-app", str(home)) == created


@pytest.mark.parametrize("bad", ["", "   ", ".", "..", "../escape", "a/../b", ".hidden", "a/.secret",
                                 "/abs", "~/sub", "back\\slash", "ctrl\nchar", "x" * 201])
def test_create_dir_rejects_unsafe_names(home, bad):
    assert code_of(paths.create_dir, "~", bad, str(home)) == "bad_request"


def test_create_dir_refuses_existing_file(home):
    (home / "taken").write_text("hi")
    assert code_of(paths.create_dir, "~", "taken", str(home)) == "already_exists"


def test_server_mkdir_creates_folder_and_echoes_req(home):
    async def t():
        (home / "claude").mkdir()
        h = harness(home)
        h.req(op="mkdir", parent="~/claude", name="demo-proj", req="m1")
        await h.until(lambda: h.ops("mkdir"))
        expected = os.path.join(os.path.realpath(home), "claude", "demo-proj")
        assert h.ops("mkdir")[0] == {"op": "mkdir", "req": "m1", "path": expected}
        assert os.path.isdir(expected)
        await h.eof()
    run(t())


# --- server -----------------------------------------------------------------

def harness(home, **kw):
    return Harness(FakeBackend(), home=str(home), **kw)


def test_hello_advertises_caps(home):
    async def t():
        h = harness(home)
        await h.until(lambda: h.out)
        assert h.out[0]["caps"] == ["dirs", "launch", "mkdir", "rename", "close", "move", "color", "usage", "update", "pace", "recap", "image", "ledger"]
        await h.eof()
    run(t())


def test_dirs_reply_echoes_req(home):
    async def t():
        (home / "claude").mkdir()
        h = harness(home)
        h.req(op="dirs", base="~", req="r1")
        await h.until(lambda: h.ops("dirs"))
        real = os.path.realpath(home)
        assert h.ops("dirs")[0] == {"op": "dirs", "req": "r1", "base": real,
                                    "dirs": [{"name": "claude", "path": os.path.join(real, "claude")}]}
        await h.eof()
    run(t())


def test_dirs_reply_says_when_it_was_cut(home):
    async def t():
        for i in range(501):
            (home / f"d{i:04d}").mkdir()
        h = harness(home)
        h.req(op="dirs", base="~", req="r1")
        await h.until(lambda: h.ops("dirs"))
        reply = h.ops("dirs")[0]
        assert reply["truncated"] is True and len(reply["dirs"]) == 500
        await h.eof()
    run(t())


@pytest.mark.parametrize("base,code", [("/", "outside_home"), ("~/nope", "no_such_dir"), ("rel", "bad_request")])
def test_dirs_errors_carry_req(home, base, code):
    async def t():
        h = harness(home)
        h.req(op="dirs", base=base, req="r9")
        await h.until(lambda: h.ops("error"))
        err = h.ops("error")[0]
        assert err["code"] == code and err["req"] == "r9"
        await h.eof()
    run(t())


def test_launch_opens_a_new_tab_in_the_folder_and_types_only_the_command(home):
    async def t():
        d = home / "a'; rm -rf ~; '"
        d.mkdir()
        b = FakeBackend()
        b.add("S1")
        h = Harness(b, home=str(home))
        h.req(op="launch", cwd=str(d), command="codex --dangerously-bypass-approvals-and-sandbox", req="L1")
        await h.until(lambda: h.ops("launched"))
        launched = h.ops("launched")[0]
        assert launched["req"] == "L1" and launched["id"] != "S1" and launched["id"] in b.sessions
        assert b.sessions["S1"].sent == []
        real = os.path.realpath(d)
        assert b.new_tabs == [(real, "codex --dangerously-bypass-approvals-and-sandbox\n")]
        assert b.sessions[launched["id"]].cwd == real
        typed = b.sessions[launched["id"]].sent
        assert typed == ["codex --dangerously-bypass-approvals-and-sandbox\n"]
        assert all(real not in t and "rm -rf" not in t for t in typed)
        await h.eof()
    run(t())


def test_launch_with_no_window_open_creates_one(home):
    async def t():
        b = FakeBackend()
        h = Harness(b, home=str(home))
        h.req(op="launch", cwd="~", command="", req="L1")
        await h.until(lambda: h.ops("launched"))
        assert h.ops("launched")[0]["id"] in b.sessions
        assert b.new_tabs == [(os.path.realpath(home), "")]
        assert b.sessions[h.ops("launched")[0]["id"]].sent == []
        await h.eof()
    run(t())


@pytest.mark.parametrize("msg,code", [
    ({"cwd": "/", "command": "x"}, "outside_home"),
    ({"cwd": "~/gone", "command": "x"}, "no_such_dir"),
    ({"cwd": "~", "command": "x\ny"}, "bad_request"),
    ({"cwd": "~", "command": "x" * 501}, "bad_request"),
    ({"cwd": "~", "command": 3}, "bad_request"),
    ({"cwd": "~/a\nb", "command": "x"}, "bad_request"),
])
def test_launch_refusals_carry_req_and_open_nothing(home, msg, code):
    async def t():
        b = FakeBackend()
        h = Harness(b, home=str(home))
        h.req(op="launch", req="L7", **msg)
        await h.until(lambda: h.ops("error"))
        err = h.ops("error")[0]
        assert err["code"] == code and err["req"] == "L7"
        assert b.new_tabs == []
        await h.eof()
    run(t())


def test_launch_needs_req(home):
    async def t():
        b = FakeBackend()
        h = Harness(b, home=str(home))
        h.req(op="launch", cwd="~", command="")
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0]["code"] == "bad_request"
        assert b.new_tabs == []
        await h.eof()
    run(t())


def test_new_tab_failure_is_internal_with_req(home):
    async def t():
        b = FakeBackend()
        b.fail_new_tab = True
        h = Harness(b, home=str(home))
        h.req(op="launch", cwd="~", command="", req="L2")
        await h.until(lambda: h.ops("error"))
        assert h.ops("error")[0] == {"op": "error", "code": "internal", "message": "RuntimeError", "req": "L2"}
        await h.eof()
    run(t())


# --- the real backend against a stand-in of the iterm2 library ----------------
# Windows, tabs and sessions are stand-ins; LocalWriteOnlyProfile and InitialWorkingDirectory are the
# installed library's own classes, so the profile keys are the real ones.

import json
import warnings

with warnings.catch_warnings():
    warnings.simplefilter("ignore", DeprecationWarning)  # websockets' legacy API, inside iterm2
    try:
        import iterm2 as real_iterm2
    except ImportError:         # only installed on macOS
        real_iterm2 = None


class _Session:
    def __init__(self, sid):
        self.session_id = sid
        self.sent = []
        self.closed = False

    async def async_send_text(self, text):
        self.sent.append(text)

    async def async_close(self, force=False):
        self.closed = True


class _Tab:
    def __init__(self, sid, extra=0, profile=None):
        self.sessions = [_Session(sid)] + [_Session(f"{sid}-split{i}") for i in range(extra)]
        self.current_session = self.sessions[0]
        self.profile = profile


class _Window:
    def __init__(self, sid, extra=0, profile=None):
        self.current_tab = _Tab(sid, extra, profile)
        self.created = []
        self.extra = 0

    async def async_create_tab(self, profile_customizations=None):
        t = _Tab(f"new-{len(self.created)}", self.extra, profile_customizations)
        self.created.append(t)
        return t


class _App:
    def __init__(self, windows, current):
        self.windows = windows
        self.current_window = current
        self.refreshed = 0

    async def async_refresh(self):
        self.refreshed += 1


def _module(created):
    class Window:
        @staticmethod
        async def async_create(connection, profile_customizations=None):
            w = _Window("win-session", profile=profile_customizations)
            created.append(w)
            return w
    if real_iterm2 is None:
        pytest.skip("needs the iterm2 library")
    return SimpleNamespace(Window=Window, LocalWriteOnlyProfile=real_iterm2.LocalWriteOnlyProfile,
                           InitialWorkingDirectory=real_iterm2.InitialWorkingDirectory)


def _dir_of(profile):
    v = profile.values
    assert v["Custom Directory"] == json.dumps("Yes")  # INITIAL_WORKING_DIRECTORY_CUSTOM
    return json.loads(v["Working Directory"])


def test_real_backend_opens_a_tab_in_the_folder_of_the_front_window():
    async def t():
        front, other = _Window("old-front"), _Window("old-other")
        created = []
        b = ItermBackend(object(), _App([other, front], front), iterm2_module=_module(created))
        cwd = "/Users/m/a'; rm -rf ~; '"
        sid = await b.new_tab(cwd, "claude\n")
        assert sid == "new-0"
        tab = front.created[0]
        assert _dir_of(tab.profile) == cwd
        assert tab.current_session.sent == ["claude\n"]
        assert front.current_tab.current_session.sent == [] and other.created == [] and created == []
    run(t())


def test_real_backend_types_nothing_for_an_empty_command():
    async def t():
        w = _Window("old")
        b = ItermBackend(object(), _App([w], w), iterm2_module=_module([]))
        await b.new_tab("/Users/m/p", "")
        assert w.created[0].current_session.sent == []
    run(t())


def test_real_backend_uses_any_window_when_none_is_current():
    async def t():
        w = _Window("old")
        b = ItermBackend(object(), _App([w], None), iterm2_module=_module([]))
        assert await b.new_tab("/Users/m/p", "x\n") == "new-0"
        assert w.current_tab.current_session.sent == []
    run(t())


def test_real_backend_creates_a_window_in_the_folder_when_there_is_none():
    async def t():
        created = []
        b = ItermBackend(object(), _App([], None), iterm2_module=_module(created))
        assert await b.new_tab("/Users/m/p", "x\n") == "win-session"
        assert _dir_of(created[0].current_tab.profile) == "/Users/m/p"
        assert created[0].current_tab.current_session.sent == ["x\n"]
    run(t())


def test_real_backend_reports_a_tab_that_closed_at_once():
    async def t():
        class W(_Window):
            async def async_create_tab(self, profile_customizations=None):
                return None
        b = ItermBackend(object(), _App([W("a")], None), iterm2_module=_module([]))
        with pytest.raises(RuntimeError):
            await b.new_tab("/x", "x\n")
    run(t())


def test_real_backend_types_nothing_into_a_tab_with_more_than_one_session():
    async def t():
        w = _Window("old")
        w.extra = 1  # the new tab came with a split (e.g. a profile that opens two panes)
        b = ItermBackend(object(), _App([w], w), iterm2_module=_module([]))
        with pytest.raises(RuntimeError):
            await b.new_tab("/x", "claude\n")
        tab = w.created[0]
        assert all(s.sent == [] and not s.closed for s in tab.sessions)
    run(t())


# iTerm2 evaluates \(…) in the custom directory (interpolated string); no documented escape.

def test_folders_with_a_backslash_are_not_listed(home):
    (home / "ok").mkdir()
    (home / "a\\(b)").mkdir()
    (home / "ends\\").mkdir()
    _, entries, _ = paths.list_dirs("~", str(home))
    assert [n for n, _ in entries] == ["ok"]


@pytest.mark.parametrize("name", ["a\\(b)", "ends\\"])
def test_a_backslash_in_the_folder_is_refused(home, name):
    (home / name).mkdir()
    assert code_of(paths.resolve_dir, str(home / name), str(home)) == "bad_request"


def test_a_symlink_into_a_backslash_folder_is_refused(home):
    (home / "x\\(y)").mkdir()
    os.symlink(home / "x\\(y)", home / "plain")
    assert code_of(paths.resolve_dir, "~/plain", str(home)) == "bad_request"
    _, entries, _ = paths.list_dirs("~", str(home))
    assert entries == []


def test_launch_refuses_a_backslash_folder_and_opens_nothing(home):
    async def t():
        (home / "a\\(b)").mkdir()
        b = FakeBackend()
        h = Harness(b, home=str(home))
        h.req(op="launch", cwd=str(home / "a\\(b)"), command="claude", req="L1")
        await h.until(lambda: h.ops("error"))
        err = h.ops("error")[0]
        assert err["code"] == "bad_request" and "backslash" in err["message"] and err["req"] == "L1"
        assert b.new_tabs == []
        await h.eof()
    run(t())
