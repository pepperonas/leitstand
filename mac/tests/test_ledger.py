"""What the agents used (ledger.py), from small invented logs."""
import asyncio
import json
import sqlite3
import stat
import sys

import pytest

from leitstand_iterm import __main__, ledger, protocol
from leitstand_iterm.ledger import Ledger, Store, line_changes, patch_changes, project_name, scan
from test_server import Harness, run, two_tabs

DAY = "2026-12-30T12:00:00.000Z"


def claude(mid, out, *, inp=3, read=100, five=0, hour=50, day=DAY, model="claude-opus-5-6", cwd="/h/work/shop", speed="standard"):
    return {"type": "assistant", "cwd": cwd, "timestamp": day, "uuid": f"u-{mid}-{out}", "message": {"id": mid, "model": model, "content": [
        {"type": "text", "text": "SECRET ANSWER"}], "usage": {"input_tokens": inp, "cache_read_input_tokens": read, "output_tokens": out, "speed": speed,
        "cache_creation_input_tokens": five + hour, "cache_creation": {"ephemeral_5m_input_tokens": five, "ephemeral_1h_input_tokens": hour}}}}


def edit(uid, *hunks, day=DAY, **more):
    return {"type": "user", "cwd": "/h/work/shop", "timestamp": day, "uuid": uid,
            "toolUseResult": {"filePath": "/h/SECRET.py", "structuredPatch": [{"lines": list(x)} for x in hunks], **more}}


def codex(rid, out, *, inp=1000, read=700, wrote=100, model="gpt-6.3-astra"):
    return {"type": "token_usage_record", "timestamp": DAY, "payload": {"response_id": rid, "model": model, "usage": {
        "input_tokens": inp, "cached_input_tokens": read, "cache_write_input_tokens": wrote, "output_tokens": out, "total_tokens": inp + out}}}


class Home:
    def __init__(self, path):
        self.path, self.db = path, path / "state" / "ledger.db"

    def log(self, name, *docs, tool="claude", mode="a"):
        p = self.path / (".claude/projects/p" if tool == "claude" else ".codex/sessions/2026/12/30") / name
        p.parent.mkdir(parents=True, exist_ok=True)
        with p.open(mode) as f:
            f.write("".join(d if isinstance(d, str) else json.dumps(d) + "\n" for d in docs))
        return p

    def scan(self, **kw):
        assert scan(str(self.path), self.db, **kw)
        return self.rows()

    def rows(self):
        s = Store(self.db)
        try:
            return {(r[0], r[1], r[2], r[3]): dict(zip(ledger.NUMBERS, r[4:-1])) for r in s.rows(0, 999)}
        finally:
            s.close()


@pytest.fixture
def home(tmp_path, monkeypatch):
    monkeypatch.setenv("TZ", "UTC")
    import time
    time.tzset()
    return Home(tmp_path)


KEY = ("2026-12-30", "claude", "claude-opus-5-6", "shop")


def test_an_answer_counts_once_with_its_last_numbers(home):
    home.log("a.jsonl", claude("m1", 1), claude("m1", 40), claude("m1", 90), claude("m2", 5, five=7))
    n = home.scan()[KEY]
    assert n == {"input": 6, "cache_read": 200, "cache_5m": 7, "cache_1h": 100, "output": 95, "requests": 2, "added": 0, "changed": 0, "removed": 0}
    # the numbers grow after the first scan, and a resumed session repeats everything in a new file
    home.log("a.jsonl", claude("m1", 120))
    home.log("b.jsonl", claude("m1", 120), claude("m2", 5, five=7), claude("m1", 2))
    n = home.scan()[KEY]
    assert (n["requests"], n["output"], n["cache_5m"]) == (2, 125, 7)
    assert home.scan()[KEY] == n


def test_a_line_that_is_still_being_written_waits(home):
    whole = json.dumps(claude("m1", 9))
    home.log("a.jsonl", claude("m0", 1), whole[:50])
    assert home.scan()[KEY]["requests"] == 1
    home.log("a.jsonl", whole[50:] + "\n")
    assert home.scan()[KEY]["requests"] == 2


def test_a_log_written_anew_counts_nothing_twice(home):
    home.log("a.jsonl", claude("m1", 9), claude("m2", 9))
    home.scan()
    home.log("a.jsonl", claude("m2", 9), mode="w")
    assert home.scan()[KEY]["requests"] == 2


