"""Fire (`keep`): the helper asks a session once an hour whether everything is done."""
from __future__ import annotations

import asyncio
import json
import stat

import pytest

from fake_backend import FakeBackend
from leitstand_iterm import classify, keep, protocol
from leitstand_iterm.keep import INTERVAL, QUESTIONS, Keeper
from leitstand_iterm.server import Server

RULE = "─" * 40


def box(*above, prompt="❯", mode="  ⏵⏵ bypass permissions on (shift+tab to cycle)"):
    return [*above, RULE, prompt, RULE, mode]


DONE = box("⏺ Gebaut.")
RUNNING = box("✶ Thinking… (3s)", mode="  ⏵⏵ on · esc to interrupt")
DIALOG = ["Do you want to proceed?", "❯ 1. Yes", "  2. No", "Esc to cancel"]


class Clock:
    now = 1_000_000.0

    def __call__(self):
        return self.now


def terminal(s, text):
    """What Claude Code does with a paste (it appears in the prompt) and with Enter."""
    if text.startswith("\x1b[200~"):
        s.text = box("⏺ Gebaut.", prompt="❯\xa0" + text[6:-6][:60])
    elif text == "\r":
        s.text = list(DONE)


def fire_on(text=DONE, tool="claude", path=None):
    b, c = FakeBackend(), Clock()
    b.add("S1", job=tool, cmd=tool, text=list(text), on_send=terminal)
    k = Keeper(path, clock=c, submit_delay=0)
    k.set("S1", True, "de")
    return b, c, k


def tick(k, b):
    asyncio.run(k.tick(b))


def sent(b):
    return b.sessions["S1"].sent


ASKED = ["\x1b[200~" + QUESTIONS["de"][0] + "\x1b[201~", "\r"]


def test_asks_after_an_hour_and_then_every_hour():
    b, c, k = fire_on()
    c.now += INTERVAL - 1
    tick(k, b)
    assert sent(b) == []
    c.now += 1
    tick(k, b)
    assert sent(b) == ASKED
    tick(k, b)
    assert sent(b) == ASKED, "only once per hour"
    c.now += INTERVAL
    tick(k, b)
    assert sent(b) == ASKED * 2
    assert INTERVAL == 3600


@pytest.mark.parametrize("text", [
    RUNNING, DIALOG, ["$ "],
    box("⏺ Gebaut.", prompt="❯ mein halber Entwurf"),
    [RULE, "❯ erste Zeile", "  zweite Zeile", RULE, "  ? for shortcuts"],
])
def test_never_types_while_busy_asked_or_over_a_draft(text):
    b, c, k = fire_on(text)
    c.now += INTERVAL
    tick(k, b)
    assert sent(b) == []
    b.sessions["S1"].text = list(DONE)  # free again: the question that is due follows
    tick(k, b)
    assert sent(b) == ASKED


def test_never_types_into_a_shell():
    b, c, k = fire_on()
    b.sessions["S1"].job = b.sessions["S1"].cmd = "zsh"
    c.now += INTERVAL
    tick(k, b)
    assert sent(b) == []
    assert k.on("S1")


def test_codex_and_agy_prompts():
    footer = ["  GPT medium · ~/x", "  ← for agents · ? for shortcuts"]
    assert classify.prompt_empty("codex", ["• Fertig.", "›", *footer])
    assert not classify.prompt_empty("codex", ["• Fertig.", "› halb", *footer])
    assert classify.prompt_empty("agy", ["ok", RULE, ">", RULE, "? for shortcuts"])
    assert not classify.prompt_empty("agy", ["ok", RULE, "> halb", RULE, "? for shortcuts"])
    assert not classify.prompt_empty("claude", ["no box at all"])
    assert not classify.prompt_empty("shell", ["❯"])


def test_ends_when_the_agent_says_everything_is_done():
    b, c, k = fire_on()
    c.now += INTERVAL
    tick(k, b)
    question = ["❯ Ist hier alles fertig? … antworte nur mit", "  „ALLES FERTIG“."]
    b.sessions["S1"].text = box(*question, "✶ Thinking… (3s)", mode="  esc to interrupt")
    tick(k, b)
    assert k.on("S1"), "the question itself is no answer"
    b.sessions["S1"].text = box(*question)
    tick(k, b)
    assert k.on("S1"), "the question itself is no answer"
    b.sessions["S1"].text = box(*question, "⏺ ALLES FERTIG", "✻ Worked for 3s · done 5:13")
    tick(k, b)
    assert not k.on("S1")


def test_the_phrase_counts_only_after_a_question():
    b, c, k = fire_on(box("⏺ ALLES FERTIG"))
    c.now += INTERVAL
    tick(k, b)
    assert k.on("S1")
    assert sent(b) == ASKED


@pytest.mark.parametrize("line,yes", [
    ("⏺ ALLES FERTIG", True), ("• ALL DONE.", True), ("  ALLES FERTIG", True), ("⏺ „ALLES FERTIG“", True),
    ("  „ALLES FERTIG“.", False), ("⏺ Noch nicht ALLES FERTIG", False), ("⏺ alles fertig bis auf Tests", False),
])
def test_what_counts_as_finished(line, yes):
    assert keep.says_finished([line]) is yes


