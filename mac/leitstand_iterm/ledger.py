"""What the agents used, day by day: tokens, requests and lines of code (request ``ledger``).

Claude Code, Codex and Antigravity keep records of every session. A scan reads what is new in them and adds it up per
day, tool, model and project into ``ledger.db`` next to the other state (0600). Only numbers, model names and the name of
the folder a session was started in get there: no prompts, no answers, no code.

- **Nothing counts twice.** Every answer has an id; the last version of it counts, also when a resumed session repeats it
  in another file. The state of a file and its numbers are written in one transaction, so a scan that is cut off goes on.
- **It stays out of the way.** The logs reach many gigabytes: a scan is a process of its own with the lowest priority,
  one at a time. It runs when the app asks (at most every ten minutes) and once a day, because agents delete old logs.
- **Lines** come from the changes the agents' edit tools report. What a shell command writes is not in the records, and
  Antigravity has none at all. "changed" is a line that replaced another.
"""
from __future__ import annotations

import asyncio
import fcntl
import hashlib
import json
import os
import re
import sqlite3
import subprocess
import sys
import time
import urllib.parse
import uuid
from datetime import datetime
from pathlib import Path
from typing import Any, Callable, Iterable, Iterator

SCAN_EVERY = 600.0      # an app that keeps asking starts a scan at most this often
DAILY = 86400.0
PAGE = 500              # rows in one answer
CHUNK = 64 * 1024 * 1024    # read and committed at a time, so a scan that is cut off has not read for nothing
NUMBERS = ("input", "cache_read", "cache_5m", "cache_1h", "output", "requests", "added", "changed", "removed")
_ZERO = (0,) * len(NUMBERS)

SCHEMA = f"""
create table if not exists meta(key text primary key, value text) without rowid;
create table if not exists files(path text primary key, offset integer, stamp integer, project text, model text) without rowid;
create table if not exists seen(id blob primary key, numbers text) without rowid;
create table if not exists days(day text, tool text, model text, project text,
  {", ".join(n + " integer not null default 0" for n in NUMBERS)}, rev integer not null,
  primary key(day, tool, model, project)) without rowid;
create index if not exists days_rev on days(rev);
"""


def default_path() -> Path:
    return Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local/share", "leitstand", "ledger.db")


def machine_id(home: str) -> str:
    """The same for this computer and user after every reinstall, so the phone does not count it as a second one. A
    hash: the computer's own number never leaves it. Random if there is none."""
    own = ""
    try:
        if sys.platform == "darwin":
            text = subprocess.run(["/usr/sbin/ioreg", "-rd1", "-c", "IOPlatformExpertDevice"], capture_output=True, text=True, timeout=20).stdout
            own = (re.search(r'"IOPlatformUUID" = "([^"]+)"', text) or ["", ""])[1]
        else:
            own = Path("/etc/machine-id").read_text().strip()
    except (OSError, subprocess.SubprocessError):
        pass
    return hashlib.sha256(f"leitstand-ledger:{own}:{home}".encode()).hexdigest()[:32] if own else uuid.uuid4().hex


def project_name(folder: Any, home: str) -> str:
    """The last folder of the path. Work in a worktree belongs to the project it was taken from."""
    if not isinstance(folder, str) or not folder:
        return "?"
    folder = re.split(r"/\.(?:claude|codex)/worktrees(?:/|$)|/\.worktrees(?:/|$)", folder)[0].rstrip("/") or "/"
    if folder == home.rstrip("/"):
        return "~"
    if folder.startswith(("/tmp/", "/private/tmp", "/var/folders/", "/private/var/folders/")) or folder == "/tmp":
        return "tmp"
    name = "".join(c for c in folder.rsplit("/", 1)[-1] if c.isprintable())
    return name[:80] or "/"


