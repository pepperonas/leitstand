"""The tmux side, behind the same ``Backend`` protocol as iTerm2 (see ``iterm_api``).

One tab is one tmux **pane**, its id is the pane id (``%3``). Panes are listed with
``list-panes -a`` in tmux's own order (sessions by name, windows by index, panes by index);
``window`` is the index of the pane's tmux *session* in that order and ``tab`` the pane's
position inside its session, so a session reads like an iTerm2 window and its windows (and
split panes) like its tabs. ``window_key`` is the tmux window id (``@1``): windows are what
tmux resizes.

Every tmux call is ``asyncio.create_subprocess_exec`` with an argv list (never a shell) and
a timeout. tmux pushes no content changes, so ``watch_screen`` polls a capture.

Never logs screen contents.
"""
from __future__ import annotations

import asyncio
import re
import hashlib
import os
import shutil
import stat
import sys
import unicodedata
from typing import Any, Callable, Sequence

from . import procs, protocol
from .iterm_api import ItermUnavailable, Screen, TabGone, TabInfo
from .protocol import Color, Line, Style

CALL_TIMEOUT = 5.0          # seconds per tmux command
WATCH_INTERVAL = 0.25       # seconds between captures of a watched pane
SEND_CHUNK = 1024           # bytes per send-keys call (2 hex digits + NUL each in argv)
SHELL_WAIT = 3.0            # seconds a new shell gets to show its prompt
NEW_SESSION = "leitstand"   # created (detached) when the user has no tmux session at all
COLOR_OPTION = "@leitstand-color"  # window user option holding the tab colour set from the phone
ORIG_OPTION = "@leitstand-orig"  # window user option holding the size before our first resize
OWNERS_OPTION = "@leitstand-owners"  # space-separated live PIDs currently holding the window resized

_ACS_TABLE = str.maketrans(
    "`abcdefghijklmnopqrstuvwxyz{|}~",
    "◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·",
)


def _pid_alive(pid_str: str) -> bool:
    if not pid_str.isdigit():
        return False
    pid = int(pid_str)
    if pid <= 0:
        return False
    if pid == os.getpid():
        return True
    try:
        os.kill(pid, 0)
        return True
    except ProcessLookupError:
        return False
    except PermissionError:
        return True
    except OSError:
        return False

_HEX = re.compile(r"#[0-9a-f]{6}")
# Field separator for -F formats. A printable one: tmux 3.4 and 3.5 write control characters as "\\037".
# A name that contains it only drops its own row.
_SEP = "␟"

_LIST_FIELDS = ("pane_id", "session_name", "window_id", "pane_width", "pane_height",
                "pane_pid", "pane_current_command", "pane_current_path", "pane_title",
                "window_name", "automatic-rename", "host", "host_short", "@leitstand-color",
                "pane_tty")
_LIST_FORMAT = _SEP.join("#{%s}" % f for f in _LIST_FIELDS)

_GONE_MARKERS = ("can't find", "no server running", "error connecting to", "no such",
                 "server exited")


class TmuxError(RuntimeError):
    """A tmux command failed for another reason than a missing pane (message without screen text)."""


def _escape_format(s: str) -> str:
    """tmux expands ``#{…}`` in ``-c`` start directories and window names; ``##`` is a literal ``#``."""
    return s.replace("#", "##")


# --- SGR parsing -----------------------------------------------------------

def _joins_previous(ch: str, prev: str) -> bool:
    """True if ``ch`` belongs to the cell before it (combining mark, variation selector,
    zero-width joiner, or anything right after a joiner)."""
    if not prev:
        return False
    if prev.endswith("‍"):
        return True
    if ch in ("‍", "︎", "️") or "\U0001f3fb" <= ch <= "\U0001f3ff":
        return True
    return unicodedata.combining(ch) != 0 or unicodedata.category(ch) == "Me"


