"""``recall``: what was open before iTerm2 ended (a macOS update restarts the Mac), and opening it again.

The daemon notes every tab: folder, title, colour, and for an agent the conversation it is in. The
conversation is never guessed from the screen: each agent leaves a trace that ties its process to it.
Without one, the entry comes back with the agent's own picker.

*Lost* is what was there under the previous connection to iTerm2 and is missing under a new one. A tab
closed while connected is simply closed; it is only kept for a moment, because on shutdown the tabs die
one by one while the daemon still looks.

Commands are built here, from the tool, a checked id and a few known flags. The phone only names entries.
"""
from __future__ import annotations

import asyncio
import ctypes
import ctypes.util
import fcntl
import json
import os
import re
import shlex
import sqlite3
import subprocess
import sys
import threading
import time
import unicodedata
import uuid
from dataclasses import asdict, dataclass, replace
from pathlib import Path
from typing import Any, Callable

from . import classify, paths, protocol
from .iterm_api import ItermUnavailable, TabGone
from .procs import Proc, linux_args, open_files, parse_ps, processes  # noqa: F401

LOOK_EVERY = 30.0           # seconds between two looks at the tabs
GRACE = 180.0               # a closed tab still counts as lost if iTerm2 ends this soon after
KEEP_FOR = 30 * 86400.0     # Claude Code deletes conversations after 30 days
MAX_LOST = protocol.MAX_RECALL
STAGGER = 1.0               # seconds between two starts: agents are heavy to start
SAVE_EVERY = 300.0

_UUID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
_GROUP = re.compile(r"[^:.]{1,200}")     # what tmux allows as the name of a session
_VALUE = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:/@\[\]\-]{0,79}")

# Flags a session keeps when it comes back: how it may act and which model it uses. (alone, with a value)
FLAGS = {
    "claude": ({"--dangerously-skip-permissions", "--allow-dangerously-skip-permissions"},
               {"--permission-mode", "--model", "--effort"}),
    "codex": ({"--yolo", "--dangerously-bypass-approvals-and-sandbox", "--search", "--no-daemon"},
              {"-m", "--model", "-s", "--sandbox", "-a", "--ask-for-approval", "-p", "--profile"}),
    "agy": ({"--dangerously-skip-permissions"}, {"--mode", "--model", "--effort"}),
}
# Their value is passed over, so that what follows still counts as a flag.
_LIMITS = {"plan", "default", "read-only", "untrusted", "on-request"}     # values that hold an agent back
_HARMLESS = {"-m", "--model", "--effort"}      # these grant nothing
_SKIPPED = {"--resume", "-r", "--session-id", "--conversation"}


def _log(msg: str) -> None:
    print(f"leitstand-iterm recall: {msg}", file=sys.stderr, flush=True)


def _to_disk(fd: int) -> None:
    """Waits until the file is really on the disk: a rename alone can survive a crash without the contents."""
    try:
        fcntl.fcntl(fd, fcntl.F_FULLFSYNC)      # macOS: fsync alone stops at the drive's cache
    except (AttributeError, OSError):
        os.fsync(fd)


# --- processes ------------------------------------------------------------
def agent_process(procs: list[Proc], tty: str | None, tool: str) -> Proc | None:
    """The agent in the foreground of that terminal (not one it started in the background)."""
    name = (tty or "").removeprefix("/dev/")
    if not name:
        return None
    front = [p for p in procs if p.tty == name and p.pgid == p.tpgid]
    # A launcher script (node …/codex) counts only if the program it starts is not there itself.
    mine = ([p for p in front if p.args.split() and classify.executable(p.args) == tool]
            or [p for p in front if classify.tool(None, p.args) == tool])
    return min(mine, key=lambda p: (p.pid != p.pgid, p.pid), default=None)


