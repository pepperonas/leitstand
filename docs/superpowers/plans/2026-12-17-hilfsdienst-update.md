# Hilfsdienst-Status und Update aus der App — Umsetzungsplan

> **Für ausführende Agenten:** Pflicht-Skill: superpowers:subagent-driven-development (empfohlen) oder superpowers:executing-plans, Aufgabe für Aufgabe. Die Schritte sind Checkboxen (`- [ ]`).

**Ziel:** Die App zeigt je Host die Version des Hilfsdienstes, markiert einen veralteten und stößt ein Update an, das den Hilfsdienst aus dem GitHub-Release der eigenen App-Version installiert.

**Aufbau:** Der Hilfsdienst nennt seine Version im `hello` und lernt eine Anfrage `update` (Fähigkeit `update`). Damit lädt er das Paket (Wheel) aus dem Release, prüft es gegen `SHA256SUMS.txt`, installiert es mit pip in sein eigenes venv und beendet danach den Daemon, den launchd sofort mit dem neuen Code neu startet. Die App vergleicht die gemeldete Version mit der beim Bauen eingebauten und bietet das Update auf der Host-Karte (nur wenn veraltet) und im Host-Bearbeiten-Blatt (immer) an.

**Technik:** Python-3-Standardbibliothek (urllib, hashlib, subprocess) in `mac/`; Kotlin/Compose in der App; GitHub-Actions-Release.

**Entwurf:** `docs/superpowers/specs/2026-12-17-hilfsdienst-update-design.md`

## Feste Vorgaben

- Quelle fest: `https://github.com/pepperonas/leitstand/releases/download/<tag>/…`; Tags nur `^v\d+\.\d+\.\d+$`.
- Dateinamen: `SHA256SUMS.txt` (gibt es schon) nennt APK und `leitstand_iterm-<hilfsdienstversion>-py3-none-any.whl`.
- Version des Hilfsdienstes → Feld `"helper"` im `hello`; in der App die Konstante `BuildConfig.EXPECTED_HELPER`, beim Bauen aus `mac/leitstand_iterm/__init__.py` gelesen.
- Aktuell ⇔ gemeldet ≥ erwartet (Versionsvergleich nach Zahlen); keine Meldung = veraltet.
- Hilfsdienst ≤ 0.7.0 (ohne Fähigkeit `update`): statt Knopf der Befehl `git pull && mac/install.sh` zum Kopieren.
- Download höchstens 20 MiB, nur HTTPS, immer nur ein Update gleichzeitig.
- Geräteregel: Installation nur mit `adb -s adb-RFCX10L7PVN-plyKTn._adb-tls-connect._tcp`, nur Release-APK.
- Gradle-Aufgaben einzeln laufen lassen; das Ergebnis-XML prüfen.

## Worauf die Prüfung achten soll

- Tag mit Pfadzeichen (`v1.0.0/../x`, `latest`) → `bad_request`, nichts wird geladen. (Test in Aufgabe 2)
- Prüfsumme falsch oder Wheel fehlt in `SHA256SUMS.txt` → `update_failed`, nichts installiert, Daemon läuft weiter. (Test in Aufgabe 2)
- Zielversion schon installiert → sofort `updated`, kein Download, kein Neustart. (Test in Aufgabe 2)
- Verbindung bricht direkt nach dem Senden von `update` ab (Daemon hat sich beendet, bevor die Antwort ankam) → die App wertet das als „vermutlich fertig“, verbindet neu und liest die Version. (Test in Aufgabe 4)
- Hilfsdienst neuer als die App (z. B. von Hand aus dem Quellcode installiert) → gilt als aktuell, kein Knopf zum Zurückstufen. (Test in Aufgabe 3)

---

### Aufgabe 1: Release liefert das Hilfsdienst-Paket mit; Hilfsdienst nennt seine Version

**Dateien:**
- Ändern: `.github/workflows/release.yml` (Schritt „Stage“: Wheel bauen, in `SHA256SUMS.txt` und `files:` aufnehmen)
- Ändern: `mac/leitstand_iterm/protocol.py` (`hello(..., helper=__version__)`)
- Ändern: `app/src/test/java/io/celox/leitstand/ReleaseWorkflowTest.kt`
- Test: `mac/tests/test_protocol.py`

**Schnittstellen:**
- Liefert: `hello` enthält `"helper": "<version>"`.

