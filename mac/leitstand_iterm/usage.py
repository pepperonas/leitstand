"""Usage limits of the AI tools on this machine (`usage`): Claude Code, Codex, Antigravity.

Each tool is read where it keeps its numbers:

- Codex writes ``rate_limits`` into every session log (``~/.codex/sessions/…/rollout-*.jsonl``);
  the newest entry is the state after the last Codex request.
- Antigravity answers ``agy usage --json``.
- Claude Code has no local copy: the numbers come from Anthropic's usage endpoint, with the login
  token Claude Code keeps in the keychain (Linux: ``~/.claude/.credentials.json``). The token is
  held in memory for the one request and never logged or sent to the phone.

Nothing runs on a timer: a request reads what is older than its tool's freshness, so the tools are
only asked while the app is watching. Every read adds a point to a 24-hour history per bucket,
kept in a small JSON file so it survives restarts (only numbers and times, nothing secret).
"""
from __future__ import annotations

import asyncio
import email.utils
import json
import math
import os
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request
from dataclasses import asdict, dataclass, field
from datetime import datetime
from pathlib import Path
from typing import Any, Callable

HISTORY_SECONDS = 24 * 3600
HISTORY_MAX_POINTS = 300
CLAUDE_URL = "https://api.anthropic.com/api/oauth/usage"
CLAUDE_KEYCHAIN_SERVICE = "Claude Code-credentials"
FRESH = {"codex": 30.0, "agy": 300.0, "claude": 300.0}  # seconds a reading is reused
CLAUDE_MAX_WAIT = 6 * 3600   # longest pause after a 429, whatever Retry-After says
CLAUDE_KEEP = 7 * 86400      # how long the last good Claude reading is still shown


@dataclass
class Bucket:
    id: str
    window: str               # "5h" | "week" | "month" | "other"
    used: float               # 0..1
    scope: str | None = None  # a model or model group the limit is for; None: all
    resets_at: float | None = None  # unix seconds
    disabled: bool = False
    note: str | None = None


@dataclass
class Provider:
    tool: str                 # "claude" | "codex" | "agy" (the app's tool names)
    state: str                # "ok" | "unavailable" | "login_needed"
    measured_at: float | None = None
    buckets: list[Bucket] = field(default_factory=list)
    plan: str | None = None
    message: str | None = None
    retry_at: float | None = None  # unix seconds: Anthropic asked not to ask before


# --- time helpers ----------------------------------------------------------------------------

def _iso(s: Any) -> float | None:
    if not isinstance(s, str) or not s:
        return None
    try:
        return datetime.fromisoformat(s.replace("Z", "+00:00")).timestamp()
    except ValueError:
        return None


def _num(v: Any) -> float | None:
    return float(v) if isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(v) else None


def _window(minutes: Any) -> str:
    m = _num(minutes)
    if m is None:
        return "other"
    if abs(m - 300) < 1:
        return "5h"
    if abs(m - 10080) < 1:
        return "week"
    return "other"


def _clamp(x: float) -> float:
    return max(0.0, min(1.0, x))


# --- Codex -----------------------------------------------------------------------------------

def codex_from_rate_limits(rl: dict, measured_at: float | None, now: float) -> Provider:
    buckets: list[Bucket] = []
    for key in ("primary", "secondary"):
        b = rl.get(key)
        if not isinstance(b, dict):
            continue
        used = _num(b.get("used_percent"))
        if used is None:
            continue
        resets = _num(b.get("resets_at"))
        note = None
        if resets is not None and resets <= now:
            used, note = 0.0, "reset"  # the window ended after the last Codex request
        buckets.append(Bucket(id=key, window=_window(b.get("window_minutes")), used=_clamp(used / 100),
                              resets_at=resets, note=note))
    if not buckets:
        return Provider("codex", "unavailable", measured_at, message="no_data")
    plan = rl.get("plan_type") if isinstance(rl.get("plan_type"), str) else None
    return Provider("codex", "ok", measured_at, buckets, plan=plan)


