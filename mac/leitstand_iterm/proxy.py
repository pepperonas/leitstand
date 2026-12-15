"""``leitstand-iterm serve``: what the app runs over SSH.

A plain byte pipe between stdin/stdout and the daemon's Unix socket — no parsing, so the
protocol passes through unchanged. stdin EOF half-closes the socket, which makes the
daemon end this client's session and restore its windows; if the proxy is killed, the
socket closes and the daemon does the same.
"""
from __future__ import annotations

import os
import socket
import sys
import threading
from pathlib import Path

from . import protocol

EXIT_OK = 0
EXIT_ITERM_UNAVAILABLE = 3
CHUNK = 64 * 1024
_UNAVAILABLE = b'{"op":"error","code":"iterm_unavailable"'


def _write_all(fd: int, data: bytes) -> None:
    view = memoryview(data)
    while view:
        n = os.write(fd, view)
        view = view[n:]


def proxy(path: Path, stdin_fd: int = 0, stdout_fd: int = 1) -> int:
    sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    try:
        sock.connect(str(path))
    except OSError:
        sock.close()
        msg = protocol.error("iterm_unavailable", "daemon not running")
        try:
            _write_all(stdout_fd, protocol.encode(msg).encode("utf-8"))
        except OSError:
            pass
        print("leitstand-iterm: daemon not running; run mac/install.sh", file=sys.stderr)
        return EXIT_ITERM_UNAVAILABLE

    def upstream() -> None:
        try:
            while True:
                chunk = os.read(stdin_fd, CHUNK)
                if not chunk:
                    break
                sock.sendall(chunk)
        except OSError:
            pass
        try:
            sock.shutdown(socket.SHUT_WR)  # EOF for the daemon: it restores and ends
        except OSError:
            pass

    threading.Thread(target=upstream, daemon=True).start()
    unavailable = False
    tail = b""
    try:
        while True:
            chunk = sock.recv(CHUNK)
            if not chunk:
                break
            # Exit code 3 like the in-process mode when the daemon reports no iTerm2. Screen
            # text cannot fake this: inside a frame every quote is escaped.
            seen = tail + chunk
            if _UNAVAILABLE in seen:
                unavailable = True
            tail = seen[-len(_UNAVAILABLE):]  # small chunks: keep what came before
            _write_all(stdout_fd, chunk)
    except OSError:
        pass  # stdout gone (SSH channel closed): closing the socket ends the session
    finally:
        sock.close()
    return EXIT_ITERM_UNAVAILABLE if unavailable else EXIT_OK
