"""Guess which agent runs in a tab and what state it is in.

Only the bottom of the screen decides the status, and only real structure
counts: a false "waiting" is worse than "unknown".

- Idle or working agents show an input box at the bottom (a prompt line
  between two horizontal rules) with a short footer below it. Both the footer
  and an active spinner block immediately above the box can indicate "running"
  (custom status lines or bypass-permissions mode in Claude Code omit
  "esc to interrupt" from the footer while the active spinner still ticks
  right above the input box).
- A permission dialog (checked first) replaces the input box: numbered
  options forming one block (options 1. and 2. visible, up to 6 wrapped
  description lines between options), the cursor marker ("❯" / ">" / "›") on
  any option, plus the dialog footer ("Esc to cancel" / "↑/↓ Navigate") in the
  last lines.
"""
from __future__ import annotations

import os
import re

TOOLS = ("claude", "codex", "agy")
TAIL = 20          # non-empty lines from the bottom that are inspected
FOOTER_MAX = 8     # lines allowed below the input box (mode line, custom status lines)
BOX_MAX = 6        # lines an input box may span (multi-line input)
DIALOG_FOOTER = 8  # the dialog footer must lie below the options within the last N lines
ABOVE_BOX_MAX = 8  # lines right above the input box inspected for active spinners

_RULE = re.compile(r"^\s*─{8,}")  # may carry a label at the end
_SPINNER_GLYPH = re.compile(r"^\s*[·✢✳✶✻✽⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏⣾⣽⣻⢿⡿⣟⣯⣷◐◓◑◒]\s+\S")
# Active Claude / Agy spinner glyph followed by a present-participle / status ending in ellipsis
# (e.g. "✻ Roosting… (3s)", "✶ Thinking…", "⣽  Generating...", "⢿  1/6 steps · Running command...").
# Completed turns say e.g. "✻ Cogitated for 18s · done 5:14" (no ellipsis).
_ACTIVE_SPINNER = re.compile(
    r"^\s*[·✢✳✶✻✽⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏⣾⣽⣻⢿⡿⣟⣯⣷◐◓◑◒]\s+\S+.*(?:…|\.\.\.)"
)
_SUBLINE = re.compile(r"^\s*(?:⎿|[○●▸▹•]\s|\d+/\d+\s)")


def executable(command_line: str) -> str:
    return os.path.basename(command_line.split()[0].lstrip("-")) if command_line.split() else ""


def tool(job_name: str | None, command_line: str | None) -> str:
    job = (job_name or "").strip()
    if job in TOOLS:
        return job
    # Claude Code reports its version string as job name ("2.1.346"); the
    # executable (first token of the command line) names it.
    if command_line and command_line.split():
        exe = executable(command_line)
        if exe in TOOLS:
            return exe
        # Installed with npm, an agent is a script: "node /usr/local/bin/codex …".
        words = command_line.split()
        if exe in ("node", "bun") and len(words) > 1 and os.path.basename(words[1]) in TOOLS:
            return os.path.basename(words[1])
    return "shell"


def _clean(line: str) -> str:
    # iTerm2's LineContents.string leaves NUL (\x00) for cells skipped via cursor
    # positioning, and TUIs frequently emit non-breaking spaces (\xa0) after prompts.
    return line.replace("\x00", " ").replace("\xa0", " ").rstrip()


def _tail(lines: list[str]) -> list[str]:
    nonempty = [c for l in lines if (c := _clean(l)).strip()]
    return nonempty[-TAIL:]


def _box_sections(tail: list[str], prompt: str) -> tuple[list[str], list[str]] | None:
    """Returns ``(above, footer)`` around the bottom input box, or ``None`` if there is no box."""
    rules = [i for i, l in enumerate(tail) if _RULE.match(l)]
    for k in range(len(rules) - 1, 0, -1):
        opening, close = rules[k - 1], rules[k]
        if len(tail) - close - 1 > FOOTER_MAX:
            break
        if (2 <= close - opening <= BOX_MAX + 1
                and tail[opening + 1].lstrip().startswith(prompt)):
            return tail[:opening], tail[close + 1:]
    return None


def prompt_empty(tool_name: str, lines: list[str]) -> bool:
    """True only when the agent's prompt field is on the screen with nothing typed into it. ``lines``
    must leave out faint text (placeholders, suggestions), see ``Backend.prompt_text``."""
    tail = _tail(lines)
    if tool_name == "codex":
        last = next((l for l in reversed(tail) if l.lstrip().startswith("›")), None)
        return last is not None and last.strip() == "›"
    prompt = {"claude": "❯", "agy": ">"}.get(tool_name)
    if prompt is None:
        return False
    box = _box_sections(tail, prompt)
    if box is None:
        return False
    above, footer = box
    typed = tail[len(above) + 1:len(tail) - len(footer) - 1]  # between the two rules
    return "".join(typed).strip() == prompt