def test_a_closed_tab_is_forgotten_but_an_unreachable_iterm_is_not():
    b, c, k = fire_on()
    b.fail_calls = True
    with pytest.raises(Exception):
        tick(k, b)
    assert k.on("S1")
    b.fail_calls = False
    b.close("S1")
    tick(k, b)
    assert not k.on("S1")


def test_survives_a_restart_of_the_helper(tmp_path):
    p = tmp_path / "keep.json"
    b, c, k = fire_on(path=p)
    assert stat.S_IMODE(p.stat().st_mode) == 0o600
    c.now += INTERVAL
    again = Keeper(p, clock=c, submit_delay=0)
    tick(again, b)
    assert sent(b) == ASKED
    again.set("S1", False)
    assert not Keeper(p).on("S1")
    p.write_text("{broken")
    assert not Keeper(p).on("S1")


def test_request_parsing():
    ok = {"op": "keep", "id": "S1", "on": True, "lang": "de", "req": "k1"}
    assert protocol.parse_request(json.dumps(ok)) == ok
    assert protocol.parse_request(json.dumps({**ok, "lang": "fr"}))["lang"] == "en"
    for bad in ({**ok, "on": 1}, {**ok, "id": ""}, {**ok, "req": ""}):
        with pytest.raises(protocol.ProtocolError):
            protocol.parse_request(json.dumps(bad))


def test_server_switches_it_and_marks_the_tab():
    async def t():
        b, out = FakeBackend(), []
        b.add("S1", job="claude", cmd="claude", text=list(DONE))
        k = Keeper(None)
        s = Server(b, out.append, keeper=k)
        r = asyncio.StreamReader()
        for m in ({"op": "keep", "id": "S1", "on": True, "lang": "de", "req": "a"}, {"op": "list"},
                  {"op": "keep", "id": "nope", "on": True, "lang": "de", "req": "b"},
                  {"op": "keep", "id": "S1", "on": False, "lang": "de", "req": "c"}, {"op": "list"}):
            r.feed_data((json.dumps(m) + "\n").encode())
        r.feed_eof()
        await s.run(r)
        assert "keep" in out[0]["caps"]
        assert {"op": "kept", "req": "a", "id": "S1", "on": True} in out
        assert [m["code"] for m in out if m["op"] == "error"] == ["no_such_tab"]
        tabs = [m["tabs"][0] for m in out if m["op"] == "tabs"]
        assert tabs[0]["keep"] is True and "keep" not in tabs[-1]
    asyncio.run(t())


def test_without_a_daemon_the_request_is_not_offered():
    async def t():
        out = []
        r = asyncio.StreamReader()
        r.feed_eof()
        await Server(FakeBackend(), out.append).run(r)
        assert "keep" not in out[0]["caps"]
    asyncio.run(t())


@pytest.mark.parametrize("line,text", [
    ("  ⏵⏵ on · esc to interrupt", box("⏺ Baue.", mode="  ⏵⏵ on · esc to interrupt")),
    ("Esc to cancel", DIALOG),
])
def test_faint_markers_still_count(line, text):
    """The faint text is left out for the draft check only, never for the status."""
    b, c, k = fire_on(text)
    b.sessions["S1"].faint = (line,)
    c.now += INTERVAL
    tick(k, b)
    assert sent(b) == []


@pytest.mark.parametrize("after", ["dialog", "dialog without footer", "shell", "switched off", "user typed"])
def test_no_enter_when_the_session_changed_after_the_paste(after):
    b, c, k = fire_on()

    def change(s, text):
        terminal(s, text)
        if after.startswith("dialog"):
            s.text = ["❯ Ist hier alles fertig?", *DIALOG[: 4 if after == "dialog" else 3]]
        elif after == "shell":
            s.job = s.cmd = "zsh"
        elif after == "switched off":
            k.set("S1", False)
        else:
            s.text = box("⏺ Gebaut.", prompt="❯ lösche alles Ist hier alles fertig?")
    b.sessions["S1"].on_send = change
    c.now += INTERVAL
    tick(k, b)
    assert sent(b) == ASKED[:1], "pasted, but Enter could answer something else"


def test_a_question_wrapped_over_many_lines_is_still_submitted():
    b, c, k = fire_on()

    def narrow(s, text):
        if text.startswith("\x1b["):
            q = text[6:-6]
            s.text = box("⏺ Gebaut.", prompt="❯ " + q[:36])
            s.text[3:3] = ["  " + q[i:i + 36] for i in range(36, len(q), 36)]
    b.sessions["S1"].on_send = narrow
    c.now += INTERVAL
    tick(k, b)
    assert sent(b) == ASKED


def test_an_agent_that_ended_since_the_listing_is_not_typed_into():
    b, c, k = fire_on()
    look = b.prompt_text

    async def ends(sid):
        got = await look(sid)
        b.sessions["S1"].job = b.sessions["S1"].cmd = "zsh"
        return got
    b.prompt_text = ends
    c.now += INTERVAL
    tick(k, b)
    assert sent(b) == []
