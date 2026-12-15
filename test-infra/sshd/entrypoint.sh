#!/bin/sh
set -e
: "${AUTHORIZED_KEY:?AUTHORIZED_KEY is required}"
printf '%s\n' "$AUTHORIZED_KEY" > /home/leitstand/.ssh/authorized_keys
chown leitstand:leitstand /home/leitstand/.ssh/authorized_keys
chmod 600 /home/leitstand/.ssh/authorized_keys
# Host keys live in the volume mounted at /hostkeys so they survive container re-creation.
mkdir -p /hostkeys
for t in ed25519 rsa; do
  [ -f /hostkeys/ssh_host_${t}_key ] || ssh-keygen -q -t "$t" -N '' -f /hostkeys/ssh_host_${t}_key
done
exec /usr/sbin/sshd -D -e -h /hostkeys/ssh_host_ed25519_key -h /hostkeys/ssh_host_rsa_key