def _codex_limit(rl: Any) -> bool:
    """Codex's own limit: other entries (``premium``, ``base_model_inference``) follow it in the log."""
    if not isinstance(rl, dict) or rl.get("limit_id") not in (None, "codex"):
        return False
    for key in ("primary", "secondary"):
        b = rl.get(key)
        if isinstance(b, dict) and _num(b.get("used_percent")) is not None:
            return True
    return False


def _last_rate_limits(path: Path, tail_bytes: int = 512 * 1024,
                      max_scan_bytes: int = 8 * 1024 * 1024) -> tuple[dict, float | None, str | None] | None:
    """The last Codex ``rate_limits`` entry of a session log, read backward in windows from its end,
    and Codex's last error message if it came after that reading (``usage_limit_exceeded``, ...)."""
    error: str | None = None
    error_seen = False
    try:
        with open(path, "rb") as f:
            f.seek(0, os.SEEK_END)
            end = f.tell()
            min_pos = max(0, end - max(tail_bytes, max_scan_bytes))
            carry = b""
            while end > min_pos:
                start = max(min_pos, end - tail_bytes)
                f.seek(start)
                chunk = f.read(end - start) + carry
                lines = chunk.split(b"\n")
                if start > 0:
                    carry = lines[0]
                    lines = lines[1:]
                else:
                    carry = b""
                for line in reversed(lines):
                    has_limits = b'"rate_limits"' in line
                    has_err = not error_seen and b'"codex_error_info"' in line
                    if not has_limits and not has_err:
                        continue
                    try:
                        obj = json.loads(line)
                    except ValueError:
                        continue
                    payload = (obj.get("payload") or {}) if isinstance(obj, dict) else {}
                    if not isinstance(payload, dict):
                        continue
                    if has_limits:
                        rl = payload.get("rate_limits")
                        if _codex_limit(rl):
                            return rl, _iso(obj.get("timestamp")), error
                    if not error_seen:
                        err = payload.get("error")
                        if isinstance(err, dict) and isinstance(err.get("message"), str):
                            error, error_seen = err["message"], True
                end = start
    except OSError:
        return None
    return None


def codex_usage(home: str, now: float, max_files: int = 8) -> Provider | None:
    """None: Codex has never run here (no session folder)."""
    root = Path(home, ".codex", "sessions")
    if not root.is_dir():
        return None
    files: list[tuple[float, Path]] = []
    for p in root.glob("*/*/*/rollout-*.jsonl"):
        try:
            files.append((p.stat().st_mtime, p))
        except OSError:
            pass
    best: tuple[dict, float | None, str | None] | None = None
    for _, p in sorted(files, reverse=True)[:max_files]:
        got = _last_rate_limits(p)
        if got and (best is None or (got[1] or 0) > (best[1] or 0)):
            best = got
    if best is None:
        return Provider("codex", "unavailable", message="no_data")
    p = codex_from_rate_limits(best[0], best[1], now)
    if best[2] and not any(b.note == "reset" for b in p.buckets):
        p.message = best[2]  # what Codex itself said last (limit reached, plan ended, ...)
    return p


# --- Antigravity -----------------------------------------------------------------------------

def agy_from_json(doc: dict, now: float) -> Provider:
    data = ((doc.get("command") or {}).get("data") or {}) if isinstance(doc, dict) else {}
    buckets: list[Bucket] = []
    for g in data.get("groups") or []:
        if not isinstance(g, dict):
            continue
        scope = g.get("name") if isinstance(g.get("name"), str) else None
        for b in g.get("buckets") or []:
            if not isinstance(b, dict):
                continue
            rem = _num(b.get("remaining_fraction"))
            if rem is None:
                continue
            window = {"weekly": "week", "5h": "5h"}.get(b.get("window"), "other")
            note = b.get("description") if isinstance(b.get("description"), str) else None
            buckets.append(Bucket(id=str(b.get("id") or f"{scope}-{window}"), window=window,
                                  used=_clamp(1 - rem), scope=scope, resets_at=_iso(b.get("reset_time")),
                                  disabled=bool(b.get("disabled")), note=note))
    if not buckets:
        return Provider("agy", "unavailable", now, message="no_data")
    msg = data.get("description") if isinstance(data.get("description"), str) else None
    return Provider("agy", "ok", now, buckets, message=msg)


