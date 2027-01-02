# CLAUDE.md — Leitstand

Android SSH/tmux terminal for supervising coding agents on the user's own machines.
Package/applicationId `io.celox.leitstand`. Public repo `pepperonas/leitstand`.
Template project: pegel, the author's other Android app (CI, changelog guard, signing, AppContainer pattern).

## Build and test

```bash
./gradlew :app:testDebugUnitTest      # JVM + Robolectric, no device
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

If `kspDebugKotlin` fails with "Number of loaded files in snapshots differs", run `./gradlew clean`
once (KSP incremental snapshot glitch).

## Toolchain (and why it differs from pegel)

- AGP 9.1.1, Gradle 9.3.1, Kotlin 2.4.21 (built into AGP 9 — no `org.jetbrains.kotlin.android`
  plugin; compiler options go in the top-level `kotlin { compilerOptions { … } }` block),
  KSP 2.3.15, compileSdk 37, targetSdk 35, minSdk 26, JDK 17.
- Reason: termlib 0.4.0 refuses compileSdk < 37 and needs Kotlin 2.4.21 metadata.
  `android.experimental.lint.version` is gone (AGP 9 lint handles the Compose rules).
- `resourceConfigurations` is `androidResources.localeFilters` in AGP 9 (en, de).
- Versions in use are listed in `app/build.gradle.kts`.

## Architecture

- Hand-wired dependencies in `AppContainer` (no Hilt/Koin), reached via `context.container`.
- `LeitstandApp.onCreate` calls `installBouncyCastle()` — replaces Android's stripped "BC"
  provider with the full one at position 1. Must run before the first sshj `SSHClient`.
- `StorageNames` names every file holding secret material; the backup rules
  (`res/xml/data_extraction_rules.xml`, `res/xml/backup_rules.xml`) exclude exactly these, and
  `ManifestTest` pins both. New secret storage → add it to all three.
- `ChangelogTest`: `versionName` must have a dated `## [x.y.z] - YYYY-MM-DD` section at the top of
  `CHANGELOG.md`, otherwise the release workflow would publish an empty page.

## Devices — strict rule

A real phone is often attached to adb (Wi-Fi debugging). Device commands (`installDebug`,
`connected*`, `adb install/uninstall`) run ONLY with an explicit emulator target, e.g.
`ANDROID_SERIAL=emulator-5554 ./gradlew :app:installDebug`. Read the full `adb devices` output
first (no head/tail); if a non-emulator device is listed, do not run device commands.

## Secrets

`keystore.properties` and `release.jks` are gitignored; copies live in `~/backups/leitstand/`
(0600). CI gets them via the secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
`KEY_PASSWORD` and the variable `SIGNING_CERT_SHA256`. Never put passwords into the repo.

## Sessions and threads

- Closing a channel or connection writes to the network (sshj sends CHANNEL_CLOSE / DISCONNECT on
  the calling thread), so every close runs on `Dispatchers.IO` (`TerminalSession.closeTransport`,
  `SessionManager.closeOffMain`); the UI state changes at once. Pinned in `SessionReleaseTest`.
- termlib's native emulator is freed only when the session is removed AND no `TerminalHost`
  holds it (`holdTerminal`/`dropTerminal` in a `DisposableEffect`) — no timing delay.
- Deleting a host closes its sessions first (`SessionManager.closeHost`).

## Sending images

- Code: `app/src/main/java/io/celox/leitstand/images/` (prepare, upload, `PendingShare`) and the UI in
  `ui/images`, `ui/iterm` (mirror), `ui/terminal`, `ui/hosts` (share banner). The paste
  experiment is in `docs/entscheidungen.md` („Bildpfade im Prompt“).
- Mirror send is two writes on purpose: every path as its own bracketed paste, then the text, and
  Enter as a SEPARATE write 300 ms later (`PROMPT_SUBMIT_DELAY_MS`). Enter in the same write races
  Claude Code's asynchronous image attach and the prompt goes out without the images.
- The mirror send runs in `viewModelScope` (`MirrorViewModel.submit`), not in the composable: the
  prompt field clears when `sentCount` moves from the value it saved, so rotation neither cancels
  an upload nor leaves a sent prompt in the field. A prepare running at Send that fails aborts the
  send (nothing uploaded or written).
- `ImageUploader` never joins its transfer worker on stall, answer timeout or cancel (a socket write
  on a full TCP buffer wakes on nothing); the remote script checks the byte count before `mv`.
- Share intents are untrusted input: only `content://` URIs of other apps pass (`shareUris`);
  `file://` and this app's own authority are dropped, so a crafted share cannot upload app data.
- Run Gradle tasks one at a time (`testDebugUnitTest`, then `lintDebug`, then `assembleDebug`):
  lint alongside the tests runs out of Metaspace.
