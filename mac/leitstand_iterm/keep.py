"""Fire (`keep`): once an hour, ask a session whether everything is done, and if not, to go on.

It runs in the daemon, not in the app: the phone may be asleep or offline. Typing on its own is
only allowed where it cannot do harm: an agent (never a shell) whose turn is over, with an empty
prompt field. A question of the agent, a half-written draft or a running turn makes it wait; the
question then follows at the next look that finds the session free.

It ends when the agent answers with the agreed phrase, when the tab is closed, or when the app
switches it off. The state survives a restart of the helper (updates restart it).
"""
from __future__ import annotations

import asyncio
import json
import os
import re
import sys
import time
from pathlib import Path
from typing import Any, Callable

from . import classify
from .iterm_api import TabGone

INTERVAL = 3600.0
CHECK_EVERY = 20.0      # seconds between two looks at the sessions
SUBMIT_DELAY = 0.3      # Enter as a write of its own, as the app does it

# language -> (question, first words by which its echo on the screen is found)
QUESTIONS = {
    "de": ("Ist hier alles fertig? Wenn nicht, mach bitte weiter, bis es fertig ist. Was eine Entscheidung "
           "von mir braucht, lass offen. Ist nichts mehr zu tun oder wartet alles nur noch auf mich, "
           "antworte nur mit „ALLES FERTIG“.", "Ist hier alles fertig?"),
    "en": ("Is everything done here? If not, please go on until it is. Leave open whatever needs a decision "
           "from me. If nothing is left to do, or everything only waits for me, "
           "answer with “ALL DONE” only.", "Is everything done"),
}
_PHRASE = r"(?:ALLES FERTIG|ALL DONE)"
# Bare, or quoted behind an answer bullet: the question's own quoted phrase, wrapped onto a line of
# its own, must not pass for the answer.
_FINISHED = re.compile(rf"\s*(?:(?:[⏺•●]\s*)?{_PHRASE}[.!]?|[⏺•●]\s*[„“\"]{_PHRASE}[“”\"][.!]?)\s*")


def _log(msg: str) -> None:
    print(f"leitstand-iterm keep: {msg}", file=sys.stderr, flush=True)


def says_finished(lines: list[str]) -> bool:
    """Whether an answer below the last question on the screen is the agreed phrase."""
    lines = [classify._clean(l) for l in lines]
    asked = [i for i, l in enumerate(lines) if any(start in l for _, start in QUESTIONS.values())]
    return any(_FINISHED.fullmatch(l) for l in lines[asked[-1] + 1 if asked else 0:])


class Keeper:
    """The sessions to ask, with the time of the next question (wall clock: a sleeping Mac counts)."""

    def __init__(self, path: Path | None, *, clock: Callable[[], float] = time.time,
                 submit_delay: float = SUBMIT_DELAY) -> None:
        self._path = path
        self._clock = clock
        self._submit_delay = submit_delay
        self._sessions: dict[str, dict[str, Any]] = self._load()

    def on(self, sid: str) -> bool:
        return sid in self._sessions

    def set(self, sid: str, on: bool, lang: str = "en") -> None:
        if on:
            self._sessions[sid] = {"due": self._clock() + INTERVAL, "asked": False,
                                   "lang": lang if lang in QUESTIONS else "en"}
        elif self._sessions.pop(sid, None) is None:
            return
        self._save()

    async def sync(self, backend: Any) -> None:
        """Under tmux an id only counts for the server it was chosen under: a new one starts at %0 again."""
        ident = getattr(backend, "server_id", None)
        if ident is None or not self._sessions:
            return
        server = await ident()
        for sid, e in list(self._sessions.items()):
            if "server" not in e and server is not None:
                e["server"] = server
                self._save()
            elif e.get("server") != server:
                self.set(sid, False)

    async def tick(self, backend: Any) -> None:
        """One look at every session. Raises what listing the tabs raises (nothing is forgotten)."""
        if not self._sessions:
            return
        await self.sync(backend)
        tabs = {t.id: t for t in await backend.list_tabs()}
        for sid in list(self._sessions):
            if sid not in tabs:
                self.set(sid, False)
                continue
            try:
                await self._look(backend, sid, classify.tool(tabs[sid].job_name, tabs[sid].command_line))
            except TabGone:
                self.set(sid, False)

    async def _look(self, backend: Any, sid: str, tool: str) -> None:
        entry = self._sessions[sid]
        due = self._clock() >= entry["due"]
        if tool == "shell" or not (due or entry["asked"]):
            return
        # Faint text counts for the status ("esc to interrupt" may be faint), but is no draft.
        text, typed = await backend.prompt_text(sid)
        state = classify.status(tool, text)
        if state != "done" or self._sessions.get(sid) is not entry:
            return
        if entry["asked"] and says_finished(text):
            _log("a session reported that everything is done")
            self.set(sid, False)
            return
        if not due or not classify.prompt_empty(tool, typed):
            return
        # The box of an agent that has just ended can still stand above the shell's prompt.
        if await self._tool_now(backend, sid) != tool or self._sessions.get(sid) is not entry:
            return
        # Booked before typing: an error half-way must not repeat the question every few seconds.
        entry["due"] = self._clock() + INTERVAL
        entry["asked"] = True
        self._save()
        question, start = QUESTIONS[entry["lang"]]
        await backend.send_text(sid, "\x1b[200~" + question + "\x1b[201~")
        await asyncio.sleep(self._submit_delay)
        if await self._may_submit(backend, sid, tool, entry, start):
            await backend.send_text(sid, "\r")
        else:
            _log("the session changed while asking: the question was not submitted")

    @staticmethod
    async def _tool_now(backend: Any, sid: str) -> str | None:
        return next((classify.tool(t.job_name, t.command_line)
                     for t in await backend.list_tabs() if t.id == sid), None)

    async def _may_submit(self, backend: Any, sid: str, tool: str, entry: dict[str, Any], start: str) -> bool:
        """Enter would confirm whatever has the focus: only if that is still our question."""
        if await self._tool_now(backend, sid) != tool:
            return False
        text, typed = await backend.prompt_text(sid)
        return (self._sessions.get(sid) is entry and classify.status(tool, text) != "waiting"
                and (classify.prompt_starts_with(tool, typed, start)
                     or classify.prompt_starts_with(tool, typed, "[Pasted text")))

    # --- state file -------------------------------------------------------
    def _load(self) -> dict[str, dict[str, Any]]:
        if self._path is None:
            return {}
        try:
            raw = json.loads(self._path.read_text())
            return {str(sid): {"due": float(e["due"]), "asked": e["asked"] is True,
                               "lang": e["lang"] if e["lang"] in QUESTIONS else "en",
                               **({"server": e["server"]} if isinstance(e.get("server"), str) else {})}
                    for sid, e in raw.items()}
        except (OSError, ValueError, TypeError, KeyError, AttributeError):
            return {}

    def _save(self) -> None:
        if self._path is None:
            return
        tmp = self._path.with_suffix(".tmp")
        try:
            fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            with os.fdopen(fd, "w") as f:
                json.dump(self._sessions, f)
            os.replace(tmp, self._path)
        except OSError as e:
            _log(f"state not saved ({type(e).__name__})")
