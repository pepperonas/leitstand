"""The LaunchAgent daemon (holds the iTerm2 connection, serves clients on a Unix
socket) and the ``serve`` proxy the app runs over SSH."""
import asyncio
import json
import os
import shutil
import signal
import socket
import stat
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

import pytest

from leitstand_iterm.daemon import Daemon, DaemonRunning, prepare_socket
from leitstand_iterm.iterm_api import ItermUnavailable

from fake_backend import FakeBackend
from test_server import run, two_tabs

MAC = Path(__file__).resolve().parents[1]


@pytest.fixture
def sock_dir():
    # AF_UNIX paths are limited to 104 bytes on macOS: keep it short.
    d = Path(tempfile.mkdtemp(prefix="lsd-"))
    yield d
    shutil.rmtree(d, ignore_errors=True)


class Client:
    def __init__(self, reader, writer):
        self.reader, self.writer = reader, writer
        self.out: list[dict] = []

    @classmethod
    async def open(cls, path):
        r, w = await asyncio.open_unix_connection(str(path))
        return cls(r, w)

    def req(self, **msg):
        self.writer.write((json.dumps(msg) + "\n").encode())

    async def until(self, op, n=1, timeout=3.0):
        end = time.monotonic() + timeout
        while sum(1 for m in self.out if m["op"] == op) < n:
            line = await asyncio.wait_for(self.reader.readline(), max(0.01, end - time.monotonic()))
            if not line:
                raise AssertionError(f"EOF; got {self.out!r}")
            self.out.append(json.loads(line))
        return [m for m in self.out if m["op"] == op]

    async def rest(self, timeout=3.0):
        while True:
            line = await asyncio.wait_for(self.reader.readline(), timeout)
            if not line:
                return self.out
            self.out.append(json.loads(line))


async def start(path, connect, **kw):
    kw.setdefault("connect_wait", 1.0)
    kw.setdefault("retry_min", 0.05)
    kw.setdefault("retry_max", 0.2)
    kw.setdefault("check_interval", 0.05)
    kw.setdefault("allow_peer", lambda pid: True)  # tests are not SSH sessions
    d = Daemon(connect, **kw)
    task = asyncio.ensure_future(d.serve(path))
    for _ in range(200):
        if path.exists() and stat.S_ISSOCK(path.stat().st_mode) and d._ready_to_serve:
            break
        await asyncio.sleep(0.01)
    return d, task


async def stop(d, task):
    d.shutdown()
    await asyncio.wait_for(task, 5)


def test_socket_permissions_and_stale_file(sock_dir):
    path = sock_dir / "sub" / "iterm.sock"
    path.parent.mkdir()
    path.parent.chmod(0o755)
    path.write_text("stale")

    async def t():
        b = two_tabs()

        async def connect():
            return b

        d, task = await start(path, connect)
        assert stat.S_IMODE(path.parent.stat().st_mode) == 0o700
        assert stat.S_ISSOCK(path.stat().st_mode)
        assert stat.S_IMODE(path.stat().st_mode) == 0o600
        # A second daemon must not steal the socket of a running one.
        with pytest.raises(DaemonRunning):
            prepare_socket(path)
        await stop(d, task)
        assert not path.exists()
    run(t())


def test_client_gets_hello_and_tabs_and_its_windows_back_on_disconnect(sock_dir):
    path = sock_dir / "iterm.sock"

    async def t():
        b = two_tabs()
        b.add("S3", window_key="w3", cols=120, rows=40)

        async def connect():
            return b

        d, task = await start(path, connect)
        a = await Client.open(path)
        c = await Client.open(path)
        assert (await a.until("hello"))[0]["version"] == 1
        a.req(op="list")
        assert [t["id"] for t in (await a.until("tabs"))[0]["tabs"]] == ["S1", "S2", "S3"]
        a.req(op="resize", id="S2", cols=60, rows=20)
        c.req(op="resize", id="S3", cols=60, rows=20)
        await a.until("resized")
        await c.until("resized")
        # Client c vanishes without a word: only its window comes back.
        c.writer.transport.abort()
        for _ in range(200):
            if b.window_sizes["w3"] == (120, 40):
                break
            await asyncio.sleep(0.01)
        assert b.window_sizes["w3"] == (120, 40)
        assert b.window_sizes["w2"] == (60, 20)
        a.writer.write_eof()
        await a.rest()
        assert b.window_sizes["w2"] == (100, 30)
        await stop(d, task)
    run(t())


def test_shutdown_restores_every_client(sock_dir):
    path = sock_dir / "iterm.sock"

    async def t():
        b = two_tabs()

        async def connect():
            return b

        d, task = await start(path, connect)
        a = await Client.open(path)
        a.req(op="resize", id="S2", cols=60, rows=20)
        await a.until("resized")
        await stop(d, task)
        assert b.window_sizes["w2"] == (100, 30)
    run(t())


