"""Non-blocking protocol output.

The reader on the other end can stall for a long time (a phone in airplane mode keeps
its TCP connection, so the SSH pipe just fills up). A blocking write would then freeze
the whole event loop, including the idle restore of resized windows. All output goes
through an asyncio write transport instead: ``write`` never blocks, the data waits in
the transport's buffer, and ``backlog`` lets the server skip frames while it is full.
"""
from __future__ import annotations

import asyncio
import os
import sys
from typing import Any

from . import protocol

# Above this many buffered bytes the server sends no screen frames (the latest state is
# sent once the reader catches up). Protocol messages always go out.
FRAME_BACKLOG_LIMIT = 1_000_000


class TransportOutput:
    def __init__(self, transport: Any) -> None:
        self._transport = transport

    @property
    def broken(self) -> bool:
        return self._transport.is_closing()

    def send(self, msg: dict) -> None:
        if self._transport.is_closing():
            return
        self._transport.write(protocol.encode(msg).encode("utf-8", errors="replace"))

    def backlog(self) -> int:
        try:
            return self._transport.get_write_buffer_size()
        except Exception:  # noqa: BLE001 — a closed transport has no backlog
            return 0

    async def aclose(self, timeout: float = 2.0) -> None:
        """Give the reader up to ``timeout`` seconds to take the rest, then close."""
        loop = asyncio.get_running_loop()
        end = loop.time() + timeout
        while self.backlog() > 0 and not self.broken and loop.time() < end:
            await asyncio.sleep(0.02)
        self._transport.close()


class _FileTransport:
    """For stdout redirected to a regular file, which the pipe transport refuses. A file
    write does not wait for a reader, so plain blocking writes are fine."""

    def __init__(self, f: Any) -> None:
        self._f = f
        self._closed = False

    def write(self, data: bytes) -> None:
        try:
            self._f.write(data)
        except OSError:
            self._closed = True

    def get_write_buffer_size(self) -> int:
        return 0

    def is_closing(self) -> bool:
        return self._closed

    def close(self) -> None:
        if not self._closed:
            self._closed = True
            self._f.close()


class _Swallow(asyncio.Protocol):
    def connection_lost(self, exc) -> None:  # broken pipe: just stop writing
        pass


async def stdout_output() -> TransportOutput:
    """stdout as a non-blocking transport. ``sys.stdout`` is pointed at stderr
    afterwards, so stray prints cannot corrupt the protocol stream."""
    loop = asyncio.get_running_loop()
    fd = os.dup(sys.stdout.fileno())
    sys.stdout = sys.stderr
    f = os.fdopen(fd, "wb", 0)
    try:
        transport, _ = await loop.connect_write_pipe(_Swallow, f)
    except ValueError:  # a regular file
        return TransportOutput(_FileTransport(f))
    return TransportOutput(transport)
