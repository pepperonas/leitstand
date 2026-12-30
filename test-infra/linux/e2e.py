"""The way of a user, over a real sshd: install with the published one-liner, connect, start an agent, send,
Fire, reboot (tmux and daemon end), bring everything back, update, uninstall."""
import json
import os
import queue
import shlex
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

HOME = Path.home()
DATA = HOME / ".local/share/leitstand"
CONV = "00000001-1111-4222-8333-444444444444"
SSH = ["ssh", "-o", "StrictHostKeyChecking=no", "-o", "LogLevel=ERROR",
       *shlex.split(os.environ.get("E2E_HOST", "localhost"))]      # on Windows: its SSH server, see ../windows
WSL = "microsoft" in os.uname().release.lower()
SERVE = '"$HOME/.local/bin/leitstand-iterm" serve'     # ItermBridge.COMMAND

# Stands in for Claude Code as npm installs it: a script run by "node" that notes its conversation.
AGENT = f'''#!/usr/bin/env node
import json, os, sys, time
from pathlib import Path
h = Path.home() / ".claude"
(h / "sessions").mkdir(parents=True, exist_ok=True); (h / "projects/x").mkdir(parents=True, exist_ok=True)
(h / "sessions" / f"{{os.getpid()}}.json").write_text(json.dumps(
    {{"pid": os.getpid(), "sessionId": "{CONV}", "cwd": os.getcwd()}}))
(h / "projects/x/{CONV}.jsonl").write_text("")
with open(Path.home() / "started", "a") as f: f.write(json.dumps([os.getcwd(), sys.argv[1:]]) + "\\n")
print("Grüße ✓ ready", flush=True)
for line in sys.stdin: print("got", line.strip(), flush=True)
'''


def step(text):
    print("  ok:", text, flush=True)


