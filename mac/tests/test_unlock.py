"""The program that types the password (unlock.py and ../unlock)."""
import asyncio
import hashlib
import json
import os
import plistlib
import stat
import subprocess
import sys
import zipfile
from pathlib import Path

import pytest

from leitstand_iterm import unlock
from test_server import run

HERE = Path(__file__).parent.parent
INSIDE = unlock.NAME + "/Contents/"


def test_the_shipped_program_is_built_from_this_source():
    with zipfile.ZipFile(HERE / "leitstand_iterm/unlock.zip") as z:
        info = plistlib.loads(z.read(INSIDE + "Info.plist"))
        assert sorted(i.filename for i in z.infolist() if not i.is_dir()) == [
            INSIDE + "Info.plist", INSIDE + "MacOS/leitstand-unlock", INSIDE + "_CodeSignature/CodeResources"]
    assert info["LeitstandSource"] == hashlib.sha256((HERE / "unlock/main.swift").read_bytes()).hexdigest(), "run mac/unlock/build.sh"
    assert "unlock.zip" in (HERE / "pyproject.toml").read_text()


def test_it_is_installed_once_and_replaced_only_when_it_differs(tmp_path):
    app = unlock.install(tmp_path, unlock.package())
    binary = app / "Contents/MacOS/leitstand-unlock"
    assert binary.stat().st_mode & 0o111
    first = binary.stat().st_ino
    unlock.install(tmp_path, unlock.package())
    assert binary.stat().st_ino == first        # the permission hangs on it
    binary.write_bytes(b"else")
    unlock.install(tmp_path, unlock.package())
    assert binary.read_bytes() != b"else" and [p.name for p in tmp_path.iterdir()] == [unlock.NAME]


def test_the_password_goes_through_a_private_socket_only(tmp_path):
    async def t():
        seen = {}

        async def start(app, path):
            seen["args"] = [str(app), path]
            seen["mode"] = stat.S_IMODE(os.stat(os.path.dirname(path)).st_mode)

            async def program():
                r, w = await asyncio.open_unix_connection(path)
                seen["request"] = json.loads(await r.readline())
                r2, _ = await asyncio.open_unix_connection(path)
                seen["second"] = await r2.read()
                w.write(b'{"result":"still_locked"}\n'); await w.drain(); w.close()
            seen["task"] = asyncio.ensure_future(program())
        assert await unlock.ask("unlock", "geheim", folder=tmp_path, start=start) == "still_locked"
        assert seen["request"] == {"do": "unlock", "text": "geheim"} and seen["second"] == b""
        assert "geheim" not in " ".join(seen["args"]) and seen["mode"] == 0o700
        assert not os.path.exists(os.path.dirname(seen["args"][1]))
    run(t())


@pytest.mark.parametrize("raw", [b"", b"nonsense\n", b"[]\n", b'{"result":"open sesame"}\n'])
def test_a_program_that_answers_nonsense_has_failed(tmp_path, raw):
    async def t():
        async def start(app, path):
            async def program():
                r, w = await asyncio.open_unix_connection(path)
                await r.readline(); w.write(raw); w.close()
            asyncio.ensure_future(program())
        assert await unlock.ask("check", folder=tmp_path, start=start) == "failed"
    run(t())


def test_a_program_that_does_not_start_is_not_waited_for_forever(tmp_path):
    async def t():
        async def start(app, path):
            pass
        with pytest.raises(asyncio.TimeoutError):
            await unlock.ask("check", folder=tmp_path, start=start, start_wait=0.05)
    run(t())


@pytest.mark.skipif(sys.platform != "darwin", reason="a Mac program")
def test_the_real_program_answers_and_is_signed(tmp_path):
    """Asks only whether it may: nothing is typed, nobody is prompted."""
    async def t():
        async def start(app, path):
            subprocess.run(["/usr/bin/codesign", "--verify", "--strict", str(app)], check=True)
            subprocess.Popen([str(app / "Contents/MacOS/leitstand-unlock"), path])
        assert await unlock.ask("check", folder=tmp_path, start=start) in ("ok", "no_permission")
    run(t())
