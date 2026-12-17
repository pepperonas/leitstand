# Hilfsdienst-Status und Update aus der App

Stand: 2026-12-17, freigegeben von Martin.

## Absicht

Die App soll zeigen, welche Version des Hilfsdienstes (`leitstand-iterm`) auf einem Rechner läuft
und ob sie zur App passt, und ein Update per Knopf anstoßen. Anlass: App 0.8.0/0.9.0 brauchten
Hilfsdienst 0.6.0/0.7.0, der lief noch nicht, und Funktionen fehlten still. Für Dritte soll nach
der Ersteinrichtung nie wieder ein Terminal nötig sein.

Nicht Teil davon: ein Ein-Zeilen-Erstinstaller (Ersteinrichtung bleibt Klon + `mac/install.sh`),
automatische Updates ohne Knopfdruck, Rückstufen auf ältere Versionen.

## Ansätze

- **A — Klon:** `git pull && mac/install.sh` im Klon des Nutzers. Abgelehnt: braucht den Pfad des
  Klons, scheitert an lokalen Änderungen/fremden Zweigen, nimmt unveröffentlichte Stände mit.
- **B — Release (gewählt):** Der Hilfsdienst holt das Paket aus dem GitHub-Release, das zur App
  gehört, prüft die Prüfsumme und installiert es. Kein Klon nötig, nur veröffentlichte Stände,
  App und Hilfsdienst passen immer zusammen.

Innerhalb von B: Der Daemon ersetzt sich selbst (installiert ins eigene venv, beendet sich,
launchd startet ihn mit `KeepAlive` neu), statt `install.sh` über SSH aufzurufen — `launchctl`
aus einer SSH-Sitzung ist am Mac unzuverlässig.

## Entscheidungen

**Version.** Der Hilfsdienst schickt seine Version im `hello` mit (`"helper":"0.8.0"`). Die App
liest beim Bauen die Version aus `mac/leitstand_iterm/__init__.py` (BuildConfig,
`EXPECTED_HELPER`). Gleich = aktuell; kleiner oder fehlt = veraltet; größer = aktuell (neuerer
Hilfsdienst als App; kein Rückstufen).

**Release.** Die CI baut ein Wheel des Hilfsdienstes (`pip wheel mac --no-deps`) und legt es
neben die APK; `SHA256SUMS.txt` enthält beide.

**Protokoll.** Cap `update`. Anfrage `{"op":"update","tag":"vX.Y.Z","req":R}`. Der Hilfsdienst
- nimmt nur Tags `^v\d+\.\d+\.\d+$` an, Quelle fest `github.com/pepperonas/leitstand`,
- lädt `SHA256SUMS.txt` und das darin genannte `leitstand_iterm-*-py3-none-any.whl` über HTTPS,
- prüft SHA-256 und Größe (Obergrenze), installiert mit dem pip seines venv,
- antwortet `{"op":"updated","req":R,"version":<neu>}` (oder `error` mit Code
  `update_failed` und kurzer Meldung ohne Dateiinhalte),
- beendet sich danach (Mac: Daemon-Prozess; launchd startet neu). Auf Linux gilt der neue Code ab
  der nächsten Verbindung, der laufende `serve` endet nicht.
- Höchstens ein Update gleichzeitig; ist die Zielversion schon installiert, sofort `updated`.

**App, Anzeige.**
- Host-Karte: nur wenn veraltet ein Hinweis in Bernstein „Hilfsdienst 0.6.0 · Update auf 0.8.0“
  mit Knopf „Aktualisieren“. Aktuell = nichts.
- Host bearbeiten: immer eine Statuszeile (aktuell / veraltet / nicht erreichbar / Update läuft /
  fehlgeschlagen mit Grund) und derselbe Knopf.
- Hilfsdienst ohne Cap `update` (≤ 0.7.0): statt Knopf der Befehl
  `cd <Klon> && git pull && mac/install.sh` zum Kopieren.

**App, Ablauf.** Knopf → Zustand „Update läuft“ → Antwort `updated` → Bridge neu verbinden →
neue Version aus `hello` → „aktuell“. Fehlt die Antwort (Zeitlimit großzügig, ~3 min), Fehler
anzeigen; Verbindungsabbruch nach dem Senden gilt als möglicher Erfolg und führt zum Neu-Verbinden
und Prüfen der Version.

## Offen für den Bau

Texte im Einzelnen, Layout der Statuszeile, genaues Zeitlimit, Wiederholversuch beim
Neu-Verbinden.
