"""Entry point.

- ``leitstand-iterm serve``: what the app runs over SSH; a byte pipe to the daemon.
- ``leitstand-iterm serve --direct``: the old in-process mode (talks to iTerm2 itself;
  only reliable when started inside the user's GUI session).
- ``leitstand-iterm daemon``: the LaunchAgent; holds the iTerm2 connection.

stdout carries only protocol messages. Anything else (including prints from the
iterm2 library) goes to stderr, which never contains screen contents.
"""
from __future__ import annotations

import asyncio
import signal
import sys

from . import __version__, protocol
from .daemon import Daemon, DaemonRunning, socket_path
from .iterm_api import ItermBackend, ItermUnavailable
from .output import stdout_output
from .proxy import proxy
from .server import EXIT_ITERM_UNAVAILABLE, EXIT_OK, Server

USAGE = "usage: leitstand-iterm serve [--direct] | daemon | --version"
READ_LIMIT = 4 * 1024 * 1024  # longest accepted request line
SIGNALS = (signal.SIGTERM, signal.SIGHUP, signal.SIGINT)


async def _serve_direct() -> int:
    out = await stdout_output()
    try:
        try:
            backend = await ItermBackend.connect()
        except ItermUnavailable as e:
            out.send(protocol.error("iterm_unavailable", str(e)))
            return EXIT_ITERM_UNAVAILABLE

        loop = asyncio.get_running_loop()
        reader = asyncio.StreamReader(limit=READ_LIMIT)
        await loop.connect_read_pipe(lambda: asyncio.StreamReaderProtocol(reader), sys.stdin)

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
        await out.aclose()


async def _daemon() -> int:
    loop = asyncio.get_running_loop()
    d = Daemon(ItermBackend.connect)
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
        return proxy(socket_path())
    if args == ["serve", "--direct"]:
        return asyncio.run(_serve_direct())
    if args == ["daemon"]:
        sys.stdout = sys.stderr  # the daemon has no protocol stdout
        return asyncio.run(_daemon())
    print(USAGE, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main())
