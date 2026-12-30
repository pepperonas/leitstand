import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import asyncio

import pytest


@pytest.fixture(autouse=True)
def _own_home(monkeypatch, tmp_path_factory):
    """No test may touch the state of the helper that runs on this computer: one that started a real daemon
    here emptied its note of the open tabs."""
    monkeypatch.setenv("HOME", str(tmp_path_factory.mktemp("home")))
    monkeypatch.delenv("XDG_DATA_HOME", raising=False)


@pytest.fixture(autouse=True)
def _loop_for_python_3_9(monkeypatch):
    """There, a Lock or Event made outside a running loop (as some tests do) needs a current one."""
    if sys.version_info < (3, 10):
        real = asyncio.run

        def run(*a, **k):
            try:
                return real(*a, **k)
            finally:
                asyncio.set_event_loop(asyncio.new_event_loop())
        monkeypatch.setattr(asyncio, "run", run)
        asyncio.set_event_loop(asyncio.new_event_loop())
    yield
