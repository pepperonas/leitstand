import leitstand_iterm
import json

import pytest

from leitstand_iterm import protocol
from leitstand_iterm.protocol import ProtocolError, Style


def parse(obj):
    return protocol.parse_request(json.dumps(obj))


def test_parse_every_request():
    assert parse({"op": "list"}) == {"op": "list"}
    assert parse({"op": "watch", "id": "S1"}) == {"op": "watch", "id": "S1"}
    assert parse({"op": "unwatch", "id": "S1"}) == {"op": "unwatch", "id": "S1"}
    assert parse({"op": "send", "id": "S1", "text": "Grüße ✓\n"}) == {
        "op": "send", "id": "S1", "text": "Grüße ✓\n"}
    assert parse({"op": "history", "id": "S1", "lines": 2000}) == {
        "op": "history", "id": "S1", "lines": 2000}
    assert parse({"op": "resize", "id": "S1", "cols": 60, "rows": 20}) == {
        "op": "resize", "id": "S1", "cols": 60, "rows": 20}
    assert parse({"op": "restore"}) == {"op": "restore"}
    assert parse({"op": "ping", "x": 1}) == {"op": "ping"}


def test_unknown_fields_are_dropped():
    assert parse({"op": "list", "extra": 1}) == {"op": "list"}


@pytest.mark.parametrize(
    "raw",
    [
        "not json",
        "[]",
        '"list"',
        json.dumps({}),
        json.dumps({"op": 5}),
        json.dumps({"op": "nope"}),
        json.dumps({"op": "watch"}),
        json.dumps({"op": "watch", "id": ""}),
        json.dumps({"op": "watch", "id": 7}),
        json.dumps({"op": "unwatch"}),
        json.dumps({"op": "send", "id": "S"}),
        json.dumps({"op": "send", "text": "x"}),
        json.dumps({"op": "send", "id": "S", "text": 3}),
        json.dumps({"op": "history", "id": "S"}),
        json.dumps({"op": "history", "id": "S", "lines": 0}),
        json.dumps({"op": "history", "id": "S", "lines": 2001}),
        json.dumps({"op": "history", "id": "S", "lines": True}),
        json.dumps({"op": "history", "id": "S", "lines": 1.5}),
        json.dumps({"op": "resize", "id": "S", "cols": 60}),
        json.dumps({"op": "resize", "id": "S", "cols": 0, "rows": 20}),
        json.dumps({"op": "resize", "id": "S", "cols": 60, "rows": 100000}),
        json.dumps({"op": "resize", "cols": 60, "rows": 20}),
    ],
)
def test_bad_requests(raw):
    with pytest.raises(ProtocolError) as e:
        protocol.parse_request(raw)
    assert e.value.code == "bad_request"


def test_bad_request_keeps_the_id_when_there_is_one():
    with pytest.raises(ProtocolError) as e:
        parse({"op": "history", "id": "S9", "lines": -1})
    assert e.value.id == "S9"
    msg = e.value.to_message()
    assert msg["op"] == "error" and msg["code"] == "bad_request" and msg["id"] == "S9"
    assert isinstance(msg["message"], str) and msg["message"]


def test_error_without_id_has_no_id_field():
    msg = protocol.error("internal", "boom")
    assert msg == {"op": "error", "code": "internal", "message": "boom"}


def test_run_omits_defaults():
    assert protocol.run("abc", Style()) == {"t": "abc"}
    assert protocol.run("x", Style(fg="#ff0000", bg=4, b=True, i=True, u=True, r=True)) == {
        "t": "x", "fg": "#ff0000", "bg": 4, "b": True, "i": True, "u": True, "r": True}
    assert protocol.run("x", Style(bg=0)) == {"t": "x", "bg": 0}


def test_line_merges_equal_styles_and_trims_default_trailing_blanks():
    red = Style(fg=1)
    cells = [("a", red), ("b", red), ("c", Style()), (" ", Style()), (" ", Style())]
    assert protocol.line(cells) == [{"t": "ab", "fg": 1}, {"t": "c"}]


def test_line_keeps_styled_trailing_blanks():
    inv = Style(r=True)
    assert protocol.line([("x", Style()), (" ", inv)]) == [{"t": "x"}, {"t": " ", "r": True}]


def test_empty_line():
    assert protocol.line([]) == []
    assert protocol.line([(" ", Style())]) == []


def test_encode_is_one_utf8_line():
    out = protocol.encode({"op": "frame", "lines": [[{"t": "Grüße ✓ ⣽ 🙂"}]]})
    assert out.endswith("\n") and out.count("\n") == 1
    assert "Grüße ✓ ⣽ 🙂" in out  # not \u-escaped
    assert json.loads(out)["op"] == "frame"


def test_parse_dirs_and_launch():
    assert parse({"op": "dirs", "base": "~/claude"}) == {"op": "dirs", "base": "~/claude"}
    assert parse({"op": "dirs", "base": "~", "req": "r1"}) == {"op": "dirs", "base": "~", "req": "r1"}
    assert parse({"op": "launch", "cwd": "~/p", "command": "claude", "req": "r2"}) == {
        "op": "launch", "cwd": "~/p", "command": "claude", "req": "r2"}
    assert parse({"op": "mkdir", "parent": "~/claude", "name": "app", "req": "r3"}) == {
        "op": "mkdir", "parent": "~/claude", "name": "app", "req": "r3"}


@pytest.mark.parametrize("obj", [
    {"op": "dirs"},
    {"op": "dirs", "base": 1, "req": "r"},
    {"op": "dirs", "base": "~", "req": 5},
    {"op": "launch", "cwd": "~", "command": "x"},
    {"op": "launch", "cwd": "~", "command": "x", "req": ""},
    {"op": "launch", "command": "x", "req": "r"},
    {"op": "launch", "cwd": "~", "req": "r"},
    {"op": "launch", "cwd": "~", "command": None, "req": "r"},
])
def test_bad_dirs_and_launch(obj):
    with pytest.raises(ProtocolError) as e:
        parse(obj)
    assert e.value.code == "bad_request"
    if isinstance(obj.get("req"), str) and obj["req"]:
        assert e.value.to_message()["req"] == obj["req"]


def test_hello_names_caps():
    assert protocol.hello("3.7.4") == {"op": "hello", "version": 1, "backend": "iterm2", "iterm": "3.7.4", "helper": leitstand_iterm.__version__, "caps": ["dirs", "launch", "mkdir", "rename", "close", "move", "color", "usage", "update", "pace", "recap", "image", "ledger"]}


def test_hello_names_the_tmux_backend_and_keeps_iterm_empty():
    assert protocol.hello("tmux 3.8", "tmux") == {
        "op": "hello", "version": 1, "backend": "tmux", "iterm": "", "tmux": "tmux 3.8", "helper": leitstand_iterm.__version__,
        "caps": ["dirs", "launch", "mkdir", "rename", "close", "move", "color", "usage", "update", "pace", "recap", "image", "ledger"]}


def test_hello_refuses_an_unknown_backend():
    with pytest.raises(ValueError):
        protocol.hello("1", "screen")


def test_hello_carries_helper_version():
    assert protocol.hello("3.7.4")["helper"] == leitstand_iterm.__version__