def agy_binary() -> str | None:
    from .recap import search_path  # noqa: PLC0415
    found = shutil.which("agy", path=search_path(str(Path.home())))
    if found:
        return found
    for p in (Path.home() / ".local/bin/agy", Path("/opt/homebrew/bin/agy"), Path("/usr/local/bin/agy")):
        if p.is_file() and os.access(p, os.X_OK):
            return str(p)
    return None


def agy_usage(now: float, run: Callable[..., Any] = subprocess.run) -> Provider | None:
    exe = agy_binary()
    if exe is None:
        return None
    try:
        r = run([exe, "usage", "--json"], capture_output=True, text=True, timeout=20,
                stdin=subprocess.DEVNULL)
        doc = json.loads(r.stdout)
    except (OSError, subprocess.TimeoutExpired, ValueError):
        return Provider("agy", "unavailable", message="no_answer")
    return agy_from_json(doc, now)


# --- Claude Code -----------------------------------------------------------------------------

_CLAUDE_WINDOWS = {
    "five_hour": "5h", "session": "5h",
    "weekly": "week", "weekly_all": "week", "weekly_scoped": "week", "seven_day": "week",
}


def claude_from_json(doc: dict, now: float) -> Provider:
    buckets: list[Bucket] = []
    limits = doc.get("limits") if isinstance(doc, dict) else None
    if isinstance(limits, list) and limits:
        for lim in limits:
            if not isinstance(lim, dict):
                continue
            pct = _num(lim.get("percent_precise"))
            pct = pct if pct is not None else _num(lim.get("percent"))
            if pct is None:
                continue
            kind = str(lim.get("kind") or "limit")
            scope_obj = lim.get("scope") or {}
            model = (scope_obj.get("model") or {}) if isinstance(scope_obj, dict) else {}
            scope = model.get("display_name") if isinstance(model.get("display_name"), str) else None
            window = _CLAUDE_WINDOWS.get(str(lim.get("group") or ""), _CLAUDE_WINDOWS.get(kind, "other"))
            key = lim.get("scope_key") if isinstance(lim.get("scope_key"), str) else None
            buckets.append(Bucket(id=kind + (f"-{key}" if key else ""), window=window, used=_clamp(pct / 100),
                                  scope=scope, resets_at=_iso(lim.get("resets_at")),
                                  disabled=lim.get("is_active") is False and scope is not None))
    if not buckets:  # older answer: the fields by name
        for key, window, scope in (("five_hour", "5h", None), ("seven_day", "week", None),
                                   ("seven_day_opus", "week", "Opus"), ("seven_day_sonnet", "week", "Sonnet")):
            v = doc.get(key) if isinstance(doc, dict) else None
            if isinstance(v, dict) and _num(v.get("utilization")) is not None:
                buckets.append(Bucket(id=key, window=window, used=_clamp(_num(v["utilization"]) / 100),
                                      scope=scope, resets_at=_iso(v.get("resets_at"))))
    extra = doc.get("extra_usage") if isinstance(doc, dict) else None
    if isinstance(extra, dict) and extra.get("is_enabled") and _num(extra.get("utilization")) is not None:
        buckets.append(Bucket(id="extra", window="month", used=_clamp(_num(extra["utilization"]) / 100),
                              scope="extra"))
    if not buckets:
        return Provider("claude", "unavailable", now, message="no_data")
    return Provider("claude", "ok", now, buckets)


