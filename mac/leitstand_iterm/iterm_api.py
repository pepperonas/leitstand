"""The iTerm2 side, behind the ``Backend`` protocol.

``server.py`` only talks to ``Backend``; tests use an in-memory fake. The real
implementation (``ItermBackend``) wraps the ``iterm2`` Python library.
"""
from __future__ import annotations

import asyncio
import json
import os
import plistlib
import time
import unicodedata
from dataclasses import dataclass
from typing import Any, Callable, Protocol

from . import paths, protocol
from .protocol import Line, Style


class TabGone(Exception):
    """The session no longer exists."""

    def __init__(self, sid: str) -> None:
        super().__init__(sid)
        self.sid = sid


class ItermUnavailable(Exception):
    """iTerm2 cannot be reached (not running, API off, connection lost)."""


@dataclass(frozen=True)
class TabInfo:
    id: str            # iTerm2 session id
    window: int        # index of the window in iTerm2's window list
    window_key: str    # iTerm2 window id, used to remember/restore frames
    tab: int           # index of the tab in its window
    title: str
    cwd: str | None
    job_name: str | None
    command_line: str | None
    cols: int
    rows: int
    color: str | None = None  # tab colour as "#rrggbb"; None: no colour set
    group: str | None = None  # tmux: the name of its session


@dataclass(frozen=True)
class Screen:
    cols: int
    rows: int
    cursor: tuple[int, int]
    lines: list[Line]   # styled runs, see protocol.line
    text: list[str]     # plain text, for classification only


class Backend(Protocol):
    async def version(self) -> str: ...
    async def list_tabs(self) -> list[TabInfo]: ...
    async def terminals(self) -> dict[str, tuple[str | None, str | None]]:
        """Per session: its terminal device, and the tab title if one was set by hand (else None)."""
    async def screen(self, sid: str) -> Screen: ...
    async def prompt_text(self, sid: str) -> tuple[list[str], list[str]]:
        """One look at the screen as plain text: everything, and the same without faint cells
        (placeholders and suggestions in a prompt)."""
    async def watch_screen(self, sid: str, on_change: Callable[[], None]) -> None:
        """Call ``on_change`` once as soon as the subscription is in place
        (covers changes between the first frame and subscribing), then on
        every screen change, until cancelled."""
    async def send_text(self, sid: str, text: str) -> None: ...
    async def history(self, sid: str, n: int) -> list[Line]: ...
    async def window_key(self, sid: str) -> str: ...
    async def get_frame(self, window_key: str) -> Any: ...
    async def set_frame(self, window_key: str, frame: Any) -> None: ...
    async def set_grid_size(self, sid: str, cols: int, rows: int) -> None: ...
    async def new_tab(self, cwd: str, text: str) -> str:
        """Opens a new tab (in the front window, or a new window if there is none) whose session
        starts in ``cwd``, types ``text`` into it (nothing if empty) and returns that session's
        id. Never an existing session."""
    async def rename_session(self, sid: str, name: str) -> None:
        """Sets the session's name (as Edit Session does) and the tab title to exactly that name,
        without iTerm2's " (job)" suffix."""
    async def close_session(self, sid: str) -> None:
        """Closes the session without iTerm2's confirmation (a running program ends)."""
    async def set_tab_color(self, sid: str, color: str | None) -> None:
        """Sets the tab colour (``#rrggbb``) of the session's tab, or removes it (None)."""
    async def move_tab(self, sid: str, to: str, before: bool) -> None:
        """Moves the tab holding session ``sid`` right before (or after) the tab holding ``to``,
        into that tab's window if it is another one. Same tab: nothing happens."""


_COLOR_KEYS = ["Use Separate Colors for Light and Dark Mode",
               "Use Tab Color", "Tab Color",
               "Use Tab Color (Light)", "Tab Color (Light)",
               "Use Tab Color (Dark)", "Tab Color (Dark)"]


def tab_color_from_profile(props: dict[str, str], dark: bool) -> str | None:
    """The tab colour iTerm2 shows, as ``#rrggbb``, from the profile's JSON values; None when the
    tab has none. With separate light/dark colours the one for the current appearance counts."""
    import json  # noqa: PLC0415
    suffix = ""
    if props.get("Use Separate Colors for Light and Dark Mode") in ("1", "true"):
        suffix = " (Dark)" if dark else " (Light)"
    if props.get("Use Tab Color" + suffix) not in ("1", "true"):
        return None
    try:
        c = json.loads(props.get("Tab Color" + suffix) or "null")
        rgb = [c["Red Component"], c["Green Component"], c["Blue Component"]]
    except (ValueError, TypeError, KeyError):
        return None
    return "#" + "".join(f"{max(0, min(255, round(float(v) * 255))):02x}" for v in rgb)