def split_procargs(raw: bytes) -> list[str]:
    """The arguments in a ``KERN_PROCARGS2`` buffer: argc, the executable's path, padding, then each
    argument ending in NUL (the environment follows and is not read)."""
    argc = int.from_bytes(raw[:4], sys.byteorder)
    rest = raw[4:]
    rest = rest[rest.index(b"\0"):].lstrip(b"\0")
    words = rest.split(b"\0")
    if not 0 < argc < len(words):
        raise ValueError("incomplete arguments")
    return [w.decode("utf-8", "replace") for w in words[:argc]]


def real_args(pid: int) -> list[str] | None:
    """The process's arguments with their boundaries. ``ps`` joins them with blanks: there, a flag quoted
    in a prompt looks like one that was given."""
    try:
        if sys.platform != "darwin":
            return linux_args(pid)
        libc = ctypes.CDLL(ctypes.util.find_library("c"), use_errno=True)
        mib = (ctypes.c_int * 3)(1, 49, pid)        # CTL_KERN, KERN_PROCARGS2
        size = ctypes.c_size_t(1 << 20)             # ARG_MAX
        buf = ctypes.create_string_buffer(size.value)
        if libc.sysctl(mib, 3, buf, ctypes.byref(size), None, ctypes.c_size_t(0)) != 0:
            return None
        return split_procargs(buf.raw[:size.value])
    except (OSError, ValueError, AttributeError):
        return None


def _own_args(tool: str, argv: list[str]) -> list[str]:
    """Without the interpreter in front of a launcher script."""
    return argv[1:] if len(argv) > 1 and classify.executable(argv[0]) != tool else argv


def kept_flags(tool: str, argv: list[str]) -> list[str]:
    """The flags to start with again. Flags for more freedom only count when the whole command line is
    understood: next to an option unknown here (a limit on tools, a settings file, a value that looks odd),
    only model, effort and what holds the agent back stay, and it asks as usual. Text after the options is a prompt."""
    alone, valued = FLAGS[tool]
    out: list[str] = []
    understood = True
    words = list(argv[1:])
    while words:
        word = words.pop(0)
        name, eq, value = word.partition("=")
        if word == "--":
            break
        if not word.startswith("-"):
            if tool == "codex" and (word == "resume" or _UUID.fullmatch(word)):
                continue
            understood = understood and not any(w.startswith("-") for w in words)
            break
        if word in alone:
            if word not in out:
                out.append(word)
        elif name in valued:
            if not eq:
                value = words.pop(0) if words else ""
            if _VALUE.fullmatch(value) and name not in out:
                out += [name, value]
            else:
                understood = False
        elif word in _SKIPPED:
            if words and not words[0].startswith("-"):
                words.pop(0)
        elif not (word in ("-c", "--continue") and tool != "codex"):
            understood = False
    if understood:
        return out
    kept: list[str] = []
    for name, value in zip(out, out[1:]):
        if name in valued and (name in _HARMLESS or value in _LIMITS):
            kept += [name, value]
    return kept


def conv_in_args(tool: str, argv: list[str]) -> str | None:
    """The conversation the agent was started with. It counts until the agent has noted one itself: Claude
    Code does not while it asks about the folder, Codex not while nobody has said anything."""
    words = argv[1:argv.index("--")] if "--" in argv else argv[1:]
    if tool == "codex":
        at = next((i for i, w in enumerate(words) if not w.startswith("-") and w == "resume"), None)
        rest = words[at + 1:] if at is not None else []
        return next((w for w in rest if _UUID.fullmatch(w)), None)
    if "--fork-session" in words:
        return None
    names = {"claude": ("--resume", "-r"), "agy": ("--conversation",)}[tool]
    for i, word in enumerate(words):
        name, eq, value = word.partition("=")
        if name in names:
            value = value if eq else "".join(words[i + 1:i + 2])
            return value if _UUID.fullmatch(value) else None
    return None


