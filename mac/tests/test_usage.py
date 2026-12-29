"""Usage limits of the AI tools (`usage`): readers, history, collector, protocol."""
import asyncio
import json
import os
import urllib.error

import pytest

from leitstand_iterm import usage
from leitstand_iterm.protocol import ProtocolError, parse_request
from leitstand_iterm.usage import History, Provider, UsageCollector

NOW = 1797400000.0


def parse(obj):
    return parse_request(json.dumps(obj))


def run(coro):
    return asyncio.run(coro)


# --- Codex ------------------------------------------------------------------------

def _rollout(path, lines):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines) + "\n")


def _rl_line(ts, p5, pw, r5=NOW + 3600, rw=NOW + 86400):
    return json.dumps({"timestamp": ts, "type": "event_msg", "payload": {"type": "token_count", "rate_limits": {
        "primary": {"used_percent": p5, "window_minutes": 300, "resets_at": r5},
        "secondary": {"used_percent": pw, "window_minutes": 10080, "resets_at": rw},
        "plan_type": "plus"}}})


def test_codex_takes_the_newest_entry_of_the_newest_logs(tmp_path):
    day = tmp_path / ".codex/sessions/2026/12/16"
    _rollout(day / "rollout-a.jsonl", [_rl_line("2026-12-16T10:00:00Z", 10, 50), "{broken", _rl_line("2026-12-16T11:00:00Z", 30, 98)])
    _rollout(day / "rollout-b.jsonl", [_rl_line("2026-12-16T09:00:00Z", 99, 99), '{"type":"other"}'])
    os.utime(day / "rollout-b.jsonl", (NOW, NOW))  # newer file, older entry
    p = usage.codex_usage(str(tmp_path), NOW)
    assert p.state == "ok" and p.plan == "plus"
    assert [(b.window, round(b.used, 2)) for b in p.buckets] == [("5h", 0.3), ("week", 0.98)]
    assert p.measured_at == usage._iso("2026-12-16T11:00:00Z")


def _limit_line(ts, limit_id, p5=None, pw=None):
    win = lambda used, minutes: None if used is None else {"used_percent": used, "window_minutes": minutes, "resets_at": NOW + 3600}
    return json.dumps({"timestamp": ts, "type": "event_msg", "payload": {"type": "token_count", "rate_limits": {
        "limit_id": limit_id, "primary": win(p5, 300), "secondary": win(pw, 10080), "plan_type": "plus"}}})


def test_codex_ignores_other_limits_written_after_its_own(tmp_path):
    # Codex writes an empty "premium" and a "gpt-reserve" entry after the real one; the newest
    # line is not the Codex limit (this showed "Inactive" with 5 h at 100 %).
    _rollout(tmp_path / ".codex/sessions/2026/12/18/rollout-a.jsonl", [
        _limit_line("2026-12-18T14:00:00Z", "codex", 100, 66),
        _limit_line("2026-12-18T14:00:01Z", "premium"),
        _limit_line("2026-12-18T14:00:02Z", "base_model_inference", 100),
    ])
    p = usage.codex_usage(str(tmp_path), NOW)
    assert [(b.window, round(b.used, 2)) for b in p.buckets] == [("5h", 1.0), ("week", 0.66)]


def _error_line(ts, info, message):
    return json.dumps({"timestamp": ts, "type": "event_msg", "payload": {"type": "task_complete",
        "error": {"message": message, "codex_error_info": info}}})


def test_codex_passes_on_its_last_error_after_the_reading(tmp_path):
    msg = "You've hit your usage limit. Upgrade to Pro or try again at 6:32 PM."
    _rollout(tmp_path / ".codex/sessions/2026/12/18/rollout-a.jsonl", [
        _limit_line("2026-12-18T14:00:00Z", "codex", 100, 66),
        _error_line("2026-12-18T14:18:00Z", "usage_limit_exceeded", msg),
    ])
    assert usage.codex_usage(str(tmp_path), NOW).message == msg


def test_codex_forgets_an_error_older_than_the_reading(tmp_path):
    _rollout(tmp_path / ".codex/sessions/2026/12/18/rollout-a.jsonl", [
        _error_line("2026-12-18T13:00:00Z", "usage_limit_exceeded", "old"),
        _limit_line("2026-12-18T14:00:00Z", "codex", 10, 20),
    ])
    assert usage.codex_usage(str(tmp_path), NOW).message is None