def tab_title_literal(name: str) -> str:
    """iTerm2 reads a tab title as an interpolated string: ``\\(var)`` would be evaluated. Doubling
    every backslash keeps the typed name literal."""
    return name.replace("\\", "\\\\")


# --- real implementation ------------------------------------------------

def iterm_app_version(path: str = "/Applications/iTerm.app/Contents/Info.plist") -> str:
    try:
        with open(path, "rb") as f:
            return str(plistlib.load(f).get("CFBundleShortVersionString", "unknown"))
    except OSError:
        return "unknown"


def _color(c: Any) -> protocol.Color:
    if c is None:
        return None
    try:
        if c.is_rgb:
            rgb = c.rgb
            return "#%02x%02x%02x" % (rgb.red, rgb.green, rgb.blue)
        if c.is_standard:
            return int(c.standard)
    except (ValueError, AttributeError):
        pass
    return None  # alternate (default / reversed default) → terminal default


def _style(cs: Any) -> Style:
    if cs is None:
        return protocol.DEFAULT_STYLE
    return Style(fg=_color(cs.fg_color), bg=_color(cs.bg_color), b=bool(cs.bold),
                 i=bool(cs.italic), u=bool(cs.underline), r=bool(cs.inverse))


def is_wide(cell: str) -> bool:
    """True if the cell holds a character drawn two columns wide."""
    if not cell:
        return False
    if "\ufe0f" in cell:  # emoji presentation selector
        return True
    return unicodedata.east_asian_width(cell[0]) in ("W", "F")


def cell_strings(lc: Any) -> list[str]:
    """The string of every cell of an iterm2 LineContents.

    iTerm2 counts ``num_code_points`` in UTF-16 code units (measured: a
    non-BMP emoji counts 2), while the library's ``string_at`` slices Python
    characters, so it shifts every cell after such a character. Slice the
    UTF-16 text ourselves; fall back to ``string_at`` if the protobuf is not
    reachable."""
    proto = getattr(lc, "_LineContents__proto", None)
    if proto is None:
        out = []
        for x in range(10_000):
            try:
                out.append(lc.string_at(x))
            except IndexError:
                break
        return out
    units = proto.text.encode("utf-16-le")
    out = []
    pos = 0
    for cppc in proto.code_points_per_cell:
        for _ in range(cppc.repeats):
            end = pos + 2 * cppc.num_code_points
            out.append(units[pos:end].decode("utf-16-le", errors="replace"))
            pos = end
    return out


def without_faint(lc: Any) -> str:
    """The line's text with faint cells blanked."""
    out = []
    for x, cell in enumerate(cell_strings(lc)):
        style = lc.style_at(x)
        out.append(" " if style is not None and style.faint else cell)
    return "".join(out).replace("\x00", " ")


def convert_line(lc: Any) -> Line:
    """iterm2 LineContents → protocol Line.

    A cell without code points is the right half of a wide character only if
    the cell before it holds a wide character; then it is skipped. Never-written
    cells (empty, or NUL as iTerm2 reports gaps left by cursor positioning)
    become spaces, so later text keeps its column."""
    cells: list[tuple[str, Style]] = []
    prev = ""
    for x, ch in enumerate(cell_strings(lc)):
        if ch == "" and is_wide(prev):
            prev = ""
            continue
        prev = ch
        if ch == "" or ch == "\x00":
            ch = " "
        # NFC: a decomposed "U" + U+0308 becomes one "Ü" (a renderer may drop the mark).
        cells.append((unicodedata.normalize("NFC", ch), _style(lc.style_at(x))))
    return protocol.line(cells)


# Patient on purpose: behind a locked screen macOS leaves iTerm2 little processor time, and on a busy computer an
# answer can take half a minute. Giving up means connecting again, which is more work for it. When iTerm2 really
# ends, the connection closes and nobody waits.
AUTH_TIMEOUT = 30.0     # seconds for the AppleScript cookie request
CONNECT_TIMEOUT = 30.0  # seconds for each step of connecting
CALL_TIMEOUT = 45.0     # seconds per iTerm2 RPC before treating a silent socket as lost
COLOR_EVERY = 5.0       # seconds a tab's colour is taken from the last look
_auth_state = {"fresh": False}


