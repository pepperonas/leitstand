#!/usr/bin/env python3
"""Keep the dated price book of the AI models: <webroot>/prices.json.

Runs on the VPS from leitstand-prices.timer (every three hours). The app and the token tracker read the book and price every
day's tokens with what was valid on that day, so an old price is never overwritten: a change adds an entry with a date.

  prices.json   {"format": "leitstand-prices", "version": 1, "asOf": day of the seed, "checked": {provider: time},
                 "models": {model: [{"from": null | "YYYY-MM-DD", "price": [input, cache read, cache write, long-lived cache
                 write, output], "long": {"over": tokens, "price": [...]}, "fast": [...]}, ...]}}
                 US dollars per million tokens. An entry holds until the "from" of the next one (UTC days). "long" is for
                 requests whose whole prompt is above "over". The cache writes are 5 min / 1 h (Anthropic), 30 min / 12 h (OpenAI).

Where prices come from: the providers' own pages (Markdown versions). Two public collections (LiteLLM, models.dev) only
confirm. A new or changed price counts when one of them agrees, or when the provider's page still says so a day later; it is
dated to the day it was first seen, or to the day the page names ("starting January 1, 2027"). If a page cannot be read,
what both collections say together counts instead. A model that leaves a page keeps its last price.

The seed (the app's own copy, prices-seed.json next to this script) brings the history before "asOf" and corrections made by
hand; what was found after that day is kept on top of it.

Exit code 1 (and with it a mail) at most once a day: a provider's page has not been readable for two days, or a price waits
for confirmation for more than two.
"""
from __future__ import annotations

import json
import math
import os
import re
import sys
import tempfile
import time
import urllib.request
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Callable

PAGES = {
    "anthropic": "https://platform.claude.com/docs/en/about-claude/pricing.md",
    "openai": "https://developers.openai.com/api/docs/pricing.md",
    "google": "https://aistudio.google.com/docs/pricing.md",
}
LITELLM = "https://raw.githubusercontent.com/BerriAI/litellm/main/model_prices_and_context_window.json"
MODELS_DEV = "https://models.dev/api.json"
LEAST = {"anthropic": 10, "openai": 8, "google": 6}     # fewer models than this: the page was not understood
LONG_OPENAI = 272_000
DAY = 86400
MAX = 40_000_000

Price = list        # [input, cache read, cache write, long-lived cache write, output]
_MONEY = re.compile(r"\$\s?(\d+(?:\.\d+)?)")
_MONTHS = {m: i + 1 for i, m in enumerate("January February March April May June July August September October November December".split())}


def num(x: float) -> float | int:
    x = round(x, 6)
    return int(x) if x == int(x) else x


def sane(p: Any) -> bool:
    return (isinstance(p, list) and len(p) == 5 and all(type(x) in (int, float) and math.isfinite(x) and 0 <= x <= 2000 for x in p)
            and p[0] > 0 and p[4] > 0 and p[1] <= p[0])


def base(model: str) -> str:
    return re.sub(r"-(20\d{6}|preview)$", "", model)


# --- the providers' pages ----------------------------------------------------

def rows(text: str) -> list[list[str]]:
    return [[c.strip() for c in line.strip().strip("|").split("|")] for line in text.splitlines() if line.lstrip().startswith("|")]


def money(cell: str) -> float | None:
    m = _MONEY.search(cell)
    return float(m[1]) if m else None


def _claude_id(cell: str) -> str | None:
    m = re.match(r"Claude ([A-Z][a-z]+) (\d+(?:\.\d+)?)\b", cell)
    return f"claude-{m[1].lower()}-{m[2].replace('.', '-')}" if m else None


