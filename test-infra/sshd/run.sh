#!/bin/sh
# Starts the test sshd on host port 2222. Usage: AUTHORIZED_KEY="ssh-ed25519 AAAA..." ./run.sh
# Host keys persist in the named volume leitstand-sshd-hostkeys (same key on every re-run);
# `docker volume rm leitstand-sshd-hostkeys` to get new ones.
set -e
cd "$(dirname "$0")"
command -v docker >/dev/null 2>&1 || { echo "error: docker not found in PATH" >&2; exit 1; }
docker info >/dev/null 2>&1 || { echo "error: docker daemon not reachable (start Docker Desktop)" >&2; exit 1; }
: "${AUTHORIZED_KEY:?set AUTHORIZED_KEY to a public key line}"
docker build -q -t leitstand-sshd . >/dev/null
docker rm -f leitstand-sshd >/dev/null 2>&1 || true
docker run -d --name leitstand-sshd -p 2222:22 \
  -v leitstand-sshd-hostkeys:/hostkeys \
  -e AUTHORIZED_KEY="$AUTHORIZED_KEY" leitstand-sshd >/dev/null
i=0
until ssh-keyscan -p 2222 localhost 2>/dev/null | grep -q ssh-; do
  i=$((i + 1))
  if [ "$i" -gt 30 ]; then
    echo "error: sshd did not answer on localhost:2222 within 15 s" >&2
    docker logs leitstand-sshd >&2 || true
    exit 1
  fi
  sleep 0.5
done
echo "sshd on localhost:2222 (user leitstand)"