def _close_connection(conn: Any) -> None:
    if conn is None:
        return
    fut = getattr(conn, "_Connection__dispatch_forever_future", None)
    if fut is not None and hasattr(fut, "cancel"):
        fut.cancel()
    ws = getattr(conn, "websocket", None)
    close_ws = getattr(ws, "close", None)
    if callable(close_ws):
        try:
            coro = close_ws()
            if asyncio.iscoroutine(coro):
                asyncio.ensure_future(coro)
        except Exception:  # noqa: BLE001
            pass


def _reset_iterm2_singletons(iterm2_module: Any) -> None:
    """``iterm2`` caches ``App.instance`` and notification handlers globally and only clears
    them at the end of ``Connection.run()`` (never ``Connection.async_create()``)."""
    app_mod = getattr(iterm2_module, "app", None)
    if hasattr(app_mod, "invalidate_app"):
        app_mod.invalidate_app()
    elif hasattr(iterm2_module, "App"):
        iterm2_module.App.instance = None
    notif_mod = getattr(iterm2_module, "notifications", None)
    handlers = getattr(notif_mod, "_handlers", None)
    if isinstance(handlers, dict):
        handlers.clear()


def _install_auth_patch(iterm2: Any) -> None:
    """``Connection.async_create`` calls the blocking ``authenticate`` on the event loop.
    Replace it with a non-blocking stand-in that reports what ``_authenticate`` (run on
    a worker thread beforehand) found; a forced re-auth is done by the caller instead."""
    conn_cls = iterm2.connection.Connection
    if getattr(conn_cls.authenticate, "_leitstand", False):
        return

    def authenticate(self, force: bool) -> bool:
        if force:
            for var in ("ITERM2_COOKIE", "ITERM2_KEY"):
                os.environ.pop(var, None)
            return False  # makes async_create give up; _create_connection retries
        return _auth_state["fresh"]

    authenticate._leitstand = True  # type: ignore[attr-defined]
    conn_cls.authenticate = authenticate


def _authenticate(iterm2: Any, force: bool) -> bool:
    """Blocking: asks iTerm2 for a cookie via AppleScript (worker thread only)."""
    if force:
        for var in ("ITERM2_COOKIE", "ITERM2_KEY"):
            os.environ.pop(var, None)
    try:
        return bool(iterm2.auth.authenticate(False, "leitstand-iterm"))
    except iterm2.auth.AuthenticationException as e:
        raise ItermUnavailable(f"iTerm2 refused the Python API: {e}") from e


async def _auth_off_loop(iterm2: Any, force: bool, timeout: float) -> bool:
    try:
        return await asyncio.wait_for(asyncio.to_thread(_authenticate, iterm2, force), timeout)
    except asyncio.TimeoutError:
        raise ItermUnavailable(
            "authentication with iTerm2 timed out (no GUI session, or an Automation "
            "permission is waiting to be allowed)") from None


async def _create_connection(iterm2: Any, timeout: float, auth_timeout: float) -> Any:
    _install_auth_patch(iterm2)
    _auth_state["fresh"] = await _auth_off_loop(iterm2, False, auth_timeout)
    try:
        return await asyncio.wait_for(iterm2.Connection.async_create(), timeout)
    except Exception as e:  # noqa: BLE001
        if getattr(e, "status_code", None) != 401 or _auth_state["fresh"]:
            raise
    # The cookie in the environment was stale: get a fresh one (off the loop) once.
    _auth_state["fresh"] = await _auth_off_loop(iterm2, True, auth_timeout)
    return await asyncio.wait_for(iterm2.Connection.async_create(), timeout)