def _apply_sgr(style: Style, params: str) -> Style:
    """Applies one ``CSI … m``; unknown codes are ignored (colours for underlines, blink, …)."""
    fg, bg, b, i, u, r = style.fg, style.bg, style.b, style.i, style.u, style.r
    # ';' separates codes; ':' separates sub-parameters of one code (38:2::r:g:b, 4:3).
    codes = [[int(x) if x.isdigit() else None for x in p.split(":")] for p in params.split(";")] \
        if params else [[0]]
    k = 0

    def ext(rest: list[list[int | None]], sub: list[int | None]) -> tuple[Color, int]:
        """An extended colour after 38/48/58: returns (colour, number of extra ';' codes used)."""
        if len(sub) > 1:  # colon form, all in one code
            kind = sub[1]
            if kind == 5 and len(sub) >= 3 and sub[2] is not None:
                return sub[2] & 0xFF, 0
            if kind == 2:
                rgb = [v for v in sub[2:] if v is not None][-3:] if len(sub) >= 5 else []
                if len(rgb) == 3:
                    return "#%02x%02x%02x" % tuple(min(v, 255) for v in rgb), 0
            return None, 0
        kind = rest[0][0] if rest else None
        if kind == 5 and len(rest) >= 2 and rest[1][0] is not None:
            return rest[1][0] & 0xFF, 2
        if kind == 2 and len(rest) >= 4 and all(c[0] is not None for c in rest[1:4]):
            return "#%02x%02x%02x" % tuple(min(c[0], 255) for c in rest[1:4]), 4  # type: ignore[misc]
        return None, len(rest)  # malformed: drop the rest of this sequence

    while k < len(codes):
        sub = codes[k]
        c = sub[0]
        k += 1
        if c is None or c == 0:
            fg, bg, b, i, u, r = None, None, False, False, False, False
        elif c == 1:
            b = True
        elif c == 3:
            i = True
        elif c == 4:
            u = not (len(sub) > 1 and sub[1] == 0)
        elif c == 21:
            u = True  # double underline
        elif c == 7:
            r = True
        elif c == 22:
            b = False
        elif c == 23:
            i = False
        elif c == 24:
            u = False
        elif c == 27:
            r = False
        elif 30 <= c <= 37:
            fg = c - 30
        elif 40 <= c <= 47:
            bg = c - 40
        elif 90 <= c <= 97:
            fg = c - 90 + 8
        elif 100 <= c <= 107:
            bg = c - 100 + 8
        elif c == 39:
            fg = None
        elif c == 49:
            bg = None
        elif c in (38, 48, 58):
            color, used = ext(codes[k:], sub)
            k += used
            if c == 38:
                fg = color
            elif c == 48:
                bg = color
    return Style(fg=fg, bg=bg, b=b, i=i, u=u, r=r)


def parse_cells(s: str, style: Style = protocol.DEFAULT_STYLE) -> tuple[list[tuple[str, Style]], Style]:
    """One line of ``capture-pane -e`` output → cells (one per character drawn, a wide
    character is one cell string but two columns, as in the iTerm2 path) and the style at
    the end of the line. Cell strings are NFC. Escapes other than SGR / ACS are skipped."""
    cells: list[tuple[str, Style]] = []
    n = len(s)
    pos = 0
    acs = False
    while pos < n:
        ch = s[pos]
        if ch == "\x0e":
            acs = True
            pos += 1
            continue
        if ch == "\x0f":
            acs = False
            pos += 1
            continue
        if ch == "\x1b":
            nxt = s[pos + 1] if pos + 1 < n else ""
            if nxt == "[":
                end = pos + 2
                while end < n and not ("\x40" <= s[end] <= "\x7e"):
                    end += 1
                if end < n and s[end] == "m":
                    style = _apply_sgr(style, s[pos + 2:end])
                pos = end + 1
            elif nxt == "]":  # OSC (hyperlinks): up to BEL or ST
                end = pos + 2
                while end < n and s[end] != "\x07" and not (s[end] == "\x1b" and s[end + 1:end + 2] == "\\"):
                    end += 1
                pos = end + (2 if end < n and s[end] == "\x1b" else 1)
            else:  # ESC, intermediates (charset designations like ESC ( 0 / ESC ( B), final byte
                end = pos + 1
                while end < n and "\x20" <= s[end] <= "\x2f":
                    end += 1
                if nxt == "(" and end < n:
                    if s[end] == "0":
                        acs = True
                    elif s[end] == "B":
                        acs = False
                pos = end + 1
            continue
        pos += 1
        if ch == "\t":
            ch = " "
        elif unicodedata.category(ch) == "Cc":
            continue
        elif acs:
            ch = ch.translate(_ACS_TABLE)
        if cells and _joins_previous(ch, cells[-1][0]):
            cells[-1] = (cells[-1][0] + ch, cells[-1][1])
            continue
        cells.append((ch, style))
    return [(unicodedata.normalize("NFC", c), st) for c, st in cells], style