def anthropic(text: str) -> dict[str, list[dict]]:
    """Every model's plain price, the dearer one for long prompts, and fast mode."""
    out: dict[str, dict] = {}
    table: list[str] = []
    for r in rows(text):
        if r[0] == "Model":
            table = [c.lower() for c in r]
            continue
        name = _claude_id(r[0])
        if not name:
            continue
        if len(table) == 6 and "base input" in table[1] and "5m" in table[2] and "1h" in table[3] and "hit" in table[4] and "output" in table[5]:
            v = [money(c) for c in r[1:6]]
            if None in v:
                continue
            price = [num(v[0]), num(v[3]), num(v[1]), num(v[2]), num(v[4])]
            over = re.search(r"prompts over ([\d,]+) tokens", r[0])
            if over:
                out.setdefault(name, {})["long"] = {"over": int(over[1].replace(",", "")), "price": price}
            else:
                out.setdefault(name, {}).setdefault("price", price)
        elif table == ["model", "input", "output"] and "price" in out.get(name, {}) and "fast" not in out[name]:
            # Only fast mode has such a table with higher prices; batch has one with lower ones.
            i, o = money(r[1]), money(r[2])
            plain = out[name]["price"]
            if i and o and i > plain[0] and o > plain[4]:
                out[name]["fast"] = [*(num(x * i / plain[0]) for x in plain[:4]), num(o)]
    return {m: [{"from": None, **e}] for m, e in out.items() if "price" in e}


def openai(text: str) -> dict[str, list[dict]]:
    """The first "Standard" and the first "Fast" block: text tokens. Everything below them is audio, images, batches."""
    def block(title: str) -> list[list[str]]:
        part = text.split(f"### {title} pricing data", 1)
        return rows(re.split(r"(?m)^#{1,4} |^(?:Fast|Batch|Ultrafast|Flex)\s*$", part[1])[0]) if len(part) == 2 else []

    def read(table: list[list[str]]) -> dict[str, tuple[Price, Price | None]]:
        found: dict[str, tuple[Price, Price | None]] = {}
        head: list[str] = []
        for r in table:
            if r[0] == "Model":
                head = [c.lower() for c in r]
                continue
            m = re.match(r"(gpt-[\w.\-]+|o\d[\w\-]*)(?:\s|$)", r[0])
            if not m or len(r) != len(head) or m[1] in found:
                continue
            col = dict(zip(head, (money(c) for c in r)))

            def price(kind: str) -> Price | None:
                i, o = col.get(kind + "input"), col.get(kind + "output")
                if not i or not o:
                    return None
                get = lambda name: num(col[name]) if col.get(name) is not None else num(i)
                return [num(i), get(kind + "cached input"), get(kind + "30m write"), get(kind + "12h write"), num(o)]
            plain = price("short context ") or price("")
            if plain:
                found[m[1]] = (plain, price("long context "))
        return found
    fast = read(block("Fast"))
    out: dict[str, list[dict]] = {}
    for model, (plain, long) in read(block("Standard")).items():
        e: dict[str, Any] = {"from": None, "price": plain}
        if long:
            e["long"] = {"over": LONG_OPENAI, "price": long}
        if model in fast and fast[model][0][0] > plain[0]:
            e["fast"] = fast[model][0]
        out[model] = [e]
    return out


def _dated(cell: str) -> list[tuple[str | None, float]] | None:
    """"$0.75 through December 31, 2026. $1.50 starting January 1, 2027." -> [(None, 0.75), ("2027-01-01", 1.5)]"""
    cell = re.sub(r"\$[\d.]+\s*/\s*1,000,000 tokens per hour[^$]*", "", cell)
    day = rf"({'|'.join(_MONTHS)}) (\d{{1,2}}), (20\d\d)"
    found: list[tuple[str | None, float]] = []
    for m in re.finditer(rf"\$(\d+(?:\.\d+)?)([^$]*)", cell):
        start = re.search(r"(?:starting|from|effective)\s+" + day, m[2])
        end = re.search(r"(?:through|until)\s+" + day, m[2])
        if start:
            found.append((date(int(start[3]), _MONTHS[start[1]], int(start[2])).isoformat(), float(m[1])))
        elif not found:
            found.append((None, float(m[1])))
        elif end:
            return None     # two ends: not understood
    return found if found and found[0][0] is None and len({f for f, _ in found}) == len(found) else None


