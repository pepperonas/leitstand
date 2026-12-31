"""Screen, lock and sound of the Mac, for the app (``leitstand-iterm serve --control``).

On a socket of its own: iTerm2 is silent exactly when the Mac is locked and busy, and this must work then. The daemon
does it, not the process sshd starts: locking needs the user's graphical session. Unlocking types the password the app
sends (unlock.py); it is kept nowhere here, and nothing tries it a second time: macOS slows down after wrong ones.

Requests carry a number ``n``; every state names the last one done, so the app knows when what it shows is real.
"""
from __future__ import annotations

import asyncio
import ctypes
import json
import re
import sys
from pathlib import Path
from typing import Any, Awaitable, Callable

from . import protocol, unlock

CHECK_EVERY = 2.0       # seconds between two looks while the app shows the sheet
SETTLE = 4.0            # a screen takes a moment to go off or to lock
LOOK = 0.2
RUN_TIMEOUT = 30.0

_CG = "/System/Library/Frameworks/CoreGraphics.framework/CoreGraphics"
_CF = "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation"
# What the menu's "Lock Screen" calls. A simulated Ctrl-Cmd-Q would need the accessibility permission.
_LOCK = ("import ctypes,sys; sys.exit(ctypes.CDLL('/System/Library/PrivateFrameworks/login.framework/Versions/Current/login')"
         ".SACLockScreenImmediate())")


def control_path(path: Path) -> Path:
    return path.with_name("control.sock")


def parse_volume(text: str) -> tuple[int | None, bool | None]:
    """``get volume settings``; None for an output that keeps its volume to itself (many displays, amplifiers)."""
    level = re.search(r"output volume:(\d+)", text)
    muted = re.search(r"output muted:(true|false)", text)
    return int(level[1]) if level else None, muted[1] == "true" if muted else None


async def _run(argv: list[str]) -> str:
    proc = await asyncio.create_subprocess_exec(*argv, stdin=asyncio.subprocess.DEVNULL,
                                                stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.DEVNULL)
    try:
        out, _ = await asyncio.wait_for(proc.communicate(), RUN_TIMEOUT)
    except BaseException:
        if proc.returncode is None:
            proc.kill()
        raise
    if proc.returncode:
        raise OSError(f"{argv[0]} ended with {proc.returncode}")
    return out.decode("utf-8", "replace")


def _screen() -> tuple[bool, bool]:
    """(locked, display on), read in this process: no program to start, also under load."""
    cg, cf = ctypes.CDLL(_CG), ctypes.CDLL(_CF)
    cg.CGMainDisplayID.restype = ctypes.c_uint32
    cg.CGDisplayIsAsleep.argtypes = [ctypes.c_uint32]
    on = not cg.CGDisplayIsAsleep(cg.CGMainDisplayID())
    cg.CGSessionCopyCurrentDictionary.restype = ctypes.c_void_p
    cf.CFStringCreateWithCString.restype = ctypes.c_void_p
    cf.CFStringCreateWithCString.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_uint32]
    cf.CFDictionaryGetValue.restype = ctypes.c_void_p
    cf.CFDictionaryGetValue.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
    cf.CFBooleanGetValue.argtypes = [ctypes.c_void_p]
    cf.CFRelease.argtypes = [ctypes.c_void_p]
    session = cg.CGSessionCopyCurrentDictionary()
    if not session:
        return False, on
    key = cf.CFStringCreateWithCString(None, b"CGSSessionScreenIsLocked", 0x08000100)
    try:
        value = cf.CFDictionaryGetValue(session, key)   # only there while locked
        return bool(value) and bool(cf.CFBooleanGetValue(value)), on
    finally:
        cf.CFRelease(key)
        cf.CFRelease(session)


class MacDriver:
    _allowed = False    # for the life of the daemon: asking means starting a program

    def __init__(self, run: Callable[[list[str]], Awaitable[str]] = _run,
                 ask: Callable[..., Awaitable[str]] = unlock.ask) -> None:
        self._run, self._ask = run, ask

    async def _unlocker(self, what: str, text: str | None = None) -> str:
        result = await self._ask(what, text)
        if result in ("ok", "no_permission"):
            MacDriver._allowed = result == "ok"
        return result

    async def can_unlock(self) -> bool:
        return MacDriver._allowed or await self._unlocker("check") == "ok"

    async def allow_unlock(self) -> bool:
        return await self._unlocker("setup") == "ok"

    async def unlock(self, text: str) -> str:
        return await self._unlocker("unlock", text)

    async def _osa(self, *lines: str) -> str:
        return await self._run(["/usr/bin/osascript", *(x for line in lines for x in ("-e", line))])

    async def sound(self) -> tuple[int | None, bool | None]:
        return parse_volume(await self._osa("get volume settings"))

    def screen(self) -> tuple[bool, bool]:
        return _screen()

    async def set_volume(self, level: int) -> None:
        # Louder also ends the silence, as the keys on the keyboard do.
        await self._osa(f"set volume output volume {level:d}", *(["set volume output muted false"] if level else []))

    async def set_muted(self, on: bool) -> None:
        await self._osa(f"set volume output muted {'true' if on else 'false'}")

    async def set_display(self, on: bool) -> None:
        await self._run(["/usr/bin/caffeinate", "-u", "-t", "1"] if on else ["/usr/bin/pmset", "displaysleepnow"])

    async def lock(self) -> None:
        await self._run([sys.executable, "-I", "-c", _LOCK])
        await self._run(["/usr/bin/pmset", "displaysleepnow"])


