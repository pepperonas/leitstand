"""Request loop: reads protocol requests, talks to a ``Backend``, emits messages.

Never logs screen contents. Window sizes changed by ``resize`` are restored on
``restore``, on stdin EOF and when the run task is cancelled (SIGTERM/SIGHUP).
"""
from __future__ import annotations

import asyncio
import sys
import time
import unicodedata
from dataclasses import dataclass, field
from typing import Any, Callable

from . import __version__, classify, paths, protocol
from . import pasted
from . import recap as recap_mod
from . import updater as updater_mod
from . import ledger as ledger_mod
from . import usage as usage_mod
from .output import FRAME_BACKLOG_LIMIT
from .iterm_api import Backend, ItermUnavailable, Screen, TabGone
from .protocol import ProtocolError

EXIT_OK = 0
EXIT_ITERM_UNAVAILABLE = 3
RESTORE_TIMEOUT = 10.0  # seconds per window; a dead iTerm2 must not hang the exit
BACKLOG_RETRY = 0.1  # seconds between looks at a full output buffer
RESTORE_BACKOFF_MIN = 2.0   # seconds before a failed idle restore is tried again
RESTORE_BACKOFF_MAX = 60.0
IDLE_RESTORE_AFTER = 45.0  # seconds without any request before resized windows are restored


def _log(msg: str) -> None:
    print(f"leitstand-iterm: {msg}", file=sys.stderr, flush=True)


@dataclass
class _Watch:
    sid: str
    dirty: asyncio.Event = field(default_factory=asyncio.Event)
    last_sent: float = 0.0
    last_frame: dict | None = None
    tasks: list[asyncio.Task] = field(default_factory=list)


class _Fatal(Exception):
    pass


class WindowRegistry:
    """Original frames of resized windows, shared by every client of one process.

    Two clients can resize the same window (the phone reconnects while its old SSH
    session still hangs). Only the first resizer records the original; a client's
    restore, idle restore or disconnect releases only its own claim, and the window
    gets its original back when the last owner lets go. Then every client that had
    resized it and is still connected gets ``restored``.
    """

    def __init__(self) -> None:
        self._originals: dict[str, Any] = {}           # window_key -> frame before any resize
        self._owners: dict[str, set] = {}               # window_key -> clients holding it resized
        self._resizers: dict[str, set] = {}             # window_key -> clients to tell on restore
        self._lock = asyncio.Lock()

    def owns(self, client: Any) -> bool:
        return any(client in o for o in self._owners.values())

    async def acquire(self, key: str, client: Any, get_frame: Callable[[], Any]) -> bool:
        async with self._lock:
            if key not in self._originals:
                self._originals[key] = await get_frame()
            owners = self._owners.setdefault(key, set())
            added = client not in owners
            owners.add(client)
            self._resizers.setdefault(key, set()).add(client)
            return added

    async def discard_unresized(self, key: str, client: Any) -> None:
        """Rolls back a fresh ``acquire`` when the immediately following ``set_grid_size`` failed."""
        async with self._lock:
            owners = self._owners.get(key)
            if owners is not None:
                owners.discard(client)
                if not owners:
                    del self._owners[key]
                    self._originals.pop(key, None)
            resizers = self._resizers.get(key)
            if resizers is not None:
                resizers.discard(client)
                if not resizers:
                    del self._resizers[key]

    async def release(self, client: Any, set_frame: Callable[[str, Any], Any], *,
                      notify_self: bool, log: bool = True) -> bool:
        """Gives up every claim of ``client``. True when none is left; a window whose
        restore failed stays claimed (retried on the next release)."""
        async with self._lock:
            for key in [k for k, o in self._owners.items() if client in o]:
                owners = self._owners[key]
                if len(owners) > 1:
                    owners.discard(client)  # someone else still needs it resized
                    continue
                try:
                    await asyncio.wait_for(set_frame(key, self._originals[key]), RESTORE_TIMEOUT)
                except ItermUnavailable:
                    if log:
                        _log("restoring a window failed: iTerm2 unavailable")
                    continue
                except Exception as e:  # noqa: BLE001 — restore the others anyway
                    if log:
                        _log(f"restoring a window failed: {type(e).__name__}")
                    continue
                del self._originals[key], self._owners[key]
                for c in self._resizers.pop(key, set()):
                    if c is not client or notify_self:
                        c.notify_restored()
            return not self.owns(client)

    def forget(self, client: Any) -> None:
        """``client`` is gone. A window it could not restore keeps its original (a later
        resizer must not record the shrunken size as the original)."""
        for key in list(self._owners):
            self._owners[key].discard(client)
        for rs in self._resizers.values():
            rs.discard(client)