def google(text: str) -> dict[str, list[dict]]:
    """Models that take and write text, standard tier."""
    out: dict[str, list[dict]] = {}
    for section in re.split(r"(?m)^## ", text)[1:]:
        ids = re.findall(r"`(gemini-[\w.\-]+)`", section[:500])
        name = base(ids[0]) if ids else ""
        if not name or name in out or re.search(r"live|tts|transcribe|image|banana|omni|audio|robotics|embedding|decision|translate", name):
            continue
        standard = re.split(r"(?m)^(?:Batch|Flex|Priority)\s*$", section)[0]
        cells = [" ".join(re.sub(r"<(?!=|\s)[^>]*>", " ", c).replace("\\", " ").split()) for c in re.findall(r"<t[dh][^>]*>(.*?)</t[dh]>", standard, re.S)]
        col: dict[str, str] = {}
        for i, c in enumerate(cells):
            for key, start in (("in", "Input price"), ("out", "Output price"), ("read", "Context caching price")):
                if c.startswith(start) and i + 2 < len(cells):
                    col.setdefault(key, cells[i + 2])
        if "in" not in col or "out" not in col:
            continue
        over = re.search(r"prompts\s*(?:<=|&lt;=|≤)\s*(\d+)k", col["in"])
        if over:
            pair = {k: _MONEY.findall(re.sub(r"\$[\d.]+\s*/\s*1,000,000.*", "", v)) for k, v in col.items()}
            if any(len(v) != 2 for v in pair.values()) or "read" not in pair:
                continue
            short, long = ([float(pair[k][n]) for k in ("in", "read", "out")] for n in (0, 1))
            make = lambda p: [num(p[0]), num(p[1]), num(p[0]), num(p[0]), num(p[2])]
            out[name] = [{"from": None, "price": make(short), "long": {"over": int(over[1]) * 1000, "price": make(long)}}]
            continue
        part = {k: _dated(v) for k, v in col.items()}
        if not part["in"] or not part["out"]:
            continue
        read = part.get("read") or part["in"]
        at = lambda steps, day: [v for f, v in steps if f is None or (day is not None and f <= day)][-1]
        days = sorted({f for steps in (part["in"], part["out"], read) for f, _ in steps if f})
        out[name] = [{"from": d, "price": [num(at(part["in"], d)), num(at(read, d)), num(at(part["in"], d)), num(at(part["in"], d)), num(at(part["out"], d))]}
                     for d in [None, *days]]
    return out


READERS: dict[str, Callable[[str], dict[str, list[dict]]]] = {"anthropic": anthropic, "openai": openai, "google": google}


# --- the two collections -----------------------------------------------------

def litellm(doc: dict) -> dict[str, tuple[float, float, float]]:
    out = {}
    for key, v in doc.items():
        if not isinstance(v, dict) or v.get("litellm_provider") not in ("anthropic", "openai", "gemini"):
            continue
        i, r, o = (v.get(k) for k in ("input_cost_per_token", "cache_read_input_token_cost", "output_cost_per_token"))
        if type(i) in (int, float) and type(o) in (int, float):
            out.setdefault(base(key.split("/")[-1]), (num(i * 1e6), num((r if type(r) in (int, float) else i) * 1e6), num(o * 1e6)))
    return out


def models_dev(doc: dict) -> dict[str, tuple[float, float, float]]:
    out = {}
    for provider in PAGES:
        for key, v in ((doc.get(provider) or {}).get("models") or {}).items():
            c = v.get("cost") if isinstance(v, dict) else None
            if isinstance(c, dict) and type(c.get("input")) in (int, float) and type(c.get("output")) in (int, float):
                r = c.get("cache_read")
                out.setdefault(base(key), (num(c["input"]), num(r if type(r) in (int, float) else c["input"]), num(c["output"])))
    return out


# --- the book ----------------------------------------------------------------

def what(e: dict) -> dict:
    return {k: v for k, v in e.items() if k != "from"}


def key3(e: dict) -> tuple:
    return (e["price"][0], e["price"][1], e["price"][4])


def valid(steps: Any) -> bool:
    if not isinstance(steps, list) or not steps or steps[0].get("from") is not None:
        return False
    days = [s.get("from") for s in steps[1:]]
    return (all(isinstance(d, str) and re.fullmatch(r"20\d\d-\d\d-\d\d", d) for d in days) and days == sorted(set(days))
            and all(sane(s.get("price")) and ("long" not in s or sane(s["long"].get("price"))) and ("fast" not in s or sane(s["fast"])) for s in steps))


def at(steps: list[dict], day: str) -> dict:
    return [s for s in steps if s["from"] is None or s["from"] <= day][-1]