def test_unreachable_iterm_is_reported_with_the_reason(sock_dir):
    path = sock_dir / "iterm.sock"
    calls = []

    async def t():
        async def connect():
            calls.append(1)
            raise ItermUnavailable("Python API refused: switched off")

        d, task = await start(path, connect, connect_wait=0.3)
        c = await Client.open(path)
        out = await c.rest()
        assert out == [{"op": "error", "code": "iterm_unavailable",
                        "message": "Python API refused: switched off"}]
        assert len(calls) >= 2  # retried with backoff, and again for the client
        await stop(d, task)
    run(t())


def test_hanging_connect_does_not_freeze_the_daemon(sock_dir):
    path = sock_dir / "iterm.sock"

    async def t():
        async def connect():
            await asyncio.Event().wait()

        d, task = await start(path, connect, connect_wait=0.3)
        t0 = time.monotonic()
        c = await Client.open(path)
        out = await c.rest()
        assert out[0]["op"] == "error" and out[0]["code"] == "iterm_unavailable"
        assert time.monotonic() - t0 < 2
        await stop(d, task)
    run(t())


def test_reconnects_after_iterm_went_away(sock_dir):
    path = sock_dir / "iterm.sock"

    async def t():
        backends = []

        async def connect():
            b = two_tabs()
            backends.append(b)
            return b

        d, task = await start(path, connect)
        c = await Client.open(path)
        await c.until("hello")
        backends[0].dead = True   # iTerm2 quit: the connection is closed
        for _ in range(200):
            if len(backends) >= 2:
                break
            await asyncio.sleep(0.01)
        assert len(backends) == 2
        c2 = await Client.open(path)
        await c2.until("hello")
        c2.req(op="list")
        await c2.until("tabs")
        await stop(d, task)
    run(t())


# --- the proxy ---------------------------------------------------------

def _proxy(path, **kw):
    env = dict(os.environ, LEITSTAND_ITERM_SOCKET=str(path), PYTHONPATH=str(MAC))
    return subprocess.Popen([sys.executable, "-c", "import sys; from pathlib import Path; from leitstand_iterm.proxy import proxy; "
                             "sys.exit(proxy(Path(sys.argv[1])))", str(path)], env=env,
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, **kw)


def test_proxy_without_daemon_reports_and_exits_3(sock_dir):
    p = _proxy(sock_dir / "missing.sock")
    out, _ = p.communicate(timeout=10)
    assert p.returncode == 3
    assert [json.loads(x) for x in out.splitlines()] == [
        {"op": "error", "code": "iterm_unavailable", "message": "daemon not running"}]


def test_proxy_pipes_bytes_exactly_and_half_closes_on_eof(sock_dir):
    path = sock_dir / "echo.sock"
    srv = socket.socket(socket.AF_UNIX)
    srv.bind(str(path))
    srv.listen(1)
    got = bytearray()

    def echo():
        conn, _ = srv.accept()
        while True:
            chunk = conn.recv(65536)
            if not chunk:
                break  # the proxy half-closed after stdin EOF
            got.extend(chunk)
            conn.sendall(chunk)
        conn.sendall(b"bye\n")
        conn.close()

    th = threading.Thread(target=echo, daemon=True)
    th.start()
    payload = ("Grüße ✓ 🙂\n".encode() + bytes(range(256)) + b"\n") * 2000
    p = _proxy(path)
    out, _ = p.communicate(payload, timeout=20)
    srv.close()
    assert bytes(got) == payload
    assert out == payload + b"bye\n"
    assert p.returncode == 0


def test_killed_proxy_gets_its_windows_restored(sock_dir):
    path = sock_dir / "iterm.sock"

    async def t():
        b = two_tabs()

        async def connect():
            return b

        d, task = await start(path, connect)
        p = await asyncio.to_thread(_proxy, path)
        p.stdin.write(b'{"op":"resize","id":"S2","cols":60,"rows":20}\n')
        p.stdin.flush()
        for _ in range(500):
            if b.window_sizes["w2"] == (60, 20):
                break
            await asyncio.sleep(0.01)
        assert b.window_sizes["w2"] == (60, 20)
        p.send_signal(signal.SIGKILL)
        await asyncio.to_thread(p.wait)
        for _ in range(300):
            if b.window_sizes["w2"] == (100, 30):
                break
            await asyncio.sleep(0.01)
        assert b.window_sizes["w2"] == (100, 30)
        p.stdout.close()
        p.stderr.close()
        p.stdin.close()
        await stop(d, task)
    run(t())


def test_a_waiting_client_cuts_the_backoff_short(sock_dir):
    path = sock_dir / "iterm.sock"

    async def t():
        calls = []

        async def connect():
            calls.append(1)
            if len(calls) == 1:
                raise ItermUnavailable("iTerm2 not running")
            return two_tabs()

        # The next regular attempt would be 30 s away.
        d, task = await start(path, connect, retry_min=30, retry_max=30, connect_wait=2.0)
        for _ in range(100):
            if calls:
                break
            await asyncio.sleep(0.01)
        c = await Client.open(path)
        assert (await c.until("hello", timeout=3))[0]["version"] == 1
        await stop(d, task)
    run(t())