class ItermBackend:
    def __init__(self, connection: Any, app: Any, iterm2_module: Any = None,
                 clock: Callable[[], float] = time.monotonic) -> None:
        self._conn = connection
        self._app = app
        self._iterm2 = iterm2_module
        self._clock = clock
        self._colors: dict[str, tuple[float, bool, str | None]] = {}    # session → when, dark, colour

    @classmethod
    async def connect(cls, timeout: float = CONNECT_TIMEOUT, auth_timeout: float = AUTH_TIMEOUT,
                      iterm2_module: Any = None) -> "ItermBackend":
        """Connects to iTerm2. The library's AppleScript authentication blocks, so it runs
        on a worker thread with ``auth_timeout``; a hang becomes ``ItermUnavailable``."""
        conn = None
        try:
            if iterm2_module is None:
                import iterm2 as iterm2_module  # noqa: PLC0415
            conn = await _create_connection(iterm2_module, timeout, auth_timeout)
            _reset_iterm2_singletons(iterm2_module)
            app = await asyncio.wait_for(iterm2_module.async_get_app(conn), timeout)
        except ItermUnavailable:
            _close_connection(conn)
            raise
        except Exception as e:  # noqa: BLE001 — any failure means "not reachable"
            _close_connection(conn)
            raise ItermUnavailable(f"cannot reach the iTerm2 Python API: {type(e).__name__}: {e}") from e
        if app is None:
            _close_connection(conn)
            raise ItermUnavailable("iTerm2 returned no app")
        return cls(conn, app, iterm2_module)

    def close(self) -> None:
        _close_connection(self._conn)

    def alive(self) -> bool:
        """False once the websocket or dispatch task to iTerm2 is closed."""
        fut = getattr(self._conn, "_Connection__dispatch_forever_future", None)
        if fut is not None and hasattr(fut, "done") and fut.done():
            return False
        ws = getattr(self._conn, "websocket", None)
        if ws is None:
            return True
        closed = getattr(ws, "closed", None)
        return not closed if isinstance(closed, bool) else True

    async def _call(self, coro):
        import websockets  # noqa: PLC0415
        dispatch = getattr(self._conn, "_Connection__dispatch_forever_future", None)
        if dispatch is not None and hasattr(dispatch, "done") and dispatch.done():
            if asyncio.iscoroutine(coro):
                coro.close()
            raise ItermUnavailable("connection to iTerm2 lost")
        try:
            if isinstance(dispatch, asyncio.Future):
                task = asyncio.ensure_future(coro)
                done, _ = await asyncio.wait({task, dispatch}, timeout=CALL_TIMEOUT,
                                             return_when=asyncio.FIRST_COMPLETED)
                if task in done:
                    return task.result()
                task.cancel()
                if dispatch in done:
                    raise ItermUnavailable("connection to iTerm2 lost")
                raise ItermUnavailable("iTerm2 RPC timed out")
            return await asyncio.wait_for(coro, CALL_TIMEOUT)
        except asyncio.TimeoutError:
            raise ItermUnavailable("iTerm2 RPC timed out") from None
        except (websockets.exceptions.ConnectionClosed, ConnectionError, EOFError) as e:
            raise ItermUnavailable(f"connection to iTerm2 lost: {type(e).__name__}") from e

    def _session(self, sid: str):
        s = self._app.get_session_by_id(sid)
        if s is None:
            raise TabGone(sid)
        return s

    async def version(self) -> str:
        return iterm_app_version()

    async def list_tabs(self) -> list[TabInfo]:
        await self._call(self._app.async_refresh())
        theme = await self._call(self._app.async_get_variable("effectiveTheme"))
        dark = "dark" in str(theme or "")
        out: list[TabInfo] = []
        for wi, w in enumerate(self._app.terminal_windows):
            for ti, t in enumerate(w.tabs):
                for s in t.sessions:
                    got = await self._variables(s.session_id, "tab.title", "jobName", "commandLine", "path")
                    if got is None:
                        continue    # closed while we were looking
                    title, job, cmd, cwd = got
                    size = s.grid_size
                    color = await self._color(s.session_id, dark)
                    out.append(TabInfo(id=s.session_id, window=wi, window_key=w.window_id,
                                       tab=ti, title=title or "", cwd=cwd or None,
                                       job_name=job, command_line=cmd,
                                       cols=size.width if size else 0,
                                       rows=size.height if size else 0, color=color))
        for sid in self._colors.keys() - {t.id for t in out}:
            del self._colors[sid]
        return out

    async def _variables(self, sid: str, *names: str) -> list[Any] | None:
        """Several variables of a session in one request (iTerm2 turns every answer into text for its script
        console, so each one costs it time); None when the session is gone."""
        import iterm2  # noqa: PLC0415
        r = (await self._call(iterm2.rpc.async_variable(self._app.connection, session_id=sid, gets=names))).variable_response
        return [json.loads(v) for v in r.values] if r.status == 0 else None

    async def _color(self, sid: str, dark: bool) -> str | None:
        """The tab's colour, asked for again after COLOR_EVERY: it hardly ever changes."""
        known, now = self._colors.get(sid), self._clock()
        if known is not None and known[1] == dark and now - known[0] < COLOR_EVERY:
            return known[2]
        color = await self._tab_color(sid, dark)
        self._colors[sid] = (now, dark, color)
        return color

    async def terminals(self) -> dict[str, tuple[str | None, str | None]]:
        out: dict[str, tuple[str | None, str | None]] = {}
        for w in self._app.terminal_windows:
            for t in w.tabs:
                title = await self._call(t.async_get_variable("titleOverride"))
                for s in t.sessions:
                    tty = await self._call(s.async_get_variable("tty"))
                    out[s.session_id] = (tty or None, title.replace("\\\\", "\\") if title else None)
        return out

    async def _tab_color(self, sid: str, dark: bool) -> str | None:
        """Only the seven colour keys of the profile, not the whole profile."""
        import iterm2  # noqa: PLC0415
        try:
            r = await self._call(iterm2.rpc.async_get_profile(self._app.connection, sid, _COLOR_KEYS))
        except ItermUnavailable:
            raise
        except Exception:  # noqa: BLE001 - a session that just closed; the colour is not worth an error
            return None
        props = {p.key: p.json_value for p in r.get_profile_property_response.properties}
        return tab_color_from_profile(props, dark)

    async def screen(self, sid: str) -> Screen:
        s = self._session(sid)
        try:
            contents = await self._call(s.async_get_screen_contents())
        except ItermUnavailable:
            raise
        except Exception as e:  # RPCException when the session just closed
            if self._app.get_session_by_id(sid) is None:
                raise TabGone(sid) from e
            raise
        lines: list[Line] = []
        text: list[str] = []
        for i in range(contents.number_of_lines):
            lc = contents.line(i)
            lines.append(convert_line(lc))
            text.append(lc.string.replace("\x00", " "))
        size = s.grid_size
        cur = contents.cursor_coord
        return Screen(cols=size.width if size else 0, rows=size.height if size else 0,
                      cursor=(cur.x, cur.y), lines=lines, text=text)

    async def prompt_text(self, sid: str) -> tuple[list[str], list[str]]:
        s = self._session(sid)
        try:
            contents = await self._call(s.async_get_screen_contents())
        except ItermUnavailable:
            raise
        except Exception as e:  # RPCException when the session just closed
            if self._app.get_session_by_id(sid) is None:
                raise TabGone(sid) from e
            raise
        lines = [contents.line(i) for i in range(contents.number_of_lines)]
        return [lc.string.replace("\x00", " ") for lc in lines], [without_faint(lc) for lc in lines]

    async def watch_screen(self, sid: str, on_change: Callable[[], None]) -> None:
        s = self._session(sid)
        iterm2 = self._iterm2
        notifications = getattr(iterm2, "notifications", None) if iterm2 is not None else None
        subscribe = getattr(notifications, "async_subscribe_to_screen_update_notification", None)
        unsubscribe = getattr(notifications, "async_unsubscribe", None)
        if subscribe is not None and unsubscribe is not None:
            # Direct callback subscription avoids ScreenStreamer's drop window between async_get()
            # calls (where self.future is None and the final running->done frame could be missed).
            async def _on_update(_conn: Any, _msg: Any) -> None:
                on_change()

            token = await self._call(subscribe(self._conn, _on_update, sid))
            try:
                on_change()
                await asyncio.get_running_loop().create_future()
            finally:
                try:
                    await unsubscribe(self._conn, token)
                except Exception:  # noqa: BLE001 — connection or tab may already be gone
                    pass
            return
        async with s.get_screen_streamer(want_contents=False) as streamer:
            on_change()
            while True:
                await self._call(streamer.async_get())
                on_change()

    async def send_text(self, sid: str, text: str) -> None:
        await self._call(self._session(sid).async_send_text(text))

    async def history(self, sid: str, n: int) -> list[Line]:
        import iterm2  # noqa: PLC0415
        s = self._session(sid)
        async with iterm2.Transaction(self._conn):
            li = await self._call(s.async_get_line_info())
            end = li.overflow + li.scrollback_buffer_height + li.mutable_area_height
            first = max(li.overflow, end - n)
            got = await self._call(s.async_get_contents(first, end - first))
        return [convert_line(lc) for lc in got]

    async def window_key(self, sid: str) -> str:
        s = self._session(sid)
        w = self._app.get_window_and_tab_for_session(s)[0]
        if w is None:
            raise TabGone(sid)
        return w.window_id

    async def get_frame(self, window_key: str) -> Any:
        w = self._app.get_window_by_id(window_key)
        if w is None:
            raise LookupError(window_key)
        return await self._call(w.async_get_frame())

    async def set_frame(self, window_key: str, frame: Any) -> None:
        w = self._app.get_window_by_id(window_key)
        if w is None:
            return  # window gone, nothing to restore
        await self._call(w.async_set_frame(frame))

    async def set_grid_size(self, sid: str, cols: int, rows: int) -> None:
        import iterm2  # noqa: PLC0415
        await self._call(self._session(sid).async_set_grid_size(iterm2.Size(cols, rows)))

    async def new_tab(self, cwd: str, text: str) -> str:
        iterm2 = self._iterm2
        if iterm2 is None:
            import iterm2  # noqa: PLC0415
        if not paths.plain(cwd):    # every caller checks; this is the last door
            raise ValueError("the folder's name cannot be used")
        # The folder is the session's initial working directory (a profile customization of this
        # one session only), so it is never typed and never goes through a shell's quoting.
        profile = iterm2.LocalWriteOnlyProfile()
        profile.set_initial_directory_mode(iterm2.InitialWorkingDirectory.INITIAL_WORKING_DIRECTORY_CUSTOM)
        profile.set_custom_directory(cwd)
        await self._call(self._app.async_refresh())
        window = getattr(self._app, "current_window", None)
        if window is None:
            windows = list(getattr(self._app, "windows", None) or [])
            window = windows[0] if windows else None
        if window is None:
            window = await self._call(iterm2.Window.async_create(self._conn, profile_customizations=profile))
            tab = window.current_tab if window is not None else None
        else:
            tab = await self._call(window.async_create_tab(profile_customizations=profile))
        if tab is None or tab.current_session is None:
            raise RuntimeError("the new tab closed right away")
        if len(tab.sessions) != 1:
            # Not the plain new tab we asked for (a profile that splits): type into nothing.
            raise RuntimeError("the new tab has more than one session")
        session = tab.current_session
        if text:
            await self._call(session.async_send_text(text))
        return session.session_id

    async def rename_session(self, sid: str, name: str) -> None:
        session = self._session(sid)
        await self._call(session.async_set_name(name))
        # iTerm2's default tab title is "<session name> (<job>)", so the tab would read
        # "Build (claude)". Setting the tab title as Edit Tab Title does shows the name alone.
        tab = session.tab
        if tab is not None:
            await self._call(tab.async_set_title(tab_title_literal(name)))

    async def move_tab(self, sid: str, to: str, before: bool) -> None:
        # The whole order is sent below. Right after another move the library still has the one before.
        await self._call(self._app.async_refresh())
        src, dst = self._session(sid).tab, self._session(to).tab
        if src is None or dst is None or src.tab_id == dst.tab_id:
            return
        window = self._app.get_window_for_tab(dst.tab_id)
        if window is None:
            raise TabGone(to)
        tabs = [t for t in window.tabs if t.tab_id != src.tab_id]
        i = next(n for n, t in enumerate(tabs) if t.tab_id == dst.tab_id)
        tabs.insert(i if before else i + 1, src)
        await self._call(window.async_set_tabs(tabs))

    async def set_tab_color(self, sid: str, color: str | None) -> None:
        import iterm2  # noqa: PLC0415
        change = iterm2.LocalWriteOnlyProfile()
        on = color is not None
        # All three variants, so the tab shows it whether or not light/dark colours are separate.
        change.set_use_tab_color(on)
        change.set_use_tab_color_light(on)
        change.set_use_tab_color_dark(on)
        if on:
            c = iterm2.Color(int(color[1:3], 16), int(color[3:5], 16), int(color[5:7], 16))
            change.set_tab_color(c)
            change.set_tab_color_light(c)
            change.set_tab_color_dark(c)
        await self._call(self._session(sid).async_set_profile_properties(change))
        self._colors.pop(sid, None)

    async def close_session(self, sid: str) -> None:
        # force=True: no confirmation dialog on the Mac; the phone already asked.
        await self._call(self._session(sid).async_close(force=True))
