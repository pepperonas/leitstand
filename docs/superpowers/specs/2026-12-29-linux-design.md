# Linux as good as the Mac

**Why:** a friend tests Leitstand on Linux. There, Fire and restoring sessions were missing, the app
showed an install command with the author's own folder, and nothing had run on a real Linux system.

**Goal:** the same features as on the Mac, one command to install, no root, any common distribution.
**Not:** agents outside tmux (nothing can read their screen), a graphical Linux app, Windows.

## Approaches

1. *A systemd user unit.* Needs lingering, has its own PATH and locale, kills a tmux server it started
   unless told otherwise, and does not exist on Alpine, in containers or in older WSL.
2. *A background process that `serve` starts itself* (chosen). Works everywhere the same. After a reboot it
   starts with the app's next connection; nothing is lost by that, because what was open is on disk.
3. *Everything in the SSH session, as before.* Cannot remember or ask anything while no app is connected.

## Parts

- `linux.py`: `serve` finds the daemon on its socket, replaces one of another version, starts one if there
  is none, and falls back to working in its own process.
- The daemon's socket takes every process of the user (0600): tmux's own socket is just as open to them, so
  the check for sshd would protect nothing and would refuse Tailscale SSH and dropbear.
- "tmux was restarted" is seen by the server's pid and start time. Pane ids start at %0 again under a new
  server, so an id only counts under the server it was seen under, for restoring and for Fire.
- Processes are read from `/proc`: `ps` is missing on minimal Debian and different on Alpine.
- Install: `install.sh` from the release, fetches the wheel, checks its SHA-256 and unpacks it. Needs
  `python3` and `tmux` only (no pip, no python3-venv).
- Tests: the helper suite and an end-to-end run over a real sshd, in containers of several distributions.
