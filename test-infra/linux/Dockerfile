# /run/tmux on openSUSE: systemd creates it on a real system.
# One Linux system as a user has it: python3, tmux, sshd, and no `ps` or pip where the distribution leaves them out.
ARG BASE=debian:12
FROM ${BASE}
RUN set -e; \
  if command -v apt-get >/dev/null; then \
    apt-get update -q && DEBIAN_FRONTEND=noninteractive apt-get install -qy --no-install-recommends \
      python3 python3-pytest tmux openssh-server openssh-client git; \
  elif command -v dnf >/dev/null; then \
    dnf install -qy python3 tmux openssh-server openssh-clients git && \
      (dnf install -qy python3-pytest || (dnf install -qy python3-pip && python3 -m pip install -q pytest)); \
  elif command -v zypper >/dev/null; then \
    zypper -q install -y python3 python3-pytest tmux openssh git gawk && \
    mkdir -m 1777 /run/tmux; \
  elif command -v pacman >/dev/null; then \
    pacman -Syu -q --noconfirm python python-pytest tmux openssh git >/dev/null; \
  elif command -v apk >/dev/null; then \
    apk add -q python3 py3-pytest tmux openssh bash git; \
  fi
RUN (useradd -m -s /bin/bash dev 2>/dev/null || adduser -D dev) \
  && echo "dev:$(head -c 32 /dev/urandom | base64)" | chpasswd \
  && ssh-keygen -A && mkdir -p /run/sshd && rm -f /run/nologin /etc/nologin
COPY e2e.py run-inside.sh /t/
CMD ["sh", "/t/run-inside.sh"]
