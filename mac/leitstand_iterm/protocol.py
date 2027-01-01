"""Protocol v1: one JSON object per line, UTF-8, field ``op`` in every message."""
from __future__ import annotations

from . import __version__

import json
import re
import unicodedata
from dataclasses import dataclass
from typing import Any, Union

PROTOCOL_VERSION = 1
CAPS = ["dirs", "launch", "mkdir", "rename", "close", "move", "color", "usage", "update", "pace", "recap", "image", "ledger"]  # requests beyond the original v1 set; older apps ignore the field
MAX_HISTORY_LINES = 2000
MAX_COLS = 1000
MAX_ROWS = 1000
MIN_COLS = 10
MIN_ROWS = 2
_HEX_COLOR = re.compile(r"#[0-9a-fA-F]{6}")
_SURROGATE_RE = re.compile(r"[\ud800-\udfff]")
MAX_RECALL = 60  # entries of one `recall`
MAX_NAME = 80  # characters of a session name set by `rename`

Color = Union[str, int, None]  # "#rrggbb", palette index 0-255, or default
Run = dict
Line = list


@dataclass(frozen=True)
class Style:
    fg: Color = None
    bg: Color = None
    b: bool = False
    i: bool = False
    u: bool = False
    r: bool = False


DEFAULT_STYLE = Style()


class ProtocolError(Exception):
    def __init__(self, code: str, message: str, id: str | None = None, req: str | None = None) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.id = id
        self.req = req

    def to_message(self) -> dict:
        return error(self.code, self.message, self.id, self.req)


def error(code: str, message: str, id: str | None = None, req: str | None = None) -> dict:
    msg: dict[str, Any] = {"op": "error", "code": code, "message": message}
    if id is not None:
        msg["id"] = id
    if req is not None:
        msg["req"] = req
    return msg


BACKENDS = ("iterm2", "tmux")


def hello(backend_version: str, backend: str = "iterm2", extra_caps: tuple[str, ...] = ()) -> dict:
    """``backend`` names what the helper talks to. ``iterm`` stays for older apps: the iTerm2
    version, or "" for tmux (whose version is in ``tmux``)."""
    if backend not in BACKENDS:
        raise ValueError(backend)
    msg: dict[str, Any] = {"op": "hello", "version": PROTOCOL_VERSION, "backend": backend,
                           "iterm": backend_version if backend == "iterm2" else ""}
    if backend == "tmux":
        msg["tmux"] = backend_version
    msg["helper"] = __version__  # the app compares it with the version it was built with
    msg["caps"] = [*CAPS, *extra_caps]
    return msg


def encode(msg: dict) -> str:
    raw = json.dumps(msg, ensure_ascii=False, allow_nan=False, separators=(",", ":")) + "\n"
    if _SURROGATE_RE.search(raw):
        raw = _SURROGATE_RE.sub("\ufffd", raw)
    return raw


def run(text: str, style: Style) -> Run:
    out: Run = {"t": text}
    if style.fg is not None:
        out["fg"] = style.fg
    if style.bg is not None:
        out["bg"] = style.bg
    for flag in ("b", "i", "u", "r"):
        if getattr(style, flag):
            out[flag] = True
    return out


def line(cells: list[tuple[str, Style]]) -> Line:
    """Merge cells of equal style into runs; drop default-styled trailing blanks."""
    end = len(cells)
    while end > 0 and cells[end - 1][1] == DEFAULT_STYLE and not cells[end - 1][0].strip():
        end -= 1
    runs: Line = []
    text: list[str] = []
    current: Style | None = None
    for ch, style in cells[:end]:
        if style != current and text:
            runs.append(run("".join(text), current))  # type: ignore[arg-type]
            text = []
        current = style
        text.append(ch)
    if text:
        runs.append(run("".join(text), current))  # type: ignore[arg-type]
    return runs


# --- requests -----------------------------------------------------------