_MARKERS = {"claude": "❯", "codex": "›", "agy": ">"}


def prompt_starts_with(tool_name: str, lines: list[str], text: str) -> bool:
    """Whether the lowest prompt or cursor line on the screen begins with ``text`` (the start of a
    long input is enough: on a narrow window it wraps). An option of a dialog has the same marker
    and stands lower, so it wins."""
    marker = _MARKERS.get(tool_name)
    if marker is None:
        return False
    last = next((l.strip() for l in reversed(_tail(lines)) if l.lstrip().startswith(marker)), "")
    return last[len(marker):].lstrip().startswith(text)


def _has_active_spinner_above(above: list[str]) -> bool:
    """True when the status block immediately above the input box shows a live spinner.

    Walks upward from the rule above the prompt box over indented/checklist sub-lines
    (such as ``⎿`` step lists) and single-line narrow-terminal wraps so old scrollback
    above a completed ``⏺`` answer is ignored.
    """
    window = above[-ABOVE_BOX_MAX:]
    i = len(window) - 1
    while i >= 0:
        line = window[i]
        stripped = line.lstrip()
        lower = stripped.lower()
        if "esc to interrupt" in lower or "ctrl+c to interrupt" in lower:
            return True
        if _ACTIVE_SPINNER.match(line):
            return True
        # Keep walking past indented checklist / sub-output lines right under a spinner header.
        if line.startswith("  ") or _SUBLINE.match(line):
            i -= 1
            continue
        # On narrow phone-resized panes a long spinner status line can hard-wrap onto column 0.
        if (i > 0
                and not stripped.startswith(("⏺", "✦"))
                and _SPINNER_GLYPH.match(window[i - 1])):
            combined = window[i - 1].rstrip() + " " + stripped
            comb_low = combined.lower()
            if "esc to interrupt" in comb_low or "ctrl+c to interrupt" in comb_low:
                return True
            if _ACTIVE_SPINNER.match(combined):
                return True
        break
    return False


OPTION_GAP = 6  # wrapped description lines allowed between two options


def _dialog(tail: list[str], marker: str, footer: str) -> bool:
    """A permission dialog: numbered options (1., 2., …) forming one block,
    the cursor marker on any of them (not typed into the input box, i.e. not
    directly below a rule), options 1. and 2. both visible, and the dialog
    footer below the options in the last lines."""
    footer_low = footer.lower()
    start = max(0, len(tail) - DIALOG_FOOTER)
    footer_indices = [i for i in range(start, len(tail)) if footer_low in tail[i].lower()]
    if not footer_indices:
        return False
    last_footer_idx = footer_indices[-1]
    option = re.compile(r"^\s*(?:" + re.escape(marker) + r"\s*)?(\d+)\.\s")
    cursor = re.compile(r"^\s*" + re.escape(marker) + r"\s*\d+\.\s")
    block: list[int] = []   # indices of the current block of option lines

    def is_dialog(idx: list[int]) -> bool:
        if idx[-1] >= last_footer_idx:
            return False
        # An input box (two horizontal rules) between the options and the footer means the
        # options belong to earlier scrollback above the active prompt box.
        if sum(1 for k in range(idx[-1] + 1, last_footer_idx) if _RULE.match(tail[k])) >= 2:
            return False
        numbers = {option.match(tail[i]).group(1) for i in idx}
        has_cursor = any(cursor.match(tail[i]) and not (i > 0 and _RULE.match(tail[i - 1]))
                         for i in idx)
        return has_cursor and {"1", "2"} <= numbers

    for i, l in enumerate(tail):
        if not option.match(l):
            continue
        if block and i - block[-1] - 1 > OPTION_GAP:
            if is_dialog(block):
                return True
            block = []
        block.append(i)
    return bool(block) and is_dialog(block)


def _claude(tail: list[str]) -> str:
    if _dialog(tail, "❯", "Esc to cancel"):
        return "waiting"
    box = _box_sections(tail, "❯")
    if box is not None:
        above, footer = box
        if any("esc to interrupt" in l.lower() or "ctrl+c to interrupt" in l.lower()
               for l in footer):
            return "running"
        if _has_active_spinner_above(above):
            return "running"
        return "done"
    last = tail[-3:]
    if any("esc to interrupt" in l.lower() for l in last):
        return "running"
    if any("? for shortcuts" in l.lower() for l in last):
        return "done"
    return "unknown"


def _agy(tail: list[str]) -> str:
    if _dialog(tail, ">", "↑/↓ Navigate"):
        return "waiting"
    box = _box_sections(tail, ">")
    if box is not None:
        above, footer = box
        if any("esc to cancel" in l.lower() or "esc to interrupt" in l.lower()
               for l in footer):
            return "running"
        if _has_active_spinner_above(above):
            return "running"
        return "done"
    return "unknown"


