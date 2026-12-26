import base64
import json
import os
import stat

import pytest

from leitstand_iterm import pasted, protocol
from leitstand_iterm.recap import project_slug
from test_server import Harness, run, two_tabs

NOW = 1_800_000_000.0
TALK = "please make the brake lights brighter because nobody sees them in the rain at night"


def _pic(data, kind="image/png"):
    return {"type": "image", "source": {"type": "base64", "media_type": kind, "data": base64.b64encode(data).decode()}}


def _log(home, rows, name="abc", talk=TALK):
    folder = home / ".claude/projects" / project_slug("/w")
    folder.mkdir(parents=True, exist_ok=True)
    f = folder / f"{name}.jsonl"
    f.write_text("\n".join(json.dumps(r, separators=(",", ":")) for r in [{"type": "user", "message": {"content": talk}}, *rows]) + "\n")
    os.utime(f, (NOW, NOW))
    return f


def _user(ids, *pics):
    return {"type": "user", "message": {"content": [{"type": "text", "text": "see"}, *pics]}, "imagePasteIds": ids}


def _save(home, number, **kw):
    return pasted.save(**{"tool": "claude", "cwd": "/w", "screen": [TALK], "number": number, "home": str(home), "now": NOW, **kw})


def test_the_picture_with_the_number_is_copied(tmp_path):
    _log(tmp_path, [_user([1, 2], _pic(b"one"), _pic(b"two", "image/jpeg")),
                    {"type": "attachment", "attachment": {"type": "queued_command", "imagePasteIds": [7], "prompt": [_pic(b"seven")]}}])
    for number, name, data in ((1, "image-1.png", b"one"), (2, "image-2.jpg", b"two"), (7, "image-7.png", b"seven")):
        path = _save(tmp_path, number)
        assert os.path.basename(path) == name and open(path, "rb").read() == data
        assert stat.S_IMODE(os.stat(path).st_mode) == 0o600
        assert stat.S_IMODE(os.stat(os.path.dirname(path)).st_mode) == 0o700
    assert _save(tmp_path, 1) == _save(tmp_path, 1)
    assert not [p for p in (tmp_path / pasted.FOLDER / "abc").iterdir() if p.name.startswith(".")]


def test_a_number_used_twice_means_the_newer_picture(tmp_path):
    _log(tmp_path, [_user([1], _pic(b"old")), _user([1], _pic(b"new"))])
    assert open(_save(tmp_path, 1), "rb").read() == b"new"


@pytest.mark.parametrize("row", [
    _user([1, 2], _pic(b"x")),                       # not clear which
    _user([1], _pic(b"x", "image/svg+xml")),
    _user([1], _pic(b"x", "../../x")),
    {"type": "user", "message": {"content": [{"type": "image", "source": {"media_type": "image/png", "data": "%%%"}}]}, "imagePasteIds": [1]},
    {"type": "user", "message": None, "imagePasteIds": [1]},
    {"attachment": [], "imagePasteIds": [1]},
])
def test_anything_unclear_is_no_picture(tmp_path, row):
    _log(tmp_path, [row])
    with pytest.raises(pasted.PastedError) as e:
        _save(tmp_path, 1)
    assert e.value.code == "no_image"


def test_another_session_is_never_used(tmp_path):
    _log(tmp_path, [_user([1], _pic(b"x"))], talk="an entirely different conversation about baking bread with rye and a lot of patience")
    for kw in ({}, {"tool": "codex"}, {"tool": "shell"}):
        with pytest.raises(pasted.PastedError) as e:
            _save(tmp_path, 1, **kw)
        assert e.value.code == "no_log"


def test_old_copies_go_and_foreign_files_stay(tmp_path):
    _log(tmp_path, [_user([1], _pic(b"x"))])
    old = tmp_path / pasted.FOLDER / "gone"
    old.mkdir(parents=True)
    mixed = tmp_path / pasted.FOLDER / "mixed"
    mixed.mkdir()
    for f in (old / "image-3.png", mixed / "image-3.png", mixed / "image-notes.txt"):
        f.write_text("x")
        os.utime(f, (NOW - 3 * 86400, NOW - 3 * 86400))
    _save(tmp_path, 1)
    assert not old.exists()
    assert [p.name for p in mixed.iterdir()] == ["image-notes.txt"]


@pytest.mark.parametrize("bad", [0, -1, 100_000, "1", 1.5, True, None])
def test_the_number_is_checked(bad):
    with pytest.raises(protocol.ProtocolError):
        protocol.parse_request(json.dumps({"op": "image", "id": "S", "req": "r", "number": bad}))


def test_the_server_answers_with_the_path_or_the_reason(monkeypatch):
    async def t():
        def fake(**kw):
            if kw["number"] == 2:
                raise pasted.PastedError("no_image", "none")
            if kw["number"] == 3:
                raise ValueError("SECRET SCREEN")
            return f"/h/{kw['number']}.png"
        monkeypatch.setattr(pasted, "save", fake)
        h = Harness(two_tabs())
        h.req(op="image", id="S2", req="a", number=1)
        await h.until(lambda: h.ops("image"))
        assert h.ops("image")[0] == {"op": "image", "req": "a", "id": "S2", "path": "/h/1.png"}
        for n, (sid, req, number, code) in enumerate([("S2", "b", 2, "no_image"), ("S2", "c", 3, "internal"), ("nope", "d", 1, "no_such_tab")], 1):
            h.req(op="image", id=sid, req=req, number=number)
            await h.until(lambda: len(h.ops("error")) == n)
            assert (h.ops("error")[-1]["req"], h.ops("error")[-1]["code"]) == (req, code)
        assert "SECRET" not in json.dumps(h.ops("error"))
        await h.eof()
    run(t())
