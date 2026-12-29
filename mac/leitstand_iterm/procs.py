"""The user's processes: ``ps`` on macOS, ``/proc`` on Linux (``ps`` is missing on minimal Debian systems and
knows other options on Alpine)."""
from __future__ import annotations

import os
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path

PROC = Path("/proc")


@dataclass(frozen=True)
class Proc:
    pid: int
    pgid: int
    tpgid: int
    tty: str
    started: float
    args: str


def _elapsed(etime: str) -> float:
    """``[[dd-]hh:]mm:ss`` in seconds."""
    days, _, rest = etime.rpartition("-")
    total = 0
    for part in rest.split(":"):
        total = total * 60 + int(part)
    return total + int(days or 0) * 86400.0


def parse_ps(out: str, now: float) -> list[Proc]:
    procs = []
    for line in out.splitlines():
        p = line.split(None, 5)
        try:
            procs.append(Proc(int(p[0]), int(p[1]), int(p[2]), p[3], now - _elapsed(p[4]), p[5]))
        except (IndexError, ValueError):
            continue
    return procs


def _stat(pid: int, root: Path) -> list[str]:
    """The fields of ``/proc/<pid>/stat`` after the name, which may itself contain blanks and brackets:
    state, ppid, pgrp, session, tty_nr, tpgid, … starttime is the 20th."""
    return (root / str(pid) / "stat").read_text(errors="replace").rpartition(")")[2].split()


def _tty(number: int) -> str:
    major = (number >> 8) & 0xFFF
    minor = (number & 0xFF) | ((number >> 12) & 0xFFF00)
    if 136 <= major <= 143:
        return f"pts/{(major - 136) * 256 + minor}"
    return f"tty{minor}" if major == 4 else "?"


def linux_args(pid: int, root: Path = PROC) -> list[str]:
    return (root / str(pid) / "cmdline").read_bytes().decode("utf-8", "replace").split("\0")[:-1]


def linux_processes(root: Path = PROC) -> list[Proc]:
    ticks = os.sysconf("SC_CLK_TCK") if hasattr(os, "sysconf") else 100
    boot = next((float(line.split()[1]) for line in (root / "stat").read_text().splitlines()
                 if line.startswith("btime ")), 0.0)
    procs = []
    for entry in root.iterdir():
        if not entry.name.isdigit():
            continue
        try:
            pid = int(entry.name)
            f = _stat(pid, root)
            procs.append(Proc(pid, int(f[2]), int(f[5]), _tty(int(f[4])), boot + int(f[19]) / ticks,
                              " ".join(linux_args(pid, root))))
        except (OSError, ValueError, IndexError):
            continue        # ended while we were looking
    return procs


def processes() -> list[Proc]:
    if sys.platform.startswith("linux"):
        return linux_processes()
    out = subprocess.run(["/bin/ps", "-A", "-ww", "-o", "pid=,pgid=,tpgid=,tty=,etime=,args="],
                         capture_output=True, timeout=15, check=True).stdout
    return parse_ps(out.decode("utf-8", "replace"), time.time())


def linux_foreground(pids: list[str], root: Path = PROC) -> dict[str, str]:
    """pid → command line of the foreground process of that pid's terminal."""
    out = {}
    for pid in pids:
        try:
            front = int(_stat(int(pid), root)[5])
        except (OSError, ValueError, IndexError):
            continue
        for candidate in (front, int(pid)):
            try:
                args = linux_args(candidate, root) if candidate > 0 else []
            except OSError:
                continue
            if args:
                out[pid] = " ".join(args)
                break
    return out


def open_files(pid: int) -> list[str]:
    """Paths of the files a process of the user holds open."""
    if sys.platform.startswith("linux"):
        out = []
        for fd in (PROC / str(pid) / "fd").iterdir():
            try:
                out.append(os.readlink(fd))
            except OSError:
                continue
        return out
    raw = subprocess.run(["/usr/sbin/lsof", "-nP", "-w", "-p", str(pid), "-Fn"],
                         capture_output=True, timeout=15).stdout.decode("utf-8", "replace")
    return [line[1:] for line in raw.splitlines() if line.startswith("n")]
