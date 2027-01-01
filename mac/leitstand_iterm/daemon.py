"""``leitstand-iterm daemon``: runs as a user LaunchAgent in the GUI session.

The iterm2 library authenticates through AppleScript (osascript). From an SSH login,
outside the user's GUI session, that may hang or need an Automation permission nobody
can click. The daemon therefore holds the iTerm2 connection itself (reconnecting when
iTerm2 restarts) and serves every client on a Unix socket with its own ``Server``, so
window sizes are restored per client when its connection ends. ``serve`` (what the app
runs over SSH) is only a byte pipe to this socket (see ``proxy.py``).

Diagnostics go to stderr (the LaunchAgent sends it to ~/Library/Logs) and never
include screen contents.
"""
from __future__ import annotations

import asyncio
import os
import socket
import sys
from pathlib import Path
from typing import Any, Awaitable, Callable

from . import protocol
from .control import Control, control_path
from .peer import default_policy, peer_pid
from .iterm_api import ItermUnavailable
from .keep import CHECK_EVERY, Keeper
from .recall import LOOK_EVERY, Recaller
from .output import TransportOutput
from .server import EXIT_ITERM_UNAVAILABLE, Server, WindowRegistry

SOCKET_ENV = "LEITSTAND_ITERM_SOCKET"
READ_LIMIT = 4 * 1024 * 1024  # longest accepted request line
CONNECT_WAIT = 12.0  # a client waits this long for iTerm2 (the app gives up after 20 s)


def socket_path() -> Path:
    env = os.environ.get(SOCKET_ENV)
    if env:
        return Path(env)
    return Path.home() / ".local" / "share" / "leitstand" / "iterm.sock"


def _log(msg: str) -> None:
    print(f"leitstand-iterm daemon: {msg}", file=sys.stderr, flush=True)


class DaemonRunning(Exception):
    """Another daemon is already listening on the socket."""


def prepare_socket(path: Path) -> None:
    """Directory 0700; a stale socket file is removed, a live one is not touched."""
    path.parent.mkdir(parents=True, exist_ok=True)
    os.chmod(path.parent, 0o700)
    if os.path.lexists(path):
        probe = socket.socket(socket.AF_UNIX)
        try:
            probe.connect(str(path))
        except OSError:
            os.unlink(path)  # nobody listens: left over from a crash
        else:
            raise DaemonRunning(str(path))
        finally:
            probe.close()


def _alive(backend: Any) -> bool:
    alive = getattr(backend, "alive", None)
    return alive() if alive is not None else True


