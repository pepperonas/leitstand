"""``serve`` on Linux: a byte pipe to a daemon that it starts itself.

No systemd unit: that needs lingering, comes with another PATH and locale, and is missing on Alpine, in
containers and in older WSL. The daemon outlives the SSH session, so it can note what is open and ask the
hourly question (Fire) while no app is connected. After a reboot the next connection starts it; what was open
before is on disk. If it cannot be started, ``serve`` does the work in its own process.
"""
from __future__ import annotations

import fcntl
import json
import os
import signal
import socket
import subprocess
import sys
import time
from pathlib import Path
from typing import Callable, Mapping

from . import __version__
from .peer import peer_pid

START_WAIT = 8.0            # seconds for a new daemon to listen (a busy or slow machine)
STOP_WAIT = 5.0
LOG_MAX = 1024 * 1024
# What belongs to one SSH login or one tmux pane and would be wrong for everything started later.
_DROPPED = ("SSH_CLIENT", "SSH_CONNECTION", "SSH_TTY", "SSH_AUTH_SOCK", "SSH_ORIGINAL_COMMAND", "TMUX", "TMUX_PANE",
            "OLDPWD", "PWD", "SHLVL", "_")


def state_dir() -> Path:
    return Path.home() / ".local" / "share" / "leitstand"


def socket_path() -> Path:
    return state_dir() / "tmux.sock"


def daemon_env(env: Mapping[str, str]) -> dict[str, str]:
    """The environment tmux and the agents will inherit if the daemon starts the tmux server."""
    out = {k: v for k, v in env.items() if k not in _DROPPED}
    # A bare SSH command often has no locale at all; tmux and the agents need UTF-8.
    if "utf" not in (out.get("LC_ALL") or out.get("LC_CTYPE") or out.get("LANG") or "").lower():
        out.pop("LC_ALL", None)
        out.pop("LC_CTYPE", None)
        out["LANG"] = "C.UTF-8"
    return out


def running(path: Path) -> int | None:
    """The pid of the daemon behind the socket, or None. The kernel names it."""
    s = socket.socket(socket.AF_UNIX)
    s.settimeout(2)
    try:
        s.connect(str(path))
        return peer_pid(s)
    except OSError:
        return None
    finally:
        s.close()


def _version_file(path: Path) -> Path:
    return path.with_suffix(".version")


def note_version(path: Path) -> None:
    _version_file(path).write_text(json.dumps({"pid": os.getpid(), "version": __version__}))


def _version_of(path: Path, pid: int) -> str | None:
    try:
        noted = json.loads(_version_file(path).read_text())
        return noted["version"] if noted["pid"] == pid else None
    except (OSError, ValueError, KeyError, TypeError):
        return None


def stop(path: Path) -> bool:
    """Ends the daemon (it restores resized windows first). True once none is left."""
    pid = running(path)
    if pid is None:
        return True
    try:
        os.kill(pid, signal.SIGTERM)
    except OSError:
        return False
    until = time.monotonic() + STOP_WAIT
    while time.monotonic() < until:
        if running(path) != pid:
            return True
        time.sleep(0.05)
    return False


def spawn(path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    os.chmod(path.parent, 0o700)
    log = path.parent / "daemon.log"
    if log.exists() and log.stat().st_size > LOG_MAX:
        log.unlink()
    fd = os.open(log, os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o600)
    try:
        # Its own session and no inherited descriptor: sshd must be able to close the channel.
        subprocess.Popen([sys.executable, "-I", "-m", "leitstand_iterm", "daemon", "--tmux"],
                         stdin=subprocess.DEVNULL, stdout=fd, stderr=fd, cwd=path.parent,
                         env=daemon_env(os.environ), start_new_session=True)
    finally:
        os.close(fd)


def ensure_daemon(path: Path, start: Callable[[Path], None] = spawn, wait: float = START_WAIT) -> bool:
    """A daemon of this version listens on ``path``; True if so."""
    pid = running(path)
    if pid is not None:
        if _version_of(path, pid) == __version__:
            return True
        if not stop(path):          # updated since it was started
            return False
    try:
        start(path)
    except (OSError, subprocess.SubprocessError):
        return False
    until = time.monotonic() + wait
    while time.monotonic() < until:
        if running(path) is not None:
            return True
        time.sleep(0.05)
    return False


def hold_lock(path: Path) -> int | None:
    """One daemon per user even if two connections start one at once. Held until the process ends."""
    fd = os.open(path.with_suffix(".lock"), os.O_RDWR | os.O_CREAT | os.O_CLOEXEC, 0o600)
    # The one before may still be restoring windows on its way out.
    until = time.monotonic() + STOP_WAIT
    while True:
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
            return fd
        except OSError:
            if running(path) is not None or time.monotonic() > until:
                os.close(fd)
                return None
            time.sleep(0.05)