def _id(req: dict) -> str:
    sid = req.get("id")
    if not isinstance(sid, str) or not sid:
        raise ProtocolError("bad_request", f"'{req['op']}' needs a non-empty string 'id'")
    return sid


def _int(req: dict, name: str, lo: int, hi: int, sid: str) -> int:
    v = req.get(name)
    if isinstance(v, bool) or not isinstance(v, int) or not lo <= v <= hi:
        raise ProtocolError("bad_request", f"'{name}' must be an integer in {lo}..{hi}", sid)
    return v


def clean_name(name: str) -> str:
    """A session name as typed on the phone: no control or format characters (escape sequences,
    zero-width and bidi marks), no surrounding blanks, at most ``MAX_NAME`` characters."""
    kept = "".join(ch for ch in name if unicodedata.category(ch) not in ("Cc", "Cf", "Cs", "Zl", "Zp"))
    return kept.strip()[:MAX_NAME].strip()


def parse_request(raw: str) -> dict:
    try:
        req = json.loads(raw)
    except (ValueError, TypeError):
        raise ProtocolError("bad_request", "not valid JSON") from None
    if not isinstance(req, dict):
        raise ProtocolError("bad_request", "a request must be a JSON object")
    op = req.get("op")
    if not isinstance(op, str):
        raise ProtocolError("bad_request", "missing 'op'")
    if op in ("list", "restore", "ping"):
        return {"op": op}
    if op in ("watch", "unwatch"):
        return {"op": op, "id": _id(req)}
    if op == "send":
        sid = _id(req)
        text = req.get("text")
        if not isinstance(text, str):
            raise ProtocolError("bad_request", "'send' needs a string 'text'", sid)
        return {"op": op, "id": sid, "text": text}
    if op == "history":
        sid = _id(req)
        return {"op": op, "id": sid, "lines": _int(req, "lines", 1, MAX_HISTORY_LINES, sid)}
    if op == "resize":
        sid = _id(req)
        return {"op": op, "id": sid,
                "cols": _int(req, "cols", MIN_COLS, MAX_COLS, sid),
                "rows": _int(req, "rows", MIN_ROWS, MAX_ROWS, sid)}
    if op in ("dirs", "launch", "mkdir"):
        rid = req.get("req")
        echo = rid if isinstance(rid, str) and rid else None  # an error still names the request
        if echo is None and (op in ("launch", "mkdir") or "req" in req):
            raise ProtocolError("bad_request", f"'{op}' needs a non-empty string 'req'")
        out: dict[str, Any] = {"op": op}
        names = ("base",) if op == "dirs" else (("cwd", "command") if op == "launch" else ("parent", "name"))
        for name in names:
            v = req.get(name)
            if not isinstance(v, str):
                raise ProtocolError("bad_request", f"'{op}' needs a string '{name}'", req=echo)
            out[name] = v
        if echo is not None:
            out["req"] = echo
        return out
    if op == "move":
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", "'move' needs a non-empty string 'req'")
        sid, to, place = req.get("id"), req.get("to"), req.get("place")
        if not isinstance(sid, str) or not sid or not isinstance(to, str) or not to:
            raise ProtocolError("bad_request", "'move' needs non-empty strings 'id' and 'to'", req=rid)
        if place not in ("before", "after"):
            raise ProtocolError("bad_request", "'move' needs 'place' before or after", sid, rid)
        return {"op": op, "id": sid, "to": to, "place": place, "req": rid}
    if op == "pace":
        live = req.get("live")
        if not isinstance(live, bool):
            raise ProtocolError("bad_request", "'pace' needs a boolean 'live'")
        return {"op": op, "live": live}
    if op == "update":
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", "'update' needs a non-empty string 'req'")
        tag = req.get("tag")
        if not isinstance(tag, str) or re.fullmatch(r"v\d+\.\d+\.\d+", tag) is None:
            raise ProtocolError("bad_request", "'update' needs a release tag like v1.2.3", None, rid)
        return {"op": op, "tag": tag, "req": rid}
    if op == "usage":
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", "'usage' needs a non-empty string 'req'")
        return {"op": op, "req": rid}
    if op == "ledger":
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", "'ledger' needs a non-empty string 'req'")
        since = req.get("since", 0)
        if type(since) is not int or since < 0:
            raise ProtocolError("bad_request", "'ledger' needs a number 'since'", req=rid)
        return {"op": op, "since": since, "req": rid}
    if op == "keep":
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", "'keep' needs a non-empty string 'req'")
        sid, on = req.get("id"), req.get("on")
        if not isinstance(sid, str) or not sid or not isinstance(on, bool):
            raise ProtocolError("bad_request", "'keep' needs a non-empty string 'id' and a boolean 'on'", req=rid)
        return {"op": op, "id": sid, "on": on, "lang": "de" if req.get("lang") == "de" else "en", "req": rid}
    if op in ("recall", "forget"):
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", f"'{op}' needs a non-empty string 'req'")
        if op == "forget":
            return {"op": op, "req": rid}
        ids = req.get("ids")
        if not isinstance(ids, list) or not 1 <= len(ids) <= MAX_RECALL or any(not isinstance(i, str) for i in ids):
            raise ProtocolError("bad_request", f"'recall' needs 1 to {MAX_RECALL} strings in 'ids'", req=rid)
        return {"op": op, "ids": ids, "req": rid}
    if op == "recap":
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", "'recap' needs a non-empty string 'req'")
        sid, tools = req.get("id"), req.get("tools", [])
        if not isinstance(sid, str) or not sid:
            raise ProtocolError("bad_request", "'recap' needs a non-empty string 'id'", req=rid)
        if not isinstance(tools, list) or any(t not in ("claude", "codex", "agy") for t in tools):
            raise ProtocolError("bad_request", "'recap' knows the tools claude, codex and agy", sid, rid)
        return {"op": op, "id": sid, "lang": "de" if req.get("lang") == "de" else "en",
                "tools": list(dict.fromkeys(tools)), "req": rid}
    if op == "image":
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", "'image' needs a non-empty string 'req'")
        sid, number = req.get("id"), req.get("number")
        if not isinstance(sid, str) or not sid:
            raise ProtocolError("bad_request", "'image' needs a non-empty string 'id'", req=rid)
        if type(number) is not int or not 1 <= number <= 99_999:
            raise ProtocolError("bad_request", "'image' needs a 'number' in 1..99999", sid, rid)
        return {"op": op, "id": sid, "number": number, "req": rid}
    if op == "color":
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", "'color' needs a non-empty string 'req'")
        sid, color = req.get("id"), req.get("color")
        if not isinstance(sid, str) or not sid:
            raise ProtocolError("bad_request", "'color' needs a non-empty string 'id'", req=rid)
        if color is not None and not (isinstance(color, str) and _HEX_COLOR.fullmatch(color)):
            raise ProtocolError("bad_request", "'color' needs '#rrggbb' or null", sid, rid)
        return {"op": op, "id": sid, "color": color.lower() if color else None, "req": rid}
    if op in ("rename", "close"):
        rid = req.get("req")
        if not isinstance(rid, str) or not rid:
            raise ProtocolError("bad_request", f"'{op}' needs a non-empty string 'req'")
        sid = req.get("id")
        if not isinstance(sid, str) or not sid:
            raise ProtocolError("bad_request", f"'{op}' needs a non-empty string 'id'", req=rid)
        out = {"op": op, "id": sid, "req": rid}
        if op == "rename":
            name = req.get("name")
            if not isinstance(name, str):
                raise ProtocolError("bad_request", "'rename' needs a string 'name'", sid, rid)
            name = clean_name(name)
            if not name:
                raise ProtocolError("bad_request", "'rename' needs a non-empty 'name'", sid, rid)
            out["name"] = name
        return out
    raise ProtocolError("bad_request", f"unknown op '{op}'")
