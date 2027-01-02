# Changelog

All notable changes to Leitstand. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), versions follow
[Semantic Versioning](https://semver.org/).

## [0.40.0] - 2027-01-02

- **Daily view and period dropdown in the history:** choose 1 day, 7, 30, 90 or 180 days, 1 year or all time from a compact dropdown, with the exact date range next to it. For 1 day the total compares directly with yesterday and the cost chart shows each provider's share without an extra tap.
- **Lines of code by provider:** the Lines of code card now lists each provider with aligned columns for added, changed and removed lines and a proportional bar underneath. Tapping a bar in the chart updates the provider breakdown for that day or week; tapping a provider filters to it.

## [0.39.0] - 2027-01-02

- **Fold the cards of the history:** a tap on a title (cost over time, providers, lines of code, kinds of tokens, models, projects) folds the card, another one opens it. Everything is open at first, and the app remembers what you folded.
- "Save now" right after another save is no longer ignored now and then.

## [0.38.0] - 2027-01-02

- **Prices with a date:** in the history every day now counts with the price that held on it. Until now the app only knew the current prices, so days before a change came out wrong: GPT-5.6 Sol cost a third less until the end of November, Gemini 4 Carbon half.
- **Prices stay current by themselves:** a service reads the official price pages of Anthropic, OpenAI and Google every three hours and adds every change with its date; nothing old is overwritten. The app takes the new prices when you open the history, at most once a day and only while the update check is switched on. No app update is needed for a new model or a changed price.
- More models have a price, among them Opus 5, 4.7 and 4.5, Fable 5 and 5.1, and Haiku 4.5. The foot of the history says when the prices were last checked.

## [0.37.0] - 2027-01-02

- **Take your data to a new phone:** Settings → "Data and backup" saves the history, your computers (name, address, user), your start commands and shortcuts as a file, and reads it again. Before anything changes you see what is in it and choose. Nothing counts twice, and reading the same file again changes nothing.
- **Save automatically**, if you want: switch it on per computer, and once a day a copy goes there over the connection the app uses anyway. The newest three stay, readable only by you. On a new phone add that computer with its key and fetch everything from there. If its address changes, the switch goes off.
- Keys, passwords and host keys are never in a backup, nor what you and the agents wrote in sessions. Projects are numbered unless you allow their names. A start command or shortcut that looks like it holds a password is left out, and the app says so.
- **Data from other programs:** a ready prompt lets your own AI turn the export of another tool, such as token-tracker, into a file Leitstand reads. The format is described in `docs/backup-format.md`.

## [0.36.0] - 2027-01-01

- **History:** the chart button above the host list shows what your agents used: cost at API prices, tokens, requests and lines of code, for 7, 30 or 90 days, a year or everything. In total first, then by provider, model and project; tap a bar for its day, a provider to see only that one. Several computers are added up, and one that is in the list twice counts once.
- The helper counts on the computer, from the logs Claude Code, Codex and Antigravity keep anyway, back to the first one still there. Only sums reach the phone, with the name of the project folder, never what was written. They stay there when the computer is off or its logs are gone.
- The cost is what the API would have charged, from the providers' own price pages; with a subscription you do not pay it. A model without a published price is shown as such instead of being guessed. Lines are what Claude Code and Codex change with their own tools, not through shell commands; Antigravity does not record any.
- Changing a computer's address also stops a helper update that is still running there, so that nothing goes on with the old address.
- Needs the helper 0.19.0; the app offers the update. The first count takes about a minute for 13 GB of logs and runs at the lowest priority.

## [0.35.0] - 2027-01-01

- **Unlock the Mac:** while the Mac is locked, its control sheet offers "Unlock". You choose: enter the Mac's password each time, or save it on this phone. A saved password is encrypted, needs your fingerprint or screen lock before every use, is in no backup and can be deleted there again. The Mac itself never stores it.
- Set it up once: update the helper to 0.18.0, open the control sheet while the Mac is unlocked, tap "Set up unlocking" and switch on "Leitstand Unlock" on the Mac under Privacy & Security → Accessibility. That small program types only while the screen is locked. A wrong password is never tried again by itself.

## [0.34.0] - 2026-12-31

- **Take a photo for the agent:** the paperclip in the terminal and the mirror now has "Take photo". It opens the phone's camera app, and the photo is attached to your prompt like any other image. It does not land in the gallery, is made smaller before it is sent, and place and camera data are left out. Leitstand needs no camera permission for it.

## [0.33.0] - 2026-12-31

- **Control the Mac from the host card:** switch its screen off and on, lock it, change the volume and mute it. One new button opens a sheet that shows how the Mac really is: locked or not, screen on or off, how loud. It works away from home, too, and also while iTerm2 does not answer.
- The pencil has moved into that sheet ("Edit computer"). Computers without the new functions (Linux, Windows, older helpers) keep the pencil on the card.
- Unlocking is not possible from the phone, on purpose: macOS has no command for it, and the app would have to hold the Mac's password. "Screen on" wakes the Mac up to its login screen.
- Needs the helper 0.17.0 on the Mac; the app offers the update.

## [0.32.4] - 2026-12-31

- **iTerm2 answers more often while the Mac is busy.** The helper asks far less of it: one request per tab instead of five, colours only every five seconds, and the screen of a working agent at most every 1.5 seconds. Reading the list of eight tabs took 103 ms before and takes 6 ms now. With the screen locked macOS leaves iTerm2 little processor time, and it could not keep up with our questions.
- The helper waits longer for a slow answer instead of dropping the connection and building it up again, which made things worse. The app shows the last known tabs meanwhile.
- If iTerm2 still does not answer, the app says just that, no longer offers the installer for it, and tries again by itself while the list is open.
- Needs the helper 0.16.3; the app offers the update.

## [0.32.3] - 2026-12-31

- **One word per thing.** An agent now "is running" everywhere: in the list (no more "still running" for a session whose turn is over while something it started goes on), in the widget and in the quick settings tile. "Try again" is the same on every screen, and so is the punctuation. The German texts also use one word each for the helper, sessions, uploads and host keys.

## [0.32.2] - 2026-12-31

- **Bringing sessions back holds after a crash of the computer.** The helper's note of what is open is now forced onto the disk every time, the one before it is kept as a fallback, and a damaged one is reported in the helper's log instead of being dropped without a word.
- On a Mac, a helper for tmux started beside the one for iTerm2 no longer writes into the same note. It emptied it after three minutes, and after a restart the app had nothing to offer. This could only happen where both ran, for example through the helper's own tests; those no longer touch the installed helper.
- Needs the helper 0.16.2; the app offers the update.

## [0.32.1] - 2026-12-30

- **The terminal reconnects by itself** when the connection breaks, for example because the phone changes between Wi-Fi and mobile data or the VPN rebuilds its tunnel. It tries for up to ten minutes, at once when the network changes or you open the app, and then again with "Reconnect". With "Resume tmux session" switched on for the host you are back in the same shell; without tmux it is a new one in the same terminal, and what ran in the old one may have ended.
- What you type while the connection is gone is not sent later. A changed host key or a refused key still ends the session.
- The connection log notes every break, also those the app repairs by itself.

## [0.32.0] - 2026-12-30

- **Connection log** (Settings → Connection log): failed, lost and slow connections, each with network, VPN and DNS servers of that moment, whether every single DNS server answered, and the likely cause in plain words. It tells DNS trouble that breaks the connection from DNS trouble that only other apps notice. Changes of the network are noted too. Share it as text; it stays on the phone and out of the backup.
- **Windows:** agents in WSL, the Linux inside Windows, can be watched and answered like those on a Mac or on Linux: tabs, mirror, starting agents, images, files, changes, Fire and bringing sessions back. One PowerShell command sets up Windows' SSH server, tmux and the helper, asks for your phone's key line and keeps the Linux running while no phone is connected. The key leads into the Linux only, without administrator's rights in Windows. What runs in PowerShell itself cannot be shown.
- The app recognises a Windows computer that is not set up yet and shows the command for it.
- Checked with every change on a real Windows (Server 2025, WSL 2, Ubuntu 24.04) through its SSH server; not yet with a real phone.

## [0.31.1] - 2026-12-30

- **Restored sessions return to their old place:** the app opens the tabs you choose in the order they had before, between those that are open again already, with their name and colour. All in one window, as before.
- A second crash right after restoring no longer costs a session its conversation: the helper reads it from the command until Claude Code, Codex or Antigravity has noted it.
- Needs the helper 0.16.1. It remembers what was open from the moment it is installed; an older one remembers nothing or no order.

## [0.31.0] - 2026-12-29

- **Linux is as good as the Mac now:** Fire and bringing sessions back after a restart also work with tmux. The helper keeps running in the background after the app disconnects; it starts by itself, without root and without systemd. Restored sessions return to the tmux session they were in.
- **One command installs the helper**, on a Mac and on Linux. Linux needs only `python3` and `tmux`, and the script says what is missing and how to install it there. The app shows and copies this command.
- **Fixed: no tabs with tmux 3.4 and 3.5** (Ubuntu 24.04, Debian 13).
- Fixed: umlauts and symbols came out as `_` on Linux systems without a language setting; agents installed with npm were not recognised; a window could stay narrow after the connection was cut.
- The app explains that on Linux only what runs in tmux can be shown.
- Tried on Debian 12 and 13, Ubuntu 22.04 and 24.04, Fedora, Rocky Linux 9, openSUSE Tumbleweed, Arch and Alpine (in containers, over a real SSH connection). Needs the helper 0.16.0.

## [0.30.2] - 2026-12-29

- A restored session also keeps limits it was started with, such as read-only. Needs the helper 0.15.2.

## [0.30.1] - 2026-12-29

- Safer restoring: a session that was started with an option the helper does not know comes back with the agent's usual questions instead of without confirmations, and a folder whose name iTerm2 would evaluate is not opened. Needs the helper 0.15.1.

## [0.30.0] - 2026-12-29

- **Sessions back after a restart:** when the Mac restarted (for example for a macOS update) or iTerm2 was quit, the host shows how many sessions were open before. Tap it, choose, and each comes back as a tab in its folder with its name and colour, and Claude Code, Codex or Antigravity goes on with its own conversation and waits for you. A step that was cut off has to be asked for again, a plain shell comes back with its folder only, and Fire stays off. Nothing opens by itself. Needs the helper 0.15.0; it remembers what is open from then on. Mac with iTerm2 only.

## [0.29.3] - 2026-12-27

- **Enter sends Claude Code's suggestion:** when Claude Code suggests a prompt in its input line, the Enter key in the key bar takes it over and sends it. Claude Code itself ignores Enter there since 2.1.136. Tab still copies the suggestion into the prompt field for editing, and in a normal shell Enter never runs a suggestion.

## [0.29.2] - 2026-12-27

- **More patience with a busy computer:** when a computer is on but slow to answer, the app now waits up to 40 seconds instead of 10. On a Mac under heavy load the first answer of the SSH server took up to 19 seconds. A computer that is off is still reported after 10 seconds.
- If it takes even longer, the message says that the computer is on and probably very busy, instead of asking whether it is awake. In the file browser the message names the computer again.

## [0.29.1] - 2026-12-27

- A shell file made to be awkward can no longer keep the phone busy with its colours: looking ahead is limited, very long lines stay plain in “Changes” too, and closing a file stops the work on it.

## [0.29.0] - 2026-12-27

- **Code reads like in an editor:** text files open with line numbers and syntax colours for about 40 languages and formats, among them Kotlin, TypeScript, Python, Go, Rust, shell, SQL, HTML, CSS, JSON and YAML. Code keeps its lines and indentation and scrolls sideways while the numbers stay in place; one button wraps long lines instead, and each goes on under its own indentation. The app remembers that choice, separately for code and for plain text. Code blocks in Markdown have the colours too, and “Changes” knows more languages.
- JSON on a single line is shown with line breaks and indentation; sharing and saving still give the original file.
- Files that are not UTF-8 show their umlauts, tabs line up in columns, and a file with a single very long line opens without stalling.

## [0.28.0] - 2026-12-26

- **Open pasted pictures:** `[Image #20]` in a Claude Code session is underlined, a tap shows the picture behind it, and it appears in the list “Pictures, files and links”. Claude Code keeps these pictures only in its own log; the helper copies the one you tapped into a private folder on the computer and removes the copy after two days. Needs the helper 0.14.0.
- Routes to a particular screen that another app sends along are taken out of incoming intents.

## [0.27.0] - 2026-12-26

- **Open a session's pictures, files and links:** when an answer names a folder, a file or a website, it is underlined in the session and in the history, and a tap on the line opens it. A folder of pictures appears as a grid, a swipe goes to the next picture, and closing returns to the session. Paths that run over two lines are recognised too. The new entry “Pictures, files and links” in the ⋮ menu lists everything the session mentions, newest first. The files come over your SSH connection; the helper needs no update.
- The file browser can show folders with pictures as a grid, and the picture viewer swipes through the folder.
- Changes, the summary and the AI button also switch off git filters whose name is no valid text. Needs the helper 0.13.3 for the summary.

## [0.26.2] - 2026-12-26

- Changes, the summary and the AI button no longer let git fetch missing objects while reading a folder; a prepared repository could name a program for that. A nameless git filter is refused as well. Needs the helper 0.13.2 for the summary.

## [0.26.1] - 2026-12-26

- Summaries and the AI button are locked down: text in a session can no longer get Codex or Antigravity to read files, run commands or open web pages while they write (Antigravity keeps its own web search), and a folder's git configuration cannot run programs. Secrets are masked before long commands are shortened, and in the title and folder too. Needs the helper 0.13.1.

## [0.26.0] - 2026-12-26

- **Summary and next step** in the ⋮ menu of a session: a sheet says in plain words where the session stands, what was done lately, what is still open and how solid that is, and suggests one to three next prompts, the most sensible first. One tap copies a prompt. An AI CLI you are signed in to on the computer (Claude Code, Codex or Antigravity, the session's own first) writes it from the session's log, which reaches much further back than the screen. Works with iTerm2 and tmux; needs the helper 0.13.0.
- Optimising a prompt works with Antigravity again; its command line was called with a flag it took for the prompt.

## [0.25.1] - 2026-12-25

- After a cancelled download or upload, the next action in the file browser no longer fails with “Failure”. The cancelled transfer closed its file twice, and the second time could hit the file or folder opened next.
- Fire looks at the session again before it presses Enter: if a question of the agent, another program or your own text got in between, nothing is submitted. An agent that shows “esc to interrupt” in faint text is no longer taken for finished. Needs the helper 0.12.1.

## [0.25.0] - 2026-12-25

- **Fire** in the long-press menu of a session: once an hour the helper asks the agent whether everything is done and, if not, to go on, even while the app is closed. A flame marks the session. It types only when the agent's turn is over and its prompt field is empty, never into a question, a draft or a shell, and it switches itself off once the agent reports that everything is done. Needs the helper 0.12.0; Mac with iTerm2 only.

## [0.24.4] - 2026-12-25

- The Keys sheet opens over the lower half only, so the agent's screen stays readable: Esc to Enter, the digits, the arrows and Shift/Ctrl/Alt are there at once, letters and F-keys after pulling it up. In landscape it still opens in full.

## [0.24.3] - 2026-12-25

- A session whose turn is over but whose background work still runs (Claude Code: "1 shell", monitors, agents; Codex: "5 background terminals running") now shows "still running…" instead of "done", and counts as running in the widget and the tile. Needs the helper 0.11.4; the app offers the update.

## [0.24.2] - 2026-12-22

- The Keys sheet is sorted by use, in fixed blocks: Esc, Tab, ⌫, Del and Enter first, then the digits in two rows, then the arrows as a cross with Home, End and the page keys around them. Shift, Ctrl and Alt sit right above the letters; the F-keys come last.

## [0.24.1] - 2026-12-22

- Number keys for numbered menus: while an agent asks a question, the key row now has 1–9 next to the arrows, and the Keys sheet starts with 0–9. Tips and prompts such as "1: Learn more  2: …" are answered with one tap.

## [0.24.0] - 2026-12-22

- **Google / Gemini quotas prioritised for Antigravity in the overview (`Availability`, `UsageUi`):** In the quota strip at the top of the session overview (and at the top of Antigravity's detail card), Antigravity now displays Google's native `Gemini Models` quotas instead of hiding them behind unused third-party `Claude and GPT models` allowances.
- **File manager sorting (name & date, ascending & descending) and search (`FilesScreen`, `FilesViewModel`):** Added a sort menu in the SFTP file browser to order entries by **Name (A–Z / Z–A)** or **Date (newest / oldest first)** (keeping folders grouped above files across navigation), plus an inline search bar for instant live filtering in the open folder and on-demand bounded search across subfolders.

## [0.23.1] - 2026-12-21

- **Monochrome silver-grey provider watermarks with equalised visibility (`UsageBackdrop`):** Switched all three background provider icons (`Claude`, `Codex`, `Antigravity`) to pure neutral frosted silver-grey (no brand colour tint that camouflaged green-on-green or turned muddy over red fire), added a soft dark ambient shadow cushion plus a crisp frosted silver bevel outlining Codex's inner `>_` prompt cutout, kept exhausted (`0 %`) provider cells and emblems at balanced full visibility instead of shrinking/dimming them, and softened frosted card opacity (`0.80` / `0.82`) so the icons remain clearly visible behind cards.

## [0.23.0] - 2026-12-21

- Weekly forecasts for Claude Code, Codex and Antigravity show whether each allowance should last until reset. Recommendations compare available shares and usage rates by model group and flag missing data.

## [0.22.0] - 2026-12-21

- **Per-session prompt draft persistence (`PromptDrafts`):** Unsent text typed into a session's prompt field in the mirror view is now kept per `(hostId, tabId)` when returning to the host overview or switching between session tabs, and cleared automatically once sent, emptied, or when the session/host is closed.
- **Exhausted quota reset countdown & organic 3-cell `UsageBackdrop` refinement:** An exhausted provider limit (`0 %` left) with a known future `resetsAt` timestamp (e.g. Codex) now keeps displaying its live reset countdown (`Empty · until …`) instead of degrading after 15 minutes to `"Last 0 % left · Outdated"`. Eliminated hard `clipPath` gradient cliffs, bright seam lines, and white logo outlines in `UsageBackdrop` in favour of unclipped 5-stop radial liquid territories, Gaussian-blurred energy veins, soft elliptical light plumes, tapered 4-point diamond stars, and etched glass watermarks placed in UI safe zones.
- **Comprehensive Android & helper (`0.11.3`) bug-fix sweep:** Hardened `SessionService` foreground-service start/stop ordering on Android 12–15, cancelled superseded waiting-excerpt fetches and dismissed stale waiting notifications when tabs close or move on (`AppContainer`, `BackgroundSupervisor`), serialised `ItermBridge` `Watch`/`Unwatch` wire transitions, made `SshjConnection.exec` cancellation-responsive, prevented numbered prose lists above a text input box from acting as single-key menus (`PromptExcerpt`), guarded `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` notification replays and rotation signals (`MainActivity`), added per-file locks in `FileCache` and 4096 px PDF render bounds (`FileViewers`), and fixed `iterm2` singleton invalidation on iTerm2 restarts, RPC hang timeouts, tmux cross-process `@leitstand-owners` resize tracking, DEC ACS box drawing, wrapped-spinner/queued-Codex classification, and macOS hex-keychain / >512 KB Codex rollout parsing in `leitstand-iterm` (`0.11.3`).

## [0.21.0] - 2026-12-21

- Added a **Background animation** toggle under **Settings → Appearance** (`BackdropPrefs`) to turn the animated usage background behind the host list and quota overview completely on or off.
- Redesigned `UsageBackdrop` to animate **all three providers simultaneously** in an organic **120° 3-cell Y-wave Voronoi field** (Claude top-left, Codex top-right, Antigravity bottom; 2-cell S-wave for two active providers, full screen for one): each provider's cell expands or contracts dynamically with its remaining quota, glows in Stocks emerald/gold (`> 20 %` free) or erupts into crimson-orange magma with rising embers (`≤ 20 %` free) at its live burn pace, and displays the provider's high-resolution vector watermark emblem subtly tinted in its brand colour inside its territory.

## [0.20.0] - 2026-12-21

- Removed the repeated remaining-percentage mini-bars (`88 % left`) from individual session rows so every session card stays clean and uniform (only actual exhausted/partial quota warnings appear on a row, while full per-tool quotas live in the host card strip and quota sheet).
- Instant `0 ms` usage backdrop and quota strip loading: persisted the last known per-host quota snapshot locally (`UsageCache`) so the background and quota strip render immediately on app launch and foreground resume before SSH reconnects, snapped initial backdrop intensity on first paint, and parallelised `claude`, `codex` and `agy` usage queries in the Mac helper (`asyncio.gather`).
- Rebuilt the `UsageBackdrop` renderer at native QHD+ pixel resolution with hardware dithering (`Paint.DITHER_FLAG`), RGB-preserving zero-alpha gradient stops (eliminating dark-grey midtone banding), portrait-calibrated elliptical viscous pools over deep OLED obsidian, pinpoint bokeh shaders, smooth 96-step quadratic curves with true `BlurMaskFilter` Gaussian glow on the `Bloom | Fire` clash seam, and unified full-width rendering whenever all agents are in the healthy green zone.

## [0.19.1] - 2026-12-20

- Fixed background agent notifications ("is done" / "is waiting") showing TUI chrome instead of the agent's message, or falling back to just the session title: `PromptExcerpt` now structurally strips boxed and unboxed input prompts, labeled session-title rules, non-breaking-space prompts (`❯\u00a0`), update banners, turn-duration timers, earlier tool calls/prompts, and custom multi-line quota/diff status bars below the composer. `AppContainer` and `BackgroundSupervisor` now also hold the SSH bridge open while fetching the final screen excerpt when the last running agent finishes after the 30-second background grace period.

## [0.19.0] - 2026-12-20

- Added an AI prompt-optimizer button (`✨`) right below the paperclip next to the prompt field in the mirror view. Tapping it rewrites rough or voice-dictated drafts into a clear, actionable prompt using the full live session transcript, queued attachments, and workspace git/project context (`git status`, recent commits, files, `CLAUDE.md` / `AGENTS.md`) via an authenticated remote CLI (`claude`, `codex`, or `agy`, automatically falling back if a tool's quota is exhausted). Includes in-flight cancel and one-tap Undo.

## [0.18.1] - 2026-12-20

- Matched the usage backdrop visually 1:1 to the stocks app's `MarketBackdrop`: healthy reserves (> 20 % free) now glow in stocks' signature emerald-mint and warm sunlight gold with volumetric rays and mint/gold bokeh sparks, while scarce limits (≤ 20 % free) burn in crimson-orange magma with rising embers. Instead of three unclipped tool colours mixing together, mixed states now render stocks' clean two-world split (healthy headroom on the left, tightest burning limit on the right), clipped along the breathing centre S-wave and topped by the three-layer glowing energy seam and split edge vignette.

## [0.18.0] - 2026-12-20

- Rebuilt the living usage backdrop from scratch in the style of the stocks app — behind both the host list and the quota overview sheet. Each active agent now drives a viscous, elliptically breathing domain that melts smoothly into neighbouring domains across a three-layered luminous energy seam (no hard vertical cuts). Cards and session rows sit above it as subtly translucent frosted glass with a mood-tinted hairline border. Reserves above 20 % bloom in the agent's colour with golden light rays, twinkling sparks and a gentle edge aura; 20 % or less churns with molten magma tongues, trailing embers and a pulsing red screen edge. Expired reset timers now clear the background automatically every 30 seconds, and pre-cached radial brushes eliminate per-frame shader allocations.

## [0.17.0] - 2026-12-19

- The host list background now looks like the stocks app: each agent gets its own zone, split by slowly breathing seams. Plenty left glows from above in the agent's colour with rising sparks; little left (20 % or less) burns from below with embers, and the screen edge glows red. A busy agent moves faster. For Antigravity the model group that still works counts, so an empty Gemini limit does not set it on fire while Claude and GPT models are free.
- Codex no longer shows "Inactive" when its limit is used up. Codex now writes further, empty limit entries after its own, and the helper read the last one. The overview shows Codex's own last message (for example "You've hit your usage limit … try again at 6:32 PM") with a button to the Codex usage page. Needs helper 0.11.2.

## [0.16.0] - 2026-12-19

- The host list has a living background: one slow, viscous mass per agent in its colour (Claude orange, Codex green, Antigravity blue). Its size and fullness show how much of the tightest limit is left, its drift shows how fast it is being used right now, and an exhausted limit sinks grey to the bottom. Masses close to each other melt together. A new reading morphs the masses instead of jumping. The motion stops with "Remove animations" or battery saver and runs only while the app is in front, at 30 frames per second.

## [0.15.5] - 2026-12-19

- The quota overview shows the time remaining alongside the reset time and refreshes every 30 seconds.

## [0.15.4] - 2026-12-19

- “Check plan” appears on the affected Claude session and in the quota overview. Update the helper to 0.11.1 and open Remaining limits to access billing.

## [0.15.3] - 2026-12-19

- An older quota reading (Codex reports only while it is used) keeps its bars on the host card instead of just "Last known only", with the time of the reading below. A window whose reset has passed since counts as free.

## [0.15.2] - 2026-12-19

- When Claude Code cannot use a subscription, the live terminal shows a billing link. The message alone does not confirm an overdue payment.

## [0.15.1] - 2026-12-19

- The old meerkat image is removed completely and no longer ships with the app. About shows the robot agent; the app icon and the lock screen show the terminal mark.

## [0.15.0] - 2026-12-19

- The mirror now wraps the Mac terminal's lines to the phone itself, in a readable font and without sideways panning. Separator lines are cut to the phone's width, and a short screen sits at the bottom next to the prompt field. Two fingers change the font size, dragging down opens the history. The Mac window stays as it is; the real terminal view is still available under Menu → Auto format.
- The history uses the same fixed-width font as the terminal. On some phones it was set in a proportional font.
- A session's quota in the tab list is a small bar with text. The fill with an edge line behind the title is gone; an empty quota looks the same and no longer has a red chip.
- Tab colours are the same seven as in iTerm2's Tab Color menu, in the same order. A colour set on the Mac is recognised as the matching one.
- "/model" is inserted with a space for Claude Code, so the model name no longer sticks to the command.
- When Anthropic refuses the Claude limit check, the helper now waits as long as Anthropic asks instead of asking again every five minutes and extending the block. Until then the app shows the last known state and names the time of the next check. The state survives a restart; windows that have passed count as reset (helper 0.11.0).

## [0.14.11] - 2026-12-18

- Restored the static quota display from 0.14.8, including reset times.

## [0.14.10] - 2026-12-18

- Large pools of color now move behind the host list. Settings → Quota animation includes a live preview even without current readings.

## [0.14.9] - 2026-12-18

- The colored area shows the remaining share. Choose Off, Subtle or Vivid under Settings → Quota animation. Sessions stay neutral when model allowances differ.

## [0.14.8] - 2026-12-18

- The host overview shows when each exhausted model group becomes available again if all required reset times are known.

## [0.14.7] - 2026-12-18

- The slash palette is temporarily disabled. You can still type commands manually.

## [0.14.6] - 2026-12-18

- Clarify remaining quota tracks and phone-only terminal sizing.
- Recommendations name the model group. Each limit shows its own reset time. Terminal hints explain Claude subscription issues and Antigravity model switching.

## [0.14.5] - 2026-12-18

- Highlight Antigravity quota resets in history and remove noisy quota sparkline fragments.

## [0.14.4] - 2026-12-18

- Reset times name their limit. Unavailable readings show the last successful check when known.

## [0.14.3] - 2026-12-18

- Session backgrounds show the remaining percentage. A thin line tracks the tightest limit when history is available.

## [0.14.2] - 2026-12-18

- The unlock screen now shows the same terminal logo as the app icon.
- History collapses repeated blank lines and keeps the live button clear of terminal text.
- Auto format and pinch zoom now affect only the phone. The desktop terminal keeps its size.

## [0.14.1] - 2026-12-18

- Show exhausted model groups before remaining alternatives. Muted session cards mark exhausted providers and distinguish outdated readings.

## [0.14.0] - 2026-12-18

- Open queued Codex questions, navigate with arrows and pin commands per agent.
- Jump to questions, errors and prompts in history. Helper 0.10.0 detects queued questions for notifications.

## [0.13.1] - 2026-12-18

- Session rows and the tab picker show low or exhausted quotas and known reset times. All sessions remain accessible.

## [0.13.0] - 2026-12-18

- Bars now show remaining quota. Compare the tightest limit of each model group and see which one has the most room.
- Tap a card for history, reset times and forecasts. The guide explains the colours. Old and cached readings are excluded from suggestions and forecasts.

## [0.12.0] - 2026-12-18

- Tap the expanded resource chart for network rates, swap, remaining capacity, CPU and RAM peaks and up to ten process groups.
- On HTTP 429 the helper shows the last known Claude usage with its timestamp and backs off before retrying.
- Share the website through the system share sheet or copy its link.

## [0.11.0] - 2026-12-17

### New

- Live while you look, frugal while you don't. With the app in front, tabs and their status arrive twice as fast (every 0.5 s), CPU/RAM/SSD every 2 s (every second with the details open) and the usage limits every 30 s; bars glide to new values. In the background the helper checks tabs only every 3 s, limits are read every 5 minutes and resources not at all; coming back refreshes everything at once. Needs helper 0.9.0 (one tap on "Update" on the host card).
- Tapping a host card folds its details (usage limits and resources) away and back; the card remembers it, and a folded host is not measured. The shell opens with the new terminal button in the card header (it replaces the speedometer, whose job the tap now does).

### Changed

- The "running…" badge: the word stays still and a soft light glides over it, instead of letters being recoloured one by one (which made the text twitch).
- Settings, About: a coding agent instead of the meerkat.

## [0.10.1] - 2026-12-17

### Fixed

- Settings, About: the link chips no longer touch from row to row, and "Open-source licences" lines up with the text above it.

## [0.10.0] - 2026-12-17

### New

- Update the helper from the app. The edit sheet of a host shows the helper's version ("Helper 0.8.0 · up to date"); when it is older than the app, the host card says so and offers "Update". The helper then fetches the package of the app's own release from GitHub, checks it against the release's SHA-256 sums, installs it and restarts; the app reconnects by itself. Only release versions are accepted and nothing restarts if it is already current.

Helper 0.7.0 and older cannot update themselves yet: the app shows the command for that one last time. In the folder you cloned Leitstand into: `git pull && mac/install.sh`. From helper 0.8.0 on, updates come from the app.

## [0.9.2] - 2026-12-17

### Changed

- Usage limits sheet laid out like an Android list: each limit has a name ("5-hour limit", "Weekly limit"), the model it applies to underneath and how much is used on the right. Times and percentages use the phone's own formats and 12/24-hour setting: "Resets Sun, 00:00 (2 days, 2 hours left)" instead of "2 d 2 h", "Updated 3 minutes ago", and the same "81%" in the ring, the rows, the host card and the warning. Codex says "Last used …", because its numbers are from its last use.

## [0.9.1] - 2026-12-17

### Changed

- Host resources: the disk bar and gauge say "SSD" or "HDD", whichever the machine has (read once per host: `diskutil` on macOS, `lsblk` on Linux), instead of a fixed "SSD" and "Disk". When it cannot tell, it says "Disk".

## [0.9.0] - 2026-12-17

### New

- Usage limits of Claude Code, Codex and Antigravity. The host card shows, per tool, its logo and two bars, 5 hours and week, green, amber from 80 %, red from 95 %. Tap them (or "Usage limits" in the mirror's ⋮ menu) for the sheet: every limit, also per model, how full it is, when it resets, a curve of the last 24 hours and a forecast ("at this pace used up at about 16:40", or that it lasts until the reset). Read every minute while the app is open.
- A notification warns when a limit passes 80 % and when it is used up, once per limit and period. Switch it off in Settings → Notifications.

The numbers come from the computer: Codex from its session logs, Antigravity from `agy usage`, Claude Code from Anthropic with Claude Code's own sign-in. That sign-in stays on the computer; the phone receives only percentages. This needs helper 0.7.0 (it includes the tab colours of 0.6.0). In the folder you cloned Leitstand into: `git pull && mac/install.sh`.

## [0.8.0] - 2026-12-17

### New

- Tab colours: iTerm2's tab colours show in the app as the frame of the row, in the tab list and in the mirror's tab switcher. Set one with a long press on a tab ("Colour") or in the mirror's ⋮ menu ("Tab colour"); iTerm2 shows it too. What you colour on the Mac appears on the phone. Nine colours plus "No colour". With tmux the window keeps the colour and its status line entry gets it.

### Changed

- Mirror: phone format is now called Auto format, sits at the bottom of the ⋮ menu and is on from the start, once also after this update. Switched off, it stays off.

Colours need helper 0.6.0. In the folder you cloned Leitstand into: `git pull && mac/install.sh`.

## [0.7.1] - 2026-12-17

### Changed

- Tabs: the mark Claude Code puts in front of the title ("✳", changing dots while it works) is no longer shown, not in the list, the mirror or when renaming. Only the tool's coloured logo stands before the name.

## [0.7.0] - 2026-12-17

### New

- Tab list: the arrows button next to "iTerm2" turns on reorder mode. The arrows on each tab move it up or down, in iTerm2 itself (tmux: the windows). The other way round, the list always follows the order on the Mac, so what you move there moves on the phone. Waiting tabs therefore no longer stand on top; the counter stays.
- Tab list: the chevron folds and unfolds a host's tabs. Open is the default; at the next start each host gets its last fold state back.
- Mirror: a ⋮ menu top right holds the changes view, phone format (checked while on) and "Rename tab".

### Changed

- Rename: the new name stands alone in iTerm2, without an appended " (claude)". The text field starts without the tool name accordingly.

Reordering and renaming without the suffix need helper 0.5.0. In the folder you cloned Leitstand into: `git pull && mac/install.sh`.

## [0.6.5] - 2026-12-17

### Changed

- Mirror: phone format is now an icon toggle without text. It shows a phone while phone format is on and a monitor for the computer's window size; it is filled when on. The tab title gets more room.

## [0.6.4] - 2026-12-17

### New

- Changes: a quiet line under the counts says whether the branch is pushed ("Pushed to origin/main", "2 commits not pushed to origin/main" or "No remote branch"), plus how many new commits are there. Commits not pushed carry a small cloud mark in the list. Leitstand does not ask the server for this; it goes by the last push or fetch on the computer.

## [0.6.3] - 2026-12-17

### Security

- Changes: marking changed words now has a fixed cap on work per file and runs in the background. A very large or crafted diff could keep the phone busy for minutes and freeze the app; now the remaining lines are just shown without word marks.

## [0.6.2] - 2026-12-17

### Changed

- Mirror: the up and down arrows now sit at the left of the key bar, right before Enter, so choosing and confirming in an agent's menu are next to each other.
- Changes: the diff shows old and new line numbers, syntax colours (Kotlin, Java, JavaScript/TypeScript, Python, Go, Rust, Swift, C/C++, shell, SQL, CSS, YAML) and, in edited lines, the changed words on a stronger background. Wrapped lines stay right of the line numbers, tabs become four spaces, each section names its line and function. Colours for the light and dark theme.

## [0.6.1] - 2026-12-17

### Fixed

- Settings → Shortcuts with a large font: "Add examples" sat squeezed next to "Add shortcut" and broke letter by letter; the buttons now go below each other when there is no room. Shortcut names may take two lines instead of being cut off.

## [0.6.0] - 2026-12-17

### Added

- Answers from notifications: when an agent waits in the background, the notification shows its question and choices. "1 · Yes", "Enter" or "Reply" (free text) answer it without opening the app; on a locked phone only after unlocking. Before typing, Leitstand reads the tab again and sends only if it still shows exactly that question. When an agent finishes a run, its last lines are in the notification.
- Changes: a button in the mirror shows what happened in the tab's folder: branch, uncommitted changes and new files with +/− counts and coloured lines, and the recent commits to open. Read only; git runs so that a repository cannot start a program through its settings (hooks, fsmonitor, external diff, textconv, filters, signature checks).
- Shortcuts: your own prompts as buttons at the front of the mirror's key bar, each either sent at once or put into the prompt field. Managed with order and examples under Settings → Shortcuts; a long press in the bar edits.
- A home-screen widget and a Quick Settings tile: how many agents wait or work, as numbers only. A tap opens the one waiting tab or the app.
- App lock (optional, Settings → Security): fingerprint, face or screen lock when the app was in the background for more than a minute. Recents then shows no content.
- Linux servers: helper 0.4.0 mirrors the windows of your tmux sessions on Linux (and on a Mac without iTerm2), with no background service. `mac/install.sh` detects Linux by itself. In the app the section is then called "tmux".

### Changed

- Settings in the order of use: agents, shortcuts, notifications, security, updates, about.
- Texts say "computer" instead of "Mac" where both kinds of host are meant.

### Fixed

- Umlauts that macOS sends decomposed (letter and dots as two characters) now arrive as one character: in tab titles, folder names, the mirror and notifications. Before, the dots could go missing, e.g. "Uber" for "Über".

To update the helper on the Mac, in the folder you cloned Leitstand into (`~/leitstand` if you followed the setup): `git pull && mac/install.sh`.

## [0.5.2] - 2026-12-16

### Changed

- Agents start with their confirmations by default: `claude`, `codex`, `agy`. The new switch "Without confirmations" under Settings → Agent commands brings back the previous commands (`claude --dangerously-skip-permissions` and the like). Commands you typed yourself stay as they are. The warning before the first start on a host now appears only for commands that skip the agent's confirmations. If you used the old defaults, turn the switch on to keep working as before.

### Security

- Mac helper 0.3.0: it serves only clients started over SSH. Until now any program running as you on the Mac could connect to its socket and read or type into every iTerm2 tab with the permission the helper holds. Update the helper on the Mac with `mac/install.sh`.
- Agent mirror: a prompt can no longer end the bracketed paste early. Control characters other than line breaks and tabs are removed before sending, so pasted text with a hidden escape sequence cannot turn into typed keys (and, for example, a shell command in the agent).
- Files: device files, pipes and sockets are not opened, and every download reads at most the size the file had when it was opened. A Markdown image pointing at `/dev/zero` could fill the phone's storage.
- Uploads: file names lose control characters, backslashes and a leading `-`.

## [0.5.1] - 2026-12-16

### Changed

- Files: every entry shows an icon for what it is, on a tile in its own colour: folders, code, shell scripts, data and config, build and lock files, Markdown, text, documents, tables, slides, PDF, images, audio, video, 3D models, archives, packages, databases, keys and secrets (`.env`, `id_ed25519`, `.pem`). Well-known names beat their extension (`package.json`, `Dockerfile`, `LICENSE`, `CHANGELOG`). Hidden entries are drawn quieter, symlinks carry a chain badge, folders a chevron.
- Files: the "Upload" button behaves like "Start agent": full label at the top of the list, only the icon once you scroll. The last row scrolls clear of it, and each folder keeps its scroll position when you go back up.

## [0.5.0] - 2026-12-16

### Added

- Attachments: the paperclip in the terminal and the agent mirror opens a menu with Image, File and Voice recording. Files of any type (up to 100 MB) and recordings made in the app (`.m4a`, up to 10 minutes) are sent unchanged; the agent gets the path. Uploads now go to `~/.leitstand/uploads/` and keep a readable part of the original name; the old `~/.leitstand/images/` is cleaned up as before. The app asks for the microphone the first time you record.
- Files: "Upload" puts files from the phone into the open folder over SFTP, under a hidden temporary name until complete. When a name exists the app asks: keep both (`name (1).ext`, the default), replace or skip.
- Files: the folder icon on the host card opens the machine's files over SFTP, on its own SSH connection and Folders first, hidden files on request, a breadcrumb from the home folder. Markdown (headings, lists, code, tables, quotes, images from the machine), PDF, images and text open in the app with pinch zoom; any file can be shared, saved with Android's save dialog, or opened in another app. No update of the Mac helper is needed.
- commonmark-java (BSD-2-Clause) renders the Markdown; its licence is listed under Settings → About.

### Fixed

- A test of the image cleanup no longer fails now and then when the app's start-up cleanup runs at the same time.

## [0.4.5] - 2026-12-15

### Changed

- The running badge reads "running…" and sits centred: words without descenders are set a little lower, so they look centred in the badge.
- The setup instructions (README, Mac helper README, website) recommend letting a coding agent such as Claude Code or Codex install the Mac helper from the repository, with an example prompt, and show the two commands for a manual install.
- New screenshots on the website and in the README.

## [0.4.4] - 2026-12-15

### Changed

- A running session's "running" badge shimmers: a bright band sweeps over the word from the first letter to the last, the way coding agents show work in progress. With system animations off it stays still.
- The top bar of the host list keeps only the settings icon. Keys and "Add host" are reached from the settings.

## [0.4.3] - 2026-12-15

### Fixed

- The Codex mark was drawn with half its cloud missing on Android: its path used compact SVG arc flags that Android's path parser misreads. All brand marks now use explicit separators, and a render test checks the Codex cloud.

## [0.4.2] - 2026-12-15

### Changed

- The Codex mark in the tab list has a heavier `>_` cutout, so it stays readable at list size.

## [0.4.1] - 2026-12-15

### Fixed

- 0.4.0 crashed on every start: background supervision read a field before it was set. Starting the app works again.

## [0.4.0] - 2026-12-15

### Added

- Start agents from the app: the floating action button „Start agent“ on the host list opens a sheet with the
  project folders on the Mac (per host, default `~`; browse freely into subfolders and back up, create
  new folders directly from the app, search, the last 8 used on
  top, hidden folders left out, at most 500), then Claude Code, Codex or Antigravity — each
  started without confirmations in a NEW iTerm2 tab in that folder — or „Open tab only“. The app
  then opens the new tab's mirror. The first agent start on a host explains what „without
  confirmations“ means. The commands are full commands, not shell aliases, editable under
  Settings → Agent commands (empty = default, Reset). Needs the updated Mac helper (protocol v1
  with `caps`, requests `dirs`, `mkdir` and `launch`); an older helper gets „update the helper“ instead.
  The helper only lists and enters folders inside the user's home (also through symlinks); the new
  tab starts in the folder (its initial working directory), only the command is typed. Folders
  with control or format characters or a backslash are left out and refused; control and format
  characters are refused in the command. A start survives rotation, the sheet stays open while
  it runs, and a start without an answer in time says „Start unclear“ — a reply within 60 s
  still opens the tab.
- Each iTerm2 tab shows its tool's official brand logo in the tool's colour (Claude orange, Codex
  green, Antigravity blue, shell neutral); the mirror view's top bar shows it next to the tappable
  tab switcher, and status detection handles iTerm2 NUL-padded cells, custom Claude status lines /
  spinners above the prompt box and multi-line Codex footers reliably.
- Rename and close iTerm2 tabs from the phone: a long press on a tab in the host list or in the
  mirror's tab switcher offers „Rename“ (a dialog prefilled with the title; empty names are refused,
  control and format characters are dropped, at most 80 characters) and „Close“ (after a
  confirmation that names the tab, because a running agent is stopped). Both act on iTerm2 itself:
  the helper sets the session's name or closes the session, and the change comes back through the
  normal tab list; closing the tab that is open in the mirror returns to the host list. Both are
  also accessibility actions. Needs the updated Mac helper (caps `rename` and `close`); with an
  older helper the items are absent. The helper only touches a session that is in its current
  tab list.
- Live host resources on each host card: compact live CPU, RAM and disk bars at a glance, expandable
  inline to radial arc gauges, a 30-sample live CPU/RAM sparkline chart, load average, uptime and
  top CPU processes over SSH for macOS and Linux hosts, plus `Tab` in the mirror's key bar lighting
  up to copy suggested shell or agent prompts directly into the prompt field for editing or sending.
- Send images into sessions. Mirror view: a paperclip next to the prompt field opens the photo
  picker; the images show as a preview row above the field, each with a remove button. Send works
  with text, images or both. The images upload first, then every path goes into the tab as its own
  paste, then the text, and Enter follows 300 ms later as a separate write, so Claude Code and
  Codex attach the images instead of asking to read a file. If only Enter does not arrive, the
  app says so and the user presses Enter in the tab. The send runs on when the phone is rotated;
  the field empties once the prompt went out. If an image that was still being prepared when Send
  was tapped then fails, nothing is sent and text and the remaining images stay.
- SSH terminal: an image button in the top bar. The upload starts at once with progress and a
  cancel button; the paths are inserted at the cursor without Enter, as pastes when the running
  program has bracketed paste on (agents do), otherwise typed. One batch at a time.
- Share from other apps: Leitstand appears in the share sheet for images. The start page shows a
  banner to pick a session; with a session screen already open, a snackbar offers „Hier anhängen“.
  Only `content://` URIs of other apps are accepted, never the app's own data.
- Images go over the session's existing SSH connection (no SFTP, nothing to install) to
  `~/.leitstand/images/` on the machine (700/600); files named `leitstand-*` older than 7 days are
  removed at each upload. At most 10 images per prompt; PNG up to 8 MB is sent unchanged, anything
  else becomes JPEG (quality 85, long edge 2000 px); a result over 10 MB is rejected; a source over
  64 MB is rejected while copying. A file gets its final name only once the remote byte count
  matches what was sent, so a cancelled or broken upload leaves nothing behind. An upload stops
  after 30 s without progress or 120 s without an answer, and Cancel returns at once, also on a
  dead connection. Images need no permission of their own.

- Mirror view: scrollback history. Swiping down with one finger while the view is at its top
  loads the tab's last 1000 lines (the visible screen included) and shows them frozen, in the
  terminal's font and colours, opening at the last line; they scroll freely, sideways too. „Back
  to live“, pulling up past the last line, system back or any input (key bar, keyboard, prompt)
  returns to the live picture. A dot on the button marks a newer screen, „Agent is waiting“ an
  agent that asks something. Nothing arrives within 5 s: „History not loaded“, the view stays live.
  Long-press lines to select and copy a contiguous range; no search, nothing older than the 1000 lines.
- Settings (gear in the host list's top bar) with Hosts, Updates, Notifications, Agent commands and About. Adding a new host lives in the top bar's menu and under Settings → Hosts. Updates: „Check for updates
  automatically“ (on by default; once a day when online and when the app opens), the state („Up to
  date“, „Version x is available“, last check) and „Check now“. When a newer version is known, a card
  on the host list (and in Settings) offers „Install“: download into the cache with progress,
  SHA-256 and size check, then Android's installer (which also checks the signature against the
  installed app). Missing „Install unknown apps“ leads to the system setting and continues on return;
  failures say what happened and offer the download page. „Cancel“ during the copy into the
  installer abandons the session before its commit (no confirmation appears); a late result or
  abandon of an earlier session never touches the current one. Only stable SemVer versions of
  `leitstand-vX.Y.Z.apk` from `leitstand.celox.io/files/` or this repo's GitHub releases are
  accepted; requests carry no device identifier. Switched off, the app never asks for updates.
  Notifications: alerts while in the background when an agent waits for input or finishes a run
  (each switchable; tapping opens the tab's mirror), backed by a foreground service while SSH
  shells or supervised iTerm2 bridges are active.
  About: version, what the app is, author, links (product page, source, changelog, licence,
  celox.io), open-source licences of the libraries, donate button. Licence: MIT (`LICENSE`).
- Versions follow SemVer 2.0.0 strictly: versionName and every changelog heading must parse, and the
  release workflow fails unless the tag is `v` + versionName.
- New permissions: `REQUEST_INSTALL_PACKAGES`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_SPECIAL_USE`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`; WorkManager adds
  `RECEIVE_BOOT_COMPLETED`.
- Documentation in English and German (README, changelog), contribution guide, security policy
  with the release fingerprint, code of conduct.

### Changed

- The launcher icon is the `>_` shell prompt mark (adaptive, with a monochrome themed layer and a
  24 dp status-bar silhouette); About, the README banner and the product page show the redesigned
  Leitstand meerkat sentinel in a dark control room. All of it is drawn by `scripts/art.py`.

### Removed

- Mirror view: the 1, 2 and 3 keys in the key bar. Menus are answered with the arrows and Enter.

## [0.2.1] - 2026-12-14

### Changed

- Mirror, „Phone format“: the font is a readable size of its own (11, about 58 columns on a
  1080 px phone; the system font scale no longer shrinks the grid to ~30 columns), and the tab
  gets exactly the cells that fit, measured the way termlib measures — no cut-off right column,
  no half row at the bottom. Pinch to zoom changes the size, resizes the tab when the fingers lift
  and is remembered.
- Mirror at Mac size: all rows fill the height at a readable size instead of squeezing the whole
  width onto the screen; the view pans with one finger and follows the cursor (5 s pause after
  moving it by hand). Pinch zoom is remembered as well.
- The green frame termlib drew around a fixed-size terminal is gone.
- ANSI palette with readable colours on the dark background (every colour but black ≥ 4.5:1);
  blue links were 2.2:1. Applies to the SSH terminal too; 256-colour and truecolor values are
  drawn as sent.
- Agent bar: fades with a chevron at an edge that has more keys, so a cut-off key reads as
  „scroll for more“.
- iTerm2 tab list: the status badge keeps a gap to long folder paths; the „Add host“ button
  shrinks to its icon once the list is scrolled, and the list ends further above it.

## [0.2.0] - 2026-12-13

### Added

- iTerm2 bridge: the Mac helper `leitstand-iterm` (`mac/`, installed with `mac/install.sh`) lists
  and mirrors iTerm2 tabs over one SSH channel without a PTY or an open port.
- Host card action „Find iTerm2 tabs“; hosts where the helper answered are remembered and their
  bridge opens automatically with the start screen. The „iTerm2“ group shows each tab's tool,
  title, folder and status (waiting / running / done), waiting tabs first, with a counter.
  Pull to refresh or „Retry“ reconnects at once (at most every 2 s); automatic retries when the
  screen comes back back off from 5 s up to one minute.
- Mirror view: the tab's screen drawn by termlib, fitted to the width, two-finger zoom and move;
  keyboard, agent bar (1, 2, 3, Enter, Esc, ⇧Tab, Ctrl+C, arrows) and a prompt field (sent as a
  bracketed paste plus Enter) type into the tab.
- „Phone format“ resizes the tab's window to the phone (not shrunk by the soft keyboard, resizes
  debounced); switching it off, leaving the view or 30 s in the background give the window its
  size back, and it is applied again after a reconnect. A phone that just goes silent (airplane
  mode) is covered by the helper: the app pings every 15 s, the helper restores after 45 s
  without a request — so within about a minute.
- Input that cannot be sent shows a snackbar; a prompt stays in its field.
- Clear messages instead of endless loading: helper not installed (with the install command),
  iTerm2 not running, Mac not reachable, tab closed on the Mac. „iTerm2 not running“ names the
  helper daemon and `mac/install.sh` and shows the Mac's own reason; without a tab list within
  20 s the app gives up with that message.
- The Mac helper runs as a LaunchAgent (`io.celox.leitstand-iterm`) in the user's GUI session,
  where iTerm2's AppleScript authentication works; `leitstand-iterm serve` over SSH only pipes to
  its Unix socket (`~/.local/share/leitstand/iterm.sock`, 0600). Each connection restores its own
  resized windows when it ends, also when the SSH side is killed. `serve --direct` keeps the old
  in-process mode. `mac/install.sh` installs and reloads the agent; `--uninstall` removes it.
- The helper never blocks on a full SSH pipe (phone off the network, busy tab): output is
  non-blocking, screen frames pause above 1 MB of backlog, and the idle restore still happens.
  After an idle restore the app applies the phone format again as soon as it is back.

### Notes

- Not verified on a device or against a real Mac over SSH yet; the steps are in
  `docs/e2e-checkliste.md`. The daemon path was checked on the Mac from a process outside iTerm2
  (launchd), not yet from a real SSH login.
- The helper answers `history` (scrollback), but the app does not show it yet.

## [0.1.0] - 2026-12-06

### Added

- Project scaffold: Android app `io.celox.leitstand` (Kotlin, Compose, Material 3 Expressive),
  English and German strings.
- Backups never contain the database or the key vault.
- The full BouncyCastle provider is installed at app start (needed by the SSH library).
- CI: unit tests and lint on every push to `main`; signed release APK on a `v*` tag.
- Host list, host editor, key management (generate, import, copy and share the public key) and
  a terminal screen (termlib). Open shells keep running when the phone rotates or you go back
  to the host list; a changed host key is refused with both fingerprints shown.
- Hosts and keys: private keys are stored in the app database, sealed with AES-256-GCM under a
  non-exportable key in the Android Keystore (AndroidKeyVault); the plain key never touches disk.
- „Disconnect“ closes the SSH channel and connection off the main thread, so the remote shell
  really ends; deleting a host also closes its sessions.
- Trust on first use: the host-key fingerprint is shown once and stored; a changed key, including
  a change of key type, is refused with both fingerprints.
- SSH shell over sshj with the termlib terminal view.

### Notes

- Device verification is pending: nothing has been run on an emulator or phone yet. The checklist
  is in `docs/e2e-checkliste.md`.