def _parse_claude_creds(raw: str | None) -> tuple[str | None, str | None]:
    if not raw:
        return None, None
    s = raw.strip()
    # macOS `security find-generic-password -w` hex-encodes secrets containing newlines or non-ASCII UTF-8.
    if s and not s.startswith("{"):
        try:
            s = bytes.fromhex(s).decode("utf-8")
        except ValueError:
            pass
    try:
        doc = json.loads(s)
    except ValueError:
        return None, None
    if not isinstance(doc, dict):
        return None, None
    o = doc.get("claudeAiOauth")
    if not isinstance(o, dict):
        return None, None
    token = o.get("accessToken") if isinstance(o.get("accessToken"), str) and o.get("accessToken") else None
    plan = o.get("subscriptionType") if isinstance(o.get("subscriptionType"), str) else None
    return token, plan


def _claude_token(read_keychain: Callable[[], str | None], home: str) -> tuple[str | None, str | None]:
    """(token, plan) from the keychain (macOS) or the credentials file (Linux / fallback)."""
    if sys.platform == "darwin":
        token, plan = _parse_claude_creds(read_keychain())
        if token is not None:
            return token, plan
    try:
        raw = Path(home, ".claude", ".credentials.json").read_text()
    except OSError:
        return None, None
    return _parse_claude_creds(raw)


def _keychain() -> str | None:
    try:
        r = subprocess.run(["security", "find-generic-password", "-s", CLAUDE_KEYCHAIN_SERVICE, "-w"],
                           capture_output=True, text=True, timeout=15, stdin=subprocess.DEVNULL)
    except (OSError, subprocess.TimeoutExpired):
        return None
    return r.stdout if r.returncode == 0 else None