def test_a_scan_that_is_cut_off_goes_on(home, monkeypatch):
    home.log("a.jsonl", *(claude(f"m{i}", 1) for i in range(40)))
    real, calls = Store.add, []

    def add(self, *a):
        calls.append(1)
        if len(calls) == 3:
            raise KeyboardInterrupt
        return real(self, *a)
    monkeypatch.setattr(Store, "add", add)
    with pytest.raises(KeyboardInterrupt):
        scan(str(home.path), home.db, chunk=2000)
    assert 0 < home.rows()[KEY]["requests"] < 40
    monkeypatch.setattr(Store, "add", real)
    assert home.scan(chunk=2000)[KEY]["requests"] == 40


def test_lines_of_claude(home):
    home.log("a.jsonl", claude("m1", 1),
             edit("e1", [" a", "-b", "-c", "+B", " d", "+new", "-gone"], ["+x"]),
             edit("e2", type="create", content="one\ntwo\n"), edit("e3"))
    home.log("b.jsonl", claude("m1", 1), edit("e1", ["+x"]))     # a copy, cut short
    n = home.scan()[KEY]
    assert (n["added"], n["changed"], n["removed"]) == (3, 2, 1)
    assert n["requests"] == 1


def test_line_changes():
    assert line_changes(["-a", "+b"]) == (0, 1, 0)
    assert line_changes(["-a", " x", "+b"]) == (1, 0, 1)
    assert line_changes(["-a", "\\ No newline at end of file", "+b"]) == (0, 1, 0)
    assert line_changes([]) == (0, 0, 0)


def test_codex(home):
    patch = "*** Begin Patch\n*** Update File: a.py\n@@\n-old\n+new\n+more\n*** Add File: b.py\n+1\n+2\n*** End Patch"
    call = lambda cid, text, kind="custom_tool_call": {"type": "response_item", "timestamp": DAY, "payload": {  # noqa: E731
        "type": kind, "call_id": cid, "name": "exec", "input": text}}
    home.log("r.jsonl", {"type": "session_meta", "timestamp": DAY, "payload": {"cwd": "/h/work/app"}},
             {"type": "turn_context", "timestamp": DAY, "payload": {"cwd": "/h/else", "model": "gpt-6.3-astra"}},
             codex("r1", 50), codex("r1", 50), call("c1", patch), call("c1", patch),
             call("c2", "text(await tools.apply_patch(" + json.dumps(patch) + "))"),
             {"type": "compacted", "timestamp": DAY, "payload": {"message": patch}}, tool="codex")
    assert home.scan() == {("2026-12-30", "codex", "gpt-6.3-astra", "app"): {
        "input": 200, "cache_read": 700, "cache_5m": 100, "cache_1h": 0, "output": 50, "requests": 1, "added": 6, "changed": 2, "removed": 0}}


def test_long_prompts_are_kept_apart(home):
    home.log("r.jsonl", codex("r1", 1, inp=272_000), codex("r2", 1, inp=272_001), tool="codex")
    home.log("a.jsonl", claude("m1", 1, model="claude-haiku-5-5", read=99_940), claude("m2", 1, model="claude-haiku-5-5", read=99_950),
             claude("m3", 1, read=900_000))
    assert {k[2]: v["requests"] for k, v in home.scan().items()} == {"gpt-6.3-astra": 1, "gpt-6.3-astra@long": 1, "claude-haiku-5-5": 1,
                                                                   "claude-haiku-5-5@long": 1, "claude-opus-5-6": 1}


def test_an_escaped_patch_keeps_its_backslashes():
    assert patch_changes('"*** Begin Patch\\n-a\\\\nb\\n+c\\n*** End Patch"') == (0, 1, 0)
    assert patch_changes("nothing") == (0, 0, 0)


def pb(*fields):
    def var(n):
        out = b""
        while True:
            out += bytes([n & 127 | (128 if n > 127 else 0)])
            n >>= 7
            if not n:
                return out
    return b"".join(var(f << 3) + var(v) if isinstance(v, int) else var(f << 3 | 2) + var(len(v)) + v for f, v in fields)