def parse_lines(raw: Sequence[str]) -> tuple[list[Line], list[str]]:
    """Captured lines → (protocol lines, plain text per line). The style carries over line
    ends, as in the terminal."""
    lines: list[Line] = []
    text: list[str] = []
    style = protocol.DEFAULT_STYLE
    for r in raw:
        cells, style = parse_cells(r, style)
        lines.append(protocol.line(cells))
        text.append("".join(c for c, _ in cells))
    return lines, text


_TOKEN = re.compile(r"\x1b\[([0-?]*)[ -/]*([@-~])|\x1b\].*?(?:\x07|\x1b\\)|\x1b[ -/]*.|[\x0e\x0f]", re.S)


def _faint_after(params: str, faint: bool) -> bool:
    codes = [p.split(":")[0] for p in params.split(";")]
    k = 0
    while k < len(codes):
        c = codes[k]
        if c in ("", "0", "22"):
            faint = False
        elif c == "2":
            faint = True
        elif c in ("38", "48", "58") and k + 1 < len(codes) and ":" not in params.split(";")[k]:
            k += {"5": 2, "2": 4}.get(codes[k + 1], len(codes))     # its numbers are no codes
        k += 1
    return faint


def without_faint(raw: Sequence[str]) -> list[str]:
    """Captured lines with faint text blanked (placeholders and suggestions in a prompt)."""
    out, faint = [], False
    for line in raw:
        parts, pos = [], 0
        for m in _TOKEN.finditer(line):
            text = line[pos:m.start()]
            parts += [" " * len(text) if faint else text, m[0]]
            if m[2] == "m":
                faint = _faint_after(m[1] or "", faint)
            pos = m.end()
        parts.append(" " * len(line[pos:]) if faint else line[pos:])
        out.append("".join(parts))
    return out


# --- the backend -------------------------------------------------------------

def _split_output(out: str) -> list[str]:
    lines = out.split("\n")
    if lines and lines[-1] == "":
        lines.pop()
    return lines


