# leitstand-iterm

Mac-side helper for Leitstand. It exposes the live iTerm2 tabs as JSON lines on
stdin/stdout, so the app can list, watch and type into them over one SSH channel
(no port, no PTY). It talks to iTerm2 through its Python API. On Linux (and on a Mac
without iTerm2) it talks to tmux instead, see [Linux / tmux](#linux--tmux).

## How it runs

The iterm2 library authenticates through AppleScript (`osascript`, "request cookie and
key"). That only works reliably inside the user's GUI session; started from an SSH login it
can hang or need an Automation permission nobody can click. So the work is split:

- **`leitstand-iterm daemon`** runs as the user LaunchAgent `io.celox.leitstand-iterm`
  (GUI session, `KeepAlive`, log `~/Library/Logs/leitstand-iterm.log`). It holds the iTerm2
  connection (authentication runs on a worker thread with a 10 s timeout; if iTerm2 quits it
  reconnects with backoff 2 s … 30 s, at once when a client is waiting) and listens on
  `~/.local/share/leitstand/iterm.sock` (directory 0700, socket 0600). Every client gets its own
  session with the protocol below; when the client's connection ends — EOF, or the proxy killed —
  that client's resized windows get their size back. A client waits up to 12 s for iTerm2, then
  gets `error iterm_unavailable` with the reason.
- **Only SSH clients.** The socket's 0600 still lets every program you run connect. The daemon
  therefore serves only a client started by a root-owned system sshd (`/usr/sbin/sshd`,
  `/usr/libexec/sshd-session`): it takes the peer pid from the kernel (`LOCAL_PEERPID`), walks the
  parent chain from `ps` (ppid, uid) and reads each executable path from the kernel
  (`proc_pidpath`). Anything else gets `error forbidden` and the log line
  `refused a client that was not started over SSH`. For local debugging only,
  `LEITSTAND_ITERM_ALLOW_LOCAL=1` in the LaunchAgent's environment lifts the check.
- **`leitstand-iterm serve`** is what the app runs over SSH: a byte pipe between stdin/stdout and
  the socket. stdin EOF half-closes the socket. Without a daemon it prints
  `{"op":"error","code":"iterm_unavailable","message":"daemon not running"}` and exits 3.
- **`leitstand-iterm serve --direct`** is the old in-process mode (talks to iTerm2 itself; only
  reliable when started from inside the GUI session).

## Install

The easiest way is to hand this to a coding agent (Claude Code, Codex or another) in the Mac's
terminal, for example:

```text
Install the Leitstand helper on this Mac. Clone https://github.com/pepperonas/leitstand to
~/leitstand (or update the clone with git pull if it is already there), read mac/README.md and
run mac/install.sh. Then check that the LaunchAgent io.celox.leitstand-iterm is running and the
log ~/Library/Logs/leitstand-iterm.log ends with "connected to iTerm2". If iTerm2's Python API
is still off or macOS asks for a permission, tell me what to click.
```

By hand:

```sh
git clone https://github.com/pepperonas/leitstand.git ~/leitstand
~/leitstand/mac/install.sh              # install or update, (re)load the LaunchAgent
~/leitstand/mac/install.sh --uninstall  # stop the agent, remove launcher, plist and venv (log is kept)
```

To update: `git -C ~/leitstand pull`, then run `mac/install.sh` again.

Creates `~/.local/share/leitstand/venv`, the launcher `~/.local/bin/leitstand-iterm` and
`~/Library/LaunchAgents/io.celox.leitstand-iterm.plist`, then reloads the agent
(`launchctl bootout` + `bootstrap gui/$UID`; bootout waits for the old daemon, which restores
the windows of its clients). Run it again to update. If a Homebrew Python upgrade broke the venv,
the script rebuilds it. Needs iTerm2 with *Settings → General → Magic → Enable Python API*
switched on; if macOS asks to allow Python to control iTerm2, allow it once at the Mac.

Check: `launchctl print gui/$(id -u)/io.celox.leitstand-iterm | grep state` shows
`state = running`, and the log ends with `connected to iTerm2`.

The app starts `"$HOME/.local/bin/leitstand-iterm" serve`.

`iterm2` is pinned to the tested minor (2.33): `iterm_api` replaces `Connection.authenticate`
so `async_create` never runs the blocking AppleScript on the event loop.

## Protocol v1

One JSON object per line, UTF-8, every message has `op`. On start the helper sends
`{"op":"hello","version":1,"backend":"iterm2","iterm":"3.7.4","caps":["dirs","launch","mkdir","rename","close","move","color","usage","update","pace","recap","image","ledger"]}`
(and `keep`, `recall`, plus `control` on macOS, when the daemon runs).
`backend` is `iterm2` or `tmux`; with tmux, `iterm` is `""` and `tmux` holds tmux's version
(`"tmux":"tmux 3.8"`). An app that does not know `backend` reads it as iTerm2. `caps` names the requests
added after the first v1 helper (an app that sees no `caps` talks to an older helper and must not
send them); if iTerm2 cannot be reached it sends
`{"op":"error","code":"iterm_unavailable",…}` and exits with code 3.

| Request | Reply / events |
|---|---|
| `{"op":"list"}` | `{"op":"tabs","tabs":[Tab…]}`, then again whenever the list changes (polled every second) |
| `{"op":"watch","id":S}` | a `frame` at once, then on every screen change, at most 10 per second, latest state wins |
| `{"op":"unwatch","id":S}` | — |
| `{"op":"send","id":S,"text":T}` | `{"op":"sent","id":S}`; `T` is sent as if typed (control characters and escape sequences allowed) |
| `{"op":"history","id":S,"lines":N}` (1–2000) | `{"op":"history","id":S,"lines":[Line…]}`, including scrollback |
| `{"op":"resize","id":S,"cols":C,"rows":R}` | `{"op":"resized",…}`; the window's original frame is remembered once |
| `{"op":"restore"}` | all remembered windows get their frame back, `{"op":"restored"}` |
| `{"op":"dirs","base":P,"req"?:R}` | `{"op":"dirs","req"?:R,"base":<resolved>,"dirs":[{"name","path"}…],"truncated"?:true}`: direct, visible sub-folders, at most 500, sorted by name ignoring case; `truncated` when there were more |
| `{"op":"mkdir","parent":P,"name":N,"req":R}` | `{"op":"mkdir","req":R,"path":<resolved>}`: creates visible sub-folder `N` (or relative sub-path `a/b`) inside `parent` (within home) |
| `{"op":"launch","cwd":P,"command":C,"req":R}` | `{"op":"launched","req":R,"id":S}`: a **new** tab (front window, or a new window when none is open) whose session starts in `cwd` (initial working directory); then only `<command>` plus a newline is typed, nothing for an empty command. `S` is the new session's id |
| `{"op":"rename","id":S,"name":N,"req":R}` | `{"op":"renamed","req":R,"id":S,"name":<cleaned>}`: sets the session's name (`Session.async_set_name`, as Edit Session does) and the tab title to exactly that name (`Tab.async_set_title`, backslashes doubled so nothing is interpolated), so iTerm2 shows no " (job)" suffix; `N` loses control and format characters and surrounding blanks and is cut to 80 characters, empty is `bad_request`. The new title arrives with the next `tabs` |
| `{"op":"move","id":S,"to":T,"place":"before"\|"after","req":R}` | `{"op":"moved","req":R,"id":S}`: moves the tab holding session `S` right before or after the tab holding `T`, into that tab's window if it is another one (`Window.async_set_tabs`; tmux: `move-window -b/-a`). Both ids must be in the current list. The new order arrives with the next `tabs` |
| `{"op":"color","id":S,"color":"#rrggbb"\|null,"req":R}` | `{"op":"colored","req":R,"id":S,"color":<as set>}`: sets the tab colour of the session (profile keys `Use Tab Color`/`Tab Color` and their Light/Dark variants, session-local) or removes it (`null`); tmux keeps it in the window option `@leitstand-color` and colours the window's status entry. Each entry of `tabs` carries `"color"`: the colour iTerm2 shows (for separate light/dark colours the one of the current appearance) or `null` |
| `{"op":"keep","id":S,"on":B,"lang":"de"\|"en","req":R}` | `{"op":"kept","req":R,"id":S,"on":B}`: once an hour the daemon asks the agent in `S` whether everything is done and, if not, to go on. Offered (cap `keep`) only by the daemon (not in `--direct` or single-process mode). It types only into an agent whose turn is over and whose prompt field is empty, never into a shell, a question or a draft; otherwise the question waits until the session is free. Before Enter it looks again: if the tab now runs something else, shows a dialog or holds other text, nothing is submitted. It ends with `on:false`, when the tab closes, or when the agent answers with the agreed phrase. Entries of `tabs` carry `"keep":true` while it is on. State: `~/.local/share/leitstand/keep.json` (session ids and times, 0600) |
| `{"op":"recap","id":S,"lang":"de"\|"en","tools"?:["claude","codex","agy"],"req":R}` | `{"op":"recap","req":R,"id":S,"headline","done":[…],"open":[…],"assessment","suggestions":[{"title","why","prompt"}…],"by":"claude"\|"codex"\|"agy","source":"log"\|"screen"}`: see [Summary](#summary). Errors: `no_cli`, `recap_failed`, `recap_busy` (one at a time per connection), `no_such_tab` |
| `{"op":"recall","ids":[I,…],"req":R}` (1–60) | `{"op":"recalled","req":R,"opened":N,"failed":N}`: opens tabs from before a restart, see [After a restart](#after-a-restart). Meanwhile another `recall` gets `recall_busy`. |
| `{"op":"forget","req":R}` | `{"op":"forgotten","req":R}`: stops offering them. |
| `{"op":"image","id":S,"number":N,"req":R}` (1–99999) | `{"op":"image","req":R,"id":S,"path":P}`: a copy of the picture behind `[Image #N]`, see [Pasted pictures](#pasted-pictures). Errors: `no_log`, `no_image`, `image_busy` (one at a time per connection), `no_such_tab` |
| `{"op":"close","id":S,"req":R}` | `{"op":"closed","req":R,"id":S}`: closes the session without iTerm2's confirmation (`Session.async_close(force=True)`); a running program ends. It then leaves `tabs`, a watcher gets `tab_gone` |
| `{"op":"update","tag":"vX.Y.Z","req":R}` | `{"op":"updated","req":R,"version":V}`: installs the helper of that Leitstand release, see [Update](#update); errors are `bad_request` (not a release tag) or `update_failed` |
| `{"op":"pace","live":B}` | none: `true` while the app is in front (tabs are checked every 0.5 s), `false` behind it (every 3 s); a change takes effect at once, so returning to the app shows fresh tabs. Before the first `pace` the classic 1 s applies |
| `{"op":"usage","req":R}` | `{"op":"usage","req":R,"providers":[Provider…]}`: the usage limits of the AI tools on this machine, see [Usage limits](#usage-limits) |
| `{"op":"ping"}` | `{"op":"pong"}`; like every request it counts as a sign of life |

Remembered sizes are also restored on stdin EOF, SIGTERM, SIGHUP and SIGINT, and after 45 s
without any request while a window is resized (then `{"op":"restored"}` is sent if the
connection still exists; the app applies its phone format again when it sees it). If that idle
restore fails, it is logged once and retried after 2 s, 4 s, … up to 60 s. A phone that drops off the network (airplane mode, dead spot) does not
close its TCP connection, and sshd may notice that only much later; this idle limit gives the
window its size back anyway. The app pings every 15 s while it keeps a tab in phone format.

- `Tab`: `{"id","window","tab","title","cwd","tool","status","cols","rows"}`. `id` is the
  iTerm2 session id, `window` the window's index in iTerm2's list, `tab` the tab's index in its
  window. `tool` is `claude`, `codex`, `agy` or `shell`; `status` is `waiting`, `running`,
  `done` or `unknown` (shells are always `unknown`). Optional `hint`: `subscription`, `queued`,
  `approval`, `tests`, `error` or `background` (`done`, but a shell or agent it started still runs).
- `frame`: `{"op":"frame","id","cols","rows","cursor":[x,y],"lines":[Line…]}`.
- `Line`: list of runs `{"t":text,"fg","bg","b","i","u","r"}`; colours are `"#rrggbb"` or a
  palette index 0–255; default values are left out. Trailing blanks in the default style are
  dropped. A wide character takes one run character but two cells; never-written cells inside a
  line become spaces, so text keeps its column.
- Errors: `{"op":"error","code":"bad_request"|"no_such_tab"|"no_such_dir"|"outside_home"|
  "iterm_unavailable"|"internal","message",…,"id"?,"req"?}` — replies to `dirs`/`launch`/`mkdir`/
  `rename`/`close` carry their `req`; `rename` and `close` only act on a session id in iTerm2's
  current tab list, any other id is `no_such_tab` and nothing is touched; for `internal` the message is the exception type name only (exception
  texts may quote screen contents). `{"op":"tab_gone","id":S}` when a watched tab disappears.

stdout carries protocol messages only; diagnostics go to stderr and never include screen
contents. Output never blocks: it goes through a non-blocking asyncio transport, so a reader that
stalls (phone off the network, full SSH pipe) cannot freeze the helper. While more than 1 MB is
waiting, no screen frames are sent (the latest one follows when the reader catches up); protocol
messages (`restored`, `tabs`, errors, replies) always go out.

## Linux / tmux

On Linux the helper drives **tmux**. All requests work as above, Fire and restoring included. It needs an SSH
server, `tmux` 3.2 and Python 3.9 or newer, nothing else (no pip, no `python3-venv`, no root):

```sh
curl -fsSL https://github.com/pepperonas/leitstand/releases/latest/download/install.sh | sh
curl -fsSL https://github.com/pepperonas/leitstand/releases/latest/download/install.sh | sh -s -- --uninstall
```

On Windows see [below](#windows-wsl). From a clone, `mac/install.sh` does the same with that code. The script names what is missing (tmux, an SSH server)
and the distribution's command for it.

- **`serve` starts the daemon itself** (`linux.py`): it connects to `~/.local/share/leitstand/tmux.sock` (0600); if nobody
  listens it starts `daemon --tmux` in the background (own session, log `daemon.log`), and one of another version is
  replaced. No systemd unit: that would need lingering, brings its own PATH and locale, and is missing on Alpine, in
  containers and older WSL. After a reboot the app's next connection starts it. `leitstand-iterm stop` ends it.
- If no daemon can run, `serve` works in its own process, without `keep` and `recall`. So does `serve --tmux`, on any
  system, e.g. a Mac without iTerm2, and a server chosen with `LEITSTAND_TMUX_SOCKET`.
- **Every process of the user may connect**, unlike on macOS: tmux's own socket is just as open to them, so checking for
  sshd would protect nothing. It also keeps Tailscale SSH and dropbear working.
- **Another tmux server** is recognised by its pid and start time. Pane ids start at `%0` again there, so Fire is
  dropped and what is missing is offered (`recall`); each session comes back in the tmux session of the same name.
- Without tmux `serve` answers `error iterm_unavailable` ("tmux is not installed") and exits 3.

## Windows (WSL)

`install.ps1` sets it up; the helper itself is the Linux one, inside WSL 2, and does not know about Windows.

- **The way in:** the phone's line in the key file of Windows' SSH server has `restrict,pty,command="…"`. It runs
  `C:\ProgramData\Leitstand\<SID>.cmd` (writable for administrators only), which passes `SSH_ORIGINAL_COMMAND` into
  WSL and starts `~/.local/bin/leitstand-login` there: login shell, command or SFTP, as a Linux sshd would do. So the
  app needs nothing special, and the key does not open a Windows shell.
- **No administrator's rights:** an administrator who comes in over SSH has them without being asked, and any program in WSL
  can start Windows programs with them. So `limited.exe` (built by `install.ps1` with the compiler in Windows, source in the
  script) stands in between and starts `wsl.exe` with a token in which the Administrators group and the special privileges are
  gone. It does not lower the integrity level: WSL 3.0.5 then hangs. Where Windows' user account control is off, the task below
  still has full rights, like every program there.
  This keeps agents from changing Windows by accident or on a bad prompt. It is no wall against malware that already runs in the
  same Windows account: Windows itself does not treat its account control as one. If you need that, let the phone log in to a
  separate account without administrator's rights.
- **The task starts the Linux, never the phone:** a Linux that a limited login starts lacks the Windows drives (`/mnt/c`).
- **An SSH server that was in use before** keeps its settings; the script says so if it accepts passwords. One that was not in
  use gets `PasswordAuthentication no`.
- `; exit $LASTEXITCODE` behind the command is for PowerShell as OpenSSH's default shell, which turns every exit code
  into 1. For cmd it is only an argument.
- **WSL ends a distribution** about 15 s after the last Windows program that uses it, whatever runs inside. The scheduled
  task `Leitstand` (`sleep infinity`, started with Windows, without a sign-in) holds it. After `wsl --shutdown` the app's
  next connection starts the task again.
- `wsl.exe` takes quotes around a distribution's name literally, and PowerShell 5.1 and 7 hand quotes to programs
  differently: keep both free of quotes.
- Debian's SFTP package recommends an SSH server of its own, which would take port 22 of `localhost` away: hence
  `--no-install-recommends`.
- A command may have about 32,000 characters (it travels in an environment variable).
- Tests: `.github/workflows/windows.yml` with `test-infra/windows/`, on a real Windows.

How tmux maps onto the protocol:

- **A tab is a tmux pane** of any session of your user on the default tmux server
  (`LEITSTAND_TMUX_SOCKET=<path>` selects another one). `id` is the pane id (`%3`). `window` is
  the index of the pane's tmux session, `tab` the pane's position inside that session (windows
  by index, then panes), in tmux's own order.
- **Title**: a name you gave the window (`rename`, `new-window -n`) wins; otherwise a title the
  program set (Claude Code sets one); otherwise tmux's automatic window name. `cwd` is the pane's
  current folder; the tool is recognised from the pane's foreground process.
- **launch** opens a new tmux window in the most recently used session, or a new detached
  session `leitstand` if you have none; the folder is the window's start directory (`-c`, never
  typed), then the command and Enter are typed. Attach with `tmux attach -t leitstand`.
- **rename** renames the pane's tmux window; **close** kills the pane; **move** moves the pane's
  window before or after another window (`move-window -b/-a`, also into another session); **color**
  stores the colour in `@leitstand-color` and sets `window-status-style bg=…`.
- **send** sends every UTF-8 byte unchanged (`send-keys -H`), so control characters, escape
  sequences, paste markers and `\r` arrive as typed.

Limits:

- tmux has no push for screen changes. A watched pane is captured every 250 ms and a frame is
  sent when the capture changed.
- **resize** resizes the pane's tmux *window*; tmux then sets that window's `window-size` to
  `manual`, so an attached terminal shows it small too, as with iTerm2. A split pane gets its
  share, not exactly the phone's size. Restoring sets the recorded size again and puts the
  window's own `window-size` back (usually unset, so the window follows its clients again). The
  original size is also stored on the window (`@leitstand-orig`), so a second process does not take the
  small size for the original, and a daemon that was killed leaves no window small: the next one restores it.

## Project folders and starting agents

`base` (for `dirs`) and `cwd` (for `launch`) are expanded (`~` and `~/…` only; `~user` is refused),
resolved (symlinks, `..`) and must lie inside the user's home directory, else `outside_home`; a path
that is missing or not a folder gives `no_such_dir`, a relative one `bad_request`. `dirs` leaves out
names starting with `.`, folders hidden in the Finder (`UF_HIDDEN`, e.g. `~/Library`), symlinks
that lead out of home, and names with control or format characters (Unicode Cc/Cf, e.g. U+202E)
or that are not valid UTF-8; such a `cwd` is refused (`bad_request`). `command` is at most 500
characters without control or format characters (refused, nothing is stripped).

The folder is **never typed**: the new tab is created with a profile customization of that one
session (`LocalWriteOnlyProfile.set_initial_directory_mode(INITIAL_WORKING_DIRECTORY_CUSTOM)` +
`set_custom_directory(<resolved path>)`), so no shell's quoting rules (POSIX, fish, csh) are part
of the security boundary. Only the command and Enter are typed, with `session.async_send_text`.
If the new tab has more than one session (a profile that splits), nothing is typed and the reply
is `internal`.

iTerm2 treats the custom directory as an interpolated string (`\(…)` is evaluated) and documents
no escape for a literal backslash, so **folders whose resolved path contains a backslash cannot be
a start folder**: `dirs` leaves them out (also symlinks pointing to one) and `launch` answers
`bad_request` ("folder names with a backslash cannot be used").

**Limit:** the command is typed right after the tab opens, before the shell shows its prompt; it
waits in the terminal's input and is read by whatever runs first. Startup files that read input
themselves (an update prompt, `exec tmux attach`, a menu) get it instead of the shell. Waiting for
the prompt would need iTerm2's shell integration (`PromptMonitor`), which the helper does not
assume.

The trust level does not change: whoever may use the bridge could already type any text into any
tab. `launch` only makes it start somewhere new instead of an existing session.

## Status detection

`classify.py` looks at the last 15 non-empty screen lines and only at real structure, because a
false `waiting` is worse than `unknown`:

- **waiting**: a permission dialog — a numbered choice (`❯ 1.` for Claude Code, `> 1.` for
  Antigravity) followed by a `2.` line, not inside the input box, and the dialog footer
  (`Esc to cancel` / `↑/↓ Navigate`) in the last three lines.
- **running / done**: the input box at the bottom (prompt line between two horizontal rules, at
  most 8 footer lines below it). The footer alone decides: `esc to interrupt` (Claude) /
  `esc to cancel` (Antigravity) means running, anything else done. Text typed into the box or
  written above it is ignored.
- `tool` comes from the job name or the executable (first token of the command line) only.

Pinned against the recordings in `agent/testdata/panes/` plus negative cases in
`tests/test_classify.py`. Codex has no recordings yet; only its `esc to interrupt` /
`? for shortcuts` footers are used.

## Restore

The original frame of a window is remembered before its first `resize` — once per window for
all clients of the daemon (`WindowRegistry`). If two clients resize the same window (the phone
reconnects while its old SSH session still hangs), the second does not take the shrunken size
for the original; a client's `restore`, idle restore or disconnect only gives up its own claim,
and the window gets its original back when the last client that resized it lets go. Every
still-connected client that had resized it then gets `{"op":"restored"}` (the one that asked with
`restore` gets that as its reply). `serve --direct` keeps the record in its own process. It is put back on
`restore`, on stdin EOF and on the first SIGTERM/SIGHUP/SIGINT; further signals are ignored so they
cannot interrupt the restore, and a window is forgotten only after its frame was set (a failed
window answers `restore` with `error internal "restore incomplete"` and is retried next time).

## Update

`hello` carries `"helper"`, the helper's own version; the app compares it with the version it was
built with and offers an update. `update` downloads `SHA256SUMS.txt` and the one
`leitstand_iterm-<version>-py3-none-any.whl` it lists from
`github.com/pepperonas/leitstand/releases/download/<tag>/` (HTTPS, at most 20 MB each), checks the
SHA-256, installs the wheel with the pip of its own venv (without pip: unpacks it) and answers `updated`. Then the daemon ends
and launchd starts it again on the new code (on Linux the next connection starts it). Only tags of the
form `vX.Y.Z` are accepted, only one update runs at a time, and the connection keeps working while
it runs. If that version is already installed, the answer comes at once and nothing restarts.

## Usage limits

`usage` answers how much of Claude Code's, Codex's and Antigravity's limits is used. Each tool is
read where it keeps its numbers, nothing is guessed:

- **Codex** writes `rate_limits` into every session log (`~/.codex/sessions/…/rollout-*.jsonl`).
  The helper reads the newest entry of the newest logs from their end. That is the state after
  Codex's last request: a window that has ended since then is reported as reset (`used` 0,
  `note` `"reset"`).
- **Antigravity**: `agy usage --json` (looked up on `PATH` and in `~/.local/bin`, 20 s limit).
- **Claude Code** keeps no local copy. The helper asks Anthropic's usage endpoint
  (`api.anthropic.com/api/oauth/usage`) with the sign-in Claude Code keeps in the keychain
  (`Claude Code-credentials`; on Linux `~/.claude/.credentials.json`). The token is held in memory
  for that one request; it is never logged, stored or sent to the phone. macOS may ask once
  whether `security` may read the entry. A refused or expired sign-in gives `login_needed`.

A tool that is not set up on the machine is left out. Nothing runs on a timer: a request reads a
tool again only when its last reading is older than 30 s (Codex) or 5 min (Claude, Antigravity),
so Anthropic is only asked while the app is open. On HTTP 429 the Claude retry interval doubles
up to one hour. The helper marks cached readings with `HTTP 429 · Cache`, keeps their original
timestamp and drops them after five hours or a known reset. After a restart only general limits
can be recovered from history, without reset times. Every successful reading adds a point to a 24-hour history
per limit in `~/.local/share/leitstand/usage-history.json` (0600; numbers and times only).

- `Provider`: `{"tool","state","measured_at","plan","message","buckets":[Bucket…]}`. `tool` is
  `claude`, `codex` or `agy`; `state` `ok`, `unavailable` or `login_needed`; `measured_at` unix
  seconds (Codex: its last request).
- `Bucket`: `{"id","window","used","scope","resets_at","disabled","note","history"}`. `window` is
  `5h`, `week`, `month` or `other`; `used` 0–1; `scope` the model or model group the limit is for
  (`null` for all, `"extra"` for Claude's paid extra usage); `resets_at` unix seconds or `null`;
  `disabled` a limit that does not apply now; `history` `[[unix seconds, used]…]` of the last 24 h.

## Summary

`recap` has an AI CLI on this machine say where a session stands and which prompt makes sense next.

- **Source.** Claude Code keeps no scrollback, so the screen holds little more than the last answer.
  The helper therefore reads the end of the log the agent writes itself (`~/.claude/projects`,
  `~/.codex/sessions`, `~/.gemini/antigravity-cli/brain`). Which log belongs to the tab is decided by
  its text: runs of four words on the screen are looked up in the newest logs, and one log has to
  stand out clearly. Otherwise, and for a shell, only the screen is used and `source` is `screen`.
- **What is sent.** Requests, answers and the names of commands (not their output), the last 150 lines
  of the tab and `git status`/`git log` of its folder. Known shapes of secrets are masked. It goes to
  the provider of the CLI that is used.
- **How.** The CLIs in `tools` are tried in order, 90 s each, from an empty temporary folder: Claude
  Code without tools and in safe mode (no hooks, plugins or CLAUDE.md), Codex with its shell, apps,
  browser and web search off, Antigravity with every file, command, URL and MCP permission denied (its
  own web search stays): the text of a session is untrusted. The run ends with the connection. Nothing is stored by the
  helper; Antigravity itself keeps the run in its history.

## After a restart

The daemon looks at the tabs every 30 s and notes folder, title, colour, tool and conversation in
`~/.local/share/leitstand/recall.json` (600), forced onto the disk each time, with the copy before it in
`recall.before.json` in case a crash damages the first. On a Mac the daemon for tmux has its own files
(`recall-tmux.json`, `keep-tmux.json`): two writers of one note would forget each other's tabs. When iTerm2 is a new one (the Mac restarted, iTerm2 was quit)
and tabs are missing, it offers them, after `tabs` and only when the list changes:

    {"op":"lost","seen":1798560000,"items":[{"id":"…","tool":"claude","title":"…","cwd":"…","exact":true}]}

- **Which conversation** is never guessed. Claude Code writes down which process has which session
  (`~/.claude/sessions`), Codex does in its log database, and Antigravity holds the conversation's lock file open.
  If none of that helps, `exact` is false and the agent opens its own list (`claude --resume`, `codex resume`).
- **Closed by hand** is not offered: a tab that goes away while iTerm2 runs is forgotten after three minutes.
- **What is typed** is built by the helper: the agent, its flags for permissions and model as they were,
  and the checked id. The flags come from the process's real arguments. Next to an option the helper does not
  know, the agent comes back with its usual questions. The phone names entries only. Each opens in a new tab, one per second.
- An entry goes when its conversation is open again, on `forget`, or after 30 days.


## Screen, lock and sound (macOS)

`leitstand-iterm serve --control` is a byte pipe to the daemon's second socket, `~/.local/share/leitstand/control.sock` (600, the
same rule who may connect). It does not need iTerm2. The daemon offers it with the cap `control`. JSON lines:

- to the helper: `{"op":"volume","level":0-100,"n":1}`, `{"op":"mute","on":true,"n":2}`, `{"op":"display","on":false,"n":3}`,
  `{"op":"lock","n":4}`. `n` counts up from 1.
- from the helper, at first and whenever something changed: `{"op":"control","done":4,"volume":40,"muted":false,"locked":true,"display":false}`.
  `done` is the last request that was carried out; `volume` and `muted` are null for an output with its own volume.
  `{"op":"error","code":"failed","n":4}` when macOS refused.

- `{"op":"unlock","text":"…","n":5}` types that password at the lock screen, once. Errors: `unlock_refused` (still locked),
  `unlock_permission` (not allowed yet), `failed`. `{"op":"unlock_setup","n":6}` shows macOS's question for the permission.
  States carry `"unlock":true|false` once it is known whether it is allowed.

The typing is done by `~/.local/share/leitstand/Leitstand Unlock.app` (source: `unlock/main.swift`), so that the accessibility
permission goes to it alone and not to Python. It gets the password over a socket in a private folder, never as an argument,
and looks before every key that the screen is still locked. Nothing keeps, logs or repeats the password. Take the permission
back under Privacy & Security → Accessibility; `install.sh --uninstall` removes the program.

## Pasted pictures

`image` finds the picture behind an `[Image #20]`. Claude Code keeps pasted pictures only in its own
log, so the tab's log is found as for the summary; without a clear match the answer is `no_log`, and
`no_image` when the log has no such number. The one picture is copied to
`~/.cache/leitstand/images/<session>/image-20.png` (folder 0700, file 0600), where the app fetches it
over SFTP. Copies older than two days are removed with the next request. The log is only read.

    {"op":"image","req":"r1","id":"…","number":20}
    {"op":"image","req":"r1","id":"…","path":"/home/alex/.cache/leitstand/images/…/image-20.png"}

## Tests

```sh
cd mac
python3 -m venv .venv
.venv/bin/pip install -e '.[test]'
.venv/bin/python -m pytest -q
```

The server tests run against an in-memory fake of iTerm2 (`tests/fake_backend.py`);
`tests/test_convert.py` builds real iterm2 `LineContents` from protobufs. `test_output.py` runs
a busy tab into a pipe nobody reads, `test_daemon.py` covers the socket daemon and the proxy
(also a proxy killed with SIGKILL), `test_auth.py` a hanging or stale AppleScript authentication,
`test_launch.py` the path rules, the shell line (run through `/bin/sh` for awkward folder names)
and the new tab, also for the real backend against a stand-in of the `iterm2` library.
`../test-infra/linux/run.sh` runs this suite and an end-to-end check over a real sshd in containers of several
distributions (install, launch, Fire, restart, restore, update, uninstall). `test_tmux.py` covers the SGR parser and runs the tmux backend (and the `Server` on it) against
a real tmux server on its own socket (`-L leitstand-test-<id>`, never the default one); those
tests are skipped without tmux. `test_usage.py` reads the three tools from fixtures with the
shapes the real ones answer, a fake keychain and a fake HTTP call, and checks that the token
appears in no answer.

## History of use

`{"op":"ledger","since":0,"req":"r1"}` (cap `ledger`) asks for what the agents used, as far as it changed after the number `since`:

`{"op":"ledger","req":"r1","machine":"…","store":"…","rows":[["2026-12-30","claude","claude-opus-5-6","shop",1,2,3,4,5,6,7,8,9,1204]],"more":false,"progress":100,"scanning":false}`

- A row is one day, tool, model and project: input, cache read, cache written for 5 minutes and for 1 hour, output, requests, lines
  added, changed and removed, and last its number. At most 500 come at once; with `more` ask again with the last number.
  A row replaces the earlier one with the same first four fields.
- `store` names this book: if it is another one than before, start at 0. `machine` is the same for this computer and user after a
  new installation, too: a hash, from which the computer's own number cannot be read.
- `@long` and `@fast` after a model mark requests that cost more. `?` is work outside a project folder.
- While `scanning`, ask again every few seconds. Counting runs as its own process at the lowest priority, at most every ten
  minutes when asked and once a day by itself, because the agents delete old logs.

It reads `~/.claude/projects`, `~/.codex/sessions` and `~/.gemini/antigravity-cli/conversations` and keeps
`~/.local/share/leitstand/ledger.db` (600). Each entry counts once, in its last version, also when a session was
continued in another file. `install.sh --uninstall` removes the book.