def _fetch(token: str) -> dict:
    req = urllib.request.Request(CLAUDE_URL, headers={
        "Authorization": "Bearer " + token, "anthropic-beta": "oauth-2025-04-20",
        "User-Agent": "leitstand-iterm", "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=10) as r:  # noqa: S310 - fixed https URL
        return json.load(r)


def _retry_after_seconds(raw: Any, now: float) -> float:
    if not raw:
        return 0.0
    try:
        val = float(raw)
        return val if math.isfinite(val) and val > 0 else 0.0
    except (TypeError, ValueError):
        pass
    if isinstance(raw, str):
        try:
            dt = email.utils.parsedate_to_datetime(raw)
            if dt.tzinfo is None:
                return 0.0
            return max(0.0, dt.timestamp() - now)
        except (TypeError, ValueError, OverflowError):
            return 0.0
    return 0.0


def claude_usage(home: str, now: float, *, read_keychain: Callable[[], str | None] = _keychain,
                 fetch: Callable[[str], dict] = _fetch) -> Provider | None:
    """None: Claude Code is not set up here."""
    if not Path(home, ".claude").is_dir():
        return None
    token, plan = _claude_token(read_keychain, home)
    if token is None:
        return Provider("claude", "login_needed", message="no_login")
    try:
        doc = fetch(token)
    except urllib.error.HTTPError as e:
        try:
            state = "login_needed" if e.code in (401, 403) else "unavailable"
            retry_at = None
            if e.code == 429:
                wait = _retry_after_seconds((e.headers or {}).get("Retry-After"), now)
                if wait > 0:
                    retry_at = now + min(wait, CLAUDE_MAX_WAIT)
            return Provider("claude", state, message=f"http_{e.code}", retry_at=retry_at)
        finally:
            try:
                e.close()
            except Exception:  # noqa: BLE001
                pass
    except Exception:  # noqa: BLE001 - network, timeout, bad JSON: the others still show
        return Provider("claude", "unavailable", message="no_answer")
    finally:
        token = None  # noqa: F841 - not kept beyond the request
    p = claude_from_json(doc, now)
    p.plan = plan
    return p


# --- history and the collector ---------------------------------------------------------------

class History:
    """Per tool/bucket the used fraction over the last 24 h, as (unix seconds, used) pairs."""

    def __init__(self, path: Path | None) -> None:
        self.path = path
        self.points: dict[str, list[list[float]]] = {}
        if path is not None:
            try:
                raw = json.loads(path.read_text())
                if isinstance(raw, dict):
                    self.points = {
                        k: [[ft, fu] for t, u in v
                            if math.isfinite(ft := float(t)) and math.isfinite(fu := float(u))]
                        for k, v in raw.items() if isinstance(v, list)
                    }
            except (OSError, ValueError, TypeError):
                self.points = {}

    def add(self, key: str, t: float, used: float) -> None:
        if not (math.isfinite(t) and math.isfinite(used)):
            return
        pts = self.points.setdefault(key, [])
        if pts and abs(pts[-1][0] - t) < 1:
            pts[-1] = [t, used]  # the same reading again
        else:
            pts.append([t, used])

    def prune(self, now: float) -> None:
        for key in list(self.points):
            pts = [p for p in self.points[key] if now - p[0] <= HISTORY_SECONDS][-HISTORY_MAX_POINTS:]
            if pts:
                self.points[key] = pts
            else:
                del self.points[key]

    def get(self, key: str) -> list[list[float]]:
        return self.points.get(key, [])

    def save(self) -> None:
        if self.path is None:
            return
        tmp = self.path.with_name(f"{self.path.name}.{os.getpid()}.tmp")
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            tmp.write_text(json.dumps(self.points, allow_nan=False))
            os.chmod(tmp, 0o600)
            os.replace(tmp, self.path)
        except (OSError, ValueError):
            try:
                tmp.unlink(missing_ok=True)
            except OSError:
                pass


def default_history_path() -> Path:
    return Path(os.environ.get("XDG_DATA_HOME", Path.home() / ".local/share"), "leitstand", "usage-history.json")


class UsageCollector:
    """Reads each tool when its last reading is older than ``FRESH``; one read at a time."""

    def __init__(self, home: str, *, history: History | None = None,
                 readers: dict[str, Callable[[str, float], Provider | None]] | None = None,
                 clock: Callable[[], float] = time.time) -> None:
        self.home = home
        self.history = history if history is not None else History(default_history_path())
        self.readers = readers if readers is not None else {
            "claude": lambda h, now: claude_usage(h, now),
            "codex": lambda h, now: codex_usage(h, now),
            "agy": lambda h, now: agy_usage(now),
        }
        self.clock = clock
        self._last: dict[str, tuple[float, Provider | None]] = {}
        self._claude_delay = FRESH["claude"]
        self._claude_next = 0.0  # no Claude request before (a 429 pushes it out)
        # The last good reading, kept on disk next to the history (percentages only, no secret).
        self._claude_store = self.history.path.with_name("claude-last.json") if self.history.path else None
        self._claude_last_ok: Provider | None = self._load_claude()
        self._lock = asyncio.Lock()

    async def snapshot(self) -> list[dict]:
        async with self._lock:
            now = self.clock()
            changed = False
            due: list[tuple[str, Callable[[str, float], Provider | None]]] = []
            for tool, read in self.readers.items():
                last = self._last.get(tool)
                if tool == "claude":
                    if now < self._claude_next:
                        continue
                elif last is not None and now - last[0] < FRESH.get(tool, 300.0):
                    continue
                due.append((tool, read))

            async def _read_one(
                tool: str, read: Callable[[str, float], Provider | None],
            ) -> tuple[str, Provider | None]:
                try:
                    return tool, await asyncio.to_thread(read, self.home, now)
                except Exception:  # noqa: BLE001 - one tool must not hide the others
                    return tool, Provider(tool, "unavailable", message="failed")

            results = await asyncio.gather(*(_read_one(tool, read) for tool, read in due)) if due else []
            for tool, p in results:
                if tool == "claude":
                    if p and p.message == "http_429":
                        # Back off, and never ask before Anthropic allows it again.
                        self._claude_delay = min(3600, 2 * self._claude_delay)
                        self._claude_next = max(now + self._claude_delay, p.retry_at or 0.0)
                    else:
                        self._claude_delay = FRESH["claude"]
                        self._claude_next = now + FRESH["claude"]
                        if p is None or p.state != "unavailable":
                            self._claude_last_ok = p if p and p.state == "ok" else None
                            await asyncio.to_thread(self._save_claude)
                self._last[tool] = (now, p)
                if p is not None and p.state == "ok":
                    t = p.measured_at or now
                    for b in p.buckets:
                        if b.note != "reset":  # a window that ended since: no measurement
                            self.history.add(f"{tool}/{b.id}", t, b.used)
                    changed = True
            if changed:
                self.history.prune(now)
                await asyncio.to_thread(self.history.save)
            return [self._encode(self._display(p, now)) for _, p in self._last.values() if p is not None]

    def _display(self, p: Provider, now: float) -> Provider:
        # Never record a cached value as a new measurement.
        if p.tool != "claude" or p.message != "http_429":
            return p
        last = self._claude_last_ok
        if last:
            measured = last.measured_at
            # A window that ended since the reading is free again: shown as reset, not dropped.
            buckets = [b if b.resets_at is None or b.resets_at > now
                       else Bucket(b.id, b.window, 0.0, b.scope, b.resets_at, b.disabled, "reset")
                       for b in last.buckets]
            if measured is None or not 0 <= now - measured < CLAUDE_KEEP or not buckets:
                return p
            return Provider("claude", "ok", measured, buckets, last.plan, "HTTP 429 · Cache", p.retry_at)
        else:
            # After restart the history has no model labels or reset times.
            windows = {"session": "5h", "five_hour": "5h", "weekly_all": "week", "seven_day": "week"}
            points = [(key, pts[-1]) for key in windows if (pts := self.history.get("claude/" + key))]
            measured = max((point[0] for _, point in points), default=None)
            buckets = [Bucket(key, windows[key], used) for key, (t, used) in points if t == measured]
        if measured is None or not 0 <= now - measured < 5 * 3600 or not buckets:
            return p
        return Provider("claude", "ok", measured, buckets, None, "HTTP 429 · Cache", p.retry_at)

    def _load_claude(self) -> Provider | None:
        if self._claude_store is None:
            return None
        try:
            raw = json.loads(self._claude_store.read_text())
            buckets = [Bucket(**b) for b in raw.get("buckets", [])]
            return Provider("claude", "ok", raw.get("measured_at"), buckets, raw.get("plan"))
        except (OSError, ValueError, TypeError):
            return None

    def _save_claude(self) -> None:
        if self._claude_store is None:
            return
        p = self._claude_last_ok
        tmp = self._claude_store.with_name(f"{self._claude_store.name}.{os.getpid()}.tmp")
        try:
            if p is None:
                self._claude_store.unlink(missing_ok=True)
                return
            self._claude_store.parent.mkdir(parents=True, exist_ok=True)
            tmp.write_text(json.dumps({"measured_at": p.measured_at, "plan": p.plan,
                                       "buckets": [asdict(b) for b in p.buckets]}, allow_nan=False))
            os.chmod(tmp, 0o600)
            os.replace(tmp, self._claude_store)
        except (OSError, ValueError):
            try:
                tmp.unlink(missing_ok=True)
            except OSError:
                pass

    def _encode(self, p: Provider) -> dict:
        out = asdict(p)
        for b in out["buckets"]:
            b["history"] = self.history.get(f"{p.tool}/{b['id']}")
        return out


_shared: UsageCollector | None = None


def shared(home: str) -> UsageCollector:
    """One collector per process: the daemon's clients share its history and freshness."""
    global _shared
    if _shared is None:
        _shared = UsageCollector(home)
    return _shared