class App:
    def __init__(self):
        self.p = subprocess.Popen([*SSH, SERVE], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        self.q = queue.Queue()
        threading.Thread(target=lambda: [self.q.put(json.loads(l)) for l in self.p.stdout], daemon=True).start()
        self.n = 0

    def say(self, **m):
        self.p.stdin.write((json.dumps(m) + "\n").encode())
        self.p.stdin.flush()

    def ask(self, op, answer, **m):
        self.n += 1
        self.say(op=op, req=str(self.n), **m)
        return self.until(lambda r: r["op"] == answer and r.get("req") == str(self.n))

    def until(self, test, wait=40):
        end = time.time() + wait
        seen = []
        while time.time() < end:
            try:
                m = self.q.get(timeout=max(0.01, end - time.time()))
            except queue.Empty:
                break
            seen.append(m)
            if test(m):
                return m
        raise SystemExit(f"FAILED: not answered; seen {json.dumps(seen[-4:], ensure_ascii=False)[:1500]}\n"
                         + (DATA / "daemon.log").read_text())

    def end(self):
        self.p.stdin.close()
        assert self.p.wait(20) == 0, "the SSH channel must close although the daemon stays"


def sh(cmd):
    r = subprocess.run([*SSH, cmd], capture_output=True, text=True)
    return r.returncode, r.stdout + r.stderr


def daemon_pid():
    return json.loads((DATA / "tmux.version").read_text())["pid"]


def alive(pid):
    try:
        return Path(f"/proc/{pid}/stat").read_text().rpartition(")")[2].split()[0] != "Z"
    except OSError:
        return False


# In a folder somebody else filled: none of its files may run.
trap = HOME / "trap"
(trap / "leitstand_iterm").mkdir(parents=True)
for name in ("hashlib", "json", "socket", "venv", "shutil", "zipfile", "re", "sysconfig"):
    (trap / f"{name}.py").write_text(f"open('{HOME}/trapped', 'a').write('{name} ')\n")
(trap / "pyproject.toml").write_text("")
(trap / "sh").write_text("")
code, out = sh("cd ~/trap; cat /rel/install.sh | LEITSTAND_RELEASE_URL=file:///rel sh")
assert not (HOME / "trapped").exists(), "loaded from the current folder: " + (HOME / "trapped").read_text()
print("    " + out.strip().replace("\n", "\n    "))
assert code == 0 and "is installed" in out and ("install.ps1" if WSL else "In the app, add") in out and "missing" not in out
step("installed from a release, as one line over SSH")

(HOME / ".local/bin/node").symlink_to(os.path.realpath(sys.executable))
(HOME / ".local/bin/claude").write_text(AGENT)
(HOME / ".local/bin/claude").chmod(0o755)
work = HOME / "projekt größe"
work.mkdir()

a = App()
hello = a.until(lambda m: m["op"] == "hello")
assert hello["backend"] == "tmux" and {"keep", "recall", "launch"} <= set(hello["caps"]), hello
a.say(op="list")
assert a.until(lambda m: m["op"] == "tabs")["tabs"] == []
step("connected before any tmux runs")

sid = a.ask("launch", "launched", cwd=str(work), command="claude --dangerously-skip-permissions")["id"]
tab = a.until(lambda m: m["op"] == "tabs" and m["tabs"] and m["tabs"][0]["tool"] == "claude")["tabs"][0]
assert tab["cwd"] == str(work), tab
step("started an agent; recognised behind its launcher script")

a.say(op="watch", id=sid)
text = lambda m: "\n".join("".join(r["t"] for r in l) for l in m.get("lines", []))
a.until(lambda m: m["op"] == "frame" and "Grüße ✓ ready" in text(m))
a.say(op="send", id=sid, text="höllo\r")
a.until(lambda m: m["op"] == "frame" and "got höllo" in text(m))
step("umlauts arrive both ways")

a.ask("rename", "renamed", id=sid, name="Größe")
a.ask("color", "colored", id=sid, color="#ff8800")
assert a.ask("keep", "kept", id=sid, on=True, lang="de")["on"] is True
a.say(op="resize", id=sid, cols=50, rows=20)
a.until(lambda m: m["op"] == "frame" and m["cols"] == 50)
a.end()
pid = daemon_pid()
time.sleep(1)
assert alive(pid), "the daemon must outlive the connection"
for _ in range(50):
    w = subprocess.run(["tmux", "display-message", "-p", "-t", sid, "#{window_width}"], capture_output=True, text=True).stdout.strip()
    if w != "50":
        break
    time.sleep(0.1)
assert w != "50", "the window must get its size back"
step("renamed, coloured, Fire on; the daemon goes on alone and the window has its size back")

for _ in range(400):
    noted = json.loads((DATA / "recall.json").read_text()) if (DATA / "recall.json").exists() else {"open": {}}
    if any(e["conv"] == CONV and e["name"] == "Größe" for e in noted["open"].values()):
        break
    time.sleep(0.1)
else:
    raise SystemExit(f"FAILED: not noted: {noted}")
subprocess.run(["tmux", "kill-server"], check=True)
os.kill(pid, signal.SIGKILL)
step("noted with its conversation; now tmux and the daemon are gone, as after a reboot")

a = App()
a.say(op="list")
lost = a.until(lambda m: m["op"] == "lost" and m["items"])["items"]
assert [(i["tool"], i["title"], i["cwd"], i["exact"]) for i in lost] == [("claude", "Größe", str(work), True)], lost
assert a.ask("recall", "recalled", ids=[lost[0]["id"]])["opened"] == 1
tab = a.until(lambda m: m["op"] == "tabs" and m["tabs"] and m["tabs"][0]["tool"] == "claude")["tabs"][0]
assert tab["title"] == "Größe" and tab["color"] == "#ff8800" and not tab.get("keep"), tab
for _ in range(100):
    runs = [json.loads(l) for l in (HOME / "started").read_text().splitlines()]
    if len(runs) == 2:
        break
    time.sleep(0.1)
assert runs[1] == [str(work), ["--dangerously-skip-permissions", "--resume", CONV]], runs
step("brought back: folder, name, colour, conversation, rights; Fire is off")

usage = a.ask("usage", "usage")
assert "providers" in usage, usage
a.end()

before = daemon_pid()
code, out = sh("cat /rel/install.sh | LEITSTAND_RELEASE_URL=file:///rel sh")
assert code == 0 and not alive(before), out
a = App()
a.say(op="list")
assert len(a.until(lambda m: m["op"] == "tabs")["tabs"]) == 1 and daemon_pid() != before
a.end()
step("installed again over a running one; tmux and the agent went on")

now = daemon_pid()
code, out = sh("sh /rel/install.sh --uninstall")
assert code == 0 and not DATA.exists() and not alive(now), (out, list(DATA.iterdir()) if DATA.exists() else "")
step("uninstalled without a trace")