def _parse(raw: bytes) -> tuple[int, str, Any]:
    """(number, what, value); ValueError for anything else."""
    req = json.loads(raw)
    if not isinstance(req, dict) or type(req.get("n")) is not int or req["n"] < 1:
        raise ValueError
    op, on, level = req.get("op"), req.get("on"), req.get("level")
    if op == "volume" and type(level) is int and 0 <= level <= 100:
        return req["n"], op, level
    if op in ("mute", "display") and type(on) is bool:
        return req["n"], op, on
    text = req.get("text")
    if op == "unlock" and type(text) is str and 0 < len(text) <= 256 and text.isprintable():
        return req["n"], op, text
    if op in ("lock", "unlock_setup"):
        return req["n"], op, None
    raise ValueError


class Control:
    """One app that shows the sheet."""

    def __init__(self, driver: Any = None, *, every: float = CHECK_EVERY, settle: float = SETTLE, look: float = LOOK) -> None:
        self._mac = driver if driver is not None else MacDriver()
        self._every, self._settle, self._look = every, settle, look
        self._done = 0
        self._sent: dict | None = None
        self._can: bool | None = None       # may we unlock? None: not known (yet)
        self._asking: asyncio.Future | None = None
        self._busy = asyncio.Lock()     # a look must not fall between a command and its effect

    async def run(self, reader: asyncio.StreamReader, send: Callable[[dict], None]) -> None:
        looking = asyncio.ensure_future(self._watch(send))
        self._asking = asyncio.ensure_future(self._ask(self._mac.can_unlock, send))
        try:
            while True:
                try:
                    raw = await reader.readline()
                except ValueError:
                    return      # an endless line is not ours
                if not raw:
                    return
                if raw.strip():
                    await self._handle(raw, send)
        finally:
            looking.cancel()
            self._asking.cancel()

    async def _watch(self, send: Callable[[dict], None]) -> None:
        while True:
            async with self._busy:
                await self._report(send)
            await asyncio.sleep(self._every)

    async def _ask(self, question: Callable[[], Awaitable[bool]], send: Callable[[dict], None]) -> None:
        try:
            self._can = await question()
        except (OSError, ValueError, asyncio.TimeoutError):
            return      # not known; the app then does not offer it
        async with self._busy:
            await self._report(send)

    async def _report(self, send: Callable[[dict], None]) -> None:
        try:
            volume, muted = await self._mac.sound()
        except (OSError, asyncio.TimeoutError):
            volume, muted = None, None
        locked, display = self._mac.screen()
        state = {"op": "control", "done": self._done, "volume": volume, "muted": muted, "locked": locked, "display": display}
        if self._can is not None:
            state["unlock"] = self._can
        if state != self._sent:
            self._sent = state
            send(state)

    async def _handle(self, raw: bytes, send: Callable[[dict], None]) -> None:
        try:
            n, op, value = _parse(raw)
        except ValueError:
            send(protocol.error("bad_request", "not a request"))
            return
        async with self._busy:
            try:
                if op == "volume":
                    await self._mac.set_volume(value)
                elif op == "mute":
                    await self._mac.set_muted(value)
                elif op == "display":
                    await self._mac.set_display(value)
                    await self._until(lambda: self._mac.screen()[1] == value)
                elif op == "unlock":
                    result = await self._mac.unlock(value)
                    if result == "no_permission":
                        self._can = False
                    if result not in ("ok", "not_locked"):
                        send({"op": "error", "code": {"no_permission": "unlock_permission", "still_locked": "unlock_refused"}
                              .get(result, "failed"), "n": n})
                elif op == "unlock_setup":
                    # Somebody has to walk to the Mac for this: the sheet goes on meanwhile.
                    if self._asking is not None:
                        self._asking.cancel()
                    self._asking = asyncio.ensure_future(self._ask(self._mac.allow_unlock, send))
                else:
                    await self._mac.lock()
                    await self._until(lambda: self._mac.screen()[0])
            except (OSError, asyncio.TimeoutError):
                send({"op": "error", "code": "failed", "n": n})
            self._done = n
            await self._report(send)

    async def _until(self, there: Callable[[], bool]) -> None:
        end = asyncio.get_running_loop().time() + self._settle
        while not there() and asyncio.get_running_loop().time() < end:
            await asyncio.sleep(self._look)