def merged(seed: dict, book: dict | None) -> dict:
    """The seed's history, and on top of it what was found after the seed was made."""
    out = {m: [dict(s) for s in steps] for m, steps in seed["models"].items()}
    for m, steps in ((book or {}).get("models") or {}).items():
        if not valid(steps):
            continue
        if m not in out:
            out[m] = steps
            continue
        for s in steps[1:]:
            if s["from"] >= seed["asOf"] and s["from"] > (out[m][-1]["from"] or "") and what(s) != what(out[m][-1]):
                out[m].append(s)
    return out


class Book:
    """``pending``: {model: {"first": time, "steps": what the page says}}, waiting for a second source or a day."""

    def __init__(self, models: dict[str, list[dict]], pending: dict[str, dict]) -> None:
        self.models, self.pending, self.news = models, pending, []

    def see(self, model: str, steps: list[dict], now: float, second: list[tuple], trusted: bool = False) -> None:
        """What a provider says about a model today."""
        if not valid(steps):
            return
        today = datetime.fromtimestamp(now, timezone.utc).strftime("%Y-%m-%d")
        have = self.models.get(model)
        if have and self._fits(have, steps, today):
            self.pending.pop(model, None)
            return
        wait = self.pending.get(model)
        if not wait or wait["steps"] != steps:
            wait = self.pending[model] = {"first": now, "steps": steps}
        if have and key3(at(have, today)) == key3(at(steps, today)):
            second = []         # what differs is nothing the collections could confirm
            if "long" in at(have, today) and "long" not in at(steps, today):
                return          # rather a page laid out anew than a surcharge given up: a person has to look (see run)
        # Which price a collection shows around a change is a matter of its clock: any step of the page may be confirmed.
        if not (trusted or any(key3(s) in second for s in steps) or now - wait["first"] >= DAY):
            return
        first = datetime.fromtimestamp(wait["first"], timezone.utc).strftime("%Y-%m-%d")
        del self.pending[model]
        if not have:
            self.models[model] = [dict(s) for s in steps]
            self.news.append(f"new: {model} {at(steps, today)['price']}")
            return
        # A coming price that the page no longer names is off; past ones stay whatever the page says now.
        new = [s for s in have if s["from"] is None or s["from"] <= today]
        for s in steps:
            start = s["from"] or first
            if s["from"] is None and any(x["from"] and x["from"] <= first for x in steps):
                continue        # it was over before we looked
            if what(at(new, start)) == what(s):
                continue
            new = [x for x in new if x["from"] is None or x["from"] < start] + [{"from": start, **what(s)}]
            self.news.append(f"changed: {model} {s['price']} from {start}")
        self.models[model] = new

    @staticmethod
    def _fits(have: list[dict], steps: list[dict], today: str) -> bool:
        coming = [s for s in have if s["from"] and s["from"] > today]
        return what(at(have, today)) == what(at(steps, today)) and coming == [s for s in steps if s["from"] and s["from"] > today]


def run(seed: dict, book: dict | None, state: dict, fetch: Callable[[str], bytes], now: float) -> tuple[dict, dict, list[str], list[str]]:
    """One check: (book, state, what is new, what is wrong)."""
    wrong: list[str] = []
    seconds: list[dict[str, tuple]] = []
    for url, reader in ((LITELLM, litellm), (MODELS_DEV, models_dev)):
        try:
            seconds.append(reader(json.loads(fetch(url))))
        except Exception as e:      # noqa: BLE001 - whatever a foreign server sends must not stop the others
            print(f"{url}: {type(e).__name__}: {e}")
    b = Book(merged(seed, book), state.get("pending") or {})
    ok = dict(state.get("ok") or {})
    for provider, url in PAGES.items():
        try:
            found = READERS[provider](fetch(url).decode("utf-8", "replace"))
            if len(found) < LEAST[provider]:
                raise ValueError(f"only {len(found)} models understood")
            for model, steps in found.items():
                b.see(model, steps, now, [s[model] for s in seconds if model in s])
            ok[provider] = now
        except Exception as e:      # noqa: BLE001
            print(f"{provider}: page not read: {type(e).__name__}: {e}")
            if len(seconds) == 2:
                _fallback(b, provider, seconds, now)
        if now - ok.setdefault(provider, now) > 2 * DAY:
            wrong.append(f"{provider}: the price page has not been readable since {_iso(ok[provider])}: {url}")
    wrong += [f"{m}: unconfirmed since {_iso(p['first'])}: {p['steps']}" for m, p in b.pending.items() if now - p["first"] > 2 * DAY]
    return ({"format": "leitstand-prices", "version": 1, "asOf": seed["asOf"], "checked": {p: _iso(t) for p, t in ok.items()},
             "models": dict(sorted(b.models.items()))}, {**state, "ok": ok, "pending": b.pending}, b.news, wrong)