def test_antigravity(home):
    folder = home.path / ".gemini/antigravity-cli"
    (folder / "conversations").mkdir(parents=True)
    db = sqlite3.connect(folder / "conversation_summaries.db")
    db.execute("create table conversation_summaries(conversation_id text, workspace_uris text)")
    db.execute("insert into conversation_summaries values('c1', ?)", (json.dumps(["file:///h/work/my%20site"]),))
    db.commit(); db.close()
    db = sqlite3.connect(folder / "conversations/c1.db")
    db.execute("create table steps(idx integer, metadata blob)")
    db.execute("create table gen_metadata(idx integer primary key, data blob)")
    db.execute("insert into steps values(7, ?)", (pb((1, pb((1, 1798632000)))),))      # 2026-12-30 12:00 UTC
    row = lambda out: pb((1, pb((4, pb((1, 1532), (2, 20), (3, out), (5, 900))))), (2, b"/tmp/claude-501/x"), (3, b"gemini-4-neon-high"),  # noqa: E731
                         (4, b"last_step_index\x12\x017"))
    db.execute("insert into gen_metadata values(0, ?)", (row(5),)); db.commit()
    key = ("2026-12-30", "agy", "gemini-4-neon", "my site")
    assert home.scan()[key] == {"input": 20, "cache_read": 900, "cache_5m": 0, "cache_1h": 0, "output": 5, "requests": 1,
                                "added": 0, "changed": 0, "removed": 0}
    db.execute("update gen_metadata set data=?", (row(8),))      # was still being written
    db.execute("insert into gen_metadata values(1, ?)", (row(1),)); db.commit(); db.close()
    n = home.scan()[key]
    assert (n["requests"], n["output"]) == (2, 9)


def test_damaged_records_are_passed_over(home):
    bad = claude("m1", 1)
    bad["message"]["usage"] = {"input_tokens": "many", "output_tokens": -4, "cache_read_input_tokens": 10 ** 30, "cache_creation": 3}
    odd = claude("m3", 1); odd["timestamp"] = "yesterday"
    home.log("a.jsonl", bad, odd, claude("m4", 1, model="<synthetic>"), "{\"usage\": \"assistant\n", '["usage":"assistant"]\n',
             {"type": "user", "timestamp": DAY, "uuid": "x", "toolUseResult": {"structuredPatch": [{"lines": [1, None]}, 7]}}, claude("m5", 4))
    (home.path / ".gemini/antigravity-cli/conversations").mkdir(parents=True)
    (home.path / ".gemini/antigravity-cli/conversations/x.db").write_bytes(b"no database")
    assert home.scan()[KEY]["output"] == 4


def test_only_numbers_models_and_folder_names_are_kept(home):
    home.log("a.jsonl", claude("m1", 1), edit("e1", ["+SECRET CODE"]), claude("m2", 1, speed="fast"))
    assert {k[2] for k in home.scan()} == {"claude-opus-5-6", "claude-opus-5-6@fast"}
    assert stat.S_IMODE(home.db.stat().st_mode) == 0o600
    raw = b"".join(p.read_bytes() for p in home.db.parent.iterdir())
    assert b"SECRET" not in raw and b"/h/work" not in raw


def test_project_names():
    for folder, name in (("/h/me/shop", "shop"), ("/h/me/shop/", "shop"), ("/h/me", "~"), ("/h/me/shop/.claude/worktrees/fix-1/app", "shop"),
                         ("/h/me/shop/.worktrees/x", "shop"), ("/private/tmp/claude-501/x", "tmp"), ("/", "/"), ("", "?"), (None, "?"), ("/h/a\x1bb", "ab")):
        assert project_name(folder, "/h/me") == name, folder


def test_pages_give_every_change_once(home, monkeypatch):
    monkeypatch.setattr(ledger, "PAGE", 2)

    async def t():
        now, starts = [1000.0], []

        go = asyncio.Event()

        async def start():
            starts.append(now[0])
            await go.wait()
            scan(str(home.path), home.db, clock=lambda: now[0])
        home.log("a.jsonl", *(claude(f"m{i}", 1, model=f"claude-opus-{i}") for i in range(5)))
        led = Ledger(home.db, clock=lambda: now[0], start=start)
        first = await led.page(0)
        assert first["rows"] == [] and first["scanning"] is True and first["machine"] == "" and len(first["store"]) == 32
        go.set()
        await led._running
        got, since = [], 0
        while True:
            p = await led.page(since)
            got += p["rows"]
            since = p["rows"][-1][-1] if p["rows"] else since
            if not p["more"]:
                break
        assert sorted(r[2] for r in got) == [f"claude-opus-{i}" for i in range(5)] and p["scanning"] is False
        assert starts == [1000.0]
        home.log("a.jsonl", claude("m2", 9, model="claude-opus-2"))
        now[0] += 601
        await led.page(since)
        await led._running
        p = await led.page(since)
        assert [(r[2], r[8]) for r in p["rows"]] == [("claude-opus-2", 9)] and p["store"] == first["store"] and len(p["machine"]) == 32
        assert len(starts) == 2
    run(t())