def test_codex_window_that_ended_counts_as_reset(tmp_path):
    _rollout(tmp_path / ".codex/sessions/2026/12/16/rollout-a.jsonl", [_rl_line("2026-12-16T11:00:00Z", 70, 40, r5=NOW - 10)])
    five = usage.codex_usage(str(tmp_path), NOW).buckets[0]
    assert (five.used, five.note) == (0.0, "reset")


def test_codex_not_set_up_or_without_numbers(tmp_path):
    assert usage.codex_usage(str(tmp_path), NOW) is None
    _rollout(tmp_path / ".codex/sessions/2026/12/16/rollout-a.jsonl", ['{"type":"x"}'])
    assert usage.codex_usage(str(tmp_path), NOW).state == "unavailable"


# --- Antigravity ------------------------------------------------------------------

AGY = {"status": "SUCCESS", "command": {"name": "usage", "data": {
    "description": "Within each group, models share a weekly limit and a 5-hour limit.",
    "groups": [
        {"name": "Gemini Models", "buckets": [
            {"id": "gemini-weekly", "window": "weekly", "remaining_fraction": 0, "reset_time": "2026-12-20T01:59:06Z",
             "description": "You have hit your weekly limit"},
            {"id": "gemini-5h", "window": "5h", "disabled": True, "remaining_fraction": 0.9566}]},
        {"name": "Claude and GPT models", "buckets": [
            {"id": "3p-weekly", "window": "weekly", "remaining_fraction": 1},
            {"id": "3p-5h", "window": "5h", "remaining_fraction": 0.75}]}]}}}


def test_agy_buckets_are_used_fractions_per_group():
    p = usage.agy_from_json(AGY, NOW)
    assert p.state == "ok" and p.message.startswith("Within each group")
    got = {b.id: (b.window, round(b.used, 4), b.scope, b.disabled) for b in p.buckets}
    assert got["gemini-weekly"] == ("week", 1.0, "Gemini Models", False)
    assert got["gemini-5h"] == ("5h", 0.0434, "Gemini Models", True)
    assert got["3p-5h"] == ("5h", 0.25, "Claude and GPT models", False)
    assert p.buckets[0].resets_at == usage._iso("2026-12-20T01:59:06Z")


def test_agy_answer_that_is_not_json_or_has_no_buckets(monkeypatch):
    monkeypatch.setattr(usage, "agy_binary", lambda: "/x/agy")

    class R:
        stdout = "not json"
    assert usage.agy_usage(NOW, run=lambda *a, **k: R()).state == "unavailable"
    assert usage.agy_from_json({"command": {"data": {"groups": []}}}, NOW).state == "unavailable"
    monkeypatch.setattr(usage, "agy_binary", lambda: None)
    assert usage.agy_usage(NOW) is None


# --- Claude -----------------------------------------------------------------------

CLAUDE = {"five_hour": None, "seven_day": {"utilization": 81.0, "resets_at": "2026-12-19T23:00:00+00:00"},
          "extra_usage": {"is_enabled": True, "utilization": 12.5},
          "limits": [
              {"kind": "session", "group": "session", "percent": 40, "percent_precise": 39.6,
               "resets_at": "2026-12-17T15:00:00+00:00", "scope": None, "is_active": True},
              {"kind": "weekly_all", "group": "weekly", "percent": 81, "percent_precise": 80.3,
               "resets_at": "2026-12-19T23:00:00+00:00", "scope": None, "is_active": True},
              {"kind": "weekly_scoped", "group": "weekly", "percent": 50, "percent_precise": 49.9,
               "resets_at": "2026-12-19T23:00:00+00:00", "scope": {"model": {"display_name": "Fable"}},
               "is_active": False, "scope_key": "fable"}]}


def test_claude_limits_list_is_read():
    p = usage.claude_from_json(CLAUDE, NOW)
    got = [(b.id, b.window, round(b.used, 3), b.scope, b.disabled) for b in p.buckets]
    assert got == [("session", "5h", 0.396, None, False), ("weekly_all", "week", 0.803, None, False),
                   ("weekly_scoped-fable", "week", 0.499, "Fable", True), ("extra", "month", 0.125, "extra", False)]