def _fallback(b: Book, provider: str, seconds: list[dict], now: float) -> None:
    """The page cannot be read: a known model's price changes if both collections say the same new one."""
    start = {"anthropic": "claude-", "openai": ("gpt-", "o"), "google": "gemini-"}[provider]
    today = _iso(now)[:10]
    for model in [m for m in b.models if m.startswith(start)]:
        a, c = (s.get(model) for s in seconds)
        now_ = at(b.models[model], today)
        if a is None or a != c or a == key3(now_) or any(a == key3(s) for s in b.models[model]):
            continue        # an old or a coming price of ours: one of the clocks is off, not the price
        f = a[0] / now_["price"][0]
        scale = lambda p: [a[0], a[1], num(p[2] * f), num(p[3] * f), a[2]]
        e: dict[str, Any] = {"from": None, "price": scale(now_["price"])}
        for k in ("long", "fast"):      # in the same proportion as before, until the page can be read again
            if k in now_:
                p = now_[k]["price"] if k == "long" else now_[k]
                q = [num(x * y / z) if z else x for x, y, z in zip(p, e["price"], now_["price"])]
                e[k] = {"over": now_[k]["over"], "price": q} if k == "long" else q
        b.see(model, [e], now, [], trusted=True)


def _iso(t: float) -> str:
    return datetime.fromtimestamp(t, timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def get(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "price-book/1", "Accept": "text/markdown, application/json, text/plain"})
    with urllib.request.urlopen(req, timeout=60) as r:
        data = r.read(MAX + 1)
    if len(data) > MAX:
        raise ValueError("too large")
    return data


def write(path: Path, doc: dict, mode: int) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=path.parent, prefix=".prices-")
    with os.fdopen(fd, "w") as f:
        f.write(dump(doc))
    os.chmod(tmp, mode)
    os.replace(tmp, path)


def dump(doc: dict) -> str:
    """One entry per line, so that a change is a readable line in a diff."""
    if "models" not in doc:
        return json.dumps(doc, indent=1) + "\n"
    head = json.dumps({k: v for k, v in doc.items() if k != "models"}, indent=1)[:-2]
    lines = [f'  {json.dumps(m)}: [\n' + ",\n".join("   " + json.dumps(s) for s in steps) + "\n  ]" for m, steps in doc["models"].items()]
    return head + ',\n "models": {\n' + ",\n".join(lines) + "\n }\n}\n"


def load(path: Path) -> dict | None:
    try:
        doc = json.loads(path.read_text())
        return doc if isinstance(doc, dict) else None
    except FileNotFoundError:
        return None


def main() -> int:
    web = Path(os.environ.get("PRICES_OUT", "/var/www/leitstand.celox.io/prices.json"))
    keep = Path(os.environ.get("PRICES_STATE", "/var/lib/leitstand-prices"))
    seed = load(Path(os.environ.get("PRICES_SEED", "/usr/local/share/leitstand/prices-seed.json")))
    if not seed or not all(valid(s) for s in seed["models"].values()):
        print("the seed is missing or broken", file=sys.stderr)
        return 1
    state = load(keep / "state.json") or {}
    now = time.time()
    # The copy next to the state is ours; the one in the webroot could have been deleted by a deploy.
    book, state, news, wrong = run(seed, load(keep / "prices.json"), state, get, now)
    write(keep / "prices.json", book, 0o644)
    write(web, book, 0o644)
    for line in news:
        print(line)
    print(f"{len(book['models'])} models, {len(news)} changes, {len(state['pending'])} waiting")
    fail = bool(wrong) and now - state.get("told", 0) >= DAY
    if fail:
        state["told"] = now
    write(keep / "state.json", state, 0o600)
    for line in wrong:
        print(line, file=sys.stderr)
    return int(fail)


if __name__ == "__main__":
    sys.exit(main())
