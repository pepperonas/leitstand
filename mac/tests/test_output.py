"""stdout towards a stalled reader (phone in airplane mode, busy tab): writes must
never block the event loop, frames are skipped above the backlog limit, and the idle
restore still happens."""
import asyncio
import faulthandler
import os
import threading

from leitstand_iterm.output import FRAME_BACKLOG_LIMIT, TransportOutput
from leitstand_iterm.server import Server

from fake_backend import FakeBackend
from test_server import FakeClock, run


def test_full_pipe_does_not_stall_the_idle_restore():
    # A hang must fail the test, not freeze the suite.
    faulthandler.dump_traceback_later(60, exit=True)
    rfd, wfd = os.pipe()

    async def t():
        loop = asyncio.get_running_loop()
        transport, _ = await loop.connect_write_pipe(asyncio.Protocol, os.fdopen(wfd, "wb", 0))
        out = TransportOutput(transport)
        b = FakeBackend()
        big = ["x" * 200] * 120  # ~25 KB per frame
        b.add("S1", text=big)
        b.add("S2", window_key="w2", cols=100, rows=30)
        clock = FakeClock()
        reader = asyncio.StreamReader()
        server = Server(b, out.send, backlog=out.backlog, clock=clock, frame_interval=0.0,
                        idle_restore_after=45.0, watchdog_interval=0.01)
        task = asyncio.ensure_future(server.run(reader))

        def req(line):
            reader.feed_data(line.encode() + b"\n")

        req('{"op":"resize","id":"S2","cols":60,"rows":20}')
        req('{"op":"watch","id":"S1"}')
        await asyncio.sleep(0.1)
        assert b.window_sizes["w2"] == (60, 20)
        # Busy tab: a new screen all the time, nobody reads the pipe.
        stop = False
        changes = 0

        async def churn():
            nonlocal changes
            while not stop:
                changes += 1
                b.change("S1", [f"{changes:08d}" + "y" * 192] * 120)
                await asyncio.sleep(0.001)

        churner = asyncio.ensure_future(churn())
        # Without frame skipping this grows past 3 MB (seen before the fix).
        for _ in range(1000):
            if changes >= 600:
                break
            await asyncio.sleep(0.01)
        assert out.backlog() > 64 * 1024          # the pipe is really full
        clock.now += 46
        for _ in range(200):
            if b.window_sizes["w2"] == (100, 30):
                break
            await asyncio.sleep(0.01)
        assert b.window_sizes["w2"] == (100, 30)  # restored although nobody reads
        # Frames stop above the limit; one frame and protocol messages may still go out.
        assert out.backlog() < FRAME_BACKLOG_LIMIT + 64 * 1024
        stop = True
        await churner

        # Now the phone comes back: the restored message is in the stream.
        got = bytearray()

        def drain():
            while b'"op":"restored"' not in got:
                chunk = os.read(rfd, 1 << 16)
                if not chunk:
                    return
                got.extend(chunk)

        th = threading.Thread(target=drain)
        th.start()
        while th.is_alive():
            await asyncio.sleep(0.01)
        assert b'"op":"restored"' in got
        reader.feed_eof()
        await asyncio.wait_for(task, 5)
        transport.close()

    try:
        run(t())
    finally:
        faulthandler.cancel_dump_traceback_later()
        os.close(rfd)


def test_protocol_messages_go_out_above_the_limit():
    class T:
        def __init__(self):
            self.buf = bytearray()
            self.closing = False

        def write(self, data):
            self.buf.extend(data)

        def get_write_buffer_size(self):
            return len(self.buf)

        def is_closing(self):
            return self.closing

    t = T()
    out = TransportOutput(t)
    t.buf.extend(b"x" * (FRAME_BACKLOG_LIMIT + 1))
    out.send({"op": "restored"})
    assert t.buf.endswith(b'{"op":"restored"}\n')
    t.closing = True
    n = len(t.buf)
    out.send({"op": "pong"})
    assert len(t.buf) == n  # a closed transport is not written to


def test_stdout_to_a_regular_file_still_works(tmp_path, monkeypatch):
    # A file never blocks; the pipe transport refuses files, so a plain writer is used.
    import sys
    from leitstand_iterm import output

    path = tmp_path / "out.jsonl"

    async def t():
        with open(path, "wb") as f:
            monkeypatch.setattr(sys, "stdout", f)
            out = await output.stdout_output()
            out.send({"op": "pong"})
            assert out.backlog() == 0
            await out.aclose()

    run(t())
    assert path.read_bytes() == b'{"op":"pong"}\n'