class TmuxBackend:
    name = "tmux"

    def __init__(self, tmux: str = "tmux", socket_args: Sequence[str] = (), *,
                 timeout: float = CALL_TIMEOUT, watch_interval: float = WATCH_INTERVAL) -> None:
        self.tmux = tmux
        self.socket_args = list(socket_args)
        self.timeout = timeout
        self.watch_interval = watch_interval

    @classmethod
    async def connect(cls, tmux: str = "tmux", socket_args: Sequence[str] = ()) -> "TmuxBackend":
        """Checks that tmux exists; a server need not run yet (``launch`` starts one)."""
        if shutil.which(tmux) is None:
            raise ItermUnavailable("tmux is not installed")
        b = cls(tmux, socket_args)
        await b.version()
        return b

    def alive(self) -> bool:
        return True  # each call reports its own failure

    def argv(self, *args: str) -> list[str]:
        # -u: without a UTF-8 locale (a bare SSH command has none) tmux answers "_" for every umlaut.
        return [self.tmux, "-u", *self.socket_args, *args]

    async def _run(self, *args: str, sid: str | None = None) -> str:
        """Runs one tmux command. A missing pane/window/server is ``TabGone`` when ``sid``
        is given; other failures are ``TmuxError`` (stderr is not quoted: it may echo input)."""
        try:
            proc = await asyncio.create_subprocess_exec(
                *self.argv(*args), stdin=asyncio.subprocess.DEVNULL,
                stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
        except FileNotFoundError:
            raise ItermUnavailable("tmux is not installed") from None
        try:
            out, err = await asyncio.wait_for(proc.communicate(), self.timeout)
        except asyncio.TimeoutError:
            proc.kill()
            await proc.wait()
            raise TmuxError(f"tmux {args[0]} timed out") from None
        except asyncio.CancelledError:
            if proc.returncode is None:
                proc.kill()
            raise
        if proc.returncode != 0:
            msg = err.decode("utf-8", "replace").lower()
            if sid is not None and any(m in msg for m in _GONE_MARKERS):
                raise TabGone(sid)
            if sid is None and any(m in msg for m in ("no server running", "error connecting to", "server exited", "lost server")):
                raise _NoServer()
            raise TmuxError(f"tmux {args[0]} failed")
        return out.decode("utf-8", "replace")

    async def version(self) -> str:
        return (await self._run("-V")).strip()

    async def server_id(self) -> str | None:
        """Names the running tmux server; None without one. Pane ids only hold under the same one."""
        try:
            return (await self._run("display-message", "-p", "#{pid}:#{start_time}")).strip() or None
        except _NoServer:
            return None

    async def _panes(self) -> list[dict[str, str]]:
        try:
            out = await self._run("list-panes", "-a", "-F", _LIST_FORMAT)
        except _NoServer:
            return []
        rows = []
        for line in _split_output(out):
            parts = line.split(_SEP)
            if len(parts) == len(_LIST_FIELDS):
                rows.append(dict(zip(_LIST_FIELDS, parts)))
        return rows

    async def _foreground_commands(self, pids: list[str]) -> dict[str, str]:
        """pid → command line of the foreground process of that pid's terminal."""
        if sys.platform.startswith("linux"):
            return await asyncio.to_thread(procs.linux_foreground, pids)
        try:
            proc = await asyncio.create_subprocess_exec(
                "ps", "-A", "-o", "pid=,tpgid=,args=", stdin=asyncio.subprocess.DEVNULL,
                stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.DEVNULL)
        except OSError:
            return {}
        try:
            out, _ = await asyncio.wait_for(proc.communicate(), self.timeout)
        except asyncio.TimeoutError:
            if proc.returncode is None:
                proc.kill()
            await proc.wait()
            return {}
        except asyncio.CancelledError:
            if proc.returncode is None:
                proc.kill()
            raise
        except OSError:
            if proc.returncode is None:
                proc.kill()
            return {}
        args: dict[str, str] = {}
        tpgid: dict[str, str] = {}
        for line in out.decode("utf-8", "replace").splitlines():
            parts = line.split(None, 2)
            if len(parts) < 2:
                continue
            args[parts[0]] = parts[2] if len(parts) == 3 else ""
            tpgid[parts[0]] = parts[1]
        return {pid: args.get(tpgid[pid]) or args[pid] for pid in args}

    @staticmethod
    def _title(p: dict[str, str]) -> str:
        """A name the user gave the window (rename, ``new-window -n``: automatic-rename off)
        wins; else a title the program set (Claude Code does), else tmux's automatic name."""
        if p["automatic-rename"] != "1":
            return p["window_name"]
        title = p["pane_title"]
        if title and title not in (p["host"], p["host_short"]):
            return title
        return p["window_name"]

    async def list_tabs(self) -> list[TabInfo]:
        panes = await self._panes()
        commands = await self._foreground_commands([p["pane_pid"] for p in panes]) if panes else {}
        sessions: list[str] = []
        per_session: dict[str, int] = {}
        out: list[TabInfo] = []
        for p in panes:
            sess = p["session_name"]
            if sess not in per_session:
                sessions.append(sess)
                per_session[sess] = 0
            out.append(TabInfo(
                id=p["pane_id"], window=sessions.index(sess), window_key=p["window_id"],
                tab=per_session[sess], title=self._title(p), cwd=p["pane_current_path"] or None,
                job_name=p["pane_current_command"] or None,
                command_line=commands.get(p["pane_pid"]),
                cols=int(p["pane_width"] or 0), rows=int(p["pane_height"] or 0),
                color=p["@leitstand-color"] if _HEX.fullmatch(p["@leitstand-color"]) else None,
                group=sess))
            per_session[sess] += 1
        return out

    async def terminals(self) -> dict[str, tuple[str | None, str | None]]:
        return {p["pane_id"]: (p["pane_tty"] or None,
                               p["window_name"] if p["automatic-rename"] != "1" and p["window_name"] else None)
                for p in await self._panes()}

    async def prompt_text(self, sid: str) -> tuple[list[str], list[str]]:
        raw = _split_output(await self._run("capture-pane", "-p", "-e", "-N", "-t", sid, sid=sid))
        return parse_lines(raw)[1], parse_lines(without_faint(raw))[1]

    async def screen(self, sid: str) -> Screen:
        # One call: the capture, then the cursor and size. display-message answers an unknown
        # target with an empty line, so capture-pane (which fails for it) goes first.
        out = await self._run("capture-pane", "-p", "-e", "-N", "-t", sid, ";",
                              "display-message", "-p", "-t", sid,
                              "#{cursor_x} #{cursor_y} #{pane_width} #{pane_height}", sid=sid)
        raw = _split_output(out)
        if not raw:
            raise TabGone(sid)
        try:
            cx, cy, cols, rows = (int(v) for v in raw[-1].split())
        except ValueError:
            raise TabGone(sid) from None
        lines, text = parse_lines(raw[:-1][:rows])
        return Screen(cols=cols, rows=rows, cursor=(cx, cy), lines=lines, text=text)

    async def watch_screen(self, sid: str, on_change: Callable[[], None]) -> None:
        """Polls the capture every ``watch_interval``; ``on_change`` on every difference.
        Ends with ``TabGone`` when the pane disappears."""
        last = self._digest(await self.screen(sid))
        on_change()
        while True:
            await asyncio.sleep(self.watch_interval)
            now = self._digest(await self.screen(sid))
            if now != last:
                last = now
                on_change()

    @staticmethod
    def _digest(s: Screen) -> bytes:
        h = hashlib.blake2b(digest_size=16)
        h.update(repr((s.cols, s.rows, s.cursor, s.lines)).encode("utf-8", "surrogatepass"))
        return h.digest()

    async def send_text(self, sid: str, text: str) -> None:
        """The exact bytes, as if typed: every UTF-8 byte as a hex key (``send-keys -H``), so
        control characters, escape sequences, paste markers and ``\\r`` arrive unchanged."""
        data = text.encode("utf-8", "surrogatepass")
        for start in range(0, len(data), SEND_CHUNK):
            chunk = data[start:start + SEND_CHUNK]
            await self._run("send-keys", "-t", sid, "-H", *("%02x" % byte for byte in chunk), sid=sid)

    async def history(self, sid: str, n: int) -> list[Line]:
        """The last ``n`` lines, scrollback included (the visible screen is the end)."""
        out = await self._run("capture-pane", "-p", "-e", "-N", "-S", f"-{n}", "-t", sid, sid=sid)
        lines, _ = parse_lines(_split_output(out))
        return lines[-n:]

    # --- size ----------------------------------------------------------------
    async def window_key(self, sid: str) -> str:
        out = await self._run("display-message", "-p", "-t", sid, "#{window_id}", sid=sid)
        key = out.strip()
        if not key:
            raise TabGone(sid)
        return key

    async def get_frame(self, window_key: str) -> Any:
        """The window's size and its own ``window-size`` option before our first resize.
        Stored on the window too (``@leitstand-orig``) alongside live owner PIDs
        (``@leitstand-owners``), so separate SSH ``serve`` processes neither mistake a shrunken
        size for the original nor restore the window underneath an active sibling process."""
        owners_raw = await self._run("show-options", "-w", "-q", "-v", "-t", window_key,
                                     OWNERS_OPTION, sid=window_key)
        me = str(os.getpid())
        owners = [p for p in owners_raw.split() if _pid_alive(p)]
        if me not in owners:
            owners.append(me)
        out = await self._run("show-options", "-w", "-q", "-v", "-t", window_key, ORIG_OPTION,
                              sid=window_key)
        stored = out.strip()
        if stored:
            parts = stored.split(" ")
            if len(parts) == 3 and parts[0].isdigit() and parts[1].isdigit():
                await self._run("set-option", "-w", "-t", window_key, OWNERS_OPTION,
                                " ".join(owners), sid=window_key)
                return (int(parts[0]), int(parts[1]), None if parts[2] == "-" else parts[2])
        size = await self._run("display-message", "-p", "-t", window_key,
                               "#{window_width} #{window_height}", sid=window_key)
        try:
            w, h = (int(v) for v in size.split())
        except ValueError:
            raise LookupError(window_key) from None
        opt = (await self._run("show-options", "-w", "-q", "-v", "-t", window_key, "window-size",
                               sid=window_key)).strip() or None
        await self._run("set-option", "-w", "-t", window_key, ORIG_OPTION,
                        f"{w} {h} {opt or '-'}", sid=window_key)
        await self._run("set-option", "-w", "-t", window_key, OWNERS_OPTION,
                        " ".join(owners), sid=window_key)
        return (w, h, opt)

    async def set_frame(self, window_key: str, frame: Any) -> None:
        """Back to the recorded size once the last live owner process lets go, then the window's
        ``window-size`` as it was (usually unset again, so it follows attached clients)."""
        w, h, opt = frame
        try:
            owners_raw = await self._run("show-options", "-w", "-q", "-v", "-t", window_key,
                                         OWNERS_OPTION, sid=window_key)
            me = str(os.getpid())
            remaining = [p for p in owners_raw.split() if p != me and _pid_alive(p)]
            if remaining:
                await self._run("set-option", "-w", "-t", window_key, OWNERS_OPTION,
                                " ".join(remaining), sid=window_key)
                return
            await self._run("resize-window", "-t", window_key, "-x", str(w), "-y", str(h),
                            sid=window_key)
            if opt is None:
                await self._run("set-option", "-w", "-u", "-t", window_key, "window-size",
                                sid=window_key)
            else:
                await self._run("set-option", "-w", "-t", window_key, "window-size", opt,
                                sid=window_key)
            await self._run("set-option", "-w", "-u", "-t", window_key, ORIG_OPTION,
                            sid=window_key)
            await self._run("set-option", "-w", "-u", "-t", window_key, OWNERS_OPTION,
                            sid=window_key)
        except TabGone:
            return  # window gone, nothing to restore

    async def restore_orphans(self) -> None:
        """Windows still small for a phone although whoever shrank them is gone (killed, or the machine slept)."""
        try:
            out = await self._run("list-windows", "-a", "-F",
                                  _SEP.join(("#{window_id}", "#{%s}" % ORIG_OPTION, "#{%s}" % OWNERS_OPTION)))
        except _NoServer:
            return
        for line in _split_output(out):
            key, _, rest = line.partition(_SEP)
            orig, _, owners = rest.partition(_SEP)
            parts = orig.split(" ")
            if len(parts) == 3 and parts[0].isdigit() and parts[1].isdigit() \
                    and not any(_pid_alive(p) for p in owners.split()):
                await self.set_frame(key, (int(parts[0]), int(parts[1]), None if parts[2] == "-" else parts[2]))

    async def set_grid_size(self, sid: str, cols: int, rows: int) -> None:
        """Resizes the pane's window (tmux sets its ``window-size`` to manual). A split pane
        gets its share of that size, not exactly ``cols`` × ``rows``."""
        await self._run("resize-window", "-t", sid, "-x", str(cols), "-y", str(rows), sid=sid)

    # --- starting, renaming, closing ----------------------------------------
    async def _target_session(self) -> str | None:
        try:
            out = await self._run("list-sessions", "-F", "#{session_activity} #{session_id}")
        except _NoServer:
            return None
        best: tuple[int, str] | None = None
        for line in _split_output(out):
            act, _, sess = line.partition(" ")
            if not sess:
                continue
            key = (int(act) if act.isdigit() else 0, sess)
            if best is None or key[0] > best[0]:
                best = key
        return best[1] if best else None

    async def _session_id(self, name: str) -> str | None:
        try:
            out = await self._run("list-sessions", "-F", "#{session_id} #{session_name}")
        except _NoServer:
            return None
        return next((sid for sid, _, n in (l.partition(" ") for l in _split_output(out)) if n == name), None)

    async def new_tab(self, cwd: str, text: str, group: str | None = None) -> str:
        """A new window in the most recently active session, or a new detached session
        ``leitstand`` when there is none. ``group``: in the session of that name, created if missing.
        The folder is the start directory (``-c``), never typed."""
        start = _escape_format(cwd)
        session = await self._session_id(group) if group else await self._target_session()
        if session is None:
            out = await self._run("new-session", "-d", "-s", _escape_format(group or NEW_SESSION), "-c", start,
                                  "-P", "-F", "#{pane_id}")
        else:
            out = await self._run("new-window", "-t", f"{session}:", "-c", start,
                                  "-P", "-F", "#{pane_id}")
        sid = out.strip()
        if not sid.startswith("%"):
            raise TmuxError("tmux did not name the new pane")
        if text:
            await self._shell_ready(sid)
            # Typed like the iTerm2 path; the final newline is Enter (a carriage return).
            await self.send_text(sid, text[:-1] + "\r" if text.endswith("\n") else text)
        return sid

    async def _shell_ready(self, sid: str) -> None:
        """Until the new shell shows something: some throw away what was typed before their prompt (ash on
        Alpine). One that stays silent is typed into after ``SHELL_WAIT`` anyway."""
        loop = asyncio.get_running_loop()
        until = loop.time() + SHELL_WAIT
        while loop.time() < until:
            if (await self._run("capture-pane", "-p", "-t", sid, sid=sid)).strip():
                await asyncio.sleep(0.15)     # ash first asks the terminal where the cursor is
                return
            await asyncio.sleep(0.05)

    async def rename_session(self, sid: str, name: str) -> None:
        """Renames the pane's tmux window (that also turns its automatic-rename off, so the
        name stays and becomes the tab title)."""
        await self._run("rename-window", "-t", sid, _escape_format(name), sid=sid)

    async def move_tab(self, sid: str, to: str, before: bool) -> None:
        """Moves the pane's window right before or after the target pane's window (also into
        another tmux session); tmux renumbers. Same window: nothing happens."""
        src = await self._run("display-message", "-p", "-t", sid, "#{window_id}", sid=sid)
        dst = await self._run("display-message", "-p", "-t", to, "#{window_id}", sid=to)
        if src.strip() == dst.strip():
            return
        await self._run("move-window", "-d", "-b" if before else "-a", "-s", src.strip(), "-t", dst.strip(), sid=sid)

    async def set_tab_color(self, sid: str, color: str | None) -> None:
        """tmux has no tab colour: the window keeps it in a user option, and its entry in the
        status line gets it as background."""
        if color is None:
            await self._run("set-option", "-w", "-u", "-t", sid, COLOR_OPTION, sid=sid)
            await self._run("set-option", "-w", "-u", "-t", sid, "window-status-style", sid=sid)
        else:
            await self._run("set-option", "-w", "-t", sid, COLOR_OPTION, color, sid=sid)
            await self._run("set-option", "-w", "-t", sid, "window-status-style", f"bg={color}", sid=sid)

    async def close_session(self, sid: str) -> None:
        await self._run("kill-pane", "-t", sid, sid=sid)


class _NoServer(Exception):
    """No tmux server runs on this socket (nothing to list yet)."""


def default_socket_args() -> list[str]:
    """``LEITSTAND_TMUX_SOCKET`` (a path) selects a tmux server other than the default one. Otherwise the user's:
    some set ``TMUX_TMPDIR`` in their shell, which a bare SSH command does not see."""
    path = os.environ.get("LEITSTAND_TMUX_SOCKET")
    if path:
        return ["-S", path]
    uid = os.getuid()
    usual = f"/tmp/tmux-{uid}/default"
    if os.environ.get("TMUX_TMPDIR") or _is_socket(usual):
        return []
    other = f"{os.environ.get('XDG_RUNTIME_DIR') or f'/run/user/{uid}'}/tmux-{uid}/default"
    return ["-S", other] if _is_socket(other) else []


def _is_socket(path: str) -> bool:
    try:
        return stat.S_ISSOCK(os.stat(path).st_mode)
    except OSError:
        return False