# --- which conversation is it? ----------------------------------------------
class Conversations:
    """Process → (conversation id, the folder it belongs to if known). Blocking; for a worker thread."""

    def __init__(self, home: str | os.PathLike) -> None:
        self.home = Path(home)
        self._codex_row = 0
        self._codex: dict[int, list[tuple[int, str]]] = {}      # pid → (time, thread), oldest first
        self._codex_main: dict[str, str | None] = {}            # thread → folder; None: a sub-agent's

    def of(self, tool: str, proc: Proc) -> tuple[str, str | None] | None:
        try:
            return {"claude": self._claude, "codex": self._codex_thread, "agy": self._agy}[tool](proc)
        except (OSError, ValueError, KeyError, TypeError, sqlite3.Error, subprocess.SubprocessError):
            return None

    def _claude(self, proc: Proc) -> tuple[str, str | None] | None:
        row = json.loads((self.home / ".claude/sessions" / f"{proc.pid}.json").read_text())
        sid, cwd = row["sessionId"], row.get("cwd")
        if row.get("pid") != proc.pid or not _UUID.fullmatch(sid):
            return None
        return sid, cwd if isinstance(cwd, str) else None

    def _codex_thread(self, proc: Proc) -> tuple[str, str | None] | None:
        self._read_codex_log()
        unsaid = None
        for ts, thread in reversed(self._codex.get(proc.pid, [])):
            if ts < proc.started - 5:       # an earlier process with the same number
                break
            if thread not in self._codex_main:
                found = self.codex_rollout(thread)
                if found is None:           # nothing said in it yet: an older one of this process counts more
                    unsaid = unsaid or thread
                    continue
                self._codex_main[thread] = found[1]
            cwd = self._codex_main[thread]
            if cwd is not None:
                return thread, cwd
        return (unsaid, None) if unsaid else None

    def _read_codex_log(self) -> None:
        path = self.home / ".codex/logs_2.sqlite"
        if not path.exists():
            return
        db = sqlite3.connect(f"{path.as_uri()}?mode=ro", uri=True, timeout=2)
        try:
            top = db.execute("select coalesce(max(id), 0) from logs").fetchone()[0]
            if top < self._codex_row:       # a new file
                self._codex_row = 0
            for ts, process, thread in db.execute(
                    "select max(ts), process_uuid, thread_id from logs where id > ? and thread_id is not null "
                    "and process_uuid like 'pid:%' group by process_uuid, thread_id order by max(ts)",
                    (self._codex_row,)):
                pid = str(process).split(":")[1]
                if not pid.isdigit() or not _UUID.fullmatch(str(thread)):
                    continue
                seen = self._codex.setdefault(int(pid), [])
                seen[:] = [x for x in seen if x[1] != thread][-20:] + [(int(ts), thread)]
            self._codex_row = top
        finally:
            db.close()

    def codex_rollout(self, thread: str) -> tuple[Path, str | None] | None:
        """The file of a thread and its folder; the folder is None for a sub-agent's thread."""
        for path in (self.home / ".codex/sessions").glob(f"*/*/*/rollout-*-{thread}.jsonl"):
            with open(path, encoding="utf-8", errors="replace") as f:
                meta = json.loads(f.readline(4_000_000)).get("payload") or {}
            cwd = meta.get("cwd")
            own = not isinstance(meta.get("source"), dict) and isinstance(cwd, str)
            return path, cwd if own else None
        return None

    def _agy(self, proc: Proc) -> tuple[str, str | None] | None:
        root = self.home / ".gemini/antigravity-cli"
        # The lock stays open as long as the conversation is shown; its database only while it works.
        name = re.compile(re.escape(str(root)) + rf"/(presence|conversations)/({_UUID.pattern})\.")
        held = [m.groups() for path in open_files(proc.pid) if (m := name.match(path))]
        found = {i for kind, i in held if kind == "presence"} or {i for _, i in held}
        dated = [(max((p.stat().st_mtime for p in (root / "conversations").glob(f"{i}.db*")), default=0.0), i)
                 for i in found]
        return (max(dated)[1], None) if dated else None

    def exists(self, tool: str, conv: str) -> bool:
        """Whether there is anything to go on with: a session nobody has written in leaves no file."""
        if tool == "claude":
            return any((self.home / ".claude/projects").glob(f"*/{conv}.jsonl"))
        if tool == "codex":
            return any((self.home / ".codex/sessions").glob(f"*/*/*/rollout-*-{conv}.jsonl"))
        return (self.home / ".gemini/antigravity-cli/conversations" / f"{conv}.db").exists()


