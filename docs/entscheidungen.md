# Entscheidungen (Phase 0)

## Terminal-Emulator

Stand: 2026-12-06, Spike Task 0.1 (`spikes/terminal` = Termux, `spikes/termlib` = termlib; beide nicht im Repo).

### Kandidaten und Lizenz (aus den LICENSE-Dateien am Tag gelesen)

**Termux** (`termux/termux-app`, Tag `v0.118.3`, 2025-05-22 — die jüngste stabile Version; `v0.119.0-beta.3` ist ebenfalls von 2025-05-22, seitdem keine Veröffentlichung)

`LICENSE.md` im Repo-Wurzelverzeichnis, wörtlich:

> The `termux/termux-app` repository is released under [GPLv3 only](https://www.gnu.org/licenses/gpl-3.0.html) license.
> ### Exceptions
> - [Terminal Emulator for Android](https://github.com/jackpal/Android-Terminal-Emulator) code is used which is released under [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0). Check [`terminal-view`](terminal-view) and [`terminal-emulator`](terminal-emulator) libraries.
> - Check [`termux-shared/LICENSE.md`](termux-shared/LICENSE.md) for `termux-shared` library related exceptions.

Befund: **„getrennt lizenziert" lässt sich nicht bestätigen.** `terminal-emulator/` und `terminal-view/` enthalten am Tag **keine** eigene LICENSE-Datei und keine Lizenz-Header in den 21 Java-Dateien (nur `termux-shared/` hat eine). Die Ausnahme betrifft nur den von jackpal übernommenen Code (Apache 2.0); die später von Termux geschriebenen Teile fallen unter die Repo-Lizenz GPLv3. Wer die Bibliothek einbindet, kann sich nicht auf „Apache" für das Ganze berufen. Praktisch: Termux einzubinden ist rechtlich unklar bis GPLv3-pflichtig.

**ConnectBot termlib** (`connectbot/termlib`, Tag `0.3.15` vom 2026-11-12; Maven Central kennt zusätzlich `0.4.0`, letzter Commit 2026-12-03)

`LICENSE` im Wurzelverzeichnis: Volltext **Apache License, Version 2.0, January 2004**; jede Quelldatei trägt den Header „Copyright 2025 Kenny Root … Licensed under the Apache License, Version 2.0". POM von 0.4.0: `<name>The Apache License, Version 2.0</name>`. Eingebunden: libvterm (MIT) per JNI. Eindeutig, keine Copyleft-Wirkung.

### Termux: Byte-Strom statt Subprozess (im Emulator verifiziert)

Koordinaten: `com.github.termux.termux-app:terminal-view:v0.118.3` und `…:terminal-emulator:v0.118.3`, Repository **JitPack** (`maven("https://jitpack.io")`, per `content`-Filter auf `com.github.termux.termux-app` beschränkt). Der JitPack-Build löst auf, die Native-Bibliothek ist im AAR. Termux' eigene POMs nennen `com.termux:terminal-view:0.118.0`; die gibt es nirgends außer über JitPack.

`TerminalView` ist `final` und verlangt eine `TerminalSession`, die ebenfalls `final` ist und im Konstruktor nur Subprozess-Parameter kennt (`initializeEmulator()` ruft `JNI.createSubprocess`). Funktionierender Weg ohne Reflexion und ohne Prozess:

1. Eine eigene Hilfsklasse im **Paket `com.termux.terminal`** (Split-Package im eigenen Modul, ein Classloader, deshalb gilt Package-Private-Zugriff) baut `TerminalSession("/none", "/", [], [], 2000, client)` und setzt
   - `session.mEmulator = TerminalEmulator(output, cols, rows, cellW, cellH, 2000, client)` mit einem eigenen `TerminalOutput` (`write(byte[],off,len)` = Antworten des Emulators wie DSR/DA → SSH-Kanal; außerdem `titleChanged`, `onBell`, `onCopyTextToClipboard`, `onPasteTextFromClipboard`, `onColorsChanged`);
   - `session.mShellPid = 1`, sonst verwirft `TerminalSession.write()` jede Eingabe (`if (mShellPid > 0)`);
   - einen Daemon-Thread, der `session.mTerminalToProcessIOQueue.read(buf, true)` blockierend leert und die Bytes an den SSH-Kanal schickt (das ist der Eingabeweg: Tastatur/IME → `TerminalView` → `session.write` → Queue → Thread).
2. Ausgabe vom Kanal: auf dem **Main-Thread** `emulator.append(bytes, n)` und danach `terminalView.onScreenUpdated()` (eigener Handler statt `TerminalSession.MainThreadHandler`).
3. `AndroidView { TerminalView(ctx, null) }`: **erst** `setTextSize(px)` (legt den Renderer an), **dann** `setTypeface(...)` — umgekehrt NPE. Danach `setTerminalViewClient(...)`, `attachSession(session)`.
4. Größe: der Emulator wird mit einer Startgröße (80×24) erzeugt; `TerminalView.updateSize()` ruft `session.updateSize()`, das bei vorhandenem Emulator `JNI.setPtyWindowSize(fd=0,…)` (ioctl, Ergebnis ignoriert, harmlos) und `emulator.resize()` aufruft. Es gibt **kein Resize-Callback**: die neue Größe muss man nach dem Layout aus `view.mEmulator.mColumns/mRows` lesen (`addOnLayoutChangeListener` + `post`) und als SSH-`window-change` weitergeben.
5. Zu implementieren: `TerminalSessionClient` (15 Methoden, fast alle leer; `onTextChanged` → `view.onScreenUpdated()`, `getTerminalCursorStyle` → `null`), `TerminalViewClient` (`onSingleTapUp` muss Fokus + Soft-Keyboard selbst anfordern; `shouldEnforceCharBasedInput()`; `isTerminalViewSelected()`=true; `readControl/Alt/Shift/FnKey()` für eine eigene Zusatztasten-Leiste; `onCodePoint`, `onKeyDown` → false = Standardverarbeitung).

Verifiziert auf `emulator-5554` (API 35): Rahmenzeichen `╭─│┼├┤┬┴╰╯`, 256-Farben-Hintergründe und Graustufen, 16 Basisfarben, Truecolor, kursiv/unterstrichen/fett, `ä ö ü ß Ä Ö Ü`, Emoji 😀 🚀 ✅ (farbig, in einer Zelle-Breite 2). Tippen über `adb input` kommt als `hello`, Enter als `\r`, Backspace als `0x7f` an (Echo-Test). Resize bei eingeblendeter Tastatur 49×50 → 49×31 funktioniert mit `imePadding()`.
Screenshot: `docs/spike-bilder/termux-spike.png`.
Beobachtung: Zellen, die vor einem Resize nur aus Leerzeichen mit Hintergrundfarbe bestanden, gingen beim Umbrechen verloren (nur Bildschirminhalt vor dem Resize; später gesendete Inhalte sind korrekt).

IME-Verhalten der View: `shouldEnforceCharBasedInput()=true` → `inputType = TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | NO_SUGGESTIONS` (Gboard zeigt die Zifferreihe, keine Vorschläge, Eingabe zeichenweise statt Wörter-Komposition); `false` → `TYPE_NULL`. Sondertasten kommen als `KeyEvent`, Text über `commitText` → `writeCodePoint` (UTF-8). Ctrl/Alt kommen nur über `readControlKey()/readAltKey()` aus dem Client (die eigene Zusatzleiste setzt sie).

### termlib: Byte-Strom ist der Normalfall; Toolchain-Problem

Koordinaten: `org.connectbot:termlib:0.3.15` (oder `0.4.0`), **Maven Central** — kein JitPack nötig. API (`lib/api.txt`): `TerminalEmulatorFactory.create(looper, initialRows, initialCols, defaultForeground, defaultBackground, onKeyboardInput: (ByteArray)->Unit, onBell, onResize: (TerminalDimensions)->Unit, onClipboardCopy, …)`, `emulator.writeInput(bytes[, off, len])` für Kanal→Terminal, `@Composable Terminal(emulator, modifier, typeface, fontSize, …, onTerminalTap, onPasteRequest, modifierManager, …)`. Eingabe, Resize und Bell sind Callbacks; kein Subprozess, keine Unterklassen, kein Paket-Trick. Eigene Zusatztasten über `ModifierManager`, `dispatchKey`/`dispatchCharacter`. IME in `ImeInputView`: Standard `TYPE_NULL | PASSWORD | VISIBLE_PASSWORD | NO_SUGGESTIONS`, optional Compose-Modus (`ComposeController`) mit vollem Editor und `ImeShortcutInputMode`. Zusätzlich Auswahl mit Lupe, Zoom, Komplexschrift-Shaping, Inline-Images.

**Toolchain:** termlib verlangt `compileSdk 37`, Kotlin-Metadaten 2.4.21, `androidx.core 1.19.1`, Compose 1.12/1.13. Gegen die in den Global Constraints festgelegten Versionen (AGP 8.7.3, Kotlin 2.1.0, compileSdk 35) scheitert der Build in `checkDebugAarMetadata` („requires … compile against version 37 or later"). Der Spike `spikes/termlib` baut dagegen mit **AGP 9.1.1 + Gradle 9.3.1 + Kotlin-Compose-Plugin 2.4.21 + compileSdk 37** (AGP 9 bringt Kotlin eingebaut mit, `kotlin.android`-Plugin entfällt, `android.experimental.lint.version` muss weg) fehlerfrei durch (`assembleDebug` grün).

**Laufzeit-Test auf dem Emulator: noch offen.** Zeitablauf: alle Termux-Läufe (Build, Installation, Screenshots, Tipp-Test) liefen vollständig *vor* dem Auftauchen des echten Geräts, jeweils mit festem Ziel (`ANDROID_SERIAL=emulator-5554` bzw. `adb -s emulator-5554`). Die erste vollständige `adb devices`-Ausgabe zeigte nur den Emulator; spätere Vorab-Prüfungen habe ich mit `| tail -2` gekürzt, sie hätten ein zweites Gerät also nicht zuverlässig gezeigt — ein früheres Auftauchen kann ich nicht ausschließen, es wurde aber nie auf ein anderes Gerät als `emulator-5554` installiert oder zugegriffen. Beim Versuch, termlib zu installieren, war der Emulator kurz `offline`; danach zeigte `adb devices` zusätzlich ein echtes Gerät (per WLAN-Debugging). Ab da keine Gerätebefehle mehr. Rendering und IME von termlib sind deshalb **unbestätigt**.

### Entscheidung

**Entscheidung: connectbot termlib (Apache-2.0), Version `0.4.0`.** Begründung: Termux `terminal-*` liegt ohne eigene LICENSE in einem GPLv3-Repo — für eine später öffentliche App nicht tragbar. Zusätzlich: Byte-Strom ist öffentliche API (`writeInput` / `onKeyboardInput` / `onResize`) statt Package-Private-Trick; nativ Compose; aktiv gepflegt (viele Releases Nov/Dez 2026, letzter Commit 2026-12-03, 30 offene Issues) gegenüber Termux (letzte Version 2025-05-22, 667 offene Issues).

**Version: `0.4.0`, nicht `0.3.15`.** 0.4.0 ist das neueste Release auf Maven Central und baut (`assembleDebug`, geprüft) mit genau der Ziel-Toolchain unten; 0.3.15 hat dieselben Anforderungen (compileSdk 37, Kotlin 2.4.21), bietet also keinen Vorteil. Noch kein Laufzeittest mit 0.4.0 (siehe oben; der Aufbau des Spikes ist für beide gleich).

**Folge: Toolchain-Anhebung** auf AGP 9.1.1 / Gradle 9.3.1 / Kotlin 2.4.21 (Compose-Plugin) / compileSdk 37 (targetSdk bleibt 35); ersetzt die gepinnten pegel-Versionen. Mit AGP 9 entfällt das `kotlin.android`-Plugin (Kotlin ist eingebaut), `android.experimental.lint.version` muss entfernt werden.

**Offen:** termlib-Laufzeittest (Rahmenzeichen, 256 Farben/Truecolor, Umlaute, Emoji, IME: Enter→`\r`, Backspace→`0x7f`) auf dem Emulator — wird nachgeholt, sobald kein echtes Gerät mehr an adb hängt.

**Rückfall, falls er scheitert:** Termux `v0.118.3` über JitPack mit dem oben beschriebenen Byte-Strom-Hilfsmodul (Lizenz vorher beim Termux-Projekt klären; sonst wäre die App GPLv3).

## SSH

Stand: 2026-12-06, Spike Task 0.2 (`spikes/ssh/jvm` = JVM-Lauf, `spikes/ssh/android` = instrumentierter Check; nicht im Repo, `spikes/` ist ignoriert).

### Entscheidung

**Bibliothek: sshj `com.hierynomus:sshj:0.41.2`** (Maven Central, aktuellstes Release; Jar 0,6 MB) mit **BouncyCastle `bcprov-jdk18on:1.84` + `bcpkix-jdk18on:1.84`** (genau die Version, die sshj 0.41.2 transitiv erwartet; 1.87 ist neuer, aber ungetestet mit sshj). Weitere Laufzeit-Abhängigkeiten: `slf4j-api:2.0.17`, `asn-one:0.6.0` (kommt transitiv).

### Testserver

`test-infra/sshd/` (Dockerfile, `entrypoint.sh`, `run.sh`): Alpine 3.20, openssh-server (OpenSSH 9.7), tmux 3.4, bash, `LANG=LC_ALL=C.UTF-8`, Benutzer `leitstand`, nur Schlüsselanmeldung (`PasswordAuthentication no`, geprüft: Passwort-Versuch → `Permission denied (publickey)`). Host-Port 2222, Schlüssel aus Umgebungsvariable `AUTHORIZED_KEY` (mehrere Zeilen erlaubt). Start: `AUTHORIZED_KEY="$(cat key.pub)" test-infra/sshd/run.sh`. `run.sh` wartet (bis ca. 15 s), bis sshd wirklich antwortet, und bricht sonst mit Fehlermeldung ab; fehlendes oder nicht laufendes Docker wird lesbar gemeldet. **Host-Schlüssel (ed25519, RSA) liegen im benannten Docker-Volume `leitstand-sshd-hostkeys`** und bleiben über Neustarts und Neuanlage des Containers gleich (verifiziert: zwei `run.sh`-Läufe, gleiche `ssh-keyscan`-Fingerabdrücke) — TOFU-Tests dürfen sich darauf verlassen; neue Schlüssel nur mit `docker volume rm leitstand-sshd-hostkeys`. Verifiziert: `ssh -p 2222 leitstand@localhost tmux -V` → `tmux 3.4`. Fallstrick: ein gesperrtes Alpine-Konto (`adduser -D` ohne Passwort) lehnt sshd ab, auch bei Schlüsselanmeldung — das Dockerfile setzt deshalb ein zufälliges, unbenutzbares Passwort. Hinweis: mit `SendEnv LANG` des Clients kommt in der Sitzung die Sprache des Clients an (z. B. `de_DE.UTF-8`); der Server setzt `C.UTF-8` nur als Rückfall, die App muss selbst eine UTF-8-Locale anfordern bzw. in der Shell setzen.

### Schritt 2 — JVM gegen den Container: bestanden

Mit ed25519-Schlüssel (OpenSSH-Format, ohne Passphrase): `exec("echo ok")` → `ok`; PTY-Shell (`xterm-256color`, 80×24) → `stty size` = `24 80`, `$TERM` = `xterm-256color`, `ä╭─│` kommt unverändert zurück; `changeWindowDimensions(100, 30)` → `stty size` = `30 100`. Dabei war der Provider-Austausch aktiv (`Security.removeProvider("BC")` + `insertProviderAt(BouncyCastleProvider(), 1)`); eine Plain-JVM hat kein BC, der Test beweist hier nur, dass der Codepfad läuft. sshj 0.41.2 braucht für ed25519 **kein** `net.i2p.crypto:eddsa` mehr (Ed25519 läuft über BC bzw. JCA).

### Schritt 3 — Emulator: **offen — echtes Gerät an adb**

Beim Start war neben `emulator-5554` ein echtes Gerät an adb angeschlossen. Deshalb **kein** `install`/`connected*`/`adb`-Gerätebefehl. Gebaut (nur `assembleDebug assembleDebugAndroidTest`, grün, AGP 9.1.1 / Gradle 9.3.1 / Kotlin 2.4.21 / compileSdk 37 / minSdk 26): `spikes/ssh/android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`. Tests: `providerStateBeforeSwap` (protokolliert, was der „BC" von Android ist: Klasse, Version, ob Ed25519 daraus geht), `ed25519ExecPtyResize`, `rsaPemWorksToo` — Logs unter Tag `SSHSPIKE`, Ziel `10.0.2.2:2222`. Ausführen, sobald nur noch Emulatoren an adb hängen: `ANDROID_SERIAL=emulator-5554 ./gradlew connectedDebugAndroidTest` (vorher `adb devices` vollständig lesen).

**Unbestätigt, aber nach Stand der Technik zu erwarten:** Androids eingebauter „BC"-Provider ist eine abgespeckte, alte Fassung (Provider-Name `BC`, ohne Ed25519/X25519 und moderne KEX); er muss vor Gebrauch entfernt und der volle Provider an Position 1 eingesetzt werden — `Security.removeProvider("BC"); Security.insertProviderAt(BouncyCastleProvider(), 1)` (nicht `addProvider`: der Name ist belegt, und Position 1 sorgt dafür, dass er vor den Systemprovidern gefragt wird). Das Setup gehört vor die erste `SSHClient`-Nutzung (z. B. `Application.onCreate`). Paketierung: `META-INF/versions/9/OSGI-INF/MANIFEST.MF`, `META-INF/MANIFEST.MF`, `DEPENDENCIES`, `LICENSE*`, `NOTICE*` in `packaging.resources.excludes` — der Build lief damit fehlerfrei; ob R8 in Release (Konfiguration für BC/sshj-Reflexion) zusätzliche Keep-Regeln braucht, ist ungeprüft (Phase 1).

### Schritt 4 — Mac über Tailscale: bestanden (2026-12-06)

Wegwerf-Schlüssel (ed25519), befristet als eine Zeile in `~/.ssh/authorized_keys` mit `from="<Tailscale-Adresse des Macs>,127.0.0.1,::1"` und ohne Weiterleitungen; nach dem Test entfernt, Datei per `cmp` byte-gleich mit der Sicherung. sshj 0.41.2 gegen die Tailscale-Adresse des Macs, Port 22 (Server `OpenSSH_10.5`): `exec=ok`, PTY 80×24, `TERM=xterm-256color`, UTF-8-Rundweg `ä╭─│`, Resize auf 100×30 — alles grün. macOS-sshd braucht nichts Besonderes (Remote Login ist an).

**Wichtig für Phase 3/4:** `tmux` liegt unter `/opt/homebrew/bin` (Version 3.8, auf dem Mac eine laufende Sitzung). Ob es im PATH einer Nicht-Login-`exec`-Sitzung liegt, ist nicht belegt (im Test wurde der PATH gesetzt). Die App muss `tmux` deshalb robust finden: zuerst `command -v tmux`, sonst die üblichen Pfade (`/opt/homebrew/bin`, `/usr/local/bin`, `/usr/bin`), den gefundenen Pfad je Host merken.

### Schritt 5 — Vergleich mit Apache MINA SSHD

Aktuell `sshd-core 2.20.1` (stabil) bzw. `3.0.0-M7` (Milestone); `sshd-core` + `sshd-common` je ~1 MB (3.0.0-M7), dazu eigene Abhängigkeiten, bei 2.x die Bündelvariante `sshd-osgi` 1,9 MB. sshj ist mit 0,6 MB kleiner. MINA ist primär Server-orientiert, bietet aber einen Client; Android wird **nicht offiziell unterstützt** (nutzt NIO.2/`java.nio.file`, auf Android erst ab API 26 verfügbar und lückenhaft — Projekte wie ConnectBot weichen deshalb auf eigene SSH-Stacks aus). sshj ist reiner Client, hat eine kleine, direkte API (`startSession`, `allocatePTY`, `changeWindowDimensions`), läuft mit BC, und ist auf Android weit verbreitet. **sshj gewählt.**

### Folgen für Phase 1

- Provider-Austausch beim App-Start, mit Test (`removeProvider`/`insertProviderAt`, dann Ed25519-Handshake).
- Host-Key-Prüfung: im Spike `PromiscuousVerifier`; produktiv ein eigener `HostKeyVerifier` (Review-Punkt 1).
- Connect-Timeout 10 s ist gesetzt (`connectTimeout`), Review-Punkt 2 ist in Phase 1 mit Test zu pinnen.
  Seit 0.29.2 gilt das nur für den Verbindungsaufbau (TCP). Der SSH-Handshake danach darf 40 s dauern
  (`HANDSHAKE_TIMEOUT_MS`): Auf einem stark ausgelasteten Mac kam die erste Zeile des SSH-Servers erst
  nach 3 bis 19 s, über die lokale Adresse dagegen in unter 1 s. Reißt auch diese Frist, meldet die
  App `SshError.Slow` („an, aber ausgelastet“) statt „nicht erreichbar“.
- Shell: PTY mit `xterm-256color` und UTF-8-Locale selbst anfordern (Review-Punkt 3).

## Status-Quellen (Task 0.3, 2026-12-06)

Grundlage für den Host-Agenten (Phase 4): woran erkennt er, ob Claude Code, Codex oder Antigravity in einem tmux-Pane **läuft**, **auf den Nutzer wartet** oder **fertig** ist? Phase 1 braucht das nicht. Versionen am Tag: Claude Code 2.1.337, Codex CLI 0.174.0, Antigravity CLI (`agy`) 1.5.25. Mitschnitte in `agent/testdata/panes/` (`tmux capture-pane -p`, 120×40, eigener tmux-Server `-L leitstand-probe`, Standard-Berechtigungsmodus, jede Freigabe abgelehnt; Pfade → `~`, E-Mail → `user@example.com`, benutzerspezifische Statuszeilen von Claude entfernt).

### Prozessnamen im Pane

Der Pane-Prozess (`pane_pid`) ist die Login-Shell (`-zsh`); das Werkzeug ist ihr Kind. Maßgeblich ist daher `pane_current_command` (Vordergrundprozess) und `ps -axo pid,ppid,comm` der Kinder des `pane_pid`:

| Werkzeug | `pane_current_command` | `comm` des Kindes |
|---|---|---|
| Claude Code | **`2.1.337`** (die Versionsnummer; die Binärdatei liegt unter `~/.local/share/claude/versions/2.1.337`, `~/.local/bin/claude` ist ein Symlink) | `…/versions/2.1.337` |
| Codex | `codex` | `…/@openai/codex-darwin-arm64/vendor/aarch64-apple-darwin/bin/codex` (Node-Wrapper startet das native Binary) |
| Antigravity | `agy` | `~/.local/bin/agy` |

Folge: Claude lässt sich **nicht** über den Namen `claude` erkennen, sondern über Pfad-Muster `*/claude/versions/*` im Kindprozess (`ps -o args=`) oder eine Versionsnummer als Befehlsname. Claude startet zudem Hilfsprozesse (`npm exec …mcp`, `caffeinate`) als weitere Kinder — nur den Vordergrund-/Kind-Prozess mit dem Muster nehmen.

### Hook-/Notify-Mechanismen (nur aus Doku, `--help`, Binary-Strings und Changelog; nichts installiert)

**Claude Code** — `hooks` in `~/.claude/settings.json` (oder Projekt-`.claude/settings.json`). Relevante Ereignisse: `Notification`, `Stop` (Antwort fertig), außerdem `PermissionRequest`, `UserPromptSubmit`, `PreToolUse`/`PostToolUse`, `SessionStart/End`. Der Hook-Befehl bekommt JSON auf **stdin**. Die Matcher-Liste von `Notification` ist länger als zwei Einträge (geprüft gegen [code.claude.com/docs/en/hooks](https://code.claude.com/docs/en/hooks), 2026-12-06): `permission_prompt` (Freigabe nötig, Hook feuert erst, wenn die Abfrage **~6 s** offen ist), `idle_prompt` (Claude war vor ~60 s fertig, keine Eingabe seitdem), `elicitation_dialog` / `elicitation_url_dialog` (MCP-Server fragt, nach ~6 s ohne Eingabe), `elicitation_complete`, `elicitation_response`, `auth_success`, `auth_storage_failure`, `agent_needs_input` und `agent_completed` (**nur** Hintergrund-Sitzungen bei geöffneter Agent-Ansicht bzw. Teammate-/Classifier-Hinweise — nicht für eine normale Pane-Sitzung), `quota_auto_resume_fired/_stale/_disabled`, `plugin_notification`.

**Empfehlung für Phase 4:** „wartet auf dich“ = `Notification` mit `permission_prompt` (Freigabe) und `elicitation_dialog`/`elicitation_url_dialog` (MCP-Frage); optional zusätzlich `PermissionRequest` (Ereignis existiert, Verzögerungsverhalten nicht im Detail gelesen). „Fertig“ = **`Stop`**, nicht `idle_prompt` (der kommt erst ~60 s später und taugt höchstens als „liegt seit einer Minute brach“). „Läuft“ = `UserPromptSubmit` bis `Stop`. `agent_*` ignorieren. Beispielpayload `Notification`, **aus Doku** ([hooks, Abschnitt Notification](https://code.claude.com/docs/en/hooks)):

```json
{ "session_id": "abc123", "transcript_path": "~/.claude/projects/.../00893aaf-….jsonl", "cwd": "~/proj",
  "hook_event_name": "Notification", "message": "Claude needs your permission", "notification_type": "permission_prompt" }
```

`Stop` trägt dieselben Grundfelder plus u. a. `permission_mode`, `stop_hook_active`, `last_assistant_message`, `background_tasks` (**aus Doku**). Konfigurationsbeispiel (nicht installiert):

```json
{ "hooks": {
  "Notification": [{ "matcher": "permission_prompt", "hooks": [{ "type": "command", "command": "leitstand-agent hook claude waiting" }] }],
  "Stop":         [{ "hooks": [{ "type": "command", "command": "leitstand-agent hook claude done" }] }],
  "UserPromptSubmit": [{ "hooks": [{ "type": "command", "command": "leitstand-agent hook claude running" }] }]
} }
```

**Codex** — zwei Wege. (1) Altes `notify` in `~/.codex/config.toml`: Top-Level-Schlüssel, Programm + Argumente; das Ereignis-JSON wird als **letztes Argument** (nicht stdin) angehängt, einziger Typ `agent-turn-complete` mit `type`, `thread-id`, `turn-id`, `cwd`, `client`, `input-messages`, `last-assistant-message`; wird in projektlokaler `.codex/config.toml` ignoriert. Beispiel, **Drittquelle** ([backgrind.com](https://backgrind.com/blog/codex-cli-notifications/); die Feldnamen stehen zusätzlich als Strings im 0.174-Binary — **beobachtet**; ein echter Aufruf wurde nicht aufgenommen):

```json
{ "type": "agent-turn-complete", "thread-id": "…", "turn-id": "…", "cwd": "~/proj", "client": "codex-tui",
  "input-messages": ["create a file hello.txt containing hi"], "last-assistant-message": "Done." }
``` (2) Seit 0.174 Feature `hooks` (`codex features list`: *stable, true*): im Binary stehen die Ereignisse `PreModelRequest`, `PostModelRequest`, `PreToolUse`, **`PermissionRequest`**, `PostToolUse`, `PreCompact`, `PostCompact`, `SessionStart`, `SessionEnd`, `UserPromptSubmit`, `SubagentStart/Stop`, **`Stop`**, `Interrupt` (Ausgabe mit `hookSpecificOutput`, `permissionDecision`, …). Das exakte Konfigurationsformat für (2) ist hier **nicht verifiziert** (Doku vor Phase 4 gegenlesen). Zusätzlich `[tui] notifications` (`agent-turn-complete`, `approval-requested`) = reine Terminal-Benachrichtigung (OSC 9), kein Hook. Beispiel (nicht installiert): `notify = ["leitstand-agent", "hook", "codex", "done"]`. Quellen: [Codex Notifications](https://codex.danielvaughan.com/2026/04/13/codex-cli-notification-pipeline-osc9-hooks-alerts/), [backgrind](https://backgrind.com/blog/codex-cli-notifications/) (Community, nicht offiziell).

**Antigravity (`agy`)** — Hooks über `hooks.json` (nutzerweit `~/.gemini/config/hooks.json`, im Workspace `.agents/hooks.json`; Plugins bringen eigene). Ereignisse laut offizieller Seite [antigravity.google/docs/hooks](https://antigravity.google/docs/hooks) (am 2026-12-06 abgerufen): `SessionStart`, `PreToolUse`, `PostToolUse`, `PreInvocation`, `PostInvocation`, `Stop` (der Changelog nennt zusätzlich `UserPromptSubmit` für Plugin-Hooks). JSON auf stdin, Entscheidung als JSON auf stdout (`{"decision": "deny"}`; `PreToolUse` kennt `ask` und `force_ask` = Nutzer fragen). **Ein eigenes Benachrichtigungs- oder Freigabe-Ereignis gibt es laut dieser Seite nicht** (Abruf über ein Zusammenfassungsmodell, nicht Wort für Wort gelesen; Drittquellen sagen dasselbe) — „wartet auf Freigabe" ist über Hooks nicht direkt zu sehen, höchstens indirekt: `PreToolUse` ohne folgendes `PostToolUse`. Beispielpayload `PreToolUse`, **aus Doku** (dieselbe Seite, gekürzt; weitere Grundfelder `transcriptPath`, `artifactDirectoryPath`):

```json
{ "toolCall": { "id": "toolu_01", "name": "run_command", "args": { "CommandLine": "npm test" } },
  "stepIdx": 19, "hookEventName": "PreToolUse", "cwd": "/workspace/project",
  "conversationId": "ec33ebf9-0cba-4100-8142-c61503f6c587", "workspacePaths": ["/workspace/project"], "modelName": "gemini-3.6-flash-medium" }
``` Weitere Schnittstellen: `agy acp` (Agent Client Protocol über stdio, mit `session/request_permission`), `--output-format stream-json` im Druckmodus, `agy remote-control`. Dateiorte (`~/.gemini/config/hooks.json`, `.agents/hooks.json`) nur aus Drittquellen. Quellen: [Mete Atamel](https://atamel.dev/posts/2026/07-16_where_agy_hooks/), [agenticcontrolplane](https://agenticcontrolplane.com/blog/antigravity-hooks-reference) (Drittquellen; Prüfung gegen `antigravity.google/docs/hooks` offen).

### Mitschnitte (Pane-Erkennung als Rückfall)

Vorhanden: `claude-{waiting,running,done}.txt`, `agy-{waiting,running,done}.txt`. **Fehlen: alle `codex-*`** — der Account war bei der Aufnahme am Nutzungslimit („You've hit your usage limit …"), jede Anfrage scheiterte vor Beginn einer Arbeit; wiederholen, sobald das Limit zurückgesetzt ist. Erkennungsmerkmale (nur Text, ohne Farben):

- **Claude waiting:** Zeile `Do you want to …?` direkt über einer nummerierten Auswahl mit `❯ 1. Yes`, `3. No`; Fußzeile `Esc to cancel · Tab to amend`. Das Eingabefeld (`❯` zwischen zwei `─`-Linien) fehlt in diesem Zustand.
- **Claude running:** Statuszeile mit Spinner-Glyphe + Wort + `…` und Klammer `(3s · thinking with medium effort)` (Wort wechselt: Shimmying/Roosting/…); Fußzeile endet auf `esc to interrupt`.
- **Claude done:** Zeile `✻ <Verb> for <n>s · done <min>:<s>` (Verb wechselt: Crunched/Worked/Cooked), leeres Eingabefeld `❯`, Fußzeile ohne `esc to interrupt`.
- **agy waiting:** Block `Allow creation of this file?` mit `> 1. Yes, allow creation` / `2. No, deny creation`; Fußzeile `↑/↓ Navigate · f full diff` / `esc to cancel`.
- **agy running:** Spinner-Zeile `⣽  Generating...` (Braille-Spinner); Fußzeile `esc to cancel`.
- **agy done:** Antworttext, leeres Eingabefeld `>`, Fußzeile `? for shortcuts`, keine Spinner-Zeile.

**Alle Mitschnitte sind im manuellen Modus (Freigabe bei jeder Datei-Änderung) aufgenommen; der Auto-Modus sieht anders aus (Modus-Zeile `auto mode on` / `Auto mode`) und wartet nur selten.**

Fallstricke: (a) Claudes „done"-Zeile bleibt im Scrollback stehen — nur die Zeilen **unter** dem letzten Prompt zählen; (b) bei Claude zeigt auch der Zustand „läuft" ein leeres `❯`-Feld, `esc to interrupt` ist das trennende Merkmal; (c) beide Werkzeuge starten standardmäßig im Auto-Modus (`auto mode on` bzw. `Auto mode`), in dem **keine** Freigabeabfrage erscheint — „waiting" tritt dort kaum auf; (d) die Statuszeilen sind nutzerkonfigurierbar (Claude-Statusline), die Fixtures enthalten sie bewusst nicht; (e) Bildschirmbreite 120 — bei schmalen Panes (Handy) brechen Zeilen um, der Detektor darf nicht an Zeilenlängen hängen.

## Foreground Service (Task 0.4, 2026-12-06)

Fragestellung: Die App hält SSH-Verbindungen im Hintergrund offen, solange Sitzungen geöffnet sind. Das braucht einen Foreground Service mit Typ (Pflicht ab targetSdk 34; Leitstand zielt auf 35).

### Befund

- Typenliste und Regeln: [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) (am Tag abgerufen). Jeder Dienst braucht `FOREGROUND_SERVICE` plus die typspezifische Berechtigung; `specialUse` braucht keine Laufzeitberechtigung.
- **`dataSync` passt nicht:** Die Doku nennt dafür Up-/Download, Backup, Import/Export. Ab Android 15 gilt dafür ein Zeitlimit (Kenntnis aus den Android-15-Verhaltensänderungen, 6 h je 24 h, danach `onTimeout()`; in dieser Runde nicht erneut wörtlich nachgelesen) — eine offene SSH-Sitzung über Nacht würde abgeschossen. Außerdem verweist Google dort auf WorkManager/User-Initiated-Jobs, die für eine dauerhaft offene Verbindung nicht taugen ([Alternativen](https://developer.android.com/about/versions/15/changes/datasync-migration)).
- **`remoteMessaging`** ist laut Doku „Textnachrichten von einem Gerät auf ein anderes übertragen, Kontinuität bei Gerätewechsel“. **ConnectBot deklariert genau das** (`TerminalManager`, `FOREGROUND_SERVICE_REMOTE_MESSAGING`, [Manifest](https://github.com/connectbot/connectbot/blob/main/app/src/main/AndroidManifest.xml)). Es funktioniert technisch, ist aber eine Auslegung: ein SSH-Terminal ist kein Messenger. Für eine öffentliche App ein Prüfungsrisiko bei Play, ohne dass der Typ etwas Besseres liefert (kein Zeitlimit, keine Sonderrechte).
- **Termux** deklariert gar keinen Typ (`TermuxService`, nur `FOREGROUND_SERVICE`, [Manifest](https://github.com/termux/termux-app/blob/master/app/src/main/AndroidManifest.xml)), weil die App bewusst auf einem niedrigen targetSdk bleibt. Für Leitstand (targetSdk 35) ausgeschlossen: ohne Typ wirft `startForeground` eine `MissingForegroundServiceTypeException`.
- **`specialUse`:** „deckt alle gültigen Anwendungsfälle ab, die kein anderer Typ abdeckt“; die Begründung steht im Manifest als `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` (Freitext) und wird in der Play Console geprüft. Kein Zeitlimit, keine Voraussetzung zur Laufzeit.
- **Android 15/16:** Ein Dienst vom Typ `dataSync`, `mediaPlayback`, `mediaProjection`, `phoneCall` darf nicht aus `BOOT_COMPLETED` starten (Android 15) — für `specialUse` gilt das nicht, Leitstand startet aber ohnehin nur aus dem Vordergrund, wenn der Nutzer eine Sitzung öffnet. Die Android-16-Änderungen ([behavior-changes-16](https://developer.android.com/about/versions/16/behavior-changes-16)) bringen für FGS nichts Neues; relevant sind dort Edge-to-Edge ohne Opt-out, Predictive Back standardmäßig an (für `targetSdk 36`, Leitstand bleibt bei 35, sollte aber schon jetzt `OnBackInvokedCallback` nutzen) und die **Local-Network-Permission** (siehe unten, Folgen).
- **Play Console:** Für jeden deklarierten Typ ist eine Erklärung nötig (Policy → App content → Foreground service): Beschreibung der Funktion, Auswirkung bei Unterbrechung, **Link zu einem Video**, das den Ablauf zeigt, und Wahl eines Anwendungsfalls ([Hilfe](https://support.google.com/googleplay/android-developer/answer/13392821)). `specialUse` ist erlaubt, „in begrenzten Szenarien“, und wird immer geprüft. Das Video ist für die erste öffentliche Version nötig, nicht für die persönliche.

### Entscheidung

**`specialUse`**, mit ehrlicher Begründung im Manifest. Tragend: keine Zeitgrenze, keine Auslegung eines unpassenden Typs, ein Typ pro Dienst.

```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />

<service
    android:name=".ssh.SessionService"
    android:exported="false"
    android:foregroundServiceType="specialUse">
    <property
        android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
        android:value="Keeps user-opened SSH/tmux terminal sessions connected to the user's own servers while the app is in the background; stops when the last session is closed." />
</service>
```

Aufruf: `ServiceCompat.startForeground(service, id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)`. Dauerhafte Benachrichtigung mit Anzahl der Sitzungen und Aktion „Alle trennen“; Dienst nur starten, solange mindestens eine Sitzung offen ist, und beim Schließen der letzten beenden. `POST_NOTIFICATIONS` zur Laufzeit anfordern (ab API 33), der Dienst läuft auch ohne Erlaubnis, nur die Anzeige im Benachrichtigungsbereich fehlt.

**Play-Console-Text (Entwurf):** „Leitstand is an SSH/tmux terminal client. The user opens a session to their own server; the foreground service keeps that connection alive while the app is in the background, so that a running command or coding agent is not interrupted. No other foreground service type describes a long-lived, user-initiated interactive network session. If the system stops the service, the connection drops and the user must reconnect (tmux keeps the remote session alive). The service starts only after the user opens a session and stops when the last session is closed.“

### Folgen und offene Punkte

- **Local-Network-Permission:** Verbindungen zu LAN-Adressen (z. B. `192.168.x.x`, `100.64.0.0/10` = CGNAT, also auch Tailscale-Adressen auf dem Gerät?) werden mit einer künftigen Laufzeitberechtigung (Gruppe „Nearby devices“, heute `NEARBY_WIFI_DEVICES` im Opt-in) abgesichert; **VPN-Schnittstellen sind laut Doku ausgenommen**, die Definition nennt aber `100.64.0.0/10` für Broadcast-fähige Schnittstellen (Wi-Fi/Ethernet). Konsequenz: SSH über WLAN ins Heimnetz wird später eine Berechtigung brauchen; vor targetSdk-Anhebung testen. Nicht Teil von Phase 1.
- Akku-Optimierung: kein `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` im Manifest (Play-kritisch); in den Einstellungen nur Hinweis, wenn der Hersteller den Dienst abschießt.
- Netzwechsel/Doze: Verbindung kann trotz FGS abreißen (WLAN→Mobilfunk); Wiederverbinden und tmux-Reattach sind Aufgabe der Session-Schicht (Phase 1/3), nicht des Dienst-Typs.

## RustDesk (Task 0.4, 2026-12-06)

Fragestellung: Die Aktion „Bildschirm“ springt aus Leitstand in den RustDesk-Client, um einen Mac zu steuern; der Server (hbbs/hbbr) soll selbst gehostet auf einem eigenen Server laufen. Nur Doku, nichts installiert, keine Server verändert.

### Befund

- **Ports** ([Self-Host, OSS-Server](https://rustdesk.com/docs/en/self-host/rustdesk-server-oss/install/)): TCP 21114–21119 und UDP 21116 (ufw-Beispiel der Doku). Rollen aus der Server-Doku: `hbbs` (ID-/Rendezvous-Server) lauscht auf **TCP 21115** (NAT-Typ-Test), **TCP+UDP 21116** (Registrierung/Hole-Punching), **TCP 21118** (WebSocket Web-Client); `hbbr` (Relay) auf **TCP 21117** und 21119 (Web-Client); 21114 gehört der Pro-Konsole. Ohne Web-Client genügen **21115, 21116/tcp+udp, 21117**. Die Doku selbst nennt die Rollen der einzelnen Ports nicht, die Zuordnung stammt aus meiner Kenntnis der Server-Software und sollte beim Aufsetzen gegen `docker logs`/`ss -tlnup` geprüft werden.
- **Schlüssel:** hbbs erzeugt ein Schlüsselpaar; Clients tragen im Client unter Einstellungen → Netzwerk → ID/Relay-Server den **ID-Server** und den **öffentlichen Schlüssel** ein; Relay-Feld leer lassen, wenn hbbs `-r` kennt. Mit `-k _` lehnt der Server Clients ohne Schlüssel ab.
- **Relay nur bei Bedarf:** Zuerst Hole-Punching, bei Fehlschlag Relay; ein Büro-Bildschirm braucht grob 100 KB/s, hoch bis ca. 3 MB/s.
- **Deep Link:** Der Android-Client nimmt `rustdesk://` über einen Intent-Filter (`VIEW`, `DEFAULT`, `BROWSABLE`, nur `scheme="rustdesk"`, kein Host/Pfad-Filter; [AndroidManifest](https://github.com/rustdesk/rustdesk/blob/master/flutter/android/app/src/main/AndroidManifest.xml)). Das Format, das der Client intern aus der CLI baut (`core_main.rs`): `rustdesk://<modus>/<id>[?password=…&relay=true]` mit den Modi `connect`, `play`, `file-transfer`, `view-camera`, `port-forward`, `terminal`, `rdp`. Für Leitstand also `rustdesk://connect/<id>`. **Nicht belegt**, dass der Android-Client alle Modi und Parameter wirklich auswertet (aus dem Desktop-Code gelesen); `password` im Link wird **nicht** verwendet (landet in Intent/Logs). Auf dem Gerät mit `adb shell am start -a android.intent.action.VIEW -d rustdesk://connect/123456789` zu prüfen (Emulator, nicht das echte Handy).
- **Mac gesperrt / Deckel zu:** Zum Erreichen des Anmeldefensters braucht macOS den RustDesk-**Dienst** (Helfer, bei der Installation einzurichten); ohne ihn bleibt der Bildschirm schwarz ([RustDesk-Anleitung unbeaufsichtigter Zugriff](https://rustdesk.com/blog/rustdesk-unattended-access-setup)). Berechtigungen: Bedienungshilfen und Bildschirmaufnahme, teils Eingabeüberwachung ([Mac-Doku](https://rustdesk.com/docs/en/client/mac/)). **Deckel zu:** Ein Laptop schläft bei zugeklapptem Deckel ohne externen Monitor/Netzteil-Ausnahme; dann ist es auch für RustDesk weg. Im RustDesk-Tracker gibt es dazu „Unable to interact if laptop lid is closed“ (#4296), der Stand ist hier nicht geklärt. Am Netzteil lässt sich der Ruhezustand abschalten (`pmset`, `sleep 0`), der Deckel-Fall bleibt zu testen. Ob die Eingabe des Anmeldepassworts auf dem Sperrbildschirm klappt, ist ebenfalls offen (Tracker #11802). **Alles hier nur aus Quellen, nicht am eigenen Mac erprobt.**

### Entscheidung

Leitstand öffnet RustDesk per `Intent.ACTION_VIEW` auf `rustdesk://connect/<id>` (ID je Host in den Einstellungen; ohne installierten Client Hinweis + Play-/F-Droid-/GitHub-Link). **Server-Betrieb ist keine Leitstand-Aufgabe:** Wer RustDesk nutzt, richtet den Client selbst ein. Empfohlen: zuerst **direkter IP-Zugriff** (im Mac-Client aktivieren, Port 21118 TCP, Verbindung per IP) über ein Overlay-Netz wie Tailscale — null neue Infrastruktur, aber kein ID-Komfort, und der Zugriffsschutz hängt allein am festen Passwort am Mac (aus der Client-Funktion bekannt, vor der Wahl am Gerät prüfen). Ein selbst gehosteter hbbs/hbbr ist der Ausbau, falls ID-Komfort gewünscht ist; er lässt sich auch nur über ein privates Netz erreichbar betreiben (dann müssen beide Clients in diesem Netz sein). Beides blockiert Phase 1 nicht.

**Offen (blockiert Phase 1 nicht):** Test des Deep Links im Emulator; Verhalten bei gesperrtem Mac und geschlossenem Deckel am echten Mac; Wahl zwischen Tailscale-Direkt und eigenem Server.

## Push (Task 0.4, 2026-12-06)

Fragestellung: Die App soll Push (z. B. „Agent wartet“) über selbst gehostetes **ntfy + UnifiedPush** erhalten und **ohne Google-Dienste** funktionieren.

### Befund

- **Connector-Bibliothek:** `org.unifiedpush.android:connector`, aktuell **`3.3.6`** (Maven Central, `maven-metadata.xml` am Tag; 28 Versionen, davon `3.0.0` die erste stabile Linie). Dokumentiert: `implementation('org.unifiedpush.android:connector:{VERSION}')`, [Doku](https://unifiedpush.org/kdoc/connector/); Lizenz Apache-2.0, [Repo](https://github.com/UnifiedPush/android-connector). Die Doku nennt „Android 4.1 oder höher“, vereinbar mit minSdk 26. Bei Duplikat-Klassen von `tink` ist `com.google.crypto.tink:tink-android` per Gradle zu erzwingen.
- **Einbindung (laut Doku):** `PushService`-Unterklasse im Manifest, `android:exported="false"` mit Intent-Filter `org.unifiedpush.android.connector.PUSH_EVENT`; Verteiler auswählen, dann `register`. API: `UnifiedPush.getDistributors`, `saveDistributor` (**vor** `register`; Aufruf ohne vorhandene Verteiler **stürzt ab**), `tryUseCurrentOrDefaultDistributor`, `resolveDefaultDistributor` (`ResolvedDistributor.ToSelect` → Systemauswahl nach Erklärdialog). Die API-Namen sind aus der Doku-Zusammenfassung, vor Phase 5 gegen die KDoc der Version 3.3.6 prüfen.
- **Distributor nötig:** Ja. Die App empfängt nicht selbst vom Push-Server, sondern von einer Verteiler-App auf dem Gerät. **ntfy** (Android-App) ist ein UnifiedPush-Verteiler; in der App den selbst gehosteten Server wählen ([ntfy-Doku](https://docs.ntfy.sh/subscribe/phone/#unifiedpush)). F-Droid-Build ohne Firebase; „instant delivery“ = eigener Foreground Service (dauerhafte Benachrichtigung), im F-Droid-Build immer an. Die Play-Variante nutzt Firebase nur für `ntfy.sh`, nie für selbst gehostete Server.
- **Server (ntfy, selbst gehostet):** Die App-Server (Leitstand-Host-Agent) schreibt auf Themen `up*` **anonym schreibend**; bei `auth-default-access: deny-all` mit `ntfy access '*' 'up*' write-only` erlauben, oder je Thema ([Konfiguration](https://docs.ntfy.sh/config/)). Optional `visitor-subscriber-rate-limiting: true`. `upstream-base-url` ist **nur** für iOS-Sofortbenachrichtigungen nötig, nicht für UnifiedPush. Der Push-Endpunkt muss für das Handy erreichbar sein (öffentlich oder über ein privates Netz) und für den Host-Agent ebenso.
- **Ohne Verteiler:** `getDistributors` liefert eine leere Liste, `tryUseCurrentOrDefaultDistributor` meldet `false` — es kommt **kein** Push. Leitstand muss damit sauber leben (kein Absturz, kein Fehler-Dialog bei jedem Start).
- **Eingebetteter FCM-Verteiler:** `org.unifiedpush.android:embedded-fcm-distributor`, Version **`3.1.0`** (Maven Central), Lizenz **LGPL-2.1** ([Repo](https://github.com/UnifiedPush/android-embedded_fcm_distributor)): bettet in die App einen Verteiler ein, der über FCM (Google Play Services) zustellt. Das widerspricht „muss ohne Google-Dienste funktionieren“ nur, wenn er der **einzige** Weg wäre; er ist für Nutzer ohne ntfy-App gedacht, die Google-Dienste haben. Er verlangt ein Firebase-Projekt (Konto, `google-services.json`) und LGPL-Pflichten (relevant bei öffentlicher Verteilung).

### Entscheidung

**UnifiedPush mit `org.unifiedpush.android:connector:3.3.6`; Verteiler = ntfy-App (selbst gehosteter Server).** Ohne Verteiler läuft Leitstand voll weiter, Push ist dann einfach aus: Einstellungen zeigen „Push: kein Verteiler installiert“ mit Hinweis „ntfy installieren (F-Droid/Play) und Server `<eigene Adresse>` wählen“; als Rückfall liefert der Offline-Weg die Zustände ohnehin beim Öffnen der App und über die laufende SSH-Verbindung des Foreground Service (solange eine Sitzung offen ist). Eingebetteten FCM-Verteiler **nicht** einbauen (Firebase-Konto, LGPL, Google-Abhängigkeit); als späte Option für eine öffentliche Version zu bewerten, wenn Nutzer ohne ntfy gewünscht sind.

**Offen (Phase 5, blockiert Phase 1 nicht):** API-Namen der Version 3.3.6 gegen die KDoc prüfen; Aufbau der Themen (`up…` je Gerät, geheimer Teil im Namen); Erreichbarkeit des ntfy-Servers vom Handy (öffentlich vs. privater Tunnel, der nicht immer aktiv ist); Akkuverhalten des ntfy-„instant delivery“-Dienstes zusätzlich zu Leitstands eigenem FGS.

## Abschluss Phase 0 (Task 0.4)

Alle Plattformfragen sind beantwortet oder als „blockiert Phase 1 nicht“ markiert. Offen, aber nicht blockierend: termlib-Laufzeittest (Task 0.1) und instrumentierter SSH-Test auf dem Emulator (Task 0.2), beide warten auf einen adb-Stand ohne echtes Gerät. **`spikes/` bleibt bis dahin liegen** (ist in `.gitignore`, nichts geht verloren) und wird nach diesen Prüfungen entfernt.

## Bildpfade im Prompt (2026-12-14)

Fragestellung: Wie muss ein Bildpfad im Prompt ankommen, damit Claude Code und Codex das Bild sehen? Kurzer Versuch am Mac in einem eigenen tmux-Server (`tmux -L leitstand-spike`, 120×40), Agenten in einem leeren Arbeitsordner außerhalb des Projekts gestartet, ohne Flags zum Umgehen von Berechtigungen. Testbild `~/.leitstand/images/leitstand-spike.png` (Handy-Screenshot einer Terminal-App); Frage jeweils „What does the image show? One sentence.“, je Fall frische Unterhaltung (`/clear` bzw. `/new`).

Versionen: Claude Code **2.1.346** (Modus „manual“, per Umschalttaste gewählt; der Start-Modus war „auto“), Codex **codex-cli 0.177.4** (Berechtigungen „Ask for approval“ = Auswahl 1 in `/permissions`).

### Ergebnis

| Fall | Claude Code | Codex |
|---|---|---|
| 1: Text, Zeilenumbruch, Pfad als **eine** Bracketed Paste, dann Enter | Pfad als Text gelassen, Agent liest per Read-Werkzeug; **Rückfrage** (Ordner außerhalb des Projekts); nach „Yes“ richtige Beschreibung | Agent liest per `view_image` auf den Pfad; **keine Rückfrage**; richtige Beschreibung |
| 2: Pfad allein als Bracketed Paste, danach Text getippt, Enter | Pfad wird zum **Anhang** (`[Image #1]`); **keine Rückfrage**; richtige Beschreibung | Ebenfalls **Anhang** (`[Image #1]`); keine Rückfrage; richtige Beschreibung |
| 3: Pfad Zeichen für Zeichen getippt (nach dem Text) | Agent liest per Read; **Rückfrage**; nach „Yes“ richtige Beschreibung | Agent liest per `view_image`; keine Rückfrage; richtige Beschreibung |
| 3b (Zusatz): getippter Pfad am Satzanfang | wie 3 (Read, Rückfrage) | nicht geprüft |

Claude Codes Rückfrage im Wortlaut: „Do you want to proceed?“ zu `Read(~/.leitstand/images/leitstand-spike.png)` mit den Optionen `1. Yes`, `2. Yes, allow reading from ~/.leitstand/images during this session`, `3. No`. Auswahl 2 gilt für den **Ordner** und die **Sitzung** und hielt über `/clear` hinweg (der Folgefall lief ohne Rückfrage). Eine Option „immer“ gibt es im Dialog nicht; eine dauerhafte Erlaubnis geht nur über eine Read-Regel für den Ordner in den Claude-Code-Einstellungen — das wurde hier **nicht ausprobiert**.

Alle Fälle haben das Bild am Ende richtig beschrieben (Handy-Screenshot einer Terminal-App mit Rahmenzeichen, Umlauten, Emoji, Farbfeldern und offener Tastatur).

### Entscheidungen

- **`BLOCK_ORDER` = `paths-as-own-pastes-then-text, Enter as a second write after 300 ms`** (Entscheidung des Projekts, siehe Nachtrag unten): Ein Pfad, der allein als Bracketed Paste ankommt, wird als Anhang übernommen, ohne Rückfrage: bei Claude Code in Fall 2 sowie in E und E′ (Enter getrennt), bei Codex in Fall 2 sowie in A, B und D (in C bleiben die Pfade bei Codex Text; E wurde für Codex nicht gefahren). Jeder Pfad bekommt deshalb einen eigenen Paste, danach der Text als weiterer Paste. Das Enter-Byte muss ein eigener, späterer Schreibvorgang sein: A–D zeigen für allein eingefügte Pfade, dass Claude Code bei Enter im selben Schreibvorgang ohne die Bilder abschickt; 50 ms war die kürzeste geprüfte Pause (E′) und funktionierte, 300 ms sind der Sicherheitsabstand. Der Spike selbst hatte `text-then-paths` und `typed` empfohlen; das Projekt hat das überstimmt, weil die App Enter als eigenen Schreibvorgang senden kann. `text-then-paths` (Fälle 1 und 3) hat keinen Wettlauf, der Agent liest die Datei aber über den Pfad, und Claude Code fragt im manuellen Modus einmal je Sitzung für den Ordner nach.
- **`TERMINAL_INSERT` = `bracketed-when-enabled`**: Hat das Programm den Modus 2004 eingeschaltet, kommt je Pfad ein Bracketed Paste (nur so wird ein Anhang daraus, Fall 2), sonst wird der Pfad getippt (Fall 3 funktioniert in beiden Werkzeugen); in beiden Fällen ohne Enter.
- **Abwägung der Stoppbedingung des Versuchs:** Claude Codes Rückfrage erscheint nur, wenn der Pfad Text bleibt, und dann einmal je Sitzung für den Ordner, nicht je Bild. Mit allein eingefügten Pfaden erscheint in keinem der beiden Werkzeuge eine Rückfrage, die Bedingung trifft also nicht zu. Das ist eine Projektentscheidung, eine unabhängige Bestätigung steht aus.
- **Hinweis zur Versuchsanordnung:** Codex wurde für jeden Fall neu gestartet, weil Eingaben direkt nach `/new` verloren gingen.

### Hinweise für den Bau

- Claude Code fragt bei Pfaden im Textkörper **je Sitzung einmal** für den Ordner `~/.leitstand/images` um Erlaubnis (Auswahl 2), nicht je Bild. Nach dem Versuch gilt „gut genug“ (ein Senden, keine Rückfrage je Bild), aber nur nach dieser einmaligen Erlaubnis; die App sollte das dem Nutzer sagen und die dauerhafte Read-Regel für `~/.leitstand/images/**` empfehlen (ungeprüft).
- Ein Paste mit **nur** einem Bildpfad macht Claude Code und Codex zum Anhang ohne Rückfrage (für ein einzelnes Bild in Fall 2, für mehrere in Fall A/E); das ist die gewählte Gestalt (siehe Entscheidungen), mit Enter als eigenem späteren Schreibvorgang.
- Codex lässt sich im Modus „Ask for approval“ nicht fragen; ob andere Modi (z. B. „Read Only“) das Lesen außerhalb des Arbeitsordners bremsen, wurde nicht geprüft.

### Mehrere Bilder als getrennte Pastes (Nachtrag, 2026-12-14)

Frage: Hängt ein Paste, der nur einen Pfad enthält, auch dann als `[Image #N]` an, wenn mehrere Bilder und der Text in **einem** Schreibvorgang ankommen? Zwei verschiedene Bilder (`a` = Screenshot, `b` = um 180° gedreht, damit die Antwort verrät, ob beide gesehen wurden), Frage „How many images do you see, and what does each show? One sentence each.“, jeweils frische Unterhaltung (Claude Code `/clear` + manueller Modus, Codex je Fall neu gestartet). Zustellung der Rohbytes mit `tmux send-keys -H` in **einem** Aufruf; Marker `ESC[200~` und `ESC[201~` wörtlich im Bytestrom (`load-buffer` + `paste-buffer` ohne `-p` lieferte die Marker an Claude Code nur als Text, ohne Absenden). Vorab mit `cat -v` geprüft, dass die Marker unverändert ankommen. `<A>`/`<B>` = Pfade, `<T>` = Frage, `CR` = Enter.

| Fall | Bytes | Claude Code | Codex |
|---|---|---|---|
| A | `[200~<A>[201~[200~<B>[201~[200~<T>[201~CR` | **fehlerhaft**: Text sofort abgeschickt, Agent sah **keine** Bilder („zero came through“); die zwei `[Image #N]` erscheinen erst danach im Eingabefeld; keine Rückfrage | beide als `[Image #1] [Image #2]` angehängt, ein Absenden, beide richtig beschrieben, keine Rückfrage |
| B | wie A, je ein Leerzeichen zwischen den Pastes | wie A (fehlerhaft) | beide angehängt (mit doppelten Leerzeichen), richtig, keine Rückfrage |
| C | `[200~<A> <B>[201~[200~<T>[201~CR` | wie A (fehlerhaft) | Pfade bleiben **Text** (kein Anhang), der Text klebt ohne Leerzeichen am Pfad (`…b.pngHow many`); Agent hat beide Bilder trotzdem gelesen, ohne Rückfrage |
| D | `[200~<T>[201~[200~<A>[201~[200~<B>[201~CR` | wie A (fehlerhaft) | beide angehängt, hinter dem Text ohne Leerzeichen (`…each.[Image #1] [Image #2]`), richtig, keine Rückfrage |
| E | A, aber vier Schreibvorgänge mit je 300 ms Pause (Pfad, Pfad, Text, CR) | **beide angehängt**, ein Absenden, beide richtig beschrieben, keine Rückfrage | nicht nötig |
| E′ (Zusatz) | A, aber das letzte Byte `CR` als eigener Schreibvorgang nach 50 / 100 / 150 / 300 / 1000 ms | in allen Fällen beide Bilder angehängt und richtig beschrieben, keine Rückfrage | — |

Befund: Claude Code hängt Bild-Pastes **asynchron** an. Kommt das Enter-Byte im selben Schreibvorgang, wird der Text ohne die Bilder abgeschickt und die Anhänge landen danach im Eingabefeld. Es hängt also am Enter, nicht an den Pausen zwischen den Pastes (E′: schon ein getrennter CR-Schreibvorgang, ≥ ~50 ms, genügt; kürzere Abstände nicht geprüft). Codex hat das Problem nicht (A, B, D gehen), mag aber zwei Pfade in einem Paste nicht als Anhänge (C).

Entscheidung des Spikes: Kein Fall funktioniert in beiden Werkzeugen als ein Schreibvorgang samt Enter; der Spike empfahl deshalb zunächst `text-then-paths`. Maßgeblich ist die Entscheidung oben: Weil die App das Enter-Byte als eigenen, späteren Schreibvorgang (≥ ~50 ms) senden kann, gilt **Fall A** — `ESC[200~<Pfad1>ESC[201~ ESC[200~<Pfad2>ESC[201~ … ESC[200~<Text>ESC[201~`, danach getrennt `CR` —, der in Claude Code beide Bilder ohne Rückfrage anhängt (E/E′); bei Codex funktionierte A ebenfalls (E wurde dort nicht gefahren). Ohne Leerzeichen zwischen den Pastes (Fall B ergibt bei Codex doppelte Leerzeichen, ist aber sonst gleichwertig). Das gilt nur, wenn die Zielanwendung Bracketed Paste eingeschaltet hat.
