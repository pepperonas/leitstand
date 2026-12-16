# Dateien und Sprachaufnahmen hochladen — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use checkbox (`- [ ]`) syntax.

**Goal:** Anhänge im Terminal/Spiegel um beliebige Dateien und Sprachaufnahmen erweitern; Hochladen im Dateibrowser.

**Architecture:** Der Bildweg (Exec-Kanal + `sh`-Skript) wird zum allgemeinen Anhangweg: `ImageExt` → `UploadName(suffix, stem)`, `PreparedImage` → `PreparedAttachment(kind, label)`. Dateien werden ohne Aufbereitung in den Cache kopiert. Der Dateibrowser schreibt per SFTP (`RemoteFiles.upload`).

**Tech Stack:** Kotlin, Compose M3, sshj SFTP, Android MediaRecorder.

**Spec:** `docs/superpowers/specs/2026-12-16-datei-upload-design.md`

## Global Constraints

- Sammelordner `~/.leitstand/uploads/`, 700/600, Löschen nach 7 Tagen; alter `~/.leitstand/images/` mit aufräumen.
- Name `leitstand-YYYYMMDD-HHMMSS-xxxx[-stem].suffix`, stem `[a-z0-9_-]{1,40}`, suffix `[a-z0-9]{1,10}`.
- Datei-Anhang bis 100 MB, Aufnahme bis 10 Minuten, höchstens 10 Anhänge.
- Konfliktdialog im Browser: Ersetzen / Beide behalten (`name (1).ext`, Vorauswahl) / Überspringen.
- Upload im Browser über versteckten Zwischennamen, dann umbenennen.
- Strings en + de, echte Umlaute.

## Review Focus

- Dateiname mit Umlauten, Leerzeichen, nur Sonderzeichen, ohne Endung → gültiger, lesbarer Name (Test in Task 1).
- „Beide behalten“ wenn `name (1).ext` auch schon existiert → `name (2).ext` (Test in Task 3).
- Dateiname ohne Endung im Konflikt (`Makefile`) → `Makefile (1)` (Test in Task 3).
- Abbruch mitten im SFTP-Upload → kein Zwischenname bleibt liegen (Fake prüft remove, Task 3).
- Mikrofon-Berechtigung abgelehnt → Meldung, kein Absturz (Task 2, manuell).

---

### Task 1: Allgemeiner Anhang (Name, Kopieren, Remote-Skript)

**Files:** `images/RemoteImages.kt`, `images/ImagePreparer.kt`, `images/ImagePolicy.kt`, alle Nutzer von `ImageExt`/`PreparedImage` (Umbenennung), Tests `RemoteImagesTest`, `ImagePreparerTest`.

**Interfaces — Produces:**
- `data class UploadName(suffix: String, stem: String? = null)`; `UploadName.Jpg`, `UploadName.Png`; `UploadName.forDisplayName(name: String?, fallbackSuffix: String = "bin"): UploadName`.
- `enum class AttachmentKind { Image, File, Audio }`.
- `data class PreparedAttachment(id, file, ext: UploadName, bytes, thumbnail, kind = Image, label: String? = null)`.
- `ImagePreparer.prepareFile(uri: Uri): PreparedAttachment` (Kind Audio bei `audio/*` oder Audio-Endung, sonst File; Limit `ImagePolicy.MAX_FILE_BYTES = 100 MB`).
- `ImagePolicy.MAX_ATTACHMENTS = 10` (ersetzt `MAX_IMAGES`).

- [ ] Tests: `forDisplayName("Bericht Q3 (final).PDF")` → stem `bericht-q3-final`, suffix `pdf`; `"Übersicht.md"` → `uebersicht`; `"!!!.txt"` → stem null; `"Makefile"` → suffix `bin`, stem `makefile`; `fileName` mit stem matcht `NAME`; Skript enthält `.leitstand/uploads` und räumt `.leitstand/images` auf.
- [ ] Implementieren, Umbenennung per sed, Tests grün, Commit.

### Task 2: Anhang-Menü und Sprachaufnahme in Terminal und Spiegel

**Files:** `ui/images/AttachMenu.kt` (neu: Menü + Aufnahme-Dialog), `ui/images/AttachmentRow.kt` (Symbol + Name für Nicht-Bilder), `ui/iterm/PromptEditor.kt`, `ui/iterm/MirrorScreen.kt`, `ui/iterm/MirrorViewModel.kt`, `ui/terminal/TerminalScreen.kt`, `ui/terminal/TerminalViewModel.kt`, `AndroidManifest.xml` (`RECORD_AUDIO`), Strings.

**Interfaces — Produces:** VMs bekommen `prepareFile: suspend (Uri) -> PreparedAttachment` und `addFiles(uris: List<Uri>)` bzw. `attachFiles(uris)`; Aufnahme liefert eine Cache-Datei, die als `Uri.fromFile` über `addFiles` läuft und danach gelöscht wird.

- [ ] Tests: VM-Test „Datei-Anhang wird hochgeladen, Pfad im Prompt“; AttachmentRow zeigt Dateiname bei Kind File; ManifestTest erlaubt RECORD_AUDIO.
- [ ] Implementieren, Tests grün, Commit.

### Task 3: Hochladen im Dateibrowser

**Files:** `ssh/RemoteFiles.kt` (`upload`, `remove`, `rename`), `ssh/SshjFiles.kt`, `files/RemotePaths.kt` (`keepBothName`), `ui/files/FilesViewModel.kt`, `ui/files/FilesScreen.kt`, `FakeRemoteFiles`, Tests.

**Interfaces — Produces:**
- `RemoteFiles.upload(path: String, input: InputStream, size: Long, replace: Boolean, onProgress: (Long) -> Unit)`: schreibt `.<name>.leitstand-part`, benennt um; räumt bei Fehler/Abbruch auf.
- `RemotePaths.keepBothName(name: String, taken: Set<String>): String`.
- `FilesViewModel.upload(picks: List<LocalPick>)`, `resolveConflicts(choice: ConflictChoice)`, `cancelUpload()`; `FilesUi.upload: BrowserUpload?`, `FilesUi.conflict: List<String>?`.

- [ ] Tests: `keepBothName("a.pdf", {"a.pdf","a (1).pdf"})` → `a (2).pdf`; `keepBothName("Makefile", {"Makefile"})` → `Makefile (1)`; VM: Konflikt → Dialog, „Überspringen“ lädt nur Neue, „Beide behalten“ neuer Name, „Ersetzen“ replace=true; Abbruch → Fake sieht keinen Zwischennamen.
- [ ] Implementieren, Tests grün, Commit.

### Task 4: Doku, Website, Release

- [ ] README de/en, `docs/e2e-checkliste.md`, CHANGELOG 0.5.0 ergänzen, `site.json`, Screenshot, Badges.
- [ ] Volle Tests, Lint, Release-Build, S24 installieren.
- [ ] Commit, Push, Tag v0.5.0, VPS, Website deployen.