def day_of(stamp: Any) -> str | None:
    """The local day of an ISO time or of seconds since 1970."""
    try:
        t = datetime.fromisoformat(stamp.replace("Z", "+00:00")) if isinstance(stamp, str) else datetime.fromtimestamp(stamp).astimezone()
        return t.astimezone().strftime("%Y-%m-%d") if 2020 <= t.year <= 2100 else None
    except (ValueError, TypeError, AttributeError, OverflowError, OSError):
        return None


def line_changes(lines: Iterable[str]) -> tuple[int, int, int]:
    """(added, changed, removed) of a diff's lines: in one stretch of - and +, as many as there are of both are changed."""
    added = changed = removed = minus = plus = 0
    for line in [*lines, " "]:
        if line[:1] == "-":
            minus += 1
        elif line[:1] == "+":
            plus += 1
        elif line[:1] != "\\":      # "\ No newline at end of file" ends nothing
            both = min(minus, plus)
            added, changed, removed = added + plus - both, changed + both, removed + minus - both
            minus = plus = 0
    return added, changed, removed


def _int(v: Any) -> int:
    return v if type(v) is int and 0 <= v < 10 ** 12 else 0


# Above this prompt size every token of a request costs more (the providers' price pages, January 2027).
_LONG = (("claude-haiku-5-5", 100_000), ("gpt-5.6", 272_000), ("gpt-6", 272_000), ("gemini-3.1-pro", 200_000))


def _priced(model: str, prompt: int) -> str:
    return model + "@long" if any(model.startswith(m) and prompt > n for m, n in _LONG) else model


class Entry:
    """One answer or one edit: ``key`` is its id, the numbers in the order of NUMBERS."""
    __slots__ = ("key", "day", "model", "numbers")

    def __init__(self, key: str, day: str, model: str, *, tokens: tuple[int, int, int, int, int] | None = None,
                 lines: tuple[int, int, int] = (0, 0, 0)) -> None:
        self.key, self.day, self.model = key, day, model
        self.numbers = (*(tokens or (0,) * 5), 1 if tokens else 0, *lines)


# --- the tools' records ------------------------------------------------------

class ClaudeLog:
    """~/.claude/projects/**/*.jsonl. An answer is written once per block, its numbers grow: the last one counts."""

    def __init__(self, project: str | None, model: str | None, home: str) -> None:
        self.project, self.model, self.home = project, model, home

    def read(self, raw: bytes) -> Entry | None:
        if self.project is None and b'"cwd":' in raw:
            cwd = _json(raw).get("cwd")
            if cwd:
                self.project = project_name(cwd, self.home)
        if b'"usage":' in raw and b'"assistant"' in raw:
            doc = _json(raw)
            msg = doc.get("message")
            if doc.get("type") != "assistant" or not isinstance(msg, dict) or not isinstance(msg.get("usage"), dict):
                return None
            use, model, day = msg["usage"], msg.get("model"), day_of(doc.get("timestamp"))
            key = msg.get("id") or doc.get("uuid")
            if not isinstance(model, str) or model.startswith("<") or not isinstance(key, str) or day is None:
                return None
            self.model = model
            split = use.get("cache_creation") if isinstance(use.get("cache_creation"), dict) else {}
            written, hour = _int(use.get("cache_creation_input_tokens")), _int(split.get("ephemeral_1h_input_tokens"))
            prompt = _int(use.get("input_tokens")) + _int(use.get("cache_read_input_tokens")) + written
            return Entry(key, day, _priced(model, prompt) + ("@fast" if use.get("speed") == "fast" else ""), tokens=(
                _int(use.get("input_tokens")), _int(use.get("cache_read_input_tokens")), max(0, written - hour), hour,
                _int(use.get("output_tokens"))))
        if b'"structuredPatch":' in raw:
            doc = _json(raw)
            done, day = doc.get("toolUseResult"), day_of(doc.get("timestamp"))
            if not isinstance(done, dict) or not isinstance(done.get("structuredPatch"), list) or day is None or not doc.get("uuid"):
                return None
            lines = (0, 0, 0)
            for hunk in done["structuredPatch"]:
                if isinstance(hunk, dict) and isinstance(hunk.get("lines"), list):
                    lines = tuple(a + b for a, b in zip(lines, line_changes(x for x in hunk["lines"] if isinstance(x, str))))
            if not done["structuredPatch"] and done.get("type") == "create" and isinstance(done.get("content"), str):
                lines = (len(done["content"].splitlines()), 0, 0)
            # A resumed session repeats the record under the same id.
            return Entry("edit:" + str(doc["uuid"]), day, self.model or "?", lines=lines) if any(lines) else None
        return None