def _codex_dialog(tail: list[str]) -> bool:
    return (_dialog(tail, "›", "esc to cancel")
            or _dialog(tail, "›", "esc to decline")
            or _dialog(tail, "❯", "esc to cancel")
            or _dialog(tail, "❯", "esc to decline"))


def queued(lines: list[str]) -> bool:
    """Only the live queue immediately before the Codex composer."""
    tail = _tail(lines)
    pos = next((i for i in range(len(tail) - 1, -1, -1) if tail[i].lstrip().startswith("›")), -1)
    if pos < 3 or len(tail) - pos > BOX_MAX + 3:
        return False
    zone = " ".join(line.strip() for line in tail[max(0, pos - 6):pos])
    return bool(re.search(r"queued follow-up inputs\s+[?？]?\s*\d+ questions?\s+(?:⇧|shift\s*\+?)\s*(?:←|left)\s+to answer$", zone, re.I))


# "1 shell", "2 shells, 1 monitor", "1 background agent" as Claude Code writes them in its mode line.
_BACKGROUND_PILL = re.compile(
    r"(?:^|[·,])\s*\d+ (?:[a-z]+ ){0,3}(?:shells?|agents?|monitors?|tasks?|workflows?)\b", re.I)
_CODEX_BACKGROUND = re.compile(r"^\s*\d+ background terminals? running\b", re.I)


def background(tool_name: str, lines: list[str]) -> bool:
    """The turn is over, but work the agent started still runs.

    Claude Code: the mode line, first below the input box (lines after it belong to the user's own
    status line). Codex: the line right above the composer.
    """
    tail = _tail(lines)
    if tool_name == "claude":
        box = _box_sections(tail, "❯")
        return box is not None and any(_BACKGROUND_PILL.search(l.strip()) for l in box[1][:1])
    if tool_name == "codex":
        pos = next((i for i in range(len(tail) - 1, -1, -1) if tail[i].lstrip().startswith("›")), -1)
        return pos > 0 and _CODEX_BACKGROUND.match(tail[pos - 1]) is not None
    return False


def hint(tool_name: str, lines: list[str], state: str) -> str | None:
    if tool_name == "claude" and state != "running":
        compact = "".join("".join(lines[-28:]).lower().replace("’", "'").split())
        _, marker, error = compact.rpartition("claudecodecan'tuseyourclaudesubscription")
        prompt = error.rpartition("❯")[2] if "❯" in error else ""
        if marker and (not prompt or prompt.startswith(("oncefixed,resendyourmessage", "bypasspermissions", "?forshortcuts"))) and any(
            evidence in error for evidence in ("claude.ai/settings/billing", "paymentispastdue", "oncefixed,resendyourmessage")
        ):
            return "subscription"
    if tool_name == "codex" and queued(lines):
        return "queued"
    zone = " ".join(_tail(lines)[-10:])
    if state == "waiting" and re.search(r"permission|allow |approve|proceed|esc to decline|erlauben|genehmigen", zone, re.I):
        return "approval"
    if state == "running" and re.search(r"\b(?:pytest|gradlew .*test|npm test|running tests)\b", zone, re.I):
        return "tests"
    if state == "done" and re.search(r"\b(?:build failed|tests? failed|traceback \(most recent call last\))", zone, re.I):
        return "error"
    if state == "done" and background(tool_name, lines):
        return "background"
    return None


def _codex(tail: list[str]) -> str:
    if _codex_dialog(tail) or queued(tail):
        return "waiting"
    # Codex places "• Working (12s • esc to interrupt)" right above the "› " prompt line,
    # followed by 1–3 footer lines (model/cwd, "← for agents · ? for shortcuts" or queue hint).
    prompt_idx = next(
        (i for i in range(len(tail) - 1, -1, -1)
         if tail[i].lstrip().startswith("›") and len(tail) - i <= BOX_MAX + 3),
        None,
    )
    if prompt_idx is not None:
        if any("esc to interrupt" in l.lower() for l in tail[max(0, prompt_idx - 2):]):
            return "running"
        # Queued follow-up inputs and status sub-lines sit between "• Working (...)" and "› ".
        for j in range(prompt_idx - 1, max(-1, prompt_idx - ABOVE_BOX_MAX - 1), -1):
            s = tail[j].lstrip()
            if "esc to interrupt" in s.lower():
                return "running"
            if tail[j].startswith("  ") or s.startswith(("•", "↳", "⌥", "?", "⇧", "⎿")):
                continue
            break
    elif any("esc to interrupt" in l.lower() for l in tail[-6:]):
        return "running"
    if any("? for shortcuts" in l.lower() for l in tail[-4:]) or prompt_idx is not None:
        return "done"
    return "unknown"


def status(tool_name: str, lines: list[str]) -> str:
    tail = _tail(lines)
    if not tail:
        return "unknown"
    if tool_name == "claude":
        return _claude(tail)
    if tool_name == "agy":
        return _agy(tail)
    if tool_name == "codex":
        return _codex(tail)
    return "unknown"