def test_claude_older_answer_by_field_names():
    p = usage.claude_from_json({"five_hour": {"utilization": 20, "resets_at": None},
                                "seven_day_opus": {"utilization": 90}}, NOW)
    assert [(b.window, b.scope, b.used) for b in p.buckets] == [("5h", None, 0.2), ("week", "Opus", 0.9)]


def _home(tmp_path):
    (tmp_path / ".claude").mkdir()
    return str(tmp_path)


TOKEN = "sk-ant-oat01-SECRET-do-not-leak"


def _cred(token=TOKEN):
    return json.dumps({"claudeAiOauth": {"accessToken": token, "subscriptionType": "max"}})


def test_claude_reads_the_token_and_never_hands_it_on(tmp_path, monkeypatch, capsys):
    monkeypatch.setattr(usage.sys, "platform", "darwin")
    seen = []
    p = usage.claude_usage(_home(tmp_path), NOW, read_keychain=_cred, fetch=lambda t: seen.append(t) or CLAUDE)
    assert seen == [TOKEN] and p.state == "ok" and p.plan == "max"
    c = UsageCollector(str(tmp_path), history=History(None), readers={"claude": lambda h, n: p}, clock=lambda: NOW)
    out = json.dumps(run(c.snapshot()))
    assert TOKEN not in out and "SECRET" not in out
    assert "SECRET" not in capsys.readouterr().out + capsys.readouterr().err


@pytest.mark.parametrize("err, state", [(401, "login_needed"), (403, "login_needed"), (500, "unavailable")])
def test_claude_http_errors(tmp_path, monkeypatch, err, state):
    monkeypatch.setattr(usage.sys, "platform", "darwin")

    def fail(t):
        raise urllib.error.HTTPError(usage.CLAUDE_URL, err, "x", {}, None)
    assert usage.claude_usage(_home(tmp_path), NOW, read_keychain=_cred, fetch=fail).state == state


def test_claude_without_login_or_network(tmp_path, monkeypatch):
    monkeypatch.setattr(usage.sys, "platform", "darwin")
    home = _home(tmp_path)
    assert usage.claude_usage(home, NOW, read_keychain=lambda: None).state == "login_needed"

    def timeout(t):
        raise TimeoutError()
    assert usage.claude_usage(home, NOW, read_keychain=_cred, fetch=timeout).state == "unavailable"
    assert usage.claude_usage(str(tmp_path / "nohome"), NOW) is None


def test_claude_on_linux_reads_the_credentials_file(tmp_path, monkeypatch):
    monkeypatch.setattr(usage.sys, "platform", "linux")
    home = _home(tmp_path)
    (tmp_path / ".claude/.credentials.json").write_text(_cred("linux-token"))
    seen = []
    usage.claude_usage(home, NOW, read_keychain=lambda: pytest.fail("no keychain on Linux"),
                       fetch=lambda t: seen.append(t) or CLAUDE)
    assert seen == ["linux-token"]


# --- history and collector ----------------------------------------------------------

def test_history_keeps_24_hours_and_survives_a_restart(tmp_path):
    path = tmp_path / "h.json"
    h = History(path)
    h.add("codex/primary", NOW - 90000, 0.1)
    h.add("codex/primary", NOW - 60, 0.2)
    h.add("codex/primary", NOW - 60, 0.25)  # same moment: replaced
    h.prune(NOW)
    h.save()
    again = History(path)
    assert again.get("codex/primary") == [[NOW - 60, 0.25]]
    assert oct(path.stat().st_mode & 0o777) == "0o600"
    path.write_text("garbage")
    assert History(path).points == {}


def test_collector_reuses_fresh_readings_and_keeps_the_others_when_one_fails(tmp_path):
    t = [NOW]
    calls = {"codex": 0, "claude": 0}

    def codex(h, now):
        calls["codex"] += 1
        return Provider("codex", "ok", now, [usage.Bucket("primary", "5h", 0.3)])

    def claude(h, now):
        calls["claude"] += 1
        raise RuntimeError("boom")
    c = UsageCollector(str(tmp_path), history=History(None), readers={"codex": codex, "claude": claude},
                       clock=lambda: t[0])
    first = run(c.snapshot())
    assert {p["tool"]: p["state"] for p in first} == {"codex": "ok", "claude": "unavailable"}
    assert first[0]["buckets"][0]["history"] == [[NOW, 0.3]]
    t[0] += 10
    run(c.snapshot())
    assert calls == {"codex": 1, "claude": 1}  # both still fresh
    t[0] += 301
    run(c.snapshot())
    assert calls == {"codex": 2, "claude": 2}


