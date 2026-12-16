"""Who is on the other end of the daemon socket.

The socket is 0600, so only the user's own processes can connect. That still includes any
program the user runs (a package install script, code an agent executes). Through the daemon
such a program could read every tab's screen and type into it, using the iTerm2 permission
the daemon already holds. The app always reaches the daemon over SSH (``serve`` is started by
sshd), so the daemon only accepts a client whose process ancestry contains a root-owned sshd.

What is checked cannot be faked by a user process:
- the peer pid comes from the kernel (``LOCAL_PEERPID`` on macOS, ``SO_PEERCRED`` on Linux);
- the parent chain and uids come from ``ps`` (``ppid`` and ``uid``, not the rewritable title);
- the executable path comes from the kernel (``proc_pidpath``), and must be a system sshd.

A user process cannot become the child of a root sshd without logging in over SSH. A sshd the
user starts themselves runs with the user's uid and does not count.
"""
from __future__ import annotations

import ctypes
import ctypes.util
import os
import socket
import struct
import subprocess
import sys
from typing import Callable

# macOS <sys/un.h>: SOL_LOCAL = 0, LOCAL_PEERPID = 0x002.
_SOL_LOCAL = 0
_LOCAL_PEERPID = 0x002

SSHD_PATHS = frozenset({"/usr/sbin/sshd", "/usr/libexec/sshd-session", "/usr/libexec/sshd-auth"})
MAX_DEPTH = 64  # a parent chain longer than this is treated as broken

ALLOW_ENV = "LEITSTAND_ITERM_ALLOW_LOCAL"


def peer_pid(sock: socket.socket) -> int | None:
    """The pid of the process that connected, or None if the kernel does not say."""
    try:
        if sys.platform == "darwin":
            raw = sock.getsockopt(_SOL_LOCAL, _LOCAL_PEERPID, 4)
            return struct.unpack("i", raw)[0]
        if hasattr(socket, "SO_PEERCRED"):
            raw = sock.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, struct.calcsize("3i"))
            return struct.unpack("3i", raw)[0]
    except OSError:
        return None
    return None


def process_table() -> dict[int, tuple[int, int]]:
    """pid → (ppid, uid) for every process."""
    out = subprocess.run(["/bin/ps", "-A", "-o", "pid=,ppid=,uid="], capture_output=True,
                         text=True, timeout=5, check=True).stdout
    table: dict[int, tuple[int, int]] = {}
    for line in out.splitlines():
        parts = line.split()
        if len(parts) == 3 and all(p.isdigit() for p in parts):
            table[int(parts[0])] = (int(parts[1]), int(parts[2]))
    return table


def executable_path(pid: int) -> str | None:
    """The kernel's path of the executable, never argv[0] or the process title."""
    if sys.platform == "darwin":
        lib = ctypes.CDLL(ctypes.util.find_library("proc"))
        buf = ctypes.create_string_buffer(4096)
        n = lib.proc_pidpath(pid, buf, ctypes.sizeof(buf))
        return buf.value.decode(errors="replace") if n > 0 else None
    try:
        return os.readlink(f"/proc/{pid}/exe")
    except OSError:
        return None


def ancestors(pid: int, table: dict[int, tuple[int, int]]) -> list[int]:
    """pid's parents, nearest first, up to (not including) pid 0."""
    chain: list[int] = []
    seen = {pid}
    cur = pid
    for _ in range(MAX_DEPTH):
        entry = table.get(cur)
        if entry is None:
            break
        parent = entry[0]
        if parent <= 0 or parent in seen:
            break
        chain.append(parent)
        seen.add(parent)
        cur = parent
    return chain


def started_by_sshd(pid: int | None, *,
                    table: Callable[[], dict[int, tuple[int, int]]] = process_table,
                    path_of: Callable[[int], str | None] = executable_path) -> bool:
    """True if a root-owned system sshd is among pid's ancestors."""
    if pid is None or pid <= 0:
        return False
    try:
        procs = table()
    except (OSError, subprocess.SubprocessError):
        return False
    for parent in ancestors(pid, procs):
        if procs[parent][1] == 0 and path_of(parent) in SSHD_PATHS:
            return True
    return False


def default_policy() -> Callable[[int | None], bool]:
    """sshd-only; ``LEITSTAND_ITERM_ALLOW_LOCAL=1`` in the LaunchAgent's environment lifts it."""
    if os.environ.get(ALLOW_ENV) == "1":
        return lambda pid: True
    return started_by_sshd
