# Security policy

Leitstand holds SSH keys and can type into terminals on your machines, so security reports matter.
Thank you for sending them.

## Supported versions

Only the latest release receives fixes. Please check that you are on it before reporting.

| Version | Supported |
|---|---|
| Latest release | yes |
| Older releases | no |

## Reporting a vulnerability

**Please do not open a public issue for a vulnerability.** Report it privately through GitHub's
[private security advisory](https://github.com/pepperonas/leitstand/security/advisories/new) for
this repository.

Please include:

- what is affected and what an attacker could do,
- steps to reproduce or a proof of concept,
- app version, Android version, and, for the iTerm2 bridge, the macOS and iTerm2 versions,
- logs or screenshots, with host names, addresses and keys removed.

You get an answer within a week. Once a fix is released, you are credited in the changelog unless
you prefer not to be.

## Verifying a release

Leitstand is installed as an APK from outside the Play Store, so the signature is what ties a file
to this project. Every release is signed with the same key:

```
Signing certificate SHA-256
360105720de2a02073da97d35ce9bb6b03cd0ca04b7060d984275cbcc90eab1c
```

Check a downloaded APK with `apksigner` from the Android SDK build tools:

```bash
apksigner verify --print-certs leitstand-vX.Y.Z.apk | grep SHA-256
```

A different value means the file was not built by this project's release workflow. Do not install
it. Each release also carries a `SHA256SUMS.txt` for the file itself, and the release workflow
refuses to publish an APK whose certificate differs from the value above. Android itself refuses
an update signed with a different key, and the in-app updater checks the published SHA-256 before
it hands a file to the installer.

## What Leitstand does to stay safe

- **Keys.** Private keys are stored in the app database, sealed with AES-256-GCM under a key in the
  Android Keystore that cannot be exported. They are never written unencrypted. Backups exclude the
  database and the key vault.
- **Host keys.** Trust on first use: the fingerprint is shown once and stored; a changed key or key
  type is refused with both fingerprints.
- **Mac helper.** It listens on a Unix socket in the user's folder (mode 0600), never on a network
  port, and is reached only through an SSH session you authenticated. Since helper 0.3.0 it checks
  the connecting process: only a client whose parent chain contains a root-owned system sshd is
  served (pid from the kernel, executable path from the kernel), so other programs running as you
  on the Mac cannot read or type into your tabs through it. It lists and enters folders
  only inside the user's home, also through symlinks, and refuses folder names and commands with
  control or format characters.
- **History of use.** The helper opens the agents' logs read-only and writes down sums, model names, names of project folders and
  hashes of counted entries, nothing that was said. The phone excludes that database from Android's backup and treats
  every number from the helper as untrusted input with bounds.
- **Backup files.** Written from a fixed list of fields; keys, passwords and host keys are not among them, and free text that looks like
  a secret is left out. Files are read as if a stranger had written them: size, depth, numbers and texts are bounded, and start
  commands are shown and need a tick each. Automatic copies are off by default, go only to a computer whose host
  key is known, and stop when its address changes.
- **Usage limits.** The helper reads Claude Code's sign-in from the keychain (Linux:
  `~/.claude/.credentials.json`) only to ask Anthropic's usage endpoint over HTTPS, keeps it in
  memory for that one request and never logs, stores or forwards it; the phone receives
  percentages and times only. Codex and Antigravity are read locally (their session logs and
  `agy usage`).
- **Mac control and unlock.** Screen, lock and volume run on their own Unix socket (`control.sock`,
  mode 0600, the same sshd peer check) and SSH channel, independent of iTerm2. Unlocking delegates
  typing to a separate signed helper (`Leitstand Unlock.app`) so macOS's Accessibility permission
  never goes to Python: it receives the password over a private socket (never as an argument),
  checks before every key that the screen is still locked, never stores or logs it, and never
  retries a wrong password. On the phone, an optionally saved Mac password is encrypted under a
  user-authenticated key in the Android Keystore (fingerprint or screen lock required before every
  use), excluded from Android's and Leitstand's backups, and bound to that host's user and address.
