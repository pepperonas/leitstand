"""peer.py: only clients started by a root-owned system sshd may use the daemon."""
import os
import socket
import sys

import pytest

from leitstand_iterm import peer

SSHD = "/usr/sbin/sshd"
SESSION = "/usr/libexec/sshd-session"
PYTHON = "/usr/bin/python3"

# pid: (ppid, uid)
SSH_TREE = {1: (0, 0), 100: (1, 0), 101: (100, 501), 102: (101, 501), 103: (102, 501)}
PATHS = {1: "/sbin/launchd", 100: SESSION, 101: SESSION, 102: "/bin/zsh", 103: PYTHON}


def check(pid, tree=SSH_TREE, paths=PATHS):
    return peer.started_by_sshd(pid, table=lambda: tree, path_of=paths.get)


def test_a_client_below_a_root_sshd_is_allowed():
    assert check(103)


def test_a_local_process_is_refused():
    tree = {1: (0, 0), 50: (1, 501), 51: (50, 501), 52: (51, 501)}
    paths = {1: "/sbin/launchd", 50: "/System/Applications/Utilities/Terminal.app", 51: "/bin/zsh", 52: PYTHON}
    assert not check(52, tree, paths)


def test_a_sshd_the_user_runs_themselves_does_not_count():
    tree = {1: (0, 0), 60: (1, 501), 61: (60, 501), 62: (61, 501)}
    paths = {1: "/sbin/launchd", 60: SSHD, 61: SESSION, 62: PYTHON}
    assert not check(62, tree, paths)


def test_a_root_process_that_only_calls_itself_sshd_does_not_count():
    # The path comes from the kernel; a renamed copy elsewhere is not a system sshd.
    tree = {1: (0, 0), 70: (1, 0), 71: (70, 501)}
    paths = {1: "/sbin/launchd", 70: "/tmp/sshd", 71: PYTHON}
    assert not check(71, tree, paths)


def test_the_process_itself_is_not_its_own_ancestor():
    # A client that IS sshd (pid 100) has no sshd above it.
    assert not check(100)


def test_unknown_pid_none_and_a_broken_process_table_are_refused():
    assert not check(None)
    assert not check(0)
    assert not check(999)

    def boom():
        raise OSError("ps missing")
    assert not peer.started_by_sshd(103, table=boom, path_of=PATHS.get)


def test_a_loop_in_the_parent_chain_ends():
    tree = {10: (11, 501), 11: (10, 501)}
    assert peer.ancestors(10, tree) == [11]
    assert not check(10, tree, {})


def test_the_kernel_reports_the_peer_pid():
    a, b = socket.socketpair(socket.AF_UNIX)
    try:
        assert peer.peer_pid(a) == os.getpid()
    finally:
        a.close()
        b.close()


@pytest.mark.skipif(sys.platform != "darwin", reason="the check for sshd is only used on macOS")
def test_the_real_process_table_and_paths_are_readable():
    table = peer.process_table()
    assert os.getpid() in table
    assert table[os.getpid()][1] == os.getuid()
    assert peer.executable_path(os.getpid())