- Upload integration tests need the Docker sshd:
  `AUTHORIZED_KEY="$(cat app/src/test/resources/fixtures/keys/ed25519.pub)" test-infra/sshd/run.sh`,
  then `LEITSTAND_SSHD=localhost:2222 ./gradlew :app:testDebugUnitTest --tests '*SshjClientIntegrationTest'`.
  Without `LEITSTAND_SSHD` they are skipped.

## What a session points at (paths, links, pasted pictures)

- `iterm/SessionRefs.kt` finds them in terminal text (pure, no I/O) and marks the runs (`Run.ref`, never
  sent); `reflow` keeps the mark, so wrapped pieces open the whole path. It may only guess: a path
  that fills its row to the last column goes on in the next one, and `targets` holds both readings
  for `FilesViewModel` to try. Absolute paths need a known root folder, relative ones a known
  extension; keep it that strict, or prose gets underlined.
- A tap acts on the whole line (`ReflowView`, `HistoryView`); in the history only while nothing is
  selected. The Mac-size view belongs to termlib: there the ⋮ menu (`RefsSheet`) is the way.
- `Routes.files(hostId, paths)` opens the file browser at the first path that exists. `FilesUi.start`
  and `direct` decide where Back leads; without them the browser behaves as when opened from a host.
- `[Image #20]` comes from the helper (`mac/leitstand_iterm/pasted.py`, op and cap `image`).

## Text of a session goes to an AI CLI (summary, optimiser)

- `mac/leitstand_iterm/recap.py` and `iterm/PromptOptimizer.kt`. The text is untrusted, so the CLIs run
  without tools from an empty folder. Before changing their flags, try it with a canary file: tell the
  CLI in the text to read it, and check that it cannot.
- `agy` takes the argument after `-p` as the prompt: never pass `-p`.
- The tab's log is recognised by its text (`find_log`), never by age: no log is better than a wrong one.

## git in folders an agent works in

A repository's configuration can start programs. Every git call goes through `GitChanges`
(`ENV`, `FILTERS`, `GIT`) or `recap._git`: no fsmonitor, hooks, external diff, signature programs, no
fetching of missing objects, every configured filter overridden by name. List filters with
`--list`, not `--get-regexp` (that skips names that are no valid text), and never put a fixed name into
`GIT_ALLOW_PROTOCOL` (it can be an alias). New git calls need the same and a test with a real repository.

## Sessions after a restart (`mac/leitstand_iterm/recall.py`)

- The daemon notes every 30 s which conversation each tab's agent is in, from the agents' own records
  (Claude: `~/.claude/sessions/<pid>.json`, Codex: `logs_2.sqlite`, Antigravity: `presence/<id>.lock`, not the
  database, which it closes while idle). Never guess: without a record the agent shows its own list.
- Commands are built in the helper; the phone only names entries. Permission flags come from the process's real
  argv (`real_args`, not `ps`, which cannot tell a flag from a prompt that mentions one). Next to an option
  unknown to `kept_flags` only limits, model and effort stay. A new agent flag goes into `FLAGS` with a test.
- A folder for `new_tab` must pass `paths.plain`: iTerm2 evaluates `\(…)` in it.
- One state file has one writer. A test once started a real `daemon --tmux` on this Mac; it emptied `recall.json` and
  the sessions were not offered after a kernel panic (2026-12-31). `conftest.py` gives every test its own `HOME`: keep it.
- Try changes against the real tabs read-only (`Recaller(None)` with `ItermBackend.connect`), more than once:
  what an agent holds open differs between working and idling.

## What the helper asks of iTerm2

- iTerm2 turns every API answer into text for its script console (`GPBTextFormatForMessage`), so requests cost its main
  thread time: about 7 ms per screen. Behind a locked screen macOS gives it priority 4 and it falls behind; then the
  Python API times out and the app shows no tabs. Bundle variables (`_variables`), do not poll what hardly changes, and
  never shorten the timeouts: connecting again is dearer than waiting. Pinned in `mac/tests/test_load.py`.

## Screen, lock and sound (`control.py`, `iterm/ComputerControl.kt`)

