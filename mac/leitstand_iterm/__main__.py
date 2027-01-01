"""Entry point.

- ``leitstand-iterm serve``: what the app runs over SSH, a byte pipe to the daemon. On Linux it
  starts the daemon if there is none (see ``linux.py``).
- ``leitstand-iterm serve --tmux``: the tmux backend in this process, on any platform (a Mac
  without iTerm2).
- ``leitstand-iterm serve --direct``: the old in-process mode (talks to iTerm2 itself;
  only reliable when started inside the user's GUI session).
- ``leitstand-iterm serve --control``: a byte pipe to the daemon's second socket (screen, lock, sound; macOS).
- ``leitstand-iterm daemon``: the LaunchAgent; holds the iTerm2 connection.
- ``leitstand-iterm daemon --tmux``: the daemon on Linux; ``stop`` ends it.

stdout carries only protocol messages. Anything else (including prints from the
iterm2 library) goes to stderr, which never contains screen contents.
"""
from __future__ import annotations

import asyncio
import os
import shutil
import signal
import sys
from pathlib import Path

from . import __version__, ledger, protocol
from .control import Control, control_path
from .daemon import Daemon, DaemonRunning, socket_path
from .iterm_api import ItermBackend, ItermUnavailable
from .keep import Keeper
from .output import stdout_output
from .proxy import proxy
from .recall import Recaller
from .server import EXIT_ITERM_UNAVAILABLE, EXIT_OK, Server
from .tmux_backend import TmuxBackend, default_socket_args

USAGE = "usage: leitstand-iterm serve [--direct | --tmux | --control] | daemon [--tmux] | stop | --version"
READ_LIMIT = 4 * 1024 * 1024  # longest accepted request line
SIGNALS = (signal.SIGTERM, signal.SIGHUP, signal.SIGINT)


async def _connect_tmux() -> TmuxBackend:
    return await TmuxBackend.connect(socket_args=default_socket_args())


class _TmuxInDaemon(TmuxBackend):
    """Looks for the user's tmux socket again before every command: tmux may start long after the daemon."""

    def argv(self, *args: str) -> list[str]:
        self.socket_args = default_socket_args()
        return super().argv(*args)


async def _connect_tmux_daemon() -> TmuxBackend:
    backend = await _TmuxInDaemon.connect()
    await backend.restore_orphans()
    return backend


def _tmux_state(folder: Path, platform: str = sys.platform) -> tuple[Path, Path]:
    """Its two state files. On a Mac the plain names belong to the daemon for iTerm2: two writers of one
    note would forget each other's tabs."""
    mark = "-tmux" if platform == "darwin" else ""
    return folder / f"keep{mark}.json", folder / f"recall{mark}.json"


async def _tmux_daemon() -> int:
    from . import linux  # noqa: PLC0415 — fcntl; not needed elsewhere
    path = linux.socket_path()
    if linux.hold_lock(path) is None:
        return 1    # another one is there already
    keep, recall = _tmux_state(path.parent)
    d = Daemon(_connect_tmux_daemon, keeper=Keeper(keep), recaller=Recaller(recall),
               app="tmux", connect_wait=5.0, ledger=ledger.shared(),
               # tmux's own socket is open to every process of the user; refusing them here protects nothing.
               allow_peer=lambda pid: True)
    loop = asyncio.get_running_loop()
    for sig in SIGNALS:
        loop.add_signal_handler(sig, d.shutdown)
    linux.note_version(path)
    try:
        await d.serve(path)
    except DaemonRunning:
        return 1
    return 0


def _serve_linux() -> int:
    from . import linux  # noqa: PLC0415
    # Without tmux the answer is short; a socket chosen by hand is served in this process.
    if shutil.which("tmux") is not None and not os.environ.get("LEITSTAND_TMUX_SOCKET"):
        path = linux.socket_path()
        try:
            ready = linux.ensure_daemon(path)
        except OSError:
            ready = False
        if ready:
            return proxy(path)
        print("leitstand-iterm: no daemon; working without Fire and restoring", file=sys.stderr)
    return asyncio.run(_serve_direct(_connect_tmux))