# --- entries ----------------------------------------------------------------
@dataclass(frozen=True)
class Entry:
    id: str                     # what the phone names it by
    tool: str
    title: str
    cwd: str
    pos: tuple[int, int]        # window and tab, for the order
    name: str | None = None     # a title set by hand
    color: str | None = None
    conv: str | None = None
    flags: tuple[str, ...] = ()
    pid: int | None = None
    gone: float | None = None   # when it was first missing, while iTerm2 went on
    seen: float = 0.0           # lost: when it was last there
    group: str | None = None    # the tmux session it was in
    was: tuple[int, int] | None = None      # its place before the last end of iTerm2, for sorting tabs back in


def _entry(raw: Any) -> Entry | None:
    """An entry from the state file; anything unexpected drops it."""
    try:
        e = Entry(id=str(raw["id"]), tool=raw["tool"], title=str(raw["title"]), cwd=raw["cwd"],
                  pos=(int(raw["pos"][0]), int(raw["pos"][1])), name=raw.get("name"), color=raw.get("color"),
                  conv=raw.get("conv"), flags=tuple(raw.get("flags") or ()), pid=raw.get("pid"),
                  gone=raw.get("gone"), seen=float(raw.get("seen") or 0.0), group=raw.get("group"),
                  was=(int(raw["was"][0]), int(raw["was"][1])) if raw.get("was") else None)
    except (KeyError, TypeError, ValueError, IndexError):
        return None
    ok = (e.tool in (*FLAGS, "shell") and isinstance(e.cwd, str)
          and (e.conv is None or (isinstance(e.conv, str) and _UUID.fullmatch(e.conv)))
          and (e.tool == "shell" or list(e.flags) == kept_flags(e.tool, ["", *map(str, e.flags)]))
          and (e.color is None or (isinstance(e.color, str) and re.fullmatch(r"#[0-9a-f]{6}", e.color)))
          and (e.name is None or isinstance(e.name, str))
          and (e.group is None or (isinstance(e.group, str) and _GROUP.fullmatch(e.group) and paths.plain(e.group))))
    return e if ok else None


def command(e: Entry, known: bool) -> str:
    """What is typed into the new tab. ``known``: the conversation is there."""
    if e.tool == "shell":
        return ""
    words = [e.tool, *e.flags]
    if known and e.conv:
        words += {"claude": ["--resume", e.conv], "codex": ["resume", e.conv],
                  "agy": ["--conversation", e.conv]}[e.tool]
    elif e.conv is None:
        words += {"claude": ["--resume"], "codex": ["resume"], "agy": []}[e.tool]
    return " ".join(shlex.quote(w) for w in words)