- **Linux helper.** On Linux (`leitstand-iterm serve`, tmux) the first connection starts a user
  background daemon on `~/.local/share/leitstand/tmux.sock` (mode 0600, no root, no network port).
  Every program of your user may connect to it, the same trust boundary as tmux's own socket.
- **Windows (WSL).** The phone's SSH key is restricted (`restrict,pty,command=…`) into WSL only and
  cannot open a Windows shell. A small wrapper (`limited.exe`) removes the Administrators group and
  special privileges before starting `wsl.exe`, so agents inside WSL do not run with Windows
  administrator rights.
- **Connection log.** Stays on the phone and is excluded from Android's and Leitstand's backups;
  it leaves the device only if you explicitly share it.
- **Answers from notifications.** The answer buttons require an unlocked phone
  (`setAuthenticationRequired`), and the lock screen shows only the notification's title. Before
  typing, the app reads the tab again and sends only if it is still waiting with the same question
  and choices (a fingerprint of both); otherwise nothing is typed. The receiver is not exported.
- **Changes view.** git runs read-only in the tab's folder with everything a repository could
  configure to start a program switched off: `core.fsmonitor`, `core.hooksPath`, `diff.external`,
  textconv, signature checks (`gpg.*.program`), submodules, and every configured clean/smudge
  filter by name. A repository with a filter name `-c` cannot override (it contains `=` or is
  empty) is not read. Missing objects are not fetched, so no transport a repository names is
  started. Tests with real repositories that try each of these check that nothing runs.
- **App lock.** Optional. Biometrics or the device credential after a minute in the background;
  while locked, no screen of the app is composed (dialogs included), and the Recents overview
  shows no content.
- **Widget and tile.** Numbers only, no host, folder or text. Both are exported because the
  system needs them: the widget hears only `APPWIDGET_UPDATE`, the tile can be bound only with
  `BIND_QUICK_SETTINGS_TILE`.
- **Images.** Only `content://` URIs from other apps are accepted from share intents, never files of
  the app itself. Uploads land in `~/.leitstand/uploads/` (folder 700, files 600).
- **Updates.** Only stable versions from `leitstand.celox.io/files/` or this repository's GitHub
  Releases, checked against size and SHA-256, then handed to Android's installer, which checks the
  signature against the installed app. While the update check is on, opening the history also asks
  `leitstand.celox.io/prices.json` for updated model prices at most once a day. Neither request
  carries a device identifier.
- **No telemetry.** No analytics, no crash reporting, no account.
- **Summary and prompt optimiser.** Both hand text of a session to an AI CLI on the computer. That text
  is untrusted (it may quote a web page or a repository), so the CLI runs without tools, from an empty
  folder and without the folder's settings; Antigravity keeps its own web search, which cannot be
  switched off. Known shapes of secrets are masked before the summary is written.
- **Paths and links in a session.** Terminal text is untrusted: only `http` and `https` links leave the
  app, nothing opens without a tap, and files are only read. The helper returns a pasted picture only
  when one log clearly belongs to the tab, and accepts PNG, JPEG, GIF and WebP.
- **Intents from other apps.** They can hand over images and nothing else: navigation routes in an
  intent's address or extras are removed, so no other app chooses a screen, host or file.

## Out of scope

- Agents started with their confirmation flags (`--dangerously-skip-permissions` and the like)
  change files and run commands without asking. That is what these flags do. The app starts agents
  with their confirmations unless you turn on „Without confirmations“, and warns before the first
  such start on a host.
- Anyone who has the SSH key can type into every terminal and iTerm2 tab, the same trust as a
  shell on that machine. Protect the phone with a screen lock, and switch on the app lock if
  others use the phone.
- Problems in iTerm2, tmux, macOS, OpenSSH, git or in the agents themselves; please report those
  upstream.
