"""``image``: the picture behind an ``[Image #20]`` in a Claude Code session.

Claude Code keeps pasted pictures only inside the session's own log. The one asked for is copied
into a private folder below the home folder, where the app fetches it over SFTP like any file.
Copies are removed after two days; the log is only read.
"""
from __future__ import annotations

import base64
import binascii
import json
import mmap
import os
import re
import time
from pathlib import Path
from typing import Any

from .recap import find_log

FOLDER = Path(".cache") / "leitstand" / "images"
KEEP = 2 * 86400.0
MAX_NUMBER = 99_999
_KINDS = {"image/png": "png", "image/jpeg": "jpg", "image/gif": "gif", "image/webp": "webp"}
_OURS = re.compile(r"image-\d+\.(?:png|jpg|gif|webp)")
_KEY = b'"imagePasteIds":['


class PastedError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


def _in_row(row: Any, number: int) -> tuple[str, bytes] | None:
    if not isinstance(row, dict):
        return None
    # A prompt sent while the agent worked is logged as an attachment instead of a message.
    for part, key in ((row, None), (row.get("attachment"), "prompt")):
        if not isinstance(part, dict):
            continue
        content = part.get(key) if key else (part["message"].get("content") if isinstance(part.get("message"), dict) else None)
        ids = part.get("imagePasteIds")
        if not isinstance(ids, list) or number not in ids or not isinstance(content, list):
            continue
        pictures = [b for b in content if isinstance(b, dict) and b.get("type") == "image"]
        if len(pictures) != len(ids):
            continue  # which one is meant cannot be told: none is better than a wrong one
        source = pictures[ids.index(number)].get("source")
        ext = _KINDS.get(source.get("media_type")) if isinstance(source, dict) and isinstance(source.get("media_type"), str) else None
        if ext is None or not isinstance(source.get("data"), str):
            continue
        try:
            return ext, base64.b64decode(source["data"], validate=True)
        except (binascii.Error, ValueError):
            continue
    return None


def read(log: Path, number: int) -> tuple[str, bytes] | None:
    """Extension and bytes of picture ``number``; the newest one, should a number come twice."""
    if log.stat().st_size == 0:
        return None
    with open(log, "rb") as f, mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ) as m:
        end = len(m)
        # From the end, row by row, only those with pasted pictures: logs reach hundreds of MB.
        while (at := m.rfind(_KEY, 0, end)) >= 0:
            start = m.rfind(b"\n", 0, at) + 1
            stop = m.find(b"\n", at)
            try:
                found = _in_row(json.loads(m[start:stop if stop >= 0 else len(m)]), number)
            except (ValueError, RecursionError):
                found = None
            if found:
                return found
            end = start
    return None


def _prune(folder: Path, now: float) -> None:
    for path in folder.glob("*/image-*"):
        try:
            if _OURS.fullmatch(path.name) and now - path.lstat().st_mtime > KEEP:
                path.unlink()
                path.parent.rmdir()  # fails while another picture is in it
        except OSError:
            continue


def save(*, tool: str, cwd: str | None, screen: list[str], number: int, home: str, now: float | None = None) -> str:
    """Path of a copy of picture ``number`` of the session that shows ``screen``."""
    now = time.time() if now is None else now
    log = find_log(tool, cwd, screen, Path(home), now) if tool == "claude" else None
    if log is None:
        raise PastedError("no_log", "the session's log was not found")
    found = read(log, number)
    if found is None:
        raise PastedError("no_image", "the log holds no such picture")
    ext, data = found
    root = Path(home) / FOLDER
    folder = root / log.stem
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    root.chmod(0o700)
    _prune(root, now)
    folder.mkdir(mode=0o700, exist_ok=True)
    target = folder / f"image-{number}.{ext}"
    if not (target.is_file() and target.read_bytes() == data):
        part = folder / f".{target.name}.{os.getpid()}"
        fd = os.open(part, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW, 0o600)
        with os.fdopen(fd, "wb") as f:
            f.write(data)
        os.replace(part, target)
    os.utime(target)
    return str(target)