class Recaller:
    def __init__(self, path: Path | None, home: str | None = None, *, clock: Callable[[], float] = time.time,
                 procs: Callable[[], list[Proc]] = processes,
                 args: Callable[[int], list[str] | None] = real_args, conversations: Any = None,
                 stagger: float = STAGGER) -> None:
        self._path = path
        self._home = home if home is not None else paths.user_home()
        self._clock = clock
        self._procs = procs
        self._args = args
        self._conv = conversations if conversations is not None else Conversations(self._home)
        self._stagger = stagger
        self._backend: Any = None           # the connection the open entries were seen under
        self._server: str | None = None     # tmux: the server they were seen under
        self._saved: tuple | None = None
        self._saved_at = 0.0
        self._writing = threading.Lock()
        self._number = self._written = 0    # of the states handed over for writing, and of the last one written
        self._sound = False                 # the state file is worth keeping as the copy before the next one
        self._open: dict[str, Entry] = {}   # iTerm2 session id → entry
        self._lost: list[Entry] = []
        self._seen = 0.0                    # the last look
        self._load()

    # --- looking ----------------------------------------------------------
    async def tick(self, backend: Any) -> None:
        """One look at the tabs. Raises what listing them raises, and then nothing has changed."""
        ident = getattr(backend, "server_id", None)
        server = await ident() if ident is not None else None
        tabs = await backend.list_tabs()
        extras = await backend.terminals()
        if ident is not None and await ident() != server:
            return      # restarted while we were looking: the ids would not fit together
        now = self._clock()
        procs = await asyncio.to_thread(self._procs) if tabs else []
        found: dict[str, Entry] = {}
        for t in tabs:
            tool = classify.tool(t.job_name, t.command_line)
            tty, name = extras.get(t.id, (None, None))
            entry = await asyncio.to_thread(self._describe, t, tool, tty, name, procs)
            if entry is not None:
                found[t.id] = entry
        present = {t.id for t in tabs}
        if ident is not None and server != self._server:
            # A new tmux server counts its panes from %0 again: an id says nothing across servers.
            watched = backend is self._backend
            last = [e for e in self._open.values() if e.gone is None]
            if not (server is None and watched and len(last) == 1 and last[0].tool == "shell"):
                self._compare(found, ids=False)     # else: leaving the last shell ends tmux
            self._open = found
        elif ident is None and backend is not self._backend:
            self._compare(found)
            self._open = found
        else:
            self._update(found, present, now)
        self._backend = backend
        self._server = server
        self._seen = now
        self._tidy(now)
        await self._save()

    def _describe(self, t: Any, tool: str, tty: str | None, name: str | None, procs: list[Proc]) -> Entry | None:
        old = self._open.get(t.id)
        same = old if old is not None and old.tool == tool else None
        cwd = t.cwd or (same.cwd if same else None)
        conv, flags, pid, named = None, (), None, None
        if tool != "shell":
            proc = agent_process(procs, tty, tool)
            if proc is not None:
                pid = proc.pid
                argv = _own_args(tool, self._args(proc.pid) or [])
                flags = tuple(kept_flags(tool, argv))
                named = conv_in_args(tool, argv)
                known = self._conv.of(tool, proc)
                if known is not None:
                    conv, cwd = known[0], known[1] or cwd
            if conv is None and same is not None and pid in (None, same.pid):
                conv, cwd, pid = same.conv, same.cwd, same.pid      # a look that failed forgets nothing
                flags = flags or same.flags
            if conv is None:
                conv = named
        if not cwd or (tool == "shell" and os.path.realpath(cwd) == os.path.realpath(self._home)):
            return None     # a shell in the home folder is nothing to bring back
        return Entry(id=same.id if same else uuid.uuid4().hex[:12], tool=tool,
                     title=unicodedata.normalize("NFC", t.title), cwd=cwd, pos=(t.window, t.tab), name=name,
                     color=t.color, conv=conv, flags=flags, pid=pid,
                     group=getattr(t, "group", None), was=same.was if same else None)

    def _compare(self, found: dict[str, Entry], ids: bool = True) -> None:
        """First look under a new connection: what is missing went with the old iTerm2 (or tmux)."""
        here = {e.conv for e in found.values() if e.conv}

        def alive(sid: str, e: Entry) -> bool:
            return (ids and sid in found and found[sid].tool == e.tool) or (e.conv is not None and e.conv in here)

        # What is there already (resumed by hand, or never gone) keeps its old place as a landmark.
        places = {e.conv: e.pos for e in self._open.values() if e.conv}
        for sid, e in found.items():
            before = self._open[sid].pos if ids and sid in self._open else places.get(e.conv)
            if before is not None:
                found[sid] = replace(e, was=before)

        # The same agents in the same tabs: only the connection was new (or this helper), so a tab
        # that was already being forgotten had been closed by hand.
        same_iterm = any(e.tool != "shell" and alive(sid, e) for sid, e in self._open.items())
        gone = [replace(e, gone=None, seen=self._seen) for sid, e in self._open.items()
                if not alive(sid, e) and not (same_iterm and e.gone is not None)]
        if gone:
            _log(f"{len(gone)} tabs from before are gone")
        convs = {e.conv for e in gone if e.conv}
        gone.sort(key=lambda e: e.pos)
        self._lost = gone + [e for e in self._lost if e.conv is None or e.conv not in convs]

    def _update(self, found: dict[str, Entry], present: set[str], now: float) -> None:
        for sid, old in list(self._open.items()):
            new = found.get(sid)
            if new is not None and (new.tool == old.tool or new.tool != "shell"):
                continue
            if new is None and sid in present and old.tool == "shell":
                continue        # moved to the home folder
            since = old.gone if old.gone is not None else now
            if now - since < GRACE:
                found[sid] = replace(old, gone=since)
        self._open = found

    def _tidy(self, now: float) -> None:
        live = [e for e in self._open.values() if e.gone is None]
        convs = {e.conv for e in live if e.conv}
        shells = {e.cwd for e in live if e.tool == "shell"}
        self._lost = [e for e in self._lost if now - e.seen < KEEP_FOR
                      and not (e.conv is not None and e.conv in convs)
                      and not (e.tool == "shell" and e.cwd in shells)][:MAX_LOST]

    # --- for the phone ------------------------------------------------------
    def message(self) -> dict:
        return {"op": "lost", "seen": int(max((e.seen for e in self._lost), default=0)),
                "items": [{"id": e.id, "tool": e.tool, "title": e.name or e.title,
                           "cwd": unicodedata.normalize("NFC", e.cwd),
                           "exact": e.tool == "shell" or e.conv is not None} for e in self._lost]}

    async def forget(self) -> None:
        self._lost = []
        await self._save()

    async def reopen(self, backend: Any, ids: list[str]) -> tuple[int, list[str]]:
        """Opens the named entries, in the order of the list. Returns how many, and which failed."""
        ident = getattr(backend, "server_id", None)
        if ident is not None and await ident() != self._server:
            await self.tick(backend)    # tmux ended just now: note that before its ids are given out again
        # Taken out before anything opens: a second phone (or tap) cannot open them twice.
        todo = [e for e in self._lost if e.id in ids]
        self._lost = [e for e in self._lost if e.id not in ids]
        opened, failed = 0, []
        new: list[str] = []
        try:
            while todo:
                e = todo[0]
                if opened:
                    await asyncio.sleep(self._stagger)
                try:
                    sid = await self._open_one(backend, e)
                except (ItermUnavailable, asyncio.CancelledError):
                    raise
                except Exception as err:  # noqa: BLE001 — the others still open
                    _log(f"an entry did not open: {type(err).__name__}")
                    failed.append(e)
                else:
                    opened += 1
                    if ident is not None:
                        self._server = await ident()    # opening the first one starts tmux
                    self._open[sid] = replace(e, gone=None, pid=None, was=e.pos)
                    new.append(sid)
                todo.pop(0)
            await self._arrange(backend, new)
        finally:
            self._lost = [*todo, *failed, *self._lost]
            await self._save()
        return opened, [e.id for e in failed]

    async def _arrange(self, backend: Any, new: list[str]) -> None:
        """Moves the tabs just opened to where they were, next to what is open from before. Other tabs stay."""
        try:
            order = [t.id for t in sorted(await backend.list_tabs(), key=lambda t: (t.window, t.tab))]
            was = {sid: e.was for sid, e in self._open.items() if e.was is not None and e.gone is None and sid in order}
            waiting = set(new)      # not in their place yet: no landmarks
            for sid in sorted((s for s in new if s in was), key=lambda s: was[s]):
                waiting.discard(sid)
                others = [s for s in order if s != sid and s in was and s not in waiting and self._open[s].group == self._open[sid].group]
                left = [s for s in others if was[s] <= was[sid]]
                if left:
                    to, before = max(left, key=lambda s: (was[s], order.index(s))), False
                elif others:
                    to, before = min(others, key=lambda s: (was[s], order.index(s))), True
                else:
                    continue
                rest = [s for s in order if s != sid]
                at = rest.index(to) + (not before)
                rest.insert(at, sid)
                if rest != order:
                    await backend.move_tab(sid, to, before)
                    order = rest
        except ItermUnavailable:
            raise
        except Exception as err:  # noqa: BLE001 — they are open, that counts
            _log(f"the tabs could not be sorted: {type(err).__name__}")

    async def _open_one(self, backend: Any, e: Entry) -> str:
        cwd = await asyncio.to_thread(os.path.realpath, e.cwd)
        if not paths.plain(cwd) or not await asyncio.to_thread(os.path.isdir, cwd):
            raise FileNotFoundError
        known = e.conv is not None and await asyncio.to_thread(self._conv.exists, e.tool, e.conv)
        text = paths.typed_text(paths.check_command(command(e, known)))
        sid = await (backend.new_tab(cwd, text, group=e.group) if e.group else backend.new_tab(cwd, text))
        try:
            if e.color:
                await backend.set_tab_color(sid, e.color)
            if e.name:
                await backend.rename_session(sid, e.name)
        except TabGone:
            pass
        return sid

    # --- state file -----------------------------------------------------------
    @property
    def _before(self) -> Path:
        return self._path.with_suffix(".before.json")

    def _load(self) -> None:
        if self._path is None:
            return
        self._sound = self._read(self._path)
        if self._sound or not (self._path.exists() or self._before.exists()):
            return
        if self._read(self._before):
            _log("the state file cannot be read (a crash?): using the state before it")
        else:
            _log("the state file cannot be read: what was open before is not known")

    def _read(self, path: Path) -> bool:
        try:
            raw = json.loads(path.read_text())
            seen = float(raw["seen"])
            server = raw.get("server") if isinstance(raw.get("server"), str) else None
            open_ = {str(s): e for s, r in raw["open"].items() if (e := _entry(r)) is not None}
            lost = [e for r in raw["lost"] if (e := _entry(r)) is not None]
        except (OSError, ValueError, TypeError, KeyError, AttributeError):
            return False
        self._seen, self._server, self._open, self._lost = seen, server, open_, lost
        return True

    async def _save(self) -> None:
        if self._path is None:
            return
        state, seen = (dict(self._open), list(self._lost), self._server), self._seen
        # Unchanged tabs are written now and then only: the time says when they were last there.
        if state == self._saved and 0 <= seen - self._saved_at < SAVE_EVERY:
            return
        text = json.dumps({"seen": seen, "server": self._server, "open": {s: asdict(e) for s, e in self._open.items()},
                           "lost": [asdict(e) for e in self._lost]})
        self._number += 1
        try:
            await asyncio.to_thread(self._write, self._number, text)    # a busy disk may take seconds
        except OSError as e:
            _log(f"state not saved ({type(e).__name__})")
            return
        self._saved, self._saved_at = state, seen

    def _write(self, number: int, text: str) -> None:
        tmp = self._path.with_suffix(".tmp")
        with self._writing:
            if number < self._written:
                return
            fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            with os.fdopen(fd, "w") as f:
                f.write(text)
                f.flush()
                _to_disk(f.fileno())
            if self._sound and self._path.exists():
                os.replace(self._path, self._before)
            os.replace(tmp, self._path)
            self._sound, self._written = True, number
