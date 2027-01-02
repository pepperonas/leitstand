---
name: get-leitstand
description: Download, verify and install the newest Leitstand APK — the free, open-source Android SSH terminal that mirrors the iTerm2 tabs of your Mac so you can watch and answer coding agents. Use when someone asks for the app, its latest version, a download link, or how to check the APK is genuine.
license: MIT
---

# Get Leitstand

Leitstand is a free, open-source (MIT) SSH terminal for Android 8 and later. It connects to your own machines over SSH, with Ed25519 or RSA keys sealed under a key in the Android Keystore, and displays live host resources (CPU, RAM, disk, sparkline chart and top processes) right on each host card. With a small helper on macOS, Linux or Windows (WSL) it mirrors iTerm2 tabs or tmux windows with each tool's official logo (Claude Code, Codex, Antigravity, shell) and state (waiting, running, done), with optional notifications you can reply to directly. You can watch a tab, type into it, take photos or send images, files and voice recordings, scroll back through 1000 lines, start or restore agents after a restart, control and unlock a Mac, track your history of tokens, cost at API prices and lines of code with auto-updating dated prices, and back up your data to a file or your own computers. There is no server of ours in between: the phone speaks SSH directly to your machine. No account, no ads, no tracking; the optional daily update check asks leitstand.celox.io/latest.json (and /prices.json when opening history) without any device identifier.

## 1. Find the newest release

`GET https://leitstand.celox.io/latest.json` returns `version`, `published`, `notes` and `assets[]`, each with `target`,
`name`, `url`, `size` (bytes) and `sha256`. It is refreshed from GitHub Releases every 15 minutes. On the
page itself, browsers with WebMCP expose the same data as the tools `get_latest_release`,
`get_download_url` and `get_checksums`.

## 2. Download

- Stable link, always the newest file for the visitor's platform: <https://leitstand.celox.io/download>
- APK: <https://leitstand.celox.io/download/android> — Android 8+

## 3. Verify

- The file's SHA-256 must equal the matching `assets[].sha256` in `latest.json`.
- Signing certificate SHA-256: `360105720de2a02073da97d35ce9bb6b03cd0ca04b7060d984275cbcc90eab1c`
- Every release is signed with the same key. Compare with `apksigner verify --print-certs`.

## 4. Install

1. Download the APK and allow your browser or file manager to install unknown apps once. Android 8 or later.
2. Create a key in the app and add its public line to `~/.ssh/authorized_keys` on your machine. Add the host in Settings → Add host and confirm its fingerprint on the first connection.
3. The helper is optional for SSH. For tabs on Mac, enable the iTerm2 Python API under Settings → General → Magic. Linux needs an SSH server, tmux and python3; Leitstand shows what runs in tmux. **Terminal command · macOS or Linux** `curl -fsSL https://github.com/pepperonas/leitstand/releases/latest/download/install.sh | sh` **PowerShell command · Windows, as administrator** `irm https://github.com/pepperonas/leitstand/releases/latest/download/install.ps1 | iex` **Prompt for Claude Code or Codex · macOS** `Install the Leitstand helper on this Mac: clone https://github.com/pepperonas/leitstand to ~/leitstand, read mac/README.md, run mac/install.sh and check that the LaunchAgent io.celox.leitstand-iterm is running.`

## Limits

- Not on Google Play; distributed as a signed APK on this page and on GitHub Releases. Android 8 or later.
- Needs your own machine reachable over SSH. Away from home that takes a way in, for example a mesh VPN such as Tailscale.
- The tab list, the mirror and starting agents need either a Mac with iTerm2, its Python API switched on and the Leitstand helper running (the Mac has to be awake), or Linux with tmux and the helper, or Windows with the same inside WSL 2 (agents outside WSL cannot be shown).
- The mirror preserves the desktop grid. Wide lines may require horizontal scrolling.
- The history shows the last 1000 lines, without search (long-press lines to copy them).
- Images need a POSIX shell on the remote machine; on Windows that is WSL. An image path is valid only on the machine where the SSH connection ends.
- Sending images, starting agents, the history view, answers from notifications, the changes view, widget, tile, app lock, tmux on Linux, Windows with WSL and installing an update are covered by unit tests but have not all been tried on a real phone yet.

More: [product page](https://leitstand.celox.io/) · [Markdown version](https://leitstand.celox.io/index.md) · [changelog](https://leitstand.celox.io/changelog.md) · [source](https://github.com/pepperonas/leitstand)
