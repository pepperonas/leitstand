"""Unlocking the Mac: a small program of its own (../unlock/main.swift, shipped as unlock.zip) types the password at the
lock screen. Why its own: see there. It is started through ``open``, so macOS asks for *its* permission, not Python's,
and gets the password through a socket in a private folder: never in an argument, a file or a log.
"""
from __future__ import annotations

import asyncio
import io
import json
import os
import shutil
import tempfile
import zipfile
from pathlib import Path
from typing import Any, Awaitable, Callable

from .peer import executable_path, peer_pid

NAME = "Leitstand Unlock.app"
START = 20.0        # a busy Mac takes its time to start a program
ANSWER = {"check": 10.0, "unlock": 40.0, "setup": 200.0}
RESULTS = ("ok", "no_permission", "not_locked", "still_locked", "failed")


def package() -> bytes:
    return Path(__file__).with_name("unlock.zip").read_bytes()


def install(folder: Path, packed: bytes) -> Path:
    """The program in ``folder``. The same bytes stay untouched: macOS ties the permission to them."""
    app = folder / NAME
    with zipfile.ZipFile(io.BytesIO(packed)) as z:
        files = {i.filename: z.read(i) for i in z.infolist() if not i.is_dir()}
    try:
        if all((folder / name).read_bytes() == body for name, body in files.items()):
            return app
    except OSError:
        pass
    folder.mkdir(parents=True, exist_ok=True)
    fresh = Path(tempfile.mkdtemp(prefix=".unlock-", dir=folder))
    try:
        for name, body in files.items():
            target = fresh / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(body)
            if "/MacOS/" in name:
                target.chmod(0o755)
        shutil.rmtree(app, ignore_errors=True)
        (fresh / NAME).rename(app)
    finally:
        shutil.rmtree(fresh, ignore_errors=True)
    return app


def is_ours(pid: int | None, app: Path) -> bool:
    """Is the process behind a connection the installed program? By the kernel's word, not its own."""
    path = executable_path(pid) if pid else None
    return path is not None and os.path.realpath(path) == os.path.realpath(app / "Contents/MacOS/leitstand-unlock")


async def _open(app: Path, path: str) -> None:
    proc = await asyncio.create_subprocess_exec(
        "/usr/bin/open", "-g", "-n", str(app), "--args", path, stdin=asyncio.subprocess.DEVNULL,
        stdout=asyncio.subprocess.DEVNULL, stderr=asyncio.subprocess.DEVNULL)
    if await proc.wait():
        raise OSError("open failed")


async def ask(what: str, text: str | None = None, *, folder: Path | None = None,
              start: Callable[[Path, str], Awaitable[None]] = _open, start_wait: float = START,
              trusted: Callable[[int | None, Path], bool] = is_ours) -> str:
    """One question to the program; one of RESULTS. OSError or TimeoutError when it does not answer."""
    if folder is None:
        folder = Path(os.path.expanduser("~/.local/share/leitstand"))
    app = await asyncio.to_thread(install, folder, package())
    answer: asyncio.Future = asyncio.get_running_loop().create_future()
    request: dict[str, Any] = {"do": what}
    if text is not None:
        request["text"] = text

    async def talk(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            # Only our program, and only once, gets the request.
            if not came.is_set() and trusted(peer_pid(writer.get_extra_info("socket")), app):
                came.set()
                writer.write(json.dumps(request).encode() + b"\n")
                await writer.drain()
                raw = json.loads(await reader.readline() or b"null")
                got = raw.get("result") if isinstance(raw, dict) else None
                if not answer.done():
                    answer.set_result(got if got in RESULTS else "failed")
        except (OSError, ValueError):
            if not answer.done():
                answer.set_result("failed")
        finally:
            writer.close()

    came = asyncio.Event()
    private = tempfile.mkdtemp(prefix="lu-")    # 0700
    try:
        path = os.path.join(private, "s")
        server = await asyncio.start_unix_server(talk, path)
        try:
            await start(app, path)
            await asyncio.wait_for(came.wait(), start_wait)
            return await asyncio.wait_for(answer, ANSWER[what])
        finally:
            server.close()
    finally:
        shutil.rmtree(private, ignore_errors=True)
