#!/bin/sh
# Install the Leitstand helper for the current user, on a Mac or on Linux. No root needed.
#
#   curl -fsSL https://github.com/pepperonas/leitstand/releases/latest/download/install.sh | sh
#   mac/install.sh               the same from a clone of the repository (installs that code)
#   … --uninstall                stop the helper and remove it
#
# Run it again to update. It touches only ~/.local/share/leitstand, ~/.local/bin/leitstand-iterm and,
# on macOS, the LaunchAgent ~/Library/LaunchAgents/io.celox.leitstand-iterm.plist.
#
# Python always runs with -I: without it, a json.py in the folder this is started from would be loaded.
#
# macOS: a LaunchAgent holds the connection to iTerm2. Linux: the helper drives tmux and needs only python3
# and tmux; it starts in the background when the app connects.
set -eu

DATA="$HOME/.local/share/leitstand"
VENV="$DATA/venv"
BIN="$HOME/.local/bin"
LAUNCHER="$BIN/leitstand-iterm"
PYTHON=${PYTHON:-python3}
LABEL=io.celox.leitstand-iterm
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
LOG="$HOME/Library/Logs/leitstand-iterm.log"
DOMAIN="gui/$(id -u)"
OS=$(uname -s)
RELEASE=${LEITSTAND_RELEASE_URL:-https://github.com/pepperonas/leitstand/releases/latest/download}

die() {
    echo "error: $*" >&2
    exit 1
}

stop_agent() {
    # Not loaded is fine. bootout can return before launchd has forgotten the job, and a
    # bootstrap right after it then fails ("Input/output error"): wait until it is gone.
    launchctl bootout "$DOMAIN/$LABEL" >/dev/null 2>&1 || true
    i=0
    while launchctl print "$DOMAIN/$LABEL" >/dev/null 2>&1 && [ $i -lt 50 ]; do
        sleep 0.2
        i=$((i + 1))
    done
}

# How to install a package here ($1: Debian's name, $2: the others').
hint() {
    if command -v apt-get >/dev/null 2>&1; then echo "sudo apt install $1"
    elif command -v dnf >/dev/null 2>&1; then echo "sudo dnf install $2"
    elif command -v pacman >/dev/null 2>&1; then echo "sudo pacman -S $2"
    elif command -v zypper >/dev/null 2>&1; then echo "sudo zypper install $2"
    elif command -v apk >/dev/null 2>&1; then echo "sudo apk add $2"
    else echo "install $2 with your package manager"
    fi
}

remove_state() {
    rm -f "$DATA/iterm.sock" "$DATA/control.sock" "$DATA/tmux.sock" "$DATA/tmux.lock" "$DATA/tmux.version" "$DATA/daemon.log" \
        "$DATA/keep.json" "$DATA/recall.json" "$DATA/recall.before.json" "$DATA/keep-tmux.json" "$DATA/recall-tmux.json" \
        "$DATA/ledger.db" "$DATA/ledger.db-wal" "$DATA/ledger.db-shm" "$DATA/ledger.lock" \
        "$DATA/recall-tmux.before.json" "$DATA/usage-history.json" "$DATA/claude-last.json"
    rm -rf "$DATA/Leitstand Unlock.app"
    rmdir "$DATA" 2>/dev/null || true
}

uninstall() {
    if [ "$OS" = Darwin ]; then
        stop_agent
        rm -f "$PLIST"
    elif [ -x "$LAUNCHER" ]; then
        "$LAUNCHER" stop >/dev/null 2>&1 || true
    fi
    rm -f "$LAUNCHER"
    rm -rf "$VENV"
    remove_state
    if [ "$OS" = Darwin ]; then echo "uninstalled (log kept: $LOG)"; else echo "uninstalled"; fi
}

# Fetches the helper of the newest release into $1, checked against the release's SHA256SUMS.txt.
fetch() {
    "$PYTHON" -I - "$RELEASE" "$1" <<'PY'
import hashlib, re, sys, urllib.request
base, folder = sys.argv[1:]
def get(name):
    with urllib.request.urlopen(base + "/" + name, timeout=60) as r:
        return r.read()
try:
    rows = re.findall(r"(?m)^([0-9a-f]{64})\s+\*?(leitstand_iterm-\d+\.\d+\.\d+-py3-none-any\.whl)$",
                      get("SHA256SUMS.txt").decode())
    if len(rows) != 1:
        sys.exit("the release has no single helper package")
    digest, name = rows[0]
    body = get(name)
except OSError as e:
    sys.exit("download failed: %s" % e)
if hashlib.sha256(body).hexdigest() != digest:
    sys.exit("the download does not match its checksum")
with open(folder + "/" + name, "wb") as f:
    f.write(body)
PY
}

write_launcher() {
    mkdir -p "$BIN"
    TMP="$LAUNCHER.tmp.$$"
    cat > "$TMP" <<'LAUNCH'
#!/bin/sh
exec "$HOME/.local/share/leitstand/venv/bin/python" -I -m leitstand_iterm "$@"
LAUNCH
    chmod 755 "$TMP"
    mv -f "$TMP" "$LAUNCHER"
}

install_linux() {
    # Without pip: Debian and Ubuntu ship it (and what `venv` needs for it) in extra packages.
    if [ ! -x "$VENV/bin/python" ]; then
        "$PYTHON" -I -m venv --without-pip "$VENV" || die "python3 could not create $VENV: $(hint python3-venv python3)"
    fi
    if [ -n "$SOURCE" ]; then
        "$VENV/bin/python" -I - "$SOURCE" <<'PY'
import shutil, sys, sysconfig
from pathlib import Path
site = Path(sysconfig.get_path("purelib"))
shutil.rmtree(site / "leitstand_iterm", ignore_errors=True)
shutil.copytree(Path(sys.argv[1]) / "leitstand_iterm", site / "leitstand_iterm",
                ignore=shutil.ignore_patterns("__pycache__"))
PY
    else
        "$VENV/bin/python" -I - "$WHEELS" <<'PY'
import shutil, sys, sysconfig, zipfile
from pathlib import Path
site = Path(sysconfig.get_path("purelib"))
wheel, = Path(sys.argv[1]).glob("*.whl")
with zipfile.ZipFile(wheel) as z:
    names = [n for n in z.namelist() if n.startswith("leitstand_iterm/") and ".." not in n.split("/")]
    shutil.rmtree(site / "leitstand_iterm", ignore_errors=True)
    z.extractall(site, names)
PY
    fi
    # Left by an older helper that was installed with pip; it would name the wrong version.
    rm -rf "$VENV"/lib/python*/site-packages/leitstand_iterm-*.dist-info
    write_launcher
    VERSION=$("$LAUNCHER" --version) || die "the helper does not start"
    # The next connection of the app starts the new one.
    "$LAUNCHER" stop || true

    echo "Leitstand helper $VERSION is installed: $LAUNCHER"
    if command -v tmux >/dev/null 2>&1; then
        echo "  tmux: $(tmux -V)"
    else
        echo "  tmux is missing. Leitstand shows what runs in tmux: $(hint tmux tmux)"
    fi
    if grep -qi microsoft /proc/version 2>/dev/null; then       # Linux inside Windows: the phone comes in there
        [ -n "${LEITSTAND_FROM_WINDOWS:-}" ] || {
            echo "This is WSL. To let the phone in, run this on Windows, in PowerShell as administrator:"
            echo "  irm https://github.com/pepperonas/leitstand/releases/latest/download/install.ps1 | iex"
        }
        return
    fi
    SSHD=openssh        # Arch, openSUSE, Alpine
    if command -v dnf >/dev/null 2>&1; then SSHD=openssh-server; fi
    if ! "$PYTHON" -I -c 'import socket; socket.create_connection(("127.0.0.1", 22), 2).close()' 2>/dev/null; then
        echo "  Nothing answers on port 22. The app connects over SSH: $(hint openssh-server "$SSHD")"
        echo "  (then start it, e.g. sudo systemctl enable --now ssh   or   sshd)"
    fi
    ADDR=$("$PYTHON" -I -c 'import socket
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
s.connect(("192.0.2.1", 9))
print(s.getsockname()[0])' 2>/dev/null) || ADDR=$(uname -n)
    echo "In the app, add this computer: address $ADDR, user $(id -un)."
    echo "Start your agents inside tmux (or from the app): only those can be shown."
}

install_mac() {
    # Stop the KeepAlive LaunchAgent before rebuilding or upgrading the venv.
    stop_agent
    if [ ! -x "$VENV/bin/python" ]; then
        "$PYTHON" -I -m venv "$VENV"
    fi
    if [ -n "$SOURCE" ]; then PACKAGE=$SOURCE; else PACKAGE=$(echo "$WHEELS"/*.whl); fi
    "$VENV/bin/python" -I -m pip install --quiet --disable-pip-version-check --upgrade "$PACKAGE"
    write_launcher

    # The daemon runs in the GUI session (Aqua), where iTerm2's AppleScript
    # authentication works; the app's `serve` over SSH only talks to its socket.
    mkdir -p "$(dirname "$PLIST")" "$(dirname "$LOG")"
    TMP="$PLIST.tmp.$$"
    cat > "$TMP" <<PLISTEOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key>
    <string>$LABEL</string>
    <key>ProgramArguments</key>
    <array>
        <string>$VENV/bin/python</string>
        <string>-m</string>
        <string>leitstand_iterm</string>
        <string>daemon</string>
    </array>
    <key>RunAtLoad</key>
    <true/>
    <key>KeepAlive</key>
    <true/>
    <key>LimitLoadToSessionType</key>
    <string>Aqua</string>
    <key>ProcessType</key>
    <string>Interactive</string>
    <key>StandardOutPath</key>
    <string>$LOG</string>
    <key>StandardErrorPath</key>
    <string>$LOG</string>
</dict>
</plist>
PLISTEOF
    plutil -lint "$TMP" >/dev/null
    mv -f "$TMP" "$PLIST"

    i=0
    until launchctl bootstrap "$DOMAIN" "$PLIST" 2>/dev/null; do
        i=$((i + 1))
        if [ $i -ge 10 ]; then
            launchctl bootstrap "$DOMAIN" "$PLIST"  # once more, with its error message
            exit 1
        fi
        sleep 0.5
    done
    echo "installed: $LAUNCHER ($("$LAUNCHER" --version)), daemon $LABEL (log: $LOG)"
}

# Everything in functions, called on the last line: a download cut short runs nothing.
main() {
    if [ $# -gt 1 ] || { [ $# -eq 1 ] && [ "$1" != "--uninstall" ]; }; then
        echo "usage: install.sh [--uninstall]" >&2
        exit 2
    fi
    if [ "${1:-}" = "--uninstall" ]; then
        uninstall
        exit 0
    fi
    case "$OS" in
        Darwin | Linux) ;;
        *) die "$OS is not supported (macOS and Linux are)" ;;
    esac
    [ "$(id -u)" != 0 ] || echo "note: installing for root. Agents of another user will not be shown; run this as that user." >&2
    command -v "$PYTHON" >/dev/null 2>&1 || die "python3 is missing: $(hint python3 python3)"
    "$PYTHON" -I -c 'import sys; sys.exit(sys.version_info < (3, 9))' \
        || die "Python 3.9 or newer is needed, this is $("$PYTHON" -V 2>&1). Name another one: PYTHON=python3.12 sh install.sh"

    # Beside the source: install that. Piped into sh, or alone: the newest release.
    SOURCE=""
    WHEELS=""
    if [ "$(basename "$0")" = install.sh ] && [ -f "$0" ]; then      # not a file "sh" lying around
        HERE=$(cd "$(dirname "$0")" && pwd)
        if [ -f "$HERE/pyproject.toml" ] && [ -d "$HERE/leitstand_iterm" ]; then SOURCE=$HERE; fi
    fi
    if [ -z "$SOURCE" ]; then
        WHEELS=$(mktemp -d)
        trap 'rm -rf "$WHEELS"' EXIT
        fetch "$WHEELS" || die "nothing was changed"
    fi

    mkdir -p "$DATA"
    chmod 700 "$DATA"
    # A Python upgrade can leave a venv with a dangling interpreter: rebuild it.
    if [ -e "$VENV" ] && ! "$VENV/bin/python" -I -c 'import sys' >/dev/null 2>&1; then
        echo "venv interpreter is broken, rebuilding $VENV"
        rm -rf "$VENV"
    fi
    if [ "$OS" = Darwin ]; then install_mac; else install_linux; fi
}

main "$@"