def test_a_client_that_loses_iterm_makes_the_daemon_reconnect(sock_dir):
    path = sock_dir / "iterm.sock"

    async def t():
        backends = []

        async def connect():
            b = two_tabs()
            backends.append(b)
            return b

        # alive() stays True: only the failing call tells that the connection is gone.
        d, task = await start(path, connect, check_interval=30)
        c = await Client.open(path)
        await c.until("hello")
        backends[0].fail_calls = True
        c.req(op="list")
        out = await c.rest()
        assert out[-1]["op"] == "error" and out[-1]["code"] == "iterm_unavailable"
        for _ in range(200):
            if len(backends) >= 2:
                break
            await asyncio.sleep(0.01)
        assert len(backends) == 2
        await stop(d, task)
    run(t())


def test_proxy_unavailable_marker_split_over_many_chunks(sock_dir):
    from leitstand_iterm import proxy as proxy_mod
    path = sock_dir / "m.sock"
    srv = socket.socket(socket.AF_UNIX)
    srv.bind(str(path))
    srv.listen(1)
    marker = b'{"op":"error","code":"iterm_unavailable","message":"x"}\n'

    def feed():
        conn, _ = srv.accept()
        for i in range(len(marker)):  # one byte per segment
            conn.sendall(marker[i:i + 1])
            time.sleep(0.002)
        conn.close()

    threading.Thread(target=feed, daemon=True).start()
    r, w = os.pipe()
    devnull = os.open(os.devnull, os.O_RDONLY)
    got = bytearray()

    def read():
        while chunk := os.read(r, 4096):
            got.extend(chunk)

    th = threading.Thread(target=read, daemon=True)
    th.start()
    rc = proxy_mod.proxy(path, stdin_fd=devnull, stdout_fd=w)
    os.close(w)
    th.join(5)
    os.close(r)
    os.close(devnull)
    srv.close()
    assert bytes(got) == marker
    assert rc == 3


def test_daemon_clients_share_one_record_of_each_window(sock_dir):
    path = sock_dir / "iterm.sock"

    async def t():
        b = two_tabs()

        async def connect():
            return b

        d, task = await start(path, connect)
        a = await Client.open(path)
        c = await Client.open(path)
        a.req(op="resize", id="S2", cols=60, rows=20)
        await a.until("resized")
        c.req(op="resize", id="S2", cols=50, rows=18)
        await c.until("resized")
        a.writer.transport.abort()      # the old session dies first
        await asyncio.sleep(0.3)
        assert b.window_sizes["w2"] == (50, 18)
        c.writer.write_eof()
        await c.rest()
        assert b.window_sizes["w2"] == (100, 30)  # the real original, not 60x20
        await stop(d, task)
    run(t())


def test_a_client_not_started_over_ssh_is_refused_before_any_tab_is_read(sock_dir):
    path = sock_dir / "iterm.sock"
    seen = []

    async def t():
        b = two_tabs()

        async def connect():
            return b

        def policy(pid):
            seen.append(pid)
            return False

        d, task = await start(path, connect, allow_peer=policy)
        c = await Client.open(path)
        out = await c.rest()
        assert [m["op"] for m in out] == ["error"]
        assert out[0]["code"] == "forbidden"
        assert seen == [os.getpid()]  # the kernel's pid of the connecting process
        await stop(d, task)
    run(t())


def test_the_daemon_defaults_to_the_sshd_policy(monkeypatch):
    from leitstand_iterm import peer
    monkeypatch.delenv(peer.ALLOW_ENV, raising=False)
    assert Daemon(lambda: None)._allow_peer is peer.started_by_sshd
    monkeypatch.setenv(peer.ALLOW_ENV, "1")
    assert Daemon(lambda: None)._allow_peer(None) is True


def test_the_daemon_keeps_asking_without_any_client(sock_dir):
    from leitstand_iterm.keep import Keeper

    async def t():
        b = FakeBackend()
        rule = "─" * 40

        def shows_the_paste(s, text):
            if text.startswith("\x1b[200~"):
                s.text[2] = "❯ " + text[6:-6]
        b.add("S1", job="claude", cmd="claude", text=["⏺ ok", rule, "❯", rule, "  ? for shortcuts"],
              on_send=shows_the_paste)

        async def connect():
            return b
        now = [0.0]
        k = Keeper(None, clock=lambda: now[0], submit_delay=0)
        k.set("S1", True, "de")
        now[0] = 3600.0
        d, task = await start(sock_dir / "s", connect, keeper=k, keep_interval=0.02)
        for _ in range(100):
            if len(b.sessions["S1"].sent) >= 2:
                break
            await asyncio.sleep(0.02)
        await stop(d, task)
        assert len(b.sessions["S1"].sent) == 2
    asyncio.run(t())