- [ ] Test `test_hello_carries_helper_version`: `protocol.hello("3.7.4")["helper"] == leitstand_iterm.__version__`.
- [ ] Release-Schritt: `python3 -m pip wheel mac --no-deps -w dist`, `dist/leitstand_iterm-*-py3-none-any.whl` ins Hauptverzeichnis kopieren, `sha256sum` über APK und Wheel nach `SHA256SUMS.txt`, das Wheel in `files:` aufnehmen (Muster `leitstand_iterm-*-py3-none-any.whl`). ReleaseWorkflowTest sichert, dass das Wheel gebaut, aufsummiert und veröffentlicht wird.
- [ ] `cd mac && uv run --quiet pytest -q tests` und `./gradlew :app:testDebugUnitTest --tests '*ReleaseWorkflowTest'`; committen.

### Aufgabe 2: Anfrage `update` im Hilfsdienst

**Dateien:**
- Neu: `mac/leitstand_iterm/updater.py`
- Ändern: `mac/leitstand_iterm/protocol.py` (Fähigkeit `update`, Prüfung der Anfrage), `mac/leitstand_iterm/server.py` (`_op_update`, Rückruf `on_updated`), `mac/leitstand_iterm/daemon.py` (`on_updated=self.shutdown` übergeben), `mac/README.md`
- Test: `mac/tests/test_updater.py`, `mac/tests/test_server.py`

**Schnittstellen:**
- Liefert: `updater.update(tag: str, *, fetch: Callable[[str, int], bytes] = _fetch, install: Callable[[Path], None] = _pip_install, current: str = __version__) -> str` gibt die installierte Version zurück oder wirft `UpdateError(message)`; `Server(..., on_updated: Callable[[], None] | None = None)`.
- Protokoll: `{"op":"update","tag":T,"req":R}` → `{"op":"updated","req":R,"version":V}` oder `error` mit Code `update_failed` / `bad_request`.

- [ ] Tests in `test_updater.py` mit einem Schein-Download, der `SHA256SUMS.txt` und Wheel-Bytes liefert:
  - gutes Wheel → `install` bekommt eine temporäre Datei mit genau diesen Bytes, Rückgabe `"0.8.0"` (Version aus dem Wheel-Namen);
  - Wheel nicht aufgeführt / Prüfsumme falsch / zwei Wheels aufgeführt → `UpdateError`, `install` wird nicht aufgerufen;
  - Wheel-Version == `current` → sofortige Rückgabe, das Wheel wird gar nicht geladen;
  - geladene Adresse ist genau `https://github.com/pepperonas/leitstand/releases/download/v0.9.0/SHA256SUMS.txt`;
  - über 20 MiB (Schein-Download liefert Obergrenze + 1) → `UpdateError`.
- [ ] Tests in `test_server.py`: `update` mit Tag `latest` und `v1.0.0/../x` → `bad_request`; guter Tag mit Schein-Updater → Antwort `updated` geht raus, **bevor** `on_updated` aufgerufen wird; zweites gleichzeitiges `update` → `update_failed` („busy“); Fehler im Updater → `update_failed`, `on_updated` wird nicht aufgerufen.
- [ ] Umsetzen: `_fetch` über `urllib.request` (HTTPS, 60 s, liest höchstens Obergrenze + 1); `_pip_install` = `[sys.executable, "-m", "pip", "install", "--quiet", "--disable-pip-version-check", "--upgrade", pfad]` mit 180 s Zeitlimit. `_op_update` lässt den Updater in einem Thread laufen, schickt die Antwort und ruft dann `on_updated` (Daemon: `shutdown` → Prozess endet → launchd startet ihn dank `KeepAlive` neu). Fehlermeldungen enthalten keine Dateiinhalte.
- [ ] `update` in `CAPS` aufnehmen; die Fähigkeitenlisten in den bestehenden Hilfsdienst-Tests nachziehen; README: Zeile in der Anfragentabelle + Absatz „Update“.
- [ ] Hilfsdienst auf 0.8.0 (`__init__.py`, `pyproject.toml`, `uv.lock`). pytest laufen lassen; committen.

### Aufgabe 3: Die App kennt Version und Zustand des Hilfsdienstes

**Dateien:**
- Ändern: `app/build.gradle.kts` (`buildConfigField("String", "EXPECTED_HELPER", …)`, gelesen aus `mac/leitstand_iterm/__init__.py`)
- Ändern: `iterm/BridgeProtocol.kt` (`Hello.helper: String?`, `BridgeRequest.Update(tag, req)`, `BridgeEvent.Updated(req, version)`)
- Ändern: `iterm/ItermBridge.kt` (`val helper: StateFlow<String?>`, `CAP_UPDATE`, `suspend fun update(tag: String, timeoutMs: Long = UPDATE_TIMEOUT_MS = 180_000): UpdateResult`)
- Neu: `iterm/HelperVersion.kt`
- Test: `app/src/test/java/io/celox/leitstand/iterm/HelperVersionTest.kt`