_PATCH = re.compile(r"\*\*\* Begin Patch(.*?)\*\*\* End Patch", re.S)


def patch_changes(text: str) -> tuple[int, int, int]:
    """The lines of the patches in a Codex call. They stand there as they are, or inside a string of a small program."""
    total = (0, 0, 0)
    for body in _PATCH.findall(text):
        if "\n" not in body:
            body = re.sub(r"\\(.)", lambda m: {"n": "\n", "t": "\t", "r": ""}.get(m[1], m[1]), body)
        # "*** Update File" and "@@" end a stretch.
        total = tuple(a + b for a, b in zip(total, line_changes(x if x[:1] in "+-" else " " for x in body.split("\n"))))
    return total


class CodexLog:
    """~/.codex/sessions/**/*.jsonl"""

    def __init__(self, project: str | None, model: str | None, home: str) -> None:
        self.project, self.model, self.home = project, model, home

    def read(self, raw: bytes) -> Entry | None:
        if b'"token_usage_record"' in raw:
            doc = _json(raw)
            p = doc.get("payload")
            if doc.get("type") != "token_usage_record" or not isinstance(p, dict) or not isinstance(p.get("usage"), dict):
                return None
            use, day = p["usage"], day_of(doc.get("timestamp"))
            if isinstance(p.get("model"), str):
                self.model = p["model"]
            if day is None or not p.get("response_id"):
                return None
            # Here "input" includes what was read from and written to the cache.
            read, wrote = _int(use.get("cached_input_tokens")), _int(use.get("cache_write_input_tokens"))
            return Entry(str(p["response_id"]), day, _priced(self.model or "?", _int(use.get("input_tokens"))),
                         tokens=(max(0, _int(use.get("input_tokens")) - read - wrote), read, wrote, 0, _int(use.get("output_tokens"))))
        if b"*** Begin Patch" in raw:
            doc = _json(raw)
            p, day = doc.get("payload"), day_of(doc.get("timestamp"))
            if not isinstance(p, dict) or p.get("type") not in ("custom_tool_call", "function_call") or day is None or not p.get("call_id"):
                return None
            lines = patch_changes(str(p.get("input") or p.get("arguments") or ""))
            return Entry("edit:" + str(p["call_id"]), day, self.model or "?", lines=lines) if any(lines) else None
        if b'"session_meta"' in raw or b'"turn_context"' in raw:
            doc = _json(raw)
            p = doc.get("payload")
            if doc.get("type") in ("session_meta", "turn_context") and isinstance(p, dict):
                if self.project is None and p.get("cwd"):
                    self.project = project_name(p["cwd"], self.home)
                if isinstance(p.get("model"), str):
                    self.model = p["model"]
        return None


def _json(raw: bytes) -> dict:
    try:
        doc = json.loads(raw)
    except ValueError:
        return {}
    return doc if isinstance(doc, dict) else {}


def fields(data: bytes) -> list[tuple[int, Any]]:
    """The fields of a protobuf message: numbers as int, the rest as bytes. Empty if it is none."""
    out: list[tuple[int, Any]] = []
    i = 0

    def number() -> int:
        nonlocal i
        value = shift = 0
        while True:
            b = data[i]
            i += 1
            value |= (b & 127) << shift
            shift += 7
            if not b & 128:
                return value
            if shift > 70:
                raise IndexError
    try:
        while i < len(data):
            tag = number()
            kind = tag & 7
            if kind == 0:
                out.append((tag >> 3, number()))
                continue
            size = {1: 8, 5: 4}.get(kind) if kind != 2 else number()
            if size is None or i + size > len(data):
                return []
            out.append((tag >> 3, data[i:i + size]))
            i += size
    except IndexError:
        return []
    return out