# Tab polling while the app is in front, and while it only keeps watch in the background.
LIVE_POLL = 0.5
IDLE_POLL = 3.0
# A working agent redraws its spinner many times a second. Reading its screen is the dearest request of all
# (7 ms of iTerm2's processor time per tab), and it only tells whether the agent still works.
RUNNING_GAP = 1.5
SLOW_AFTER = 3.0    # a first list that takes longer is preceded by the last known one


class Server:
    def __init__(self, backend: Backend, send: Callable[[dict], None], *,
                 poll_interval: float = 1.0, frame_interval: float = 0.1,
                 live_interval: float = LIVE_POLL, idle_interval: float = IDLE_POLL,
                 idle_restore_after: float = IDLE_RESTORE_AFTER,
                 watchdog_interval: float = 1.0,
                 backlog: Callable[[], int] = lambda: 0,
                 registry: WindowRegistry | None = None,
                 clock: Callable[[], float] = time.monotonic,
                 home: str | None = None,
                 usage: Any = None,
                 ledger: Any = None,
                 updater: Callable[[str], str] | None = None,
                 on_updated: Callable[[], None] | None = None,
                 keeper: Any = None,
                 recaller: Any = None,
                 running_gap: float = RUNNING_GAP, slow_after: float = SLOW_AFTER,
                 known: dict | None = None, control: bool = False,
                 recap: Callable[..., Any] = recap_mod.create) -> None:
        self.backend = backend
        # `keep` needs a process that outlives the app's connection: only the daemon has a keeper.
        self._keeper = keeper
        # `recall` too: what was open before is noted while no app is connected.
        self._recaller = recaller
        self._recall_task: asyncio.Task | None = None
        self._last_lost: dict | None = None
        self._recap = recap
        self._recap_task: asyncio.Task | None = None
        self._image_task: asyncio.Task | None = None
        # `dirs` and `launch` never leave this folder (tests pass a temporary one).
        self.home = home if home is not None else paths.user_home()
        # Usage limits of the AI tools (`usage`); by default the process-wide collector.
        self._usage = usage
        self._ledger = ledger   # what was used day by day; by default the process-wide one
        # `update`: installs the helper of a release; on_updated ends the daemon (launchd restarts it).
        self._updater = updater if updater is not None else updater_mod.update
        self._on_updated = on_updated
        self._update_task: asyncio.Task | None = None
        # A phone in airplane mode does not close its TCP connection, and sshd may not notice
        # for hours, so stdin EOF never comes. While a window is resized the app pings every
        # 15 s; after idle_restore_after seconds without any request, sizes are restored.
        self.idle_restore_after = idle_restore_after
        self.watchdog_interval = watchdog_interval
        self._clock = clock
        self._last_request = clock()
        self._send = send
        # Bytes the output still holds for a slow reader; frames wait while it is too high.
        self._backlog = backlog
        self.poll_interval = poll_interval
        # `pace`: the app says whether it is in front (poll fast) or in the background (slowly).
        # Until it says, the classic interval applies (older apps never send it).
        self.live_interval = live_interval
        self.idle_interval = idle_interval
        self._live: bool | None = None
        self._pace_changed: asyncio.Event | None = None
        self.frame_interval = frame_interval
        self._control = control     # the daemon also offers screen, lock and sound (control.py)
        self._running_gap = running_gap
        self._slow_after = slow_after
        # The last list any client got ("tabs"), shared by the clients of the daemon.
        self._known = known if known is not None else {}
        self._listing = False
        self._last_tabs: list[dict] | None = None
        self._watches: dict[str, _Watch] = {}
        self._status_cache: dict[str, tuple[str, str, str | None]] = {}
        self._status_age: dict[str, int] = {}
        self._status_read: dict[str, float] = {}    # when the screen was read last
        self._status_dirty: set[str] = set()
        self._status_watchers: dict[str, asyncio.Task] = {}
        self._status_fallback: set[str] = set()
        # Shared with the other clients of the daemon; --direct and tests get their own.
        self._registry = registry if registry is not None else WindowRegistry()
        self._fatal: asyncio.Future | None = None

    # --- lifecycle -----------------------------------------------------
    async def run(self, reader: asyncio.StreamReader) -> int:
        self._fatal = asyncio.get_running_loop().create_future()
        self._pace_changed = asyncio.Event()
        poll = asyncio.ensure_future(self._poll_loop())
        watchdog = asyncio.ensure_future(self._watchdog_loop())
        reading: asyncio.Task | None = None
        try:
            self._send(protocol.hello(await self.backend.version(),
                                      getattr(self.backend, "name", "iterm2"),
                                      (*(("keep",) if self._keeper is not None else ()),
                                       *(("recall",) if self._recaller is not None else ()),
                                       *(("control",) if self._control else ()))))
            reading = asyncio.ensure_future(self._read_loop(reader))
            done, _ = await asyncio.wait({reading, self._fatal},
                                         return_when=asyncio.FIRST_COMPLETED)
            if self._fatal in done:
                reading.cancel()
                self._send(protocol.error("iterm_unavailable", str(self._fatal.result())))
                return EXIT_ITERM_UNAVAILABLE
            reading.result()
            return EXIT_OK
        except ItermUnavailable as e:
            self._send(protocol.error("iterm_unavailable", str(e)))
            return EXIT_ITERM_UNAVAILABLE
        finally:
            if reading is not None:
                reading.cancel()
            poll.cancel()
            watchdog.cancel()
            if self._recap_task is not None:
                self._recap_task.cancel()  # ends the AI process with it
            if self._image_task is not None:
                self._image_task.cancel()
            # `recall` goes on: the tabs it opens belong to the computer, not to this connection.
            for sid in list(self._watches):
                self._stop_watch(sid)
            for sid in list(self._status_watchers):
                self._drop_status(sid)
            await self._restore_to_completion()

    async def _restore_to_completion(self) -> None:
        """Restore every window even if we get cancelled again meanwhile
        (second SIGTERM/SIGHUP); re-raise the cancellation afterwards. A failing
        restore is logged (type name only) and does not replace the exception
        that is ending the run."""
        restore = asyncio.ensure_future(self._restore_all())
        cancelled = False
        while not restore.done():
            try:
                await asyncio.shield(restore)
            except asyncio.CancelledError:
                cancelled = True
            except Exception as e:  # noqa: BLE001 — never mask the shutdown cause
                _log(f"restore failed: {type(e).__name__}")
                break
        self._registry.forget(self)
        if cancelled:
            raise asyncio.CancelledError

    def _die(self, e: ItermUnavailable) -> None:
        if self._fatal is not None and not self._fatal.done():
            self._fatal.set_result(str(e))

    @staticmethod
    async def _discard_rest_of_line(reader: asyncio.StreamReader, consumed: int) -> None:
        while True:
            if consumed > 0:
                try:
                    await reader.readexactly(consumed)
                except asyncio.IncompleteReadError:
                    return
            try:
                await reader.readuntil(b"\n")
                return
            except asyncio.LimitOverrunError as e:
                consumed = e.consumed
            except asyncio.IncompleteReadError:
                return

    async def _read_loop(self, reader: asyncio.StreamReader) -> None:
        use_readuntil = hasattr(reader, "readuntil") and hasattr(reader, "readexactly")
        while True:
            if use_readuntil:
                try:
                    raw = await reader.readuntil(b"\n")
                except asyncio.IncompleteReadError as e:
                    if not e.partial:
                        return  # EOF: session over
                    raw = e.partial
                except asyncio.LimitOverrunError as e:
                    await self._discard_rest_of_line(reader, e.consumed)
                    self._send(protocol.error("bad_request", "line too long"))
                    continue
                except ValueError:
                    self._send(protocol.error("bad_request", "line too long"))
                    continue
            else:
                try:
                    raw = await reader.readline()
                except (ValueError, asyncio.LimitOverrunError):
                    self._send(protocol.error("bad_request", "line too long"))
                    continue
                if not raw:
                    return  # EOF: session over
            self._last_request = self._clock()
            text = raw.decode("utf-8", errors="replace").strip()
            if not text:
                continue
            try:
                req = protocol.parse_request(text)
            except ProtocolError as e:
                self._send(e.to_message())
                continue
            await self._handle(req)

    async def _handle(self, req: dict) -> None:
        sid = req.get("id")
        rid = req.get("req")
        try:
            await getattr(self, "_op_" + req["op"])(req)
        except ProtocolError as e:
            self._send(protocol.error(e.code, e.message, sid, rid))
        except TabGone:
            self._send(protocol.error("no_such_tab", "no such tab", sid, rid))
        except ItermUnavailable as e:
            self._die(e)
        except Exception as e:  # noqa: BLE001
            _log(f"internal error in {req['op']}: {type(e).__name__}")
            # Type name only: exception text may quote screen contents.
            self._send(protocol.error("internal", type(e).__name__, sid, rid))

    # --- tabs ----------------------------------------------------------
    def _ensure_status_watch(self, sid: str) -> None:
        if sid in self._status_watchers or sid in self._status_fallback:
            return
        self._status_dirty.add(sid)
        self._status_watchers[sid] = asyncio.ensure_future(self._listen_status(sid))

    async def _listen_status(self, sid: str) -> None:
        try:
            await self.backend.watch_screen(sid, lambda: self._status_dirty.add(sid))
        except TabGone:
            self._drop_status(sid)
        except ItermUnavailable as e:
            self._die(e)
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001 — fall back to polling this tab
            self._status_watchers.pop(sid, None)
            self._status_fallback.add(sid)

    def _drop_status(self, sid: str) -> None:
        task = self._status_watchers.pop(sid, None)
        if task is not None and task is not asyncio.current_task():
            task.cancel()
        self._status_cache.pop(sid, None)
        self._status_age.pop(sid, None)
        self._status_read.pop(sid, None)
        self._status_dirty.discard(sid)
        self._status_fallback.discard(sid)

    def _note_screen_text(self, sid: str, text: list[str]) -> None:
        cached = self._status_cache.get(sid)
        if cached is not None:
            tool = cached[0]
            state = classify.status(tool, text)
            self._status_cache[sid] = (tool, state, classify.hint(tool, text, state))
            self._status_age[sid] = 0
            w = self._watches.get(sid)
            if w is None or not w.dirty.is_set():
                self._status_dirty.discard(sid)

    async def _snapshot(self) -> list[dict]:
        if self._keeper is not None:
            await self._keeper.sync(self.backend)
        tabs = []
        seen: set[str] = set()
        for t in await self.backend.list_tabs():
            seen.add(t.id)
            tool = classify.tool(t.job_name, t.command_line)
            status = "unknown"
            if tool != "shell" and self._listing:
                self._ensure_status_watch(t.id)
                cached = self._status_cache.get(t.id)
                age = self._status_age.get(t.id, 0) + 1
                # Periodically re-verify "running" / "unknown" tabs even without a dirty flag so a
                # finished agent can never stay stuck on "running".
                stale_active = cached is not None and cached[1] in ("running", "unknown") and age >= 3
                fresh = (cached is not None and cached[1] == "running"
                         and time.monotonic() - self._status_read.get(t.id, 0.0) < self._running_gap)
                if (cached is not None and cached[0] == tool
                        and (fresh or (not stale_active
                                       and t.id not in self._status_dirty
                                       and t.id not in self._status_fallback))):
                    status = cached[1]
                    self._status_age[t.id] = age
                else:
                    self._status_dirty.discard(t.id)
                    self._status_read[t.id] = time.monotonic()
                    try:
                        screen = (await self.backend.screen(t.id)).text
                        status = classify.status(tool, screen)
                    except TabGone:
                        self._drop_status(t.id)
                        continue
                    self._status_cache[t.id] = (tool, status, classify.hint(tool, screen, status))
                    self._status_age[t.id] = 0
            elif t.id in self._status_watchers or t.id in self._status_cache:
                self._drop_status(t.id)
            # NFC: macOS often stores umlauts decomposed (U + U+0308); a renderer that drops the
            # combining mark would show a bare "U".
            tabs.append({"id": t.id, "window": t.window, "tab": t.tab,
                         "title": unicodedata.normalize("NFC", t.title),
                         "cwd": unicodedata.normalize("NFC", t.cwd) if t.cwd else t.cwd,
                         "tool": tool, "status": status,
                         "cols": t.cols, "rows": t.rows, "color": t.color})
            if self._keeper is not None and self._keeper.on(t.id):
                tabs[-1]["keep"] = True
            info = self._status_cache.get(t.id)
            if info and info[2]:
                tabs[-1]["hint"] = info[2]
        for sid in set(self._status_watchers) | set(self._status_cache):
            if sid not in seen:
                self._drop_status(sid)
        if self._listing:
            self._known["tabs"] = tabs
        return tabs

    def _interval(self) -> float:
        if self._live is None:
            return self.poll_interval
        return self.live_interval if self._live else self.idle_interval

    async def _poll_loop(self) -> None:
        while True:
            # A change of pace ends the wait at once: coming to the front shows fresh tabs.
            try:
                await asyncio.wait_for(self._pace_changed.wait(), self._interval())
            except asyncio.TimeoutError:
                pass
            self._pace_changed.clear()
            if not self._listing and not self._watches:
                continue
            try:
                tabs = await self._snapshot()
            except ItermUnavailable as e:
                self._die(e)
                return
            except Exception as e:  # noqa: BLE001
                _log(f"poll failed: {type(e).__name__}")
                continue
            present = {t["id"] for t in tabs}
            for sid in list(self._watches):
                if sid not in present:
                    self._gone(sid)
            if self._listing and tabs != self._last_tabs:
                self._last_tabs = tabs
                self._send({"op": "tabs", "tabs": tabs})
            if self._listing:
                self._send_lost()

    def _send_lost(self) -> None:
        """What was open before iTerm2 ended; only when it changed, and never an empty first one."""
        if self._recaller is None:
            return
        msg = self._recaller.message()
        if msg != self._last_lost and (msg["items"] or self._last_lost is not None):
            self._last_lost = msg
            self._send(msg)

    async def _op_list(self, req: dict) -> None:
        self._listing = True
        looking = asyncio.ensure_future(self._snapshot())
        try:
            done, _ = await asyncio.wait({looking}, timeout=self._slow_after)
            if not done and self._known.get("tabs"):
                self._send({"op": "tabs", "tabs": self._known["tabs"]})
            tabs = await looking
        finally:
            looking.cancel()
        self._last_tabs = tabs
        self._send({"op": "tabs", "tabs": tabs})
        self._send_lost()

    # --- watching ------------------------------------------------------
    def _frame(self, sid: str, s: Screen) -> dict:
        return {"op": "frame", "id": sid, "cols": s.cols, "rows": s.rows,
                "cursor": [s.cursor[0], s.cursor[1]], "lines": s.lines}

    def _emit_frame(self, w: _Watch, s: Screen) -> None:
        self._note_screen_text(w.sid, s.text)
        frame = self._frame(w.sid, s)
        w.last_sent = time.monotonic()
        if frame != w.last_frame:
            w.last_frame = frame
            self._send(frame)

    async def _op_watch(self, req: dict) -> None:
        sid = req["id"]
        screen = await self.backend.screen(sid)  # TabGone → no_such_tab
        self._note_screen_text(sid, screen.text)
        self._stop_watch(sid)
        w = _Watch(sid)
        self._watches[sid] = w
        self._send(self._frame(sid, screen))  # always, even if unchanged
        w.last_frame = self._frame(sid, screen)
        w.last_sent = time.monotonic()
        w.tasks = [asyncio.ensure_future(self._listen(w)),
                   asyncio.ensure_future(self._pump(w))]

    async def _listen(self, w: _Watch) -> None:
        try:
            await self.backend.watch_screen(w.sid, w.dirty.set)
        except TabGone:
            self._gone(w.sid)
        except ItermUnavailable as e:
            self._die(e)
        except asyncio.CancelledError:
            raise
        except Exception as e:  # noqa: BLE001
            _log(f"screen watch failed: {type(e).__name__}")
            if self._stop_watch(w.sid):
                self._send(protocol.error("internal", type(e).__name__, w.sid))

    async def _pump(self, w: _Watch) -> None:
        """At most one frame per ``frame_interval``; the latest state wins."""
        while True:
            await w.dirty.wait()
            wait = w.last_sent + self.frame_interval - time.monotonic()
            if wait > 0:
                await asyncio.sleep(wait)
            if self._backlog() > FRAME_BACKLOG_LIMIT:
                # The reader is not keeping up (phone off the network, busy tab): keep the
                # change pending and look again later; never block the loop.
                await asyncio.sleep(max(self.frame_interval, BACKLOG_RETRY))
                continue
            w.dirty.clear()
            try:
                screen = await self.backend.screen(w.sid)
            except TabGone:
                self._gone(w.sid)
                return
            except ItermUnavailable as e:
                self._die(e)
                return
            except Exception as e:  # noqa: BLE001
                _log(f"frame fetch failed: {type(e).__name__}")
                w.last_sent = time.monotonic()
                continue
            self._emit_frame(w, screen)

    def _stop_watch(self, sid: str) -> bool:
        w = self._watches.pop(sid, None)
        if w is None:
            return False
        current = asyncio.current_task()
        for t in w.tasks:
            if t is not current:
                t.cancel()
        return True

    def _gone(self, sid: str) -> None:
        if self._stop_watch(sid):
            self._send({"op": "tab_gone", "id": sid})

    async def _op_unwatch(self, req: dict) -> None:
        self._stop_watch(req["id"])

    # --- input, history, size -------------------------------------------
    async def _op_send(self, req: dict) -> None:
        await self.backend.send_text(req["id"], req["text"])
        self._send({"op": "sent", "id": req["id"]})

    async def _op_history(self, req: dict) -> None:
        lines = await self.backend.history(req["id"], req["lines"])
        self._send({"op": "history", "id": req["id"], "lines": lines})

    async def _op_resize(self, req: dict) -> None:
        sid = req["id"]
        key = await self.backend.window_key(sid)
        added = await self._registry.acquire(key, self, lambda: self.backend.get_frame(key))
        try:
            await self.backend.set_grid_size(sid, req["cols"], req["rows"])
        except BaseException:
            if added:
                await self._registry.discard_unresized(key, self)
            raise
        self._send({"op": "resized", "id": sid, "cols": req["cols"], "rows": req["rows"]})

    # --- project folders, starting agents ----------------------------------
    async def _op_dirs(self, req: dict) -> None:
        base, entries, truncated = await asyncio.to_thread(paths.list_dirs, req["base"], self.home)
        msg: dict = {"op": "dirs"}
        if "req" in req:
            msg["req"] = req["req"]
        msg["base"] = base
        msg["dirs"] = [{"name": n, "path": p} for n, p in entries]
        if truncated:
            msg["truncated"] = True
        self._send(msg)

    async def _op_mkdir(self, req: dict) -> None:
        path = await asyncio.to_thread(paths.create_dir, req["parent"], req["name"], self.home)
        self._send({"op": "mkdir", "req": req["req"], "path": path})

    async def _op_launch(self, req: dict) -> None:
        command = paths.check_command(req["command"])
        cwd = await asyncio.to_thread(paths.resolve_dir, req["cwd"], self.home)
        # Always a tab of its own, started in the folder; only the command is typed, never the path
        # (no shell quoting in the security boundary).
        sid = await self.backend.new_tab(cwd, paths.typed_text(command))
        self._send({"op": "launched", "req": req["req"], "id": sid})

    # --- renaming and closing a session ------------------------------------
    async def _known_session(self, sid: str) -> None:
        """Only a session in iTerm2's current list is ever renamed or closed."""
        if sid not in {t.id for t in await self.backend.list_tabs()}:
            raise ProtocolError("no_such_tab", "no such tab", sid)

    async def _op_rename(self, req: dict) -> None:
        await self._known_session(req["id"])
        await self.backend.rename_session(req["id"], req["name"])
        # The new title reaches the app through the next `tabs` message (poll loop).
        self._send({"op": "renamed", "req": req["req"], "id": req["id"], "name": req["name"]})

    async def _op_move(self, req: dict) -> None:
        await self._known_session(req["id"])
        await self._known_session(req["to"])
        await self.backend.move_tab(req["id"], req["to"], req["place"] == "before")
        # The new order reaches the app through the next `tabs` message (poll loop).
        self._send({"op": "moved", "req": req["req"], "id": req["id"]})

    async def _op_update(self, req: dict) -> None:
        # Runs aside: requests are handled one after another, a minutes-long pip run must not
        # hold up pings and the rest of this connection.
        if not updater_mod.try_begin():
            raise ProtocolError("update_failed", "an update is already running")
        self._update_task = asyncio.ensure_future(self._run_update(req["tag"], req["req"]))

    async def _run_update(self, tag: str, rid: str) -> None:
        try:
            try:
                version = await asyncio.to_thread(self._updater, tag)
            except updater_mod.UpdateError as e:
                self._send(protocol.error("update_failed", str(e), None, rid))
                return
            except Exception as e:  # noqa: BLE001
                _log(f"update failed: {type(e).__name__}")
                self._send(protocol.error("update_failed", type(e).__name__, None, rid))
                return
            self._send({"op": "updated", "req": rid, "version": version})
            _log(f"updated to {version} from {tag}")
            # Already that version: nothing was installed, so nothing restarts (and no phone drops).
            if self._on_updated is not None and version != __version__:
                await asyncio.sleep(0.3)  # let the reply leave before the daemon ends
                self._on_updated()
        finally:
            updater_mod.end()

    async def _op_pace(self, req: dict) -> None:
        if req["live"] != self._live:
            self._live = req["live"]
            self._pace_changed.set()

    async def _op_usage(self, req: dict) -> None:
        collector = self._usage if self._usage is not None else usage_mod.shared(self.home)
        providers = await collector.snapshot()
        self._send({"op": "usage", "req": req["req"], "providers": providers})

    async def _op_ledger(self, req: dict) -> None:
        ledger = self._ledger if self._ledger is not None else ledger_mod.shared()
        self._send({"op": "ledger", "req": req["req"], **await ledger.page(req["since"])})

    async def _op_color(self, req: dict) -> None:
        await self._known_session(req["id"])
        await self.backend.set_tab_color(req["id"], req["color"])
        # The colour reaches the app through the next `tabs` message (poll loop).
        self._send({"op": "colored", "req": req["req"], "id": req["id"], "color": req["color"]})

    async def _op_keep(self, req: dict) -> None:
        if self._keeper is None:
            raise ProtocolError("bad_request", "'keep' needs the daemon", req["id"], req["req"])
        await self._known_session(req["id"])
        self._keeper.set(req["id"], req["on"], req["lang"])
        await self._keeper.sync(self.backend)
        # The mark reaches the app through the next `tabs` message (poll loop).
        self._send({"op": "kept", "req": req["req"], "id": req["id"], "on": req["on"]})

    def _need_recaller(self, req: dict) -> None:
        if self._recaller is None:
            raise ProtocolError("bad_request", f"'{req['op']}' needs the daemon", None, req["req"])

    async def _op_recall(self, req: dict) -> None:
        self._need_recaller(req)
        if self._recall_task is not None and not self._recall_task.done():
            raise ProtocolError("recall_busy", "tabs are already being opened", None, req["req"])
        # Aside: many tabs take a while, and pings and keys must go on meanwhile.
        self._recall_task = asyncio.ensure_future(self._run_recall(req["ids"], req["req"]))

    async def _run_recall(self, ids: list[str], rid: str) -> None:
        try:
            opened, failed = await self._recaller.reopen(self.backend, ids)
            self._send({"op": "recalled", "req": rid, "opened": opened, "failed": len(failed)})
            self._send_lost()
        except ItermUnavailable as e:
            self._die(e)
        except Exception as e:  # noqa: BLE001
            _log(f"internal error in recall: {type(e).__name__}")
            self._send(protocol.error("internal", type(e).__name__, None, rid))

    async def _op_forget(self, req: dict) -> None:
        self._need_recaller(req)
        await self._recaller.forget()
        self._send({"op": "forgotten", "req": req["req"]})
        self._send_lost()

    async def _op_recap(self, req: dict) -> None:
        tab = next((t for t in await self.backend.list_tabs() if t.id == req["id"]), None)
        if tab is None:
            raise ProtocolError("no_such_tab", "no such tab", req["id"], req["req"])
        if self._recap_task is not None and not self._recap_task.done():
            raise ProtocolError("recap_busy", "a summary is already being written", req["id"], req["req"])
        # Aside, like an update: it takes a while, and pings and keys must go on meanwhile.
        self._recap_task = asyncio.ensure_future(self._run_recap(tab, req))

    async def _run_recap(self, tab: Any, req: dict) -> None:
        sid, rid = req["id"], req["req"]
        try:
            lines = await self.backend.history(sid, recap_mod.SCREEN_LINES)
            tool = classify.tool(tab.job_name, tab.command_line)
            text = ["".join(r["t"] for r in line) for line in lines]
            status = classify.status(tool, (await self.backend.screen(sid)).text) if tool != "shell" else "unknown"
            result = await self._recap(
                tool=tool, title=tab.title, cwd=tab.cwd, screen=text, status=status, lang=req["lang"],
                tools=req["tools"] or list(recap_mod.TOOLS), home=self.home, now=time.time())
            self._send({"op": "recap", "req": rid, "id": sid, **result})
        except recap_mod.RecapError as e:
            self._send(protocol.error(e.code, str(e), sid, rid))
        except TabGone:
            self._send(protocol.error("no_such_tab", "no such tab", sid, rid))
        except ItermUnavailable as e:
            self._die(e)
        except Exception as e:  # noqa: BLE001 — type name only: the text may quote the session
            _log(f"internal error in recap: {type(e).__name__}")
            self._send(protocol.error("internal", type(e).__name__, sid, rid))

    async def _op_image(self, req: dict) -> None:
        sid, rid = req["id"], req["req"]
        tab = next((t for t in await self.backend.list_tabs() if t.id == sid), None)
        if tab is None:
            raise ProtocolError("no_such_tab", "no such tab", sid, rid)
        if self._image_task is not None and not self._image_task.done():
            raise ProtocolError("image_busy", "a picture is already being looked for", sid, rid)
        # Aside: finding the log can take a moment, and keys must go on meanwhile.
        self._image_task = asyncio.ensure_future(self._run_image(tab, req))

    async def _run_image(self, tab: Any, req: dict) -> None:
        sid, rid = req["id"], req["req"]
        try:
            lines = await self.backend.history(sid, recap_mod.SCREEN_LINES)
            path = await asyncio.to_thread(
                pasted.save, tool=classify.tool(tab.job_name, tab.command_line), cwd=tab.cwd,
                screen=["".join(r["t"] for r in line) for line in lines], number=req["number"], home=self.home)
            self._send({"op": "image", "req": rid, "id": sid, "path": path})
        except pasted.PastedError as e:
            self._send(protocol.error(e.code, str(e), sid, rid))
        except TabGone:
            self._send(protocol.error("no_such_tab", "no such tab", sid, rid))
        except ItermUnavailable as e:
            self._die(e)
        except Exception as e:  # noqa: BLE001 — type name only: the text may quote the session
            _log(f"internal error in image: {type(e).__name__}")
            self._send(protocol.error("internal", type(e).__name__, sid, rid))

    async def _op_close(self, req: dict) -> None:
        await self._known_session(req["id"])
        await self.backend.close_session(req["id"])
        # The poll loop drops it from `tabs` and sends `tab_gone` to a watcher.
        self._send({"op": "closed", "req": req["req"], "id": req["id"]})

    async def _op_ping(self, req: dict) -> None:
        self._send({"op": "pong"})

    async def _watchdog_loop(self) -> None:
        backoff = 0.0      # 0: no failed idle restore pending
        retry_at = 0.0
        while True:
            await asyncio.sleep(self.watchdog_interval)
            if not self._registry.owns(self):
                backoff = 0.0
                continue
            now = self._clock()
            if now - self._last_request < self.idle_restore_after or (backoff and now < retry_at):
                continue
            if not backoff:
                _log("no request for a while: restoring resized windows")
            # A window that keeps failing is logged once, then retried with growing pauses.
            # `restored` comes from the registry, and only if a window really got its size back.
            if await self._restore_all(log=not backoff, notify_self=True):
                backoff = 0.0
            else:
                backoff = min(backoff * 2, RESTORE_BACKOFF_MAX) if backoff else RESTORE_BACKOFF_MIN
                retry_at = self._clock() + backoff

    async def _op_restore(self, req: dict) -> None:
        if await self._restore_all():
            self._send({"op": "restored"})
        else:
            self._send(protocol.error("internal", "restore incomplete"))

    def notify_restored(self) -> None:
        """A window this client had resized got its original size back."""
        self._send({"op": "restored"})

    async def _restore_all(self, log: bool = True, notify_self: bool = False) -> bool:
        """Release this client's claims; a window is restored when its last owner lets go.
        A failed window stays claimed and is retried by the next restore."""
        return await self._registry.release(self, self.backend.set_frame,
                                            notify_self=notify_self, log=log)
