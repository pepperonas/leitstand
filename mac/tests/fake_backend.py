"""In-memory stand-in for iTerm2, implementing iterm_api.Backend."""
from __future__ import annotations

import asyncio
from dataclasses import dataclass, field

from leitstand_iterm import protocol
from leitstand_iterm.iterm_api import ItermUnavailable, Screen, TabGone, TabInfo
from leitstand_iterm.protocol import Style


@dataclass
class FakeSession:
    id: str
    window_key: str
    tab: int
    job: str = "zsh"
    cmd: str = "-zsh"
    title: str = "tab"
    cwd: str | None = "/tmp"
    text: list[str] = field(default_factory=lambda: ["$"])
    history: list[str] = field(default_factory=list)
    sent: list[str] = field(default_factory=list)
    color: str | None = None
    tty: str | None = None
    name: str | None = None          # a tab title set by hand
    faint: tuple[str, ...] = ()      # lines shown in faint text
    on_send: object = None           # called with the session and the text after each send


class FakeBackend:
    def __init__(self) -> None:
        self.sessions: dict[str, FakeSession] = {}
        self.window_sizes: dict[str, tuple[int, int]] = {}
        self.window_order: list[str] = []
        self.listeners: dict[str, list] = {}
        self.calls: list[tuple] = []
        self.screen_fetches = 0
        self.frame_gate: asyncio.Event | None = None   # set_frame blocks until set
        self.fail_set_frame: set[str] = set()          # window keys that fail once
        self.always_fail_set_frame: set[str] = set()   # window keys that always fail
        self.dead = False                              # connection to "iTerm2" closed
        self.fail_calls = False                        # API calls raise ItermUnavailable
        self.new_tabs: list[tuple[str, str]] = []      # (initial directory, typed text) per new tab
        self.fail_new_tab = False

    def alive(self) -> bool:
        return not self.dead

    # --- test helpers -------------------------------------------------
    def add(self, sid, window_key="w1", cols=209, rows=45, **kw) -> FakeSession:
        if window_key not in self.window_sizes:
            self.window_sizes[window_key] = (cols, rows)
            self.window_order.append(window_key)
        tab = sum(1 for s in self.sessions.values() if s.window_key == window_key)
        s = FakeSession(sid, window_key, tab, **kw)
        self.sessions[sid] = s
        return s

    def change(self, sid, text: list[str]) -> None:
        self.sessions[sid].text = text
        for cb in list(self.listeners.get(sid, [])):
            cb()

    def close(self, sid) -> None:
        del self.sessions[sid]

    def _get(self, sid) -> FakeSession:
        try:
            return self.sessions[sid]
        except KeyError:
            raise TabGone(sid) from None

    # --- Backend ------------------------------------------------------
    async def version(self) -> str:
        return "3.7.4"

    async def list_tabs(self) -> list[TabInfo]:
        if self.fail_calls:
            raise ItermUnavailable("connection to iTerm2 lost: ConnectionClosed")
        out = []
        for s in self.sessions.values():
            cols, rows = self.window_sizes[s.window_key]
            out.append(TabInfo(id=s.id, window=self.window_order.index(s.window_key),
                               window_key=s.window_key, tab=s.tab, title=s.title,
                               cwd=s.cwd, job_name=s.job, command_line=s.cmd,
                               cols=cols, rows=rows, color=s.color))
        return out

    async def terminals(self) -> dict:
        return {s.id: (s.tty, s.name) for s in self.sessions.values()}

    async def screen(self, sid) -> Screen:
        s = self._get(sid)
        self.screen_fetches += 1
        cols, rows = self.window_sizes[s.window_key]
        lines = [protocol.line([(ch, Style()) for ch in t]) for t in s.text]
        return Screen(cols=cols, rows=rows, cursor=(0, len(s.text) - 1), lines=lines,
                      text=list(s.text))

    async def prompt_text(self, sid) -> tuple[list[str], list[str]]:
        s = self._get(sid)
        return list(s.text), [l for l in s.text if l not in s.faint]

    async def watch_screen(self, sid, on_change) -> None:
        self._get(sid)
        self.listeners.setdefault(sid, []).append(on_change)
        on_change()  # contract: called once the subscription is in place
        try:
            await asyncio.Event().wait()
        finally:
            self.listeners[sid].remove(on_change)

    async def send_text(self, sid, text) -> None:
        s = self._get(sid)
        s.sent.append(text)
        if s.on_send is not None:
            s.on_send(s, text)
        self.calls.append(("send", sid, text))

    async def history(self, sid, n):
        s = self._get(sid)
        all_lines = s.history + s.text
        return [protocol.line([(ch, Style()) for ch in t]) for t in all_lines[-n:]]

    async def window_key(self, sid) -> str:
        return self._get(sid).window_key

    async def get_frame(self, window_key):
        return self.window_sizes[window_key]

    async def set_frame(self, window_key, frame) -> None:
        self.calls.append(("set_frame", window_key, frame))
        if self.frame_gate is not None:
            await self.frame_gate.wait()
        if window_key in self.always_fail_set_frame:
            raise RuntimeError("window busy")
        if window_key in self.fail_set_frame:
            self.fail_set_frame.discard(window_key)
            raise RuntimeError("window busy")
        self.window_sizes[window_key] = frame

    async def set_grid_size(self, sid, cols, rows) -> None:
        s = self._get(sid)
        self.calls.append(("set_grid_size", sid, cols, rows))
        self.window_sizes[s.window_key] = (cols, rows)

    async def new_tab(self, cwd, text) -> str:
        if self.fail_new_tab:
            raise RuntimeError("tab closed")
        window = self.window_order[0] if self.window_order else "w-new"
        sid = f"N{len(self.new_tabs) + 1}"
        s = self.add(sid, window_key=window, cwd=cwd)
        if text:
            s.sent.append(text)
        self.new_tabs.append((cwd, text))
        return sid

    async def rename_session(self, sid, name) -> None:
        s = self._get(sid)
        s.title = s.name = name

    async def move_tab(self, sid, to, before) -> None:
        """Within one window: the tab of ``sid`` goes right before/after the tab of ``to``."""
        src, dst = self._get(sid), self._get(to)
        order = sorted((s for s in self.sessions.values() if s.window_key == dst.window_key and s is not src),
                       key=lambda s: s.tab)
        i = order.index(dst)
        order.insert(i if before else i + 1, src)
        src.window_key = dst.window_key
        for n, s in enumerate(order):
            s.tab = n

    async def set_tab_color(self, sid, color) -> None:
        self._get(sid).color = color

    async def close_session(self, sid) -> None:
        self._get(sid)
        del self.sessions[sid]
