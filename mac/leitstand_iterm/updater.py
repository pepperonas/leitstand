"""Update the helper from a GitHub release of Leitstand (`update`).

The app asks for the release of its own version (`vX.Y.Z`). The wheel comes from that release on
github.com/pepperonas/leitstand, is checked against the release's ``SHA256SUMS.txt`` and installed
with the pip of the helper's own venv. Afterwards the daemon ends and launchd starts it again on the
new code; on Linux the next connection runs it.
"""
from __future__ import annotations

import hashlib
import re
import subprocess
import sys
import tempfile
import threading
import urllib.request
from pathlib import Path
from typing import Callable

from . import __version__

REPO = "https://github.com/pepperonas/leitstand/releases/download/"
SUMS = "SHA256SUMS.txt"
MAX_BYTES = 20 * 1024 * 1024
TAG = re.compile(r"v\d+\.\d+\.\d+")
WHEEL = re.compile(r"leitstand_iterm-(\d+\.\d+\.\d+)-py3-none-any\.whl")
SUM_LINE = re.compile(r"([0-9a-f]{64})\s+\*?(\S+)")


class UpdateError(Exception):
    """An update that did not happen; the message is short and quotes no file contents."""


_lock = threading.Lock()


def try_begin() -> bool:
    """One update per process at a time (the daemon serves several connections)."""
    return _lock.acquire(blocking=False)


def end() -> None:
    _lock.release()


def valid_tag(tag: object) -> bool:
    return isinstance(tag, str) and TAG.fullmatch(tag) is not None


def _fetch(url: str, cap: int) -> bytes:
    if not url.startswith("https://"):
        raise UpdateError("only https")
    req = urllib.request.Request(url, headers={"User-Agent": "leitstand-iterm"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:  # noqa: S310 - fixed https URL
            return r.read(cap + 1)
    except OSError as e:
        raise UpdateError(f"download failed ({type(e).__name__})") from None


def _pip_install(path: Path) -> None:
    try:
        r = subprocess.run([sys.executable, "-m", "pip", "install", "--quiet", "--disable-pip-version-check",
                            "--upgrade", str(path)], capture_output=True, text=True, timeout=180,
                           stdin=subprocess.DEVNULL)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise UpdateError(f"pip failed ({type(e).__name__})") from None
    if r.returncode != 0:
        raise UpdateError(f"pip failed (exit {r.returncode})")


def _version_key(v: str) -> tuple[int, ...]:
    return tuple(int(x) for x in v.split("."))


def update(tag: str, *, fetch: Callable[[str, int], bytes] = _fetch,
           install: Callable[[Path], None] = _pip_install, current: str = __version__) -> str:
    """Installs the helper of release ``tag``; returns the version now installed."""
    if not valid_tag(tag):
        raise UpdateError("not a release tag")
    base = REPO + tag + "/"
    listing = fetch(base + SUMS, MAX_BYTES)
    if len(listing) > MAX_BYTES:
        raise UpdateError("checksum list too large")
    wheels = []
    for line in listing.decode("utf-8", errors="replace").splitlines():
        m = SUM_LINE.fullmatch(line.strip())
        if m and WHEEL.fullmatch(m.group(2)):
            wheels.append((m.group(1), m.group(2)))
    if len(wheels) != 1:
        raise UpdateError("the release has no single helper package")
    digest, name = wheels[0]
    version = WHEEL.fullmatch(name).group(1)
    if _version_key(version) == _version_key(current):
        return version
    body = fetch(base + name, MAX_BYTES)
    if len(body) > MAX_BYTES:
        raise UpdateError("package too large")
    if hashlib.sha256(body).hexdigest() != digest:
        raise UpdateError("checksum does not match")
    with tempfile.TemporaryDirectory() as d:
        path = Path(d) / name  # pip needs the wheel's real file name
        path.write_bytes(body)
        install(path)
    return version