def test_a_tool_that_is_not_installed_is_left_out(tmp_path):
    c = UsageCollector(str(tmp_path), history=History(None), readers={"agy": lambda h, n: None}, clock=lambda: NOW)
    assert run(c.snapshot()) == []


# --- protocol / server --------------------------------------------------------------

def test_usage_parse():
    assert parse({"op": "usage", "req": "u1"}) == {"op": "usage", "req": "u1"}
    with pytest.raises(ProtocolError):
        parse({"op": "usage"})


def test_server_answers_usage():
    from test_server import Harness, two_tabs  # noqa: PLC0415

    class Fake:
        async def snapshot(self):
            return [{"tool": "codex", "state": "ok", "buckets": []}]

    async def t():
        h = Harness(two_tabs(), usage=Fake())
        h.req(op="usage", req="u1")
        await h.until(lambda: h.ops("usage"))
        assert h.ops("usage")[0] == {"op": "usage", "req": "u1", "providers": [{"tool": "codex", "state": "ok", "buckets": []}]}
        await h.eof()
    run(t())


def test_claude_throttling_preserves_timestamp_and_backs_off(tmp_path):
    history = History(None)
    history.add("claude/session", NOW - 100, 0.4)
    history.add("claude/weekly_all", NOW - 100, 0.2)
    t = [NOW]
    limited = Provider("claude", "unavailable", message="http_429")
    fresh = Provider("claude", "ok", NOW + 600, [usage.Bucket("session", "5h", 0.5, resets_at=NOW + 950)])
    answers = iter([limited, fresh, limited])
    c = UsageCollector(str(tmp_path), history=history, clock=lambda: t[0],
                       readers={"claude": lambda h, n: next(answers)})
    cached, = run(c.snapshot())
    assert cached["measured_at"] == NOW - 100
    assert [b["used"] for b in cached["buckets"]] == [0.4, 0.2]
    assert cached["message"] == "HTTP 429 · Cache"
    t[0] += 301
    assert run(c.snapshot()) == [cached]
    t[0] = NOW + 600
    assert run(c.snapshot())[0]["message"] is None
    t[0] += 300
    assert run(c.snapshot())[0]["measured_at"] == NOW + 600
    t[0] += 60
    shown = run(c.snapshot())[0]
    assert shown["state"] == "ok" and shown["message"] == "HTTP 429 · Cache"
    assert [(b["used"], b["note"]) for b in shown["buckets"]] == [(0.0, "reset")]
    assert len(history.get("claude/session")) == 2



def _limited(retry_at=None):
    return Provider("claude", "unavailable", message="http_429", retry_at=retry_at)


def _reading(at, five=0.9, week=0.3):
    return Provider("claude", "ok", at, [usage.Bucket("five_hour", "5h", five, resets_at=at + 1000),
                                          usage.Bucket("seven_day", "week", week, resets_at=at + 5 * 86400)])


def test_claude_waits_as_long_as_anthropic_asks(tmp_path):
    calls = []
    t = [NOW]

    def read(h, n):
        calls.append(n)
        return _limited(retry_at=n + 1688)

    c = UsageCollector(str(tmp_path), history=History(None), clock=lambda: t[0], readers={"claude": read})
    run(c.snapshot())
    for step in (301, 600, 1600):  # past the usual pause, but Anthropic said 28 minutes
        t[0] = NOW + step
        run(c.snapshot())
    assert len(calls) == 1
    t[0] = NOW + 1700
    run(c.snapshot())
    assert len(calls) == 2


