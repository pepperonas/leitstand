<!--# block name="none" --><!--# endblock -->
# Leitstand — SSH terminal for your coding agents on Android

> Leitstand is a free, open-source (MIT) SSH terminal for Android 8 and later. It connects to your own machines over SSH, with Ed25519 or RSA keys sealed under a key in the Android Keystore, and displays live host resources (CPU, RAM, disk, sparkline chart and top processes) right on each host card. With a small helper on macOS, Linux or Windows (WSL) it mirrors iTerm2 tabs or tmux windows with each tool's official logo (Claude Code, Codex, Antigravity, shell) and state (waiting, running, done), with optional notifications you can reply to directly. You can watch a tab, type into it, take photos or send images, files and voice recordings, scroll back through 1000 lines, start or restore agents after a restart, control and unlock a Mac, track your history of tokens, cost at API prices and lines of code with auto-updating dated prices, and back up your data to a file or your own computers. There is no server of ours in between: the phone speaks SSH directly to your machine. No account, no ads, no tracking; the optional daily update check asks leitstand.celox.io/latest.json (and /prices.json when opening history) without any device identifier.

This is the Markdown version of https://leitstand.celox.io/ for agents and text tools. A short summary with every link lives at https://leitstand.celox.io/llms.txt.

## Download

- **Newest release:** https://leitstand.celox.io/download (picks the file for your platform; always the current release)
- **Current version:** <!--# include virtual="/ssi/version.txt" stub="none" --> · released <!--# include virtual="/ssi/date.txt" stub="none" -->
- **Release data as JSON:** https://leitstand.celox.io/latest.json
- **Requirements:** APK: Android 8+

Files in the current release:

<!--# include virtual="/ssi/files.md" stub="none" -->

## Features