async def _pump_file_stdin(reader: asyncio.StreamReader) -> None:
    """Fallback when ``stdin`` is a regular file or ``/dev/null`` (rejected by ``connect_read_pipe``)."""
    buf = getattr(sys.stdin, "buffer", None)
    try:
        while buf is not None:
            chunk = await asyncio.to_thread(buf.read, 65536)
            if not chunk:
                break
            reader.feed_data(chunk)
    except OSError:
        pass
    finally:
        reader.feed_eof()


async def _serve_direct(connect=None) -> int:
    """The Server in this process, on stdin/stdout, with the backend ``connect`` returns
    (iTerm2 by default)."""
    out = await stdout_output()
    read_transport = None
    stdin_pump: asyncio.Task | None = None
    try:
        try:
            backend = await (connect or ItermBackend.connect)()
        except ItermUnavailable as e:
            out.send(protocol.error("iterm_unavailable", str(e)))
            return EXIT_ITERM_UNAVAILABLE

        loop = asyncio.get_running_loop()
        reader = asyncio.StreamReader(limit=READ_LIMIT)
        try:
            read_transport, _ = await loop.connect_read_pipe(
                lambda: asyncio.StreamReaderProtocol(reader), sys.stdin
            )
        except ValueError:  # stdin redirected from a regular file
            stdin_pump = asyncio.ensure_future(_pump_file_stdin(reader))

        server = Server(backend, out.send, backlog=out.backlog)
        task = asyncio.ensure_future(server.run(reader))

        def on_signal() -> None:
            # First signal starts the shutdown (which restores window sizes);
            # later ones are ignored so they cannot interrupt the restore.
            for sig in SIGNALS:
                loop.remove_signal_handler(sig)
                signal.signal(sig, signal.SIG_IGN)
            task.cancel()

        for sig in SIGNALS:
            loop.add_signal_handler(sig, on_signal)
        try:
            return await task
        except asyncio.CancelledError:
            return EXIT_OK  # sizes were restored in Server.run's finally
    finally:
        if stdin_pump is not None:
            stdin_pump.cancel()
        if read_transport is not None:
            read_transport.close()
        await out.aclose()


async def _daemon() -> int:
    loop = asyncio.get_running_loop()
    state = socket_path().parent
    d = Daemon(ItermBackend.connect, keeper=Keeper(state / "keep.json"), recaller=Recaller(state / "recall.json"),
               control=Control if sys.platform == "darwin" else None, ledger=ledger.shared())
    for sig in SIGNALS:
        loop.add_signal_handler(sig, d.shutdown)
    try:
        await d.serve(socket_path())
    except DaemonRunning as e:
        print(f"leitstand-iterm daemon: already running on {e}", file=sys.stderr)
        return 1
    return 0


def main(argv: list[str] | None = None) -> int:
    args = sys.argv[1:] if argv is None else argv
    if args == ["--version"]:
        print(__version__)
        return 0
    if args == ["serve"]:
        if sys.platform == "darwin":
            return proxy(socket_path())
        return _serve_linux()
    if args == ["serve", "--control"]:
        return proxy(control_path(socket_path()))
    if args == ["serve", "--tmux"]:
        return asyncio.run(_serve_direct(_connect_tmux))
    if args == ["serve", "--direct"]:
        return asyncio.run(_serve_direct())
    if args == ["daemon"]:
        sys.stdout = sys.stderr  # the daemon has no protocol stdout
        return asyncio.run(_daemon())
    if args == ["daemon", "--tmux"]:
        sys.stdout = sys.stderr
        return asyncio.run(_tmux_daemon())
    if args == ["ledger-scan"]:     # started by the daemon; reads gigabytes, so it lets everybody else go first
        try:
            os.nice(19)
        except OSError:
            pass     # already at the bottom: macOS refuses to go further
        ledger.scan(os.path.expanduser("~"))
        return 0
    if args == ["stop"]:
        from . import linux  # noqa: PLC0415
        return 0 if linux.stop(linux.socket_path()) else 1
    print(USAGE, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main())