def test_claude_last_reading_survives_a_restart_and_old_windows_count_as_reset(tmp_path):
    path = tmp_path / "usage-history.json"
    t = [NOW]
    first = UsageCollector(str(tmp_path), history=History(path), clock=lambda: t[0],
                           readers={"claude": lambda h, n: _reading(n)})
    run(first.snapshot())
    # Hours later the daemon has restarted and Anthropic refuses to answer.
    t[0] = NOW + 6 * 3600
    again = UsageCollector(str(tmp_path), history=History(path), clock=lambda: t[0],
                           readers={"claude": lambda h, n: _limited(retry_at=n + 600)})
    shown, = run(again.snapshot())
    assert shown["state"] == "ok" and shown["measured_at"] == NOW
    by_id = {b["id"]: b for b in shown["buckets"]}
    assert (by_id["five_hour"]["used"], by_id["five_hour"]["note"]) == (0.0, "reset")  # 5 h passed: free again
    assert by_id["seven_day"]["used"] == 0.3 and by_id["seven_day"]["note"] is None
    assert shown["retry_at"] == NOW + 6 * 3600 + 600


def test_claude_reading_store_holds_no_secret(tmp_path, monkeypatch):
    path = tmp_path / "usage-history.json"
    c = UsageCollector(str(tmp_path), history=History(path), clock=lambda: NOW,
                       readers={"claude": lambda h, n: _reading(n)})
    run(c.snapshot())
    stored = (tmp_path / "claude-last.json").read_text()
    assert "five_hour" in stored and "Bearer" not in stored and "token" not in stored.lower()


def test_claude_429_carries_when_to_ask_again(tmp_path, monkeypatch):
    monkeypatch.setattr(usage.sys, "platform", "darwin")    # there, the token is in the keychain
    (tmp_path / ".claude").mkdir()

    def fetch(token):
        raise urllib.error.HTTPError(usage.CLAUDE_URL, 429, "Too Many", {"Retry-After": "1688"}, None)

    p = usage.claude_usage(str(tmp_path), NOW, read_keychain=lambda: json.dumps({"claudeAiOauth": {"accessToken": "x"}}), fetch=fetch)
    assert p.message == "http_429" and p.retry_at == NOW + 1688


def test_claude_hex_encoded_keychain_secret_and_weekly_all_kind_fallback(tmp_path, monkeypatch):
    monkeypatch.setattr(usage.sys, "platform", "darwin")
    (tmp_path / ".claude").mkdir()
    secret = json.dumps({"claudeAiOauth": {"accessToken": "tok-ü", "subscriptionType": "max"}})
    hex_secret = secret.encode("utf-8").hex() + "\n"
    seen = []

    def fetch(token):
        seen.append(token)
        return {"limits": [{"kind": "weekly_all", "percent": 25, "resets_at": "2026-12-28T00:00:00Z"}]}

    p = usage.claude_usage(str(tmp_path), NOW, read_keychain=lambda: hex_secret, fetch=fetch)
    assert seen == ["tok-ü"]
    assert p.state == "ok" and p.plan == "max"
    assert p.buckets[0].window == "week" and p.buckets[0].used == 0.25


def test_codex_large_rollout_tail_and_null_rate_limits_error_line(tmp_path):
    day = tmp_path / ".codex" / "sessions" / "2026" / "12" / "21"
    day.mkdir(parents=True)
    log = day / "rollout-1.jsonl"
    limit_line = json.dumps({
        "timestamp": "2026-12-21T06:00:00Z",
        "payload": {"rate_limits": {"primary": {"window_minutes": 300, "used_percent": 100, "resets_at": NOW + 3600}}},
    })
    padding = json.dumps({"payload": {"blob": "x" * (700 * 1024)}})
    err_line = json.dumps({
        "timestamp": "2026-12-21T06:01:00Z",
        "payload": {"rate_limits": None, "codex_error_info": "limit", "error": {"message": "usage_limit_exceeded"}},
    })
    log.write_text("\n".join([limit_line, padding, err_line]) + "\n")
    p = usage.codex_usage(str(tmp_path), NOW)
    assert p.state == "ok"
    assert p.buckets[0].used == 1.0
    assert p.message == "usage_limit_exceeded"


def test_protocol_encode_sanitizes_lone_surrogates_and_rejects_nan():
    from leitstand_iterm import protocol  # noqa: PLC0415
    encoded = protocol.encode({"op": "error", "code": "bad_request", "message": "x\ud800y"})
    assert "\ufffd" in encoded
    encoded.encode("utf-8")  # must not raise UnicodeEncodeError
    with pytest.raises(ValueError):
        protocol.encode({"op": "pong", "bad": float("nan")})