def test_a_computer_keeps_its_number(home, monkeypatch):
    ids = []
    for _ in range(2):
        home.scan()
        s = Store(home.db)
        ids.append((s.meta("machine"), s.meta("store"))); s.close()
        for p in list(home.db.parent.iterdir()):
            p.unlink()
    if sys.platform == "darwin":
        assert ids[0][0] == ids[1][0]
    assert ids[0][1] != ids[1][1]
    monkeypatch.setattr(ledger.subprocess, "run", lambda *a, **k: (_ for _ in ()).throw(OSError()))
    monkeypatch.setattr(ledger.sys, "platform", "darwin")
    assert ledger.machine_id("/h") != ledger.machine_id("/h")


def test_two_scans_never_run_at_once(home):
    import fcntl
    home.log("a.jsonl", claude("m1", 1))
    Store(home.db).close()
    with open(home.db.with_name("ledger.lock"), "w") as f:
        fcntl.flock(f, fcntl.LOCK_EX)
        assert scan(str(home.path), home.db) is False
    assert home.rows() == {}


def test_a_failed_scan_is_tried_again_later(home):
    async def t():
        now, n = [5.0], []

        async def start():
            n.append(1)
            raise OSError("no")
        led = Ledger(home.db, clock=lambda: now[0], start=start)
        for _ in range(3):
            await led.page(0)
            await asyncio.sleep(0)
        assert len(n) == 1
        now[0] += 700
        assert (await led.page(0))["scanning"] is True
    run(t())


def test_the_request():
    for bad in ({"op": "ledger"}, {"op": "ledger", "req": "r", "since": -1}, {"op": "ledger", "req": "r", "since": True}, {"op": "ledger", "req": "r", "since": "1"}):
        with pytest.raises(protocol.ProtocolError):
            protocol.parse_request(json.dumps(bad))

    async def t():
        class Fake:
            async def page(self, since):
                return {"machine": "m", "rows": [[since]], "more": False, "progress": 3, "scanning": False}
        h = Harness(two_tabs(), ledger=Fake())
        h.req(op="ledger", req="a", since=4)
        await h.until(lambda: h.ops("ledger"))
        assert h.ops("ledger")[0] == {"op": "ledger", "req": "a", "machine": "m", "rows": [[4]], "more": False, "progress": 3, "scanning": False}
        await h.eof()
    run(t())


def test_the_scan_is_a_process_of_its_own(tmp_path, monkeypatch):
    async def t():
        led = Ledger()
        assert led.scan_if_due() is True and led.scan_if_due() is True
        await asyncio.wait_for(led._running, 60)
        assert led.path.exists() and led._scanned() > 1e9 and led.scan_if_due() is False
        assert led.scan_if_due(0) is True
        led.stop()
    # A folder with a module of the same name, as an agent could leave one, is not asked.
    (tmp_path / "leitstand_iterm").mkdir()
    (tmp_path / "leitstand_iterm" / "__init__.py").write_text("raise SystemExit(3)")
    monkeypatch.chdir(tmp_path)
    assert ledger.SCAN[:3] == ("-I", "-m", "leitstand_iterm")
    # -I drops PYTHONPATH: run it from this source tree.
    src = str(__import__("pathlib").Path(__file__).parents[1])
    monkeypatch.setattr(ledger, "SCAN", ("-I", "-c", f"import sys; sys.path.insert(0, {src!r}); from leitstand_iterm.__main__ import main; main(['ledger-scan'])"))
    run(t())
    nice = []
    monkeypatch.setattr(__main__.os, "nice", nice.append)
    assert __main__.main(["ledger-scan"]) == 0 and nice == [19]


def test_a_process_that_cannot_go_lower_still_counts(monkeypatch):
    def refuse(_):
        raise PermissionError(1, "Operation not permitted")
    scans = []
    monkeypatch.setattr(__main__.os, "nice", refuse)
    monkeypatch.setattr(ledger, "scan", scans.append)
    assert __main__.main(["ledger-scan"]) == 0 and len(scans) == 1