def _inner(data: bytes, *path: int) -> bytes:
    for n in path:
        data = next((v for f, v in fields(data) if f == n and isinstance(v, bytes)), b"")
    return data


_AGY_MODEL = re.compile(rb"(?:gemini-\d|claude-(?:opus|sonnet|haiku|fable)-|gpt-)[a-zA-Z0-9.\-]*")
_AGY_EFFORT = re.compile(r"(?:-(?:tiered|x?high|medium|low|minimal|max|none|thinking))+$")
_AGY_STEP = re.compile(rb"last_step_index\x12.([0-9]+)", re.S)


def antigravity_entries(path: Path, after: int) -> Iterator[tuple[int, Entry]]:
    """(row, entry) of a conversation from row ``after`` on. The numbers of one answer (1.4 in its record): 2 input,
    5 read from the cache, 3 output including thinking; 1 is the number of the model, no count."""
    db = sqlite3.connect(f"file:{urllib.parse.quote(str(path))}?mode=ro", uri=True, timeout=2)
    try:
        when: dict[int, str] = {}
        for idx, meta in db.execute("select idx, metadata from steps where metadata is not null"):
            day = day_of(next((v for f, v in fields(_inner(meta, 1)) if f == 1 and isinstance(v, int)), None))
            if day:
                when[idx] = day
        last = day_of(path.stat().st_mtime)
        for idx, data in db.execute("select idx, data from gen_metadata where idx >= ? and data is not null order by idx", (after,)):
            use = {f: v for f, v in fields(_inner(data, 1, 4)) if isinstance(v, int)}
            tokens = (_int(use.get(2)), _int(use.get(5)), 0, 0, _int(use.get(3)))
            if not any(tokens):
                continue
            model, step = _AGY_MODEL.search(data), _AGY_STEP.search(data)
            day = when.get(int(step[1]) if step else idx) or when.get(idx) or last
            if day:
                name = _AGY_EFFORT.sub("", model[0].decode()) if model else "?"
                yield idx, Entry(f"{path.stem}:{idx}", day, _priced(name, tokens[0] + tokens[1]), tokens=tokens)
    finally:
        db.close()


# --- the sums ----------------------------------------------------------------

class Store:
    def __init__(self, path: Path) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        new = os.open(path, os.O_CREAT | os.O_RDWR, 0o600)
        os.close(new)
        self.db = sqlite3.connect(path, timeout=10, isolation_level=None)
        self.db.execute("pragma journal_mode=wal")
        self.db.executescript(SCHEMA)
        self.db.execute("insert or ignore into meta values('store', ?)", (uuid.uuid4().hex,))     # a new one starts counting revs anew

    def close(self) -> None:
        self.db.close()

    def meta(self, key: str, default: str = "") -> str:
        row = self.db.execute("select value from meta where key=?", (key,)).fetchone()
        return row[0] if row else default

    def set_meta(self, key: str, value: Any) -> None:
        self.db.execute("insert or replace into meta values(?,?)", (key, str(value)))

    def file(self, path: str) -> tuple[int, int, str | None, str | None]:
        row = self.db.execute("select offset, stamp, project, model from files where path=?", (path,)).fetchone()
        return row or (0, -1, None, None)

    def add(self, tool: str, path: str, entries: Iterable[Entry], project: str | None, state: tuple[int, int, str | None, str | None]) -> None:
        """The entries and how far the file has been read, together or not at all."""
        last: dict[bytes, Entry] = {}
        for e in entries:
            last[hashlib.blake2b(f"{tool}:{e.key}".encode(), digest_size=10).digest()] = e
        db = self.db
        db.execute("begin immediate")
        try:
            sums: dict[tuple[str, str], list[int]] = {}
            for key, e in last.items():
                row = db.execute("select numbers from seen where id=?", (key,)).fetchone()
                old = tuple(int(x) for x in row[0].split(",")) if row else _ZERO
                # A record that is repeated cut short must not take anything back.
                now = tuple(max(a, b) for a, b in zip(old, e.numbers))
                if now == old:
                    continue
                db.execute("insert or replace into seen values(?,?)", (key, ",".join(map(str, now))))
                total = sums.setdefault((e.day, e.model), [0] * len(NUMBERS))
                for i, (a, b) in enumerate(zip(now, old)):
                    total[i] += a - b
            rev = int(self.meta("rev", "0"))
            for (day, model), total in sums.items():
                rev += 1
                db.execute(
                    f"insert into days values(?,?,?,?,{','.join('?' * len(NUMBERS))},?) on conflict(day, tool, model, project) do update set "
                    + ", ".join(f"{n}={n}+excluded.{n}" for n in NUMBERS) + ", rev=excluded.rev",
                    (day, tool, model[:80], project or "?", *total, rev))
            self.set_meta("rev", rev)
            db.execute("insert or replace into files values(?,?,?,?,?)", (path, *state))
            db.execute("commit")
        except BaseException:
            db.execute("rollback")
            raise

    def rows(self, since: int, limit: int = PAGE) -> list[tuple]:
        return self.db.execute(f"select day, tool, model, project, {', '.join(NUMBERS)}, rev from days where rev > ? order by rev limit ?",
                               (since, limit)).fetchall()