**Schnittstellen:**
- Liefert: `enum HelperState { Current, Outdated, Unknown }`; `fun helperState(announced: String?, expected: String = BuildConfig.EXPECTED_HELPER, connected: Boolean): HelperState` (Unknown, solange nicht verbunden); `sealed interface UpdateResult { data class Done(val version: String); data object Dropped; data class Failed(val message: String?); data object TooOld }`.

- [ ] Tests: `0.7.0` bei erwartet `0.8.0` → Outdated; `0.8.0` → Current; `0.10.0` bei `0.9.0` → Current (Zahlenvergleich, kein Textvergleich); null bei bestehender Verbindung → Outdated; nicht verbunden → Unknown; `EXPECTED_HELPER` ist gleich der Version in `mac/leitstand_iterm/__init__.py` (der Test liest die Datei).
- [ ] Tests (Bridge mit Schein-Kanal): `update("v0.9.0")` schreibt `{"op":"update","tag":"v0.9.0","req":…}`, Antwort `updated` → `Done("0.8.0")`; Kanal geschlossen ohne Antwort → `Dropped`; `error update_failed` → `Failed(msg)`; ohne Fähigkeit → `TooOld`; `hello` mit `"helper":"0.8.0"` → `helper.value == "0.8.0"`.
- [ ] Umsetzen, `--tests '*HelperVersionTest'` laufen lassen; committen.

### Aufgabe 4: Anzeige auf der Host-Karte und im Host-Bearbeiten-Blatt

**Dateien:**
- Neu: `ui/hosts/HelperStatus.kt` (`HelperBanner`, `HelperStatusRow`, Zustand `HelperUpdateUi`)
- Ändern: `ui/hosts/HostsViewModel.kt` (`bridgeHelpers: StateFlow<Map<Long, String?>>`, `updateHelper(hostId)` → bei `Done`/`Dropped` die Bridge dieses Hosts neu verbinden und auf ein neues `hello` warten), `ui/hosts/HostListScreen.kt` (Hinweis unter dem Kopf der Karte), `ui/hosts/HostEditSheet.kt` (Statuszeile), `values*/strings.xml`
- Test: `app/src/test/java/io/celox/leitstand/ui/hosts/HelperStatusTest.kt`

**Schnittstellen:**
- Nutzt: aus Aufgabe 3 `helperState`, `ItermBridge.update`, `ItermBridge.helper`, `CAP_UPDATE`.
- Liefert: Test-Tags `helperBannerTag(hostId)`, `HELPER_UPDATE_TAG`, `HELPER_COMMAND_TAG`, `HELPER_STATUS_TAG`.

- [ ] Tests:
  - veraltet + Fähigkeit `update` → Hinweis „Hilfsdienst 0.7.0 · Update auf 0.8.0“ mit Knopf; Klick ruft `onUpdate`.
  - veraltet ohne Fähigkeit → kein Knopf, stattdessen der Befehl `git pull && mac/install.sh` mit Kopierknopf und dem Hinweis, ihn im Leitstand-Ordner auszuführen.
  - aktuell → kein Hinweis auf der Karte; im Blatt steht „Hilfsdienst 0.8.0 · aktuell“.
  - läuft → Knopf gesperrt, „Update läuft …“; fehlgeschlagen → Grund sichtbar, Knopf wieder frei.
  - ViewModel: `Dropped`, danach Neuverbindung mit `hello` Hilfsdienst `0.8.0` → Zustand aktuell (Schein-Registry).
- [ ] Texte deutsch/englisch; einmal im Screenshot-Test darstellen (der veraltete Hinweis kommt NICHT in die README-Bilder — die Galerie zeigt den Normalzustand).
- [ ] Tests laufen lassen; committen.

### Aufgabe 5: Release 0.10.0 / Hilfsdienst 0.8.0

- [ ] CHANGELOG de/en (0.10.0: Status und Update aus der App; Hinweis: für Hilfsdienst ≤ 0.7.0 ein letztes Mal `git pull && mac/install.sh`), README de/en (Funktionspunkt + mac/README), Eintrag in site.json, Badges, Website bauen und prüfen.
- [ ] Komplett `testDebugUnitTest`, `lintDebug`, `assembleRelease`, pytest des Hilfsdienstes.
- [ ] Committen, pushen, Tag `v0.10.0`, CI grün; prüfen, dass das Release `leitstand_iterm-0.8.0-py3-none-any.whl` enthält und es in `SHA256SUMS.txt` steht; VPS `leitstand-latest.service`; `website/deploy.sh`.
- [ ] Echter Test des Update-Wegs, ohne deinen Hilfsdienst anzufassen: in einem Wegwerf-venv `updater.update("v0.10.0", install=<pip ins Wegwerf-venv>)` gegen das echte Release laufen lassen.
- [ ] APK auf dem S24 installieren (Geräteregel).