class Daemon:
    def __init__(self, connect: Callable[[], Awaitable[Any]], *,
                 connect_wait: float = CONNECT_WAIT, retry_min: float = 2.0,
                 retry_max: float = 30.0, check_interval: float = 2.0,
                 allow_peer: Callable[[int | None], bool] | None = None,
                 keeper: Keeper | None = None, keep_interval: float = CHECK_EVERY,
                 recaller: Recaller | None = None, recall_interval: float = LOOK_EVERY,
                 app: str = "iTerm2",
                 control: Callable[[], Control] | None = None,
                 ledger: Any = None) -> None:
        self._connect = connect
        self._app = app     # what it drives, for messages
        self._ledger = ledger       # counts what was used once a day, also while no app is connected
        self._control = control     # screen, lock and sound, on a socket of its own; None: this computer cannot
        # Who may use the socket (see peer.py): by default only clients started by sshd.
        self._allow_peer = allow_peer if allow_peer is not None else default_policy()
        self._keeper = keeper if keeper is not None else Keeper(None)
        self.keep_interval = keep_interval
        self._recaller = recaller
        self.recall_interval = recall_interval
        self.connect_wait = connect_wait
        self.retry_min = retry_min
        self.retry_max = retry_max
        self.check_interval = check_interval
        self._backend: Any = None
        self._ready = asyncio.Event()
        self._wake = asyncio.Event()
        self._last_error = f"connecting to {app}"
        self._clients: set[asyncio.Task] = set()
        # One record of resized windows for all clients: two sessions on one window must
        # not take each other's size for the original.
        self._windows = WindowRegistry()
        self._known: dict = {}      # the last list of tabs, for a client that comes while iTerm2 is slow
        self._stop = asyncio.Event()
        self._ready_to_serve = False  # socket bound with its final permissions (tests)

    # --- iTerm2 connection --------------------------------------------
    def _drop(self, backend: Any) -> None:
        if self._backend is backend and backend is not None:
            _log(f"{self._app} connection lost")
            close = getattr(backend, "close", None)
            if callable(close):
                try:
                    close()
                except Exception:  # noqa: BLE001
                    pass
            self._backend = None
            self._known.clear()     # a new iTerm2 has other sessions
            self._ready.clear()
            self._wake.set()

    async def _keep_connected(self) -> None:
        delay = self.retry_min
        logged: str | None = None
        while True:
            if self._backend is not None and not _alive(self._backend):
                self._drop(self._backend)
            if self._backend is None:
                try:
                    backend = await self._connect()
                except ItermUnavailable as e:
                    self._last_error = str(e)
                except Exception as e:  # noqa: BLE001
                    self._last_error = f"cannot reach {self._app}: {type(e).__name__}"
                else:
                    self._backend = backend
                    self._ready.set()
                    delay = self.retry_min
                    logged = None
                    _log(f"connected to {self._app}")
                    continue
                if self._last_error != logged:  # same failure again: log it once
                    _log(f"{self._last_error} (retrying)")
                    logged = self._last_error
                wait = delay
                delay = min(delay * 2, self.retry_max)
            else:
                wait = self.check_interval
            self._wake.clear()
            try:
                await asyncio.wait_for(self._wake.wait(), wait)
            except asyncio.TimeoutError:
                pass

    async def _keep_loop(self) -> None:
        """Fire: asks the chosen sessions once an hour, whether or not an app is connected."""
        while True:
            await asyncio.sleep(self.keep_interval)
            backend = self._backend
            if backend is None or not _alive(backend):
                continue
            try:
                await self._keeper.tick(backend)
            except Exception as e:  # noqa: BLE001 — try again at the next look
                _log(f"hourly question failed: {type(e).__name__}")

    async def _recall_loop(self) -> None:
        """Notes what is open. A new connection is looked at right away: something may be missing."""
        seen: Any = None
        due = 0.0
        loop = asyncio.get_running_loop()
        logged = False
        while self._recaller is not None:
            await asyncio.sleep(min(self.recall_interval, self.check_interval))
            backend = self._backend
            if backend is None or not _alive(backend) or (backend is seen and loop.time() < due):
                continue
            try:
                await self._recaller.tick(backend)
                logged = False
            except Exception as e:  # noqa: BLE001 — try again at the next look
                if not logged:
                    _log(f"noting the open tabs failed: {type(e).__name__}")
                logged = True
            seen, due = backend, loop.time() + self.recall_interval

    async def _wait_backend(self) -> Any:
        if self._backend is not None and not _alive(self._backend):
            self._drop(self._backend)
        if self._backend is not None:
            return self._backend
        self._wake.set()  # a client is waiting: try now, not after the backoff
        try:
            await asyncio.wait_for(self._ready.wait(), self.connect_wait)
        except asyncio.TimeoutError:
            return None
        return self._backend

    # --- clients --------------------------------------------------------
    async def _client(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        task = asyncio.current_task()
        self._clients.add(task)
        out = TransportOutput(writer.transport)
        try:
            sock = writer.get_extra_info("socket")
            pid = peer_pid(sock) if sock is not None else None
            if not await asyncio.to_thread(self._allow_peer, pid):
                _log(f"refused a client that was not started over SSH (pid {pid})")
                out.send(protocol.error("forbidden", "only SSH sessions may use this helper"))
                return
            backend = await self._wait_backend()
            if backend is None:
                out.send(protocol.error("iterm_unavailable", self._last_error))
                return
            server = Server(backend, out.send, backlog=out.backlog, registry=self._windows,
                            on_updated=self.shutdown, keeper=self._keeper,
                            recaller=self._recaller, known=self._known, control=self._control is not None)
            rc = await server.run(reader)  # restores this client's windows when it ends
            if rc == EXIT_ITERM_UNAVAILABLE:
                self._drop(backend)
        except ConnectionError:
            pass    # gone already, e.g. a `serve` that only looked whether anyone listens
        except Exception as e:  # noqa: BLE001 — one client must not take the daemon down
            _log(f"client failed: {type(e).__name__}")
        finally:
            self._clients.discard(task)
            try:
                await out.aclose()
            except Exception:  # noqa: BLE001
                writer.transport.abort()

    async def _control_client(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        task = asyncio.current_task()
        self._clients.add(task)
        out = TransportOutput(writer.transport)
        try:
            sock = writer.get_extra_info("socket")
            pid = peer_pid(sock) if sock is not None else None
            if not await asyncio.to_thread(self._allow_peer, pid):
                _log(f"refused a client that was not started over SSH (pid {pid})")
                out.send(protocol.error("forbidden", "only SSH sessions may use this helper"))
                return
            await self._control().run(reader, out.send)
        except ConnectionError:
            pass
        except Exception as e:  # noqa: BLE001 — one client must not take the daemon down
            _log(f"control client failed: {type(e).__name__}")
        finally:
            self._clients.discard(task)
            try:
                await out.aclose()
            except Exception:  # noqa: BLE001
                writer.transport.abort()

    # --- lifecycle --------------------------------------------------------
    def shutdown(self) -> None:
        self._stop.set()

    async def serve(self, path: Path) -> None:
        prepare_socket(path)
        side = control_path(path)
        old = os.umask(0o077)
        controls = None
        try:
            server = await asyncio.start_unix_server(self._client, str(path), limit=READ_LIMIT)
            if self._control is not None:
                side.unlink(missing_ok=True)    # left over: whoever holds the main socket owns this one too
                controls = await asyncio.start_unix_server(self._control_client, str(side), limit=4096)
                os.chmod(side, 0o600)
        finally:
            os.umask(old)
        os.chmod(path, 0o600)
        self._ready_to_serve = True
        _log(f"listening on {path}")
        keeper = asyncio.ensure_future(self._keep_connected())
        asking = asyncio.ensure_future(self._keep_loop())
        noting = asyncio.ensure_future(self._recall_loop())
        counting = asyncio.ensure_future(self._ledger.daily()) if self._ledger is not None else None
        try:
            await self._stop.wait()
        finally:
            keeper.cancel()
            asking.cancel()
            noting.cancel()
            if counting is not None:
                counting.cancel()
                self._ledger.stop()
            server.close()
            if controls is not None:
                controls.close()
                side.unlink(missing_ok=True)
            await asyncio.sleep(0)  # let any just-accepted client callback register in self._clients
            # Every client restores its windows on cancellation (Server.run's finally).
            clients = list(self._clients)
            for c in clients:
                c.cancel()
            await asyncio.gather(keeper, asking, noting, *clients, return_exceptions=True)
            await server.wait_closed()
            if self._backend is not None:
                close = getattr(self._backend, "close", None)
                if callable(close):
                    try:
                        close()
                    except Exception:  # noqa: BLE001
                        pass
            try:
                os.unlink(path)
            except OSError:
                pass
            _log("stopped")