def _logs(home: str) -> list[tuple[str, Path, int]]:
    """(tool, file, size) of every record there is."""
    out = []
    for tool, pattern in (("claude", ".claude/projects/**/*.jsonl"), ("codex", ".codex/sessions/**/*.jsonl"),
                          ("codex", ".codex/archived_sessions/**/*.jsonl"), ("agy", ".gemini/antigravity-cli/conversations/*.db")):
        for p in Path(home).glob(pattern):
            try:
                out.append((tool, p, p.stat().st_size))
            except OSError:
                pass
    return out


def _scan_log(store: Store, tool: str, path: Path, home: str, chunk: int) -> None:
    offset, _, project, model = store.file(str(path))
    with path.open("rb") as f:
        stat = os.fstat(f.fileno())
        if stat.st_size == offset:
            return
        if stat.st_size < offset:       # written anew: read again, what was counted stays counted once
            offset = 0
        log = (ClaudeLog if tool == "claude" else CodexLog)(project, model, home)
        f.seek(offset)
        done = False
        while not done:
            entries, read = [], 0
            while read < chunk:
                raw = f.readline()
                if not raw.endswith(b"\n"):     # the end, or a line that is still being written
                    done = True
                    break
                read += len(raw)
                e = log.read(raw)
                if e is not None:
                    entries.append(e)
            if read:
                offset += read
                store.add(tool, str(path), entries, log.project, (offset, stat.st_mtime_ns, log.project, log.model))


def _scan_antigravity(store: Store, path: Path, folders: dict[str, str]) -> None:
    after, stamp, _, _ = store.file(str(path))
    now = max((p.stat().st_mtime_ns for p in (path, path.with_name(path.name + "-wal")) if p.exists()), default=0)
    if now == stamp:
        return
    found = list(antigravity_entries(path, after))
    project = folders.get(path.stem, "?")
    # The newest row may still grow: it is looked at again next time.
    store.add("agy", str(path), (e for _, e in found), project, (found[-1][0] if found else after, now, project, None))


def _antigravity_folders(home: str) -> dict[str, str]:
    path = Path(home, ".gemini/antigravity-cli/conversation_summaries.db")
    if not path.exists():
        return {}
    db = sqlite3.connect(f"file:{urllib.parse.quote(str(path))}?mode=ro", uri=True, timeout=2)
    try:
        out = {}
        for key, uris in db.execute("select conversation_id, workspace_uris from conversation_summaries"):
            try:
                first = (json.loads(uris) or [""])[0] if str(uris).startswith("[") else str(uris)
            except ValueError:
                first = ""
            out[key] = project_name(urllib.parse.unquote(str(first).removeprefix("file://")), home)
        return out
    finally:
        db.close()


