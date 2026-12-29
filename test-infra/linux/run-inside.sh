#!/bin/sh
# In the container, as root: /src is mac/ (read-only), /rel holds a release (wheel, SHA256SUMS.txt, install.sh).
set -e
. /etc/os-release
echo "=== $PRETTY_NAME, $(python3 -V), $(tmux -V), ps: $(command -v ps || echo none)"
H=$(getent passwd dev | cut -d: -f6)
mkdir -p "$H/.ssh"
ssh-keygen -q -t ed25519 -N '' -f "$H/.ssh/id_ed25519"
cp "$H/.ssh/id_ed25519.pub" "$H/.ssh/authorized_keys"
for f in .bashrc .profile; do echo 'export PATH="$HOME/.local/bin:$PATH"' >> "$H/$f"; done
chown -R dev "$H"; chmod 700 "$H/.ssh"; chmod 600 "$H/.ssh/authorized_keys"
$(command -v sshd || echo /usr/sbin/sshd)
cp -r /src /tmp/src && rm -rf /tmp/src/.venv && chown -R dev /tmp/src
rc=0
su dev -c 'cd /tmp/src && python3 -m pytest -q --tb=short -p no:cacheprovider' >/tmp/pytest.log 2>&1 || rc=$?
tail -"${LINES_SHOWN:-3}" /tmp/pytest.log
[ "$rc" = 0 ] || { grep -E "^E  |^(FAILED|ERROR)|^tests/.*: in" /tmp/pytest.log | sort | uniq -c | sort -rn | head -40; }
su dev -c 'python3 /t/e2e.py' || rc=1
exit "$rc"