- Its own socket and SSH channel: iTerm2 is silent exactly when the Mac is locked and busy. Never route it through the bridge.
- Locking works only from the daemon (graphical session), not from a process sshd started.
- Unlocking (`unlock.py`, `mac/unlock/`): a small signed program of its own types the password, so the accessibility permission
  does not go to Python. It is started through `open` (then macOS asks for its permission, not the helper's). Rebuild
  `unlock.zip` only when `main.swift` must change: every new build loses the permission on every Mac. Nothing retries a password by
  itself, nothing logs it, and it is never an argument. On the phone: `keys/MacPasswords.kt`, tied to host, user and address.
- Trying it on this Mac: reading and setting the current volume is harmless; do not lock or darken the user's Mac unasked.

## History of use (`mac/leitstand_iterm/ledger.py`, `ledger/`, `ui/ledger/`)

- Called `ledger` in the code: `history` is the screen history of a tab. The logs' pitfalls are in the comments of `ledger.py`; check a change
  against Claude Code's own `cost-state` records (two of them are in `LedgerMathTest`).
- Prices live in one dated book, `app/src/main/resources/prices.json`; `website/server/leitstand-prices.py` keeps its public copy current (timer on the
  VPS, `website/deploy.sh prices`), the app (`PriceSync`) and the token tracker read it. Only from the providers' price pages; no price, no guess. To
  correct history: edit the file, raise `asOf`, deploy, and copy it to `lib/price-book.json` in token-tracker. Tests: `website/server/tests/test_prices.py`.
  A new model that costs more for long prompts also belongs into `_LONG` in `ledger.py`.
- For one computer and one day one source counts (`LedgerStore.take`); adding two up would count twice.
- The chart colours are checked as a set (`LedgerPalette`); they are not the logo colours.

## Backup (`backup/`, `ui/backup/`)

- `BackupData` is the whole list of what may leave the phone: a new field needs a reason, a line in `docs/backup-format.md` and a test. Free text
  goes through `Secrets.suspicious`. What comes in is a stranger's: bounds in `BackupFile.read`, commands never ticked beforehand.
- `LocalComputer` (tests) runs the real script; keep it POSIX, it also runs in ash and dash.

## Linux (`linux.py`, `tmux_backend.py`, `procs.py`, `mac/install.sh`)

- `serve` starts the daemon itself; there is no systemd unit on purpose (reasons in `docs/superpowers/specs/2026-12-29-linux-design.md`).
- After every change to the helper: `test-infra/linux/run.sh` (Docker, eight distributions; `VERBOSE=1 … run.sh debian:13` for
  one). It found what macOS cannot show: tmux 3.4/3.5 escape control characters in `-F` output, ash drops typing before its
  prompt, minimal systems have no `ps`, no pip and no locale.
- Pane ids mean nothing across tmux servers: compare `server_id()` before trusting a stored id.
- The helper must run on Python 3.9 without packages. `install.sh` is a release asset and is piped into `sh`: POSIX only,
  everything in functions, `main "$@"` last. It must never contain a path of ours; the app shows `INSTALL_COMMAND`.

## Windows (`mac/install.ps1`, `test-infra/windows/`)

- Agents run in WSL; the phone's key is forced into it by a `command=` line. How and why: `mac/README.md`, "Windows (WSL)".
- There is no Windows here to try things on: GitHub's runner has WSL 2. Push a tag `ci-windows-N` (it starts only
  `windows.yml`), read the result, delete the tag. Logs can hold NUL characters: pipe them through `tr -d '\000'`.
- `install.ps1` is piped into `iex`: ASCII only, Windows PowerShell 5.1, no double quotes in what is handed to `wsl.exe`.

## Helper version and releases

- A change under `mac/leitstand_iterm/` needs a new version in `pyproject.toml`, `__init__.py` and
  `uv.lock`; the app offers the update when the helper is older than the one it was built with. A new
  request needs a cap in `protocol.CAPS` and the lists in `test_protocol`, `test_server`, `test_launch`.
- Release: `versionCode`/`versionName`, a dated section in both changelogs,
  `python3 scripts/update-badges.py`, commit, `scripts/check-version-tag.sh vX.Y.Z`, push `main`, then the tag.
  `ReadmeSyncTest` refuses private data in the docs (also a placeholder like a macOS home folder).
- New app screenshots: `LEITSTAND_SCREENSHOTS=1 ./gradlew :app:testDebugUnitTest --tests '*Screenshot*'`,
  then `python3 scripts/art.py --screens`.
- The product page is built from `website/site.json` (the build overwrites `website/deploy.sh` and `website/README.md`: `git checkout` both afterwards) and goes online only with `website/deploy.sh`.

## Offen

- **„Nur nach Entsperren“ für Schlüssel ist in der Oberfläche ausgeblendet** (Erzeugen und
  Importieren legen Schlüssel immer ohne Benutzer-Authentifizierung an). Der Vault kann es
  (`requireUserAuth`, Alias `ALIAS_AUTH`), aber ohne BiometricPrompt wäre so ein Schlüssel
  unbenutzbar: ein auth-gebundener Keystore-Schlüssel verlangt ein Entsperren innerhalb von 30 s
  vor Verschlüsseln UND Entschlüsseln (also schon beim Erzeugen und bei jedem Verbinden), er lässt
  sich ohne sichere Displaysperre gar nicht anlegen, und der eine geteilte Alias wird beim
  Einrichten eines neuen Fingerabdrucks ungültig (`KeyPermanentlyInvalidatedException`) — damit
  wären alle auth-gebundenen Schlüssel auf einmal verloren. Vor dem Wiedereinblenden: Alias je
  Schlüssel, BiometricPrompt vor Erzeugen/Laden, und ein Pfad für invalidierte Schlüssel.

## Where decisions live

- `docs/entscheidungen.md` — terminal emulator, SSH library, foreground service type, push.
- `spikes/` is local only (gitignored).