def scan(home: str, path: Path | None = None, *, clock: Callable[[], float] = time.time, chunk: int = CHUNK) -> bool:
    """Reads what is new. False if another scan is at it."""
    path = path if path is not None else default_path()
    store = Store(path)
    lock = open(path.with_name("ledger.lock"), "w")
    try:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            return False
        if not store.meta("machine"):
            store.set_meta("machine", machine_id(home))
        logs = _logs(home)
        total = sum(size for _, _, size in logs) or 1
        folders: dict[str, str] | None = None
        done = shown = 0
        for tool, p, size in logs:
            try:
                if tool == "agy":
                    if folders is None:
                        folders = _antigravity_folders(home)
                    _scan_antigravity(store, p, folders)
                else:
                    _scan_log(store, tool, p, home, chunk)
            except (OSError, sqlite3.Error):
                pass        # gone, locked or not what we know: the next scan tries again
            done += size
            if done - shown > total / 100:
                shown = done
                store.set_meta("progress", min(99, done * 100 // total))
        store.set_meta("scanned", clock())
        store.set_meta("progress", 100)
        return True
    finally:
        store.close()
        lock.close()


SCAN = ("-I", "-m", "leitstand_iterm", "ledger-scan")


class Ledger:
    """For the daemon: answers from the store and starts scans."""

    def __init__(self, path: Path | None = None, *, clock: Callable[[], float] = time.time,
                 start: Callable[[], Any] | None = None) -> None:
        self.path = path if path is not None else default_path()
        self._clock, self._start = clock, start if start is not None else self._spawn
        self._running: asyncio.Future | None = None
        self._tried = -SCAN_EVERY

    async def _spawn(self) -> None:
        # -I: never a module that happens to lie in the folder the daemon was started from.
        proc = await asyncio.create_subprocess_exec(
            sys.executable, *SCAN, stdin=asyncio.subprocess.DEVNULL,
            stdout=asyncio.subprocess.DEVNULL)     # what goes wrong belongs into the daemon's log
        try:
            await proc.wait()
        finally:
            if proc.returncode is None:
                proc.kill()

    def scan_if_due(self, every: float = SCAN_EVERY) -> bool:
        """Starts a scan if the last one is old enough. Is one running?"""
        if self._running is not None and not self._running.done():
            return True
        now = self._clock()
        if now - max(self._tried, self._scanned()) < every:
            return False
        self._tried = now
        self._running = asyncio.ensure_future(self._start())
        self._running.add_done_callback(lambda f: f.cancelled() or f.exception())     # a failed scan is only a late one
        return True

    def _scanned(self) -> float:
        if not self.path.exists():
            return -DAILY
        store = Store(self.path)
        try:
            return float(store.meta("scanned", "0"))
        finally:
            store.close()

    async def page(self, since: int) -> dict:
        running = self.scan_if_due()
        return {**await asyncio.to_thread(self._read, since), "scanning": running}

    def _read(self, since: int) -> dict:
        store = Store(self.path)
        try:
            rows = store.rows(since, PAGE + 1)
            return {"machine": store.meta("machine"), "store": store.meta("store"), "rows": [list(r) for r in rows[:PAGE]], "more": len(rows) > PAGE,
                    "progress": int(store.meta("progress", "0"))}
        finally:
            store.close()

    async def daily(self) -> None:
        """Agents delete their logs after a while: once a day is often enough to miss nothing."""
        while True:
            await asyncio.sleep(3600)
            self.scan_if_due(DAILY)

    def stop(self) -> None:
        if self._running is not None:
            self._running.cancel()


_shared: Ledger | None = None


def shared() -> Ledger:
    global _shared
    if _shared is None:
        _shared = Ledger()
    return _shared
