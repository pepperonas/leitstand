"""ItermBackend.connect: the iterm2 library authenticates synchronously through
osascript. That must run off the event loop and time out, so a hang (no GUI session,
an Automation prompt nobody clicks) becomes an error instead of a frozen daemon."""
import asyncio
import os
import threading
import time
from types import SimpleNamespace

import pytest

from leitstand_iterm import iterm_api
from leitstand_iterm.iterm_api import ItermBackend, ItermUnavailable

from test_server import run


class AuthError(Exception):
    pass


class Status401(Exception):
    status_code = 401


def fake_iterm2(auth, create):
    class Connection:
        def authenticate(self, force):
            raise AssertionError("library auth must not run on the loop")

        @staticmethod
        async def async_create():
            # Like the library: authenticate(False) first, then connect.
            c = Connection()
            fresh = c.authenticate(False)
            return await create(c, fresh)

    async def async_get_app(conn):
        return SimpleNamespace(conn=conn)

    return SimpleNamespace(
        Connection=Connection,
        connection=SimpleNamespace(Connection=Connection),
        auth=SimpleNamespace(authenticate=auth, AuthenticationException=AuthError),
        async_get_app=async_get_app,
    )


@pytest.fixture(autouse=True)
def clean_env(monkeypatch):
    monkeypatch.delenv("ITERM2_COOKIE", raising=False)
    monkeypatch.delenv("ITERM2_KEY", raising=False)


def test_hanging_auth_times_out_without_blocking_the_loop():
    release = threading.Event()

    def auth(launch_if_needed=False, myname=None):
        release.wait(5)  # osascript waiting for a dialog nobody sees
        return True

    async def create(c, fresh):
        raise AssertionError("must not connect")

    async def t():
        ticks = 0

        async def ticker():
            nonlocal ticks
            while True:
                ticks += 1
                await asyncio.sleep(0.01)

        tk = asyncio.ensure_future(ticker())
        t0 = time.monotonic()
        with pytest.raises(ItermUnavailable) as e:
            await ItermBackend.connect(auth_timeout=0.3, iterm2_module=fake_iterm2(auth, create))
        assert time.monotonic() - t0 < 2
        assert "timed out" in str(e.value)
        assert ticks >= 10  # the loop kept running meanwhile
        tk.cancel()
        release.set()

    run(t())


def test_refused_auth_carries_the_reason():
    def auth(launch_if_needed=False, myname=None):
        raise AuthError("iTerm2 not running")

    async def create(c, fresh):
        raise AssertionError("must not connect")

    async def t():
        with pytest.raises(ItermUnavailable) as e:
            await ItermBackend.connect(iterm2_module=fake_iterm2(auth, create))
        assert "iTerm2 not running" in str(e.value)

    run(t())


def test_stale_cookie_gets_one_fresh_one_off_the_loop():
    calls = []

    def auth(launch_if_needed=False, myname=None):
        calls.append(threading.current_thread() is threading.main_thread())
        if os.environ.get("ITERM2_COOKIE"):
            return False  # kept the existing (stale) cookie
        os.environ["ITERM2_COOKIE"] = f"c{len(calls)}"
        os.environ["ITERM2_KEY"] = "k"
        return True

    async def create(c, fresh):
        if os.environ.get("ITERM2_COOKIE") != "c2":
            raise Status401()
        return "conn"

    async def t():
        os.environ["ITERM2_COOKIE"] = "stale"
        b = await ItermBackend.connect(iterm2_module=fake_iterm2(auth, create))
        assert b._conn == "conn"
        assert calls == [False, False]  # both on worker threads

    run(t())


def test_real_module_is_patched_only_once():
    iterm2 = pytest.importorskip("iterm2")
    iterm_api._install_auth_patch(iterm2)
    first = iterm2.connection.Connection.authenticate
    iterm_api._install_auth_patch(iterm2)
    assert iterm2.connection.Connection.authenticate is first


def test_installed_iterm2_still_authenticates_the_way_the_patch_expects():
    # The patch replaces Connection.authenticate; it relies on async_create calling
    # authenticate(False) first and authenticate(True) only after a 401.
    import inspect
    iterm2 = pytest.importorskip("iterm2")
    assert iterm2.__version__.startswith("2.33")
    src = inspect.getsource(iterm2.connection.Connection.async_create)
    assert src.count("connection.authenticate(False)") == 1
    assert src.count("connection.authenticate(True)") == 1
    assert src.index("authenticate(False)") < src.index("_get_connect_coro")
    assert "status_code == 401" in src
    assert src.index("status_code == 401") < src.index("authenticate(True)")


def test_reconnect_clears_cached_iterm2_app_singleton_and_notification_handlers():
    state = {"instance": "stale-app", "invalidated": 0}
    handlers = {("tok", 1): "old-callback"}

    def invalidate_app():
        state["invalidated"] += 1
        state["instance"] = None

    mod = fake_iterm2(lambda *_a, **_k: True, lambda _c, _f: asyncio.sleep(0, result="conn2"))
    mod.app = SimpleNamespace(invalidate_app=invalidate_app)
    mod.notifications = SimpleNamespace(_handlers=handlers)

    async def get_app(conn):
        assert state["instance"] is None
        state["instance"] = SimpleNamespace(conn=conn)
        return state["instance"]

    mod.async_get_app = get_app

    async def t():
        b = await ItermBackend.connect(iterm2_module=mod)
        assert b._conn == "conn2"
        assert state["invalidated"] == 1
        assert handlers == {}

    run(t())
