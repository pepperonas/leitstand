#!/bin/sh
# Install leitstand-iterm for the current user. Idempotent: run it again to
# update. Touches only ~/.local/share/leitstand/venv, ~/.local/bin/leitstand-iterm
# and the LaunchAgent ~/Library/LaunchAgents/io.celox.leitstand-iterm.plist.
#
#   mac/install.sh               install or update, (re)start the daemon
#   mac/install.sh --uninstall   stop the daemon, remove launcher, LaunchAgent and venv
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
DATA="$HOME/.local/share/leitstand"
VENV="$DATA/venv"
BIN="$HOME/.local/bin"
LAUNCHER="$BIN/leitstand-iterm"
PYTHON=${PYTHON:-python3}
LABEL=io.celox.leitstand-iterm
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
LOG="$HOME/Library/Logs/leitstand-iterm.log"
DOMAIN="gui/$(id -u)"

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

if [ "${1:-}" = "--uninstall" ]; then
    stop_agent
    rm -f "$PLIST" "$LAUNCHER"
    rm -rf "$VENV"
    rm -f "$DATA/iterm.sock"
    echo "uninstalled (log kept: $LOG)"
    exit 0
fi

# A Homebrew Python upgrade leaves a venv with a dangling interpreter: rebuild it.
if [ -x "$VENV/bin/python" ] && ! "$VENV/bin/python" -c 'import sys' >/dev/null 2>&1; then
    echo "venv interpreter is broken, rebuilding $VENV"
    rm -rf "$VENV"
fi
if [ ! -x "$VENV/bin/python" ]; then
    mkdir -p "$DATA"
    "$PYTHON" -m venv "$VENV"
fi
chmod 700 "$DATA"

"$VENV/bin/python" -m pip install --quiet --disable-pip-version-check --upgrade "$HERE"

mkdir -p "$BIN"
TMP="$LAUNCHER.tmp.$$"
cat > "$TMP" <<LAUNCH
#!/bin/sh
exec "\$HOME/.local/share/leitstand/venv/bin/python" -m leitstand_iterm "\$@"
LAUNCH
chmod 755 "$TMP"
mv -f "$TMP" "$LAUNCHER"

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

stop_agent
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
