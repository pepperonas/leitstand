import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import asyncio

import pytest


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