- **Every tab at a glance** — See which iTerm2 tabs on Mac or tmux windows on Linux and Windows (WSL) need a reply. Tap the CPU, RAM and disk bars for live charts. Tap the chart for network speeds, swap and peak usage.
- **Mirror and answer** — A tab's screen on your phone, with keys for Enter, Esc, Tab, ⇧Tab, Ctrl+C and the arrows, and a field for long prompts you can dictate. When the shell or agent suggests a prompt, Tab copies it into the field to refine or send; in Claude Code, Enter sends it at once. Your own shortcuts sit at the front of the key bar: one tap sends “Run the tests” or /compact.
- **Back after a restart** — A macOS update ends every tab. Leitstand remembers what was open: choose, and each session comes back in its folder, with Claude Code, Codex or Antigravity in its old conversation, waiting for you. iTerm2 or tmux.
- **Control and unlock the Mac** — Switch the Mac's screen off and on, lock it, change the volume and mute it from the host card, with its live state in view, even while iTerm2 is silent. When it is locked, unlock it from your phone: enter its password each time, or store it encrypted behind your fingerprint or screen lock.
- **Where does it stand, and what next?** — One tap sums up a session in plain words: what is done, what is open and how solid it is, with up to three suggestions for the next prompt to copy. An AI CLI you are signed in to on your computer writes it.
- **Open what the agent mentions** — “The pictures are in …/shots”: tap the line and see them as a grid, then swipe through. Files open in the viewer, links in the browser, and pasted images like [Image #20] in Claude Code open too. A list shows everything the session mentions.
- **Answer without opening the app** — When an agent waits, the notification shows its question and choices: tap “1 · Yes”, Enter or reply with text. Leitstand first checks that the tab still asks exactly that. A home-screen widget and a Quick Settings tile show how many agents wait or work.
- **See how much is left** — The host card shows how much of Claude Code's, Codex's and Antigravity's limits is used, per tool for 5 hours and the week, green, amber from 80 %, red from 95 %. Tap for every limit, when it resets, the last 24 hours and a forecast, and get a notification before one runs out. The helper reads the numbers on the computer; Claude's sign-in stays there, only percentages reach the phone.
- **What did it all add up to?** — The history shows tokens, cost at API prices and changed lines of code—broken down by provider into added, changed and removed—for 1 day, 7, 30, 90 or 180 days, 1 year or everything. The helper counts from the logs your agents keep anyway; only sums and the names of project folders reach the phone. Every day counts with the price that held on it, and price changes arrive by themselves. Tap any heading to fold a card, and the app remembers it. With a subscription you do not pay that cost, but you see what it is worth.
- **Your data moves with you** — Save history, computers, start commands and shortcuts to a file, or let a copy go to your own computer once a day. On a new phone you see what is in the backup and choose. Keys, passwords and what was said in sessions are never in it, and project names only if you allow them.
- **What did the agent change?** — From the mirror, one button shows the tab's project: uncommitted changes and new files with line numbers, syntax colours and the changed words marked, and whether the branch is pushed, then the recent commits. Read only, over the same SSH connection, with git set up so a repository cannot start programs of its own.
- **Start agents** — Browse freely through folders and subfolders on the Mac, create a new project folder if needed, and start Claude Code, Codex or Antigravity in a new iTerm2 tab. The commands are yours to change.
- **Send images, files and voice** — Take a photo straight from the paperclip (no gallery copy, no camera permission), attach photos, any file or a voice recording made in the app to a prompt, or share images into Leitstand from another app. They travel over the session's SSH connection, and the agent gets their paths.
- **Files back and forth** — Browse the machine's folders over SFTP. Markdown, PDF, images and text open in the app, code with line numbers and syntax colours for about 40 languages and formats; any file can be shared, saved or opened elsewhere, and files from the phone upload into the open folder.
- **A real SSH terminal** — A full terminal (termlib on libvterm) over SSH to any machine with an SSH server. Open shells reconnect on their own after a network switch, and the connection log explains failed or slow connections with network, VPN and DNS checks. Keys made in the app or imported; a changed host key is refused with both fingerprints.
- **Nothing in between** — No account, no ads, no analytics. Private keys stay on the phone, sealed under a key in the Android Keystore that cannot be exported. The helper on the Mac listens on a Unix socket, never on a network port. If you like, a fingerprint locks the app.

### In numbers

Counted from the source code, updated with every change:

- **Lines of Kotlin:** <!--# include virtual="/ssi/stat-loc_main.txt" stub="none" --> (<!--# include virtual="/ssi/stat-loc_main-detail.txt" stub="none" -->)
- **Unit tests:** <!--# include virtual="/ssi/stat-tests.txt" stub="none" --> (<!--# include virtual="/ssi/stat-tests-detail.txt" stub="none" -->)

### On the phone

- **Watch, answer, start** — The host list with the Mac's tabs, the mirror of a waiting agent and the sheet that starts a new one. Drawn by the app's own screens, with invented hosts and text. ([image](https://leitstand.celox.io/assets/gallery/overview.jpg))
- **All tabs of a Mac** — See which sessions need input, where quota is low and which tools still have models available. ([image](https://leitstand.celox.io/assets/gallery/hosts.jpg))
- **Usage limits** — Longer bars mean more quota left. Tap the bars to compare model groups, then tap a card for reset times and forecasts. ([image](https://leitstand.celox.io/assets/gallery/usage.jpg))
- **Answer with text and images** — The mirror of a Claude Code tab: the key bar, two attached screenshots and the prompt. ([image](https://leitstand.celox.io/assets/gallery/mirror.jpg))
- **Scroll back** — The tab's last 1000 lines, held still while you read. One tap brings you back to live. ([image](https://leitstand.celox.io/assets/gallery/history.jpg))
- **Start an agent** — Claude Code, Codex or Antigravity in a project folder on the Mac, or a plain tab. ([image](https://leitstand.celox.io/assets/gallery/launch.jpg))
- **What changed** — The agent's work in the project: changed and new files, a coloured diff and the recent commits. ([image](https://leitstand.celox.io/assets/gallery/changes.jpg))
- **The Mac's files** — A project folder over SFTP: folders first, then files with size and date, and an Upload button for files from the phone. ([image](https://leitstand.celox.io/assets/gallery/files.jpg))
- **Code like in an editor** — A source file with line numbers, syntax colours and its own indentation. It scrolls sideways, or one button wraps the long lines. ([image](https://leitstand.celox.io/assets/gallery/code.jpg))
- **Markdown, rendered** — A README in the built-in viewer: headings, lists, code and tables, drawn by the app without a browser. ([image](https://leitstand.celox.io/assets/gallery/markdown.jpg))
- **What the session mentions** — Folders, files and links are underlined in the text; the list shows them all, newest first. A tap opens one. ([image](https://leitstand.celox.io/assets/gallery/refs.jpg))
- **Summary and next step** — What is done, what is open and a suggested next prompt to copy. ([image](https://leitstand.celox.io/assets/gallery/recap.jpg))
- **Back after a restart** — What was open before the Mac restarted: choose, and each session comes back with its conversation. ([image](https://leitstand.celox.io/assets/gallery/recall.jpg))
- **History of use** — Cost at API prices per day, split by provider. Tap a bar for its numbers. ([image](https://leitstand.celox.io/assets/gallery/ledger.jpg))

## Install

1. **Install the app** — Download the APK and allow your browser or file manager to install unknown apps once. Android 8 or later.
2. **Add a key and a host** — Create a key in the app and add its public line to `~/.ssh/authorized_keys` on your machine. Add the host in Settings → Add host and confirm its fingerprint on the first connection.
3. **Connect iTerm2 or tmux** — The helper is optional for SSH. For tabs on Mac, enable the iTerm2 Python API under Settings → General → Magic. Linux needs an SSH server, tmux and python3; Leitstand shows what runs in tmux. **Terminal command · macOS or Linux** `curl -fsSL https://github.com/pepperonas/leitstand/releases/latest/download/install.sh | sh` **PowerShell command · Windows, as administrator** `irm https://github.com/pepperonas/leitstand/releases/latest/download/install.ps1 | iex` **Prompt for Claude Code or Codex · macOS** `Install the Leitstand helper on this Mac: clone https://github.com/pepperonas/leitstand to ~/leitstand, read mac/README.md, run mac/install.sh and check that the LaunchAgent io.celox.leitstand-iterm is running.`

## Verify

<!--# include virtual="/ssi/checksums.md" stub="none" -->
['- **Lines of Kotlin:** <!--# include virtual="/ssi/stat-loc_main.txt" stub="none" --> (<!--# include virtual="/ssi/stat-loc_main-detail.txt" stub="none" -->)', '- **Unit tests:** <!--# include virtual="/ssi/stat-tests.txt" stub="none" --> (<!--# include virtual="/ssi/stat-tests-detail.txt" stub="none" -->)']
- Every release is signed with the same key. Compare with `apksigner verify --print-certs`.

## FAQ

**Is Leitstand free?** Yes. It is open source under the MIT licence, with no ads, no account and no in-app purchases. The source code is on GitHub.

**What do I need?** An Android phone with Android 8 or later and a machine you can reach over SSH. For the iTerm2 tabs: a Mac with iTerm2, its Python API switched on and the Leitstand helper installed. Away from home you need a way in, for example a mesh VPN such as Tailscale.

**Which agent still has room?** The recommendation applies to the named model group. Reset times appear under each limit. Tap Remaining limits on a host. With 70% left for five hours and 20% for the week, the comparison uses 20%. Shared limits also apply to each model group. Cached readings and readings older than 15 minutes are excluded. Tap a card to see when each limit resets. Groups with 0% left appear before the available alternative. If all reported groups are exhausted, the session turns grey and stays accessible. “Last seen at 0 %” marks an older reading.

**Does it work without a Mac?** Yes. The SSH terminal works with any machine that runs an SSH server. On Linux, Leitstand mirrors the windows of your tmux sessions instead of iTerm2 tabs: tab list, mirror, starting agents and answers work the same. On Windows it does the same inside WSL, the Linux in Windows: one PowerShell command sets up the SSH server, tmux and the helper. The agents have to run in WSL; what runs in PowerShell itself cannot be shown.

**What leaves my phone?** SSH to the hosts you add, and, if you leave it on, one update check a day at `leitstand.celox.io/latest.json` (fallback: GitHub's API), plus the models' prices from `/prices.json` there when you open the history. Those requests carry no device identifier; the server sees your IP address, as with any request. No analytics, no crash reports, no Google Play Services, no Firebase. Only if you tap the summary or the AI button does text of the session go to the AI provider you are signed in to on your computer.

**How do updates work?** Under Settings → Updates the app checks once a day when there is a network, or when you tap Check now. It downloads the new APK, checks its SHA-256 and hands it to Android's installer, which also checks that the signature matches the installed app. You can switch the check off.

**Why is it not in the Play Store?** Leitstand is published as a signed APK, here and on GitHub Releases, and keeps itself up to date from this page. A Play Store or F-Droid listing is not planned.

**Do the agents run without confirmations?** Not by default: Claude Code, Codex and Antigravity start with their confirmations and ask before they change files or run commands. Under Settings → Agent commands, "Without confirmations" switches to commands that let them act on their own; the first such start on a host warns once. The Mac helper only serves SSH sessions, so other programs on the Mac cannot reach your tabs through it. Whoever holds the SSH key can type into every tab, the same trust as a shell.

**How do I know the file is genuine?** Compare the SHA-256 above with the file you downloaded, and the signing certificate with `apksigner verify --print-certs`. Every release uses the same certificate.

**How do I answer a question in the terminal?** Open a queued Codex question, choose with the arrows and confirm with Enter. Tap / for commands such as /plan or Claude Code’s /btw. Jump to questions and errors in history. Update the helper to 0.10.0 or later for queued question alerts.

**The connection takes long. What is wrong?** Usually the computer is busy, for example with a large build. Leitstand reports a computer that is off or out of reach after 10 seconds. If it is on but slow to answer, the app waits up to 40 seconds and then says so.

**How do I get my sessions back after a restart of the Mac?** Sign in on the Mac and open iTerm2. In the app, the host then shows how many sessions were open before. Tap that row, choose, and tap restore. Each agent is back in its conversation and waits; if it was interrupted, tell it to continue. A plain shell only gets its folder back. This needs the helper 0.15.2 or newer, installed before the restart.

**How do I move to a new phone?** On the old phone open Settings → “Data and backup” and save a file, or switch on the automatic copy for one of your computers. On the new phone install Leitstand, create a key, add that computer and connect once. Then take the backup from the file or from the computer and choose what you want. Keys do not move: the new phone gets its own, and the computers in the backup need it, too.

## Limits

- Not on Google Play; distributed as a signed APK on this page and on GitHub Releases. Android 8 or later.
- Needs your own machine reachable over SSH. Away from home that takes a way in, for example a mesh VPN such as Tailscale.
- The tab list, the mirror and starting agents need either a Mac with iTerm2, its Python API switched on and the Leitstand helper running (the Mac has to be awake), or Linux with tmux and the helper, or Windows with the same inside WSL 2 (agents outside WSL cannot be shown).
- The mirror preserves the desktop grid. Wide lines may require horizontal scrolling.
- The history shows the last 1000 lines, without search (long-press lines to copy them).
- Images need a POSIX shell on the remote machine; on Windows that is WSL. An image path is valid only on the machine where the SSH connection ends.
- Sending images, starting agents, the history view, answers from notifications, the changes view, widget, tile, app lock, tmux on Linux, Windows with WSL and installing an update are covered by unit tests but have not all been tried on a real phone yet.

## Links

- Source code: https://github.com/pepperonas/leitstand
- Changelog: https://leitstand.celox.io/changelog.md
- Licence (MIT): https://github.com/pepperonas/leitstand/blob/main/LICENSE
- Support the project: https://www.paypal.com/donate/?business=martin.pfeffer@celox.io&currency_code=EUR&item_name=Leitstand
- Author: Martin Pfeffer, https://celox.io — Imprint https://celox.io/impressum/ · Privacy https://celox.io/datenschutz/
