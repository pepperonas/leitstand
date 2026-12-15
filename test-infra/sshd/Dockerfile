FROM alpine:3.20
RUN apk add --no-cache openssh-server openssh-sftp-server tmux bash
# Key auth only. A locked account (no password hash) is refused by sshd, so set a random unusable password.
RUN adduser -D -s /bin/bash leitstand \
 && echo "leitstand:$(head -c 32 /dev/urandom | base64)" | chpasswd \
 && mkdir -p /home/leitstand/.ssh && chmod 700 /home/leitstand/.ssh \
 && chown leitstand:leitstand /home/leitstand/.ssh
RUN printf '%s\n' \
  'PasswordAuthentication no' \
  'KbdInteractiveAuthentication no' \
  'PermitRootLogin no' \
  'PubkeyAuthentication yes' \
  'AllowUsers leitstand' \
  'AcceptEnv LANG LC_*' \
  > /etc/ssh/sshd_config.d/leitstand.conf
ENV LANG=C.UTF-8 LC_ALL=C.UTF-8
# sshd sessions do not inherit container ENV; set it for login shells.
RUN printf 'export LANG=C.UTF-8\nexport LC_ALL=C.UTF-8\n' > /etc/profile.d/utf8.sh \
 && printf 'export LANG=C.UTF-8\nexport LC_ALL=C.UTF-8\n' > /home/leitstand/.bashrc \
 && printf '[ -f ~/.bashrc ] && . ~/.bashrc\n' > /home/leitstand/.profile \
 && chown leitstand:leitstand /home/leitstand/.bashrc /home/leitstand/.profile
COPY entrypoint.sh /entrypoint.sh
RUN chmod +x /entrypoint.sh
EXPOSE 22
ENTRYPOINT ["/entrypoint.sh"]
