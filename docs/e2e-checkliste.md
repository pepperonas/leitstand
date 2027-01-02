# End-to-End-Prüfung (Gerät/Emulator)

Hängt am Entwicklungsrechner ein echtes Gerät an adb, diese Schritte nur mit
ausdrücklich genanntem Emulator ausführen, nie gegen „alle verbundenen Geräte“.

## 1. Emulator und Sicherheitscheck

```bash
~/Library/Android/sdk/emulator/emulator -avd <avd-name> &
adb devices
```

Die Ausgabe vollständig lesen. **Abbrechen**, sobald irgendein Eintrag nicht `emulator-…` heißt
(echtes Gerät, WLAN-Debugging). Erwartet: nur `emulator-5554   device`.

## 2. Installieren

```bash
cd leitstand
ANDROID_SERIAL=emulator-5554 ./gradlew :app:installDebug
```

## 3. Test-sshd

In der App einen Schlüssel erzeugen und die öffentliche Zeile kopieren, dann:

```bash
AUTHORIZED_KEY="ssh-ed25519 AAAA… kommentar" test-infra/sshd/run.sh
```

(Docker Desktop muss laufen; Host-Schlüssel bleiben im Volume `leitstand-sshd-hostkeys`.)

## 4. In der App

1. Host anlegen: Adresse `10.0.2.2`, Port `2222`, Benutzer `leitstand`, den erzeugten Schlüssel wählen.
2. Verbinden: der Host-Schlüssel-Dialog erscheint **genau einmal**; bestätigen.
3. Im Terminal: `printf 'ä ╭─╮\n'; htop`, danach `q`.
4. Emulator drehen: die Sitzung muss weiterlaufen.
5. Zurück zur Hostliste und wieder öffnen: Sitzung noch da.
6. Erneut verbinden: kein Dialog mehr. Danach den Host-Schlüssel serverseitig ändern
   (`docker volume rm leitstand-sshd-hostkeys`, sshd neu starten): Verbindung wird mit beiden
   Fingerabdrücken abgelehnt.
7. Trennen (Symbol oben rechts) → auf dem sshd ist die Shell weg:
   `docker exec leitstand-sshd ps` zeigt keine Shell des Benutzers `leitstand` mehr.
8. Host mit offener Sitzung löschen → die Sitzung endet ebenso (gleiche Prüfung wie Schritt 7).

## 5. Offene Phase-0-Geräteprüfungen

- termlib-Darstellung und Eingabe: Rahmenzeichen, 256 Farben und Truecolor, Umlaute, Emoji;
  Enter sendet `\r`, Backspace sendet `0x7f`; IME/Tastatur-Verhalten.
- BouncyCastle-Provider und sshj mit ed25519 funktionieren auf Android.
- AndroidKeyVault-Rundlauf (Schlüssel erzeugen, speichern, signieren) mit und ohne Displaysperre.
- Host-Schlüssel-Dialog erscheint nur einmal je Host.
- Drehen behält die Sitzung.
- Serverseitiges Schließen (`exit` in der Shell): Anzeige „getrennt“ mit dem letzten Bildschirm.
- Nach dem Schließen einer Sitzung (Emulator wird freigegeben, sobald der Terminal-Bildschirm
  weg ist) `adb -s emulator-5554 logcat` auf native Abstürze (SIGSEGV, `Fatal signal`) beobachten.

## 6. iTerm2-Brücke (Mac + Emulator)

Regel: **nie in bestehende iTerm2-Tabs tippen, sie nie schließen oder in der Größe ändern.**
Tippen und Handy-Format nur in einem eigenen Testfenster.

1. Am Mac: Python-API in iTerm2 an, `mac/install.sh`; der Mac ist als Host mit
   dem App-Schlüssel angelegt. Hilfsdienst läuft:
   `launchctl print gui/$(id -u)/io.celox.leitstand-iterm | grep state` → `state = running`, und
   `~/Library/Logs/leitstand-iterm.log` endet mit `connected to iTerm2`. Fragt macOS beim ersten
   Start nach einer Automation-Freigabe für Python/iTerm2, am Mac erlauben.
1a. Erster Lauf über SSH vom Handy (echter Login, nicht aus iTerm2 heraus): „iTerm2-Tabs suchen“
   → die Liste erscheint binnen weniger Sekunden; es darf kein Dialog am Mac nötig sein. Dann
   `launchctl bootout gui/$(id -u)/io.celox.leitstand-iterm` → „Erneut versuchen“ zeigt „iTerm2
   läuft nicht … Hilfsdienst … mac/install.sh“ mit „daemon not running“; `mac/install.sh`
   erneut → Liste wieder da.
2. Vor der Installation (oder mit umbenanntem `~/.local/bin/leitstand-iterm`): „iTerm2-Tabs
   suchen“ zeigt den Hinweis mit `mac/install.sh`, kein Endlos-Laden.
3. iTerm2 beenden → „iTerm2 läuft nicht“; iTerm2 starten, „Erneut versuchen“ → Liste erscheint
   (der Hilfsdienst verbindet sich von selbst neu, spätestens nach 30 s; ein „Erneut versuchen“
   stößt es sofort an).
4. Liste: alle Tabs mit Tool, Titel, Ordner, Status; ein Claude-Tab mit Rückfrage steht oben als
   „wartet“, der Zähler stimmt. Neuen Tab öffnen/schließen → Liste folgt binnen ~1 s.
5. Testfenster öffnen (`cat` darin), in der App öffnen: Bildschirm erscheint, Box-Zeichen,
   Braille-Spinner, Emoji und Umlaute stimmen (`printf 'ä ╭─╮ ⠋ ✓ 🙂\n'` am Mac im Testfenster).
6. Tippen in der App (Tastatur „Grüße“, Agent-Leiste Enter, Prompt-Feld mit zwei Zeilen) → kommt
   im Testfenster genau so an, und der Prompt wird wirklich abgeschickt (nach dem Einfügen folgt
   Enter: in einer Agent-Session startet die Bearbeitung, im `cat`-Fenster erscheint die Zeile).
   Im Flugmodus senden → Snackbar „Nicht gesendet“, der Prompt bleibt im Feld.
7. Zwei Finger: zoomen und verschieben; ein Finger öffnet die Tastatur.
8. Handy-Format an → nur das Testfenster ändert seine Größe, die Ansicht füllt den Bildschirm.
   Tastatur öffnen → das Fenster bleibt gleich groß; Handy drehen → eine Größenänderung.
   Aus → alte Größe zurück. Wieder an, dann Flugmodus → das Fenster bekommt seine Größe nach
   spätestens etwa einer Minute zurück (45 s ohne Ping). Flugmodus aus, „Erneut versuchen“ →
   Spiegel läuft wieder, das Handy-Format wird wieder angewendet.
9. Handy-Format an, App in den Hintergrund (Home): nach weniger als 30 s zurück → Spiegel läuft
   ohne Neuverbindung weiter; nach mehr als 30 s → das Fenster hat seine Größe zurückbekommen,
   zurück in die App verbindet neu und das Handy-Format wird wieder angewendet.
10. Testfenster am Mac schließen, während die App es zeigt → „Tab geschlossen“, kein Absturz.
11. Danach `adb -s emulator-5554 logcat` auf native Abstürze prüfen (Emulator wird beim
    Größenwechsel des Rahmens neu gebaut).

## 7. Bilder senden

Zuerst ein paar Testbilder aufs Gerät legen (Screenshot, großes Foto, HEIC/WebP falls vorhanden).
Wie in Abschnitt 6: nur in einem eigenen Testfenster tippen, nie in bestehende Tabs.

1. Spiegelansicht, Büroklammer: ein Bild wählen → Vorschau über dem Feld, Entfernen-Knopf geht.
   Senden nur mit Bild (ohne Text) → im Tab erscheint der Pfad als Anhang; der Agent zeigt
   `[Image #N]` und beantwortet eine Frage zum Bild.
2. Senden mit Text und Bildern: erst Pfade, dann Text; Enter kommt nach dem Einfügen (Agent
   antwortet zum Bild, ohne dass im Tab Enter gedrückt wird).
3. Terminal (SSH), Bild-Knopf: Upload mit Fortschritt, Pfade stehen am Cursor, kein Enter. Mit
   laufendem Agenten kommen sie als Anhang (eingefügt), in einer gewöhnlichen Shell als Text
   (getippt).
4. Teilen aus der Galerie: ein Bild, dann mehrere. Auch aus der Screenshot-Vorschau teilen.
   Startseite zeigt das Band „N Bilder: Session wählen“; Tipp auf einen iTerm2-Tab → Vorschau in
   der Spiegelansicht; Tipp auf eine Terminal-Session → Upload und Pfade.
5. Teilen, während eine Spiegelansicht offen ist: Snackbar „Hier anhängen“ → Bilder in der Vorschau.
   Teilen an einen Tab, den es nicht mehr gibt: die Bilder bleiben auf der Startseite.
6. Mehr als 10 Bilder teilen bzw. wählen: „Höchstens 10 Bilder je Prompt“.
7. Mobilfunk (WLAN aus, per Tailscale): ein Foto hochladen; Fortschritt läuft, Ergebnis stimmt.
8. Abbrechen mitten im Upload (großes Bild): nichts wird gesendet oder getippt; in der
   Spiegelansicht bleiben Text und Bilder stehen.
9. Während des Uploads die App wechseln (Home) und zurückkehren: der Upload läuft weiter oder
   scheitert mit Meldung; nichts geht halb raus.
10. Flugmodus mitten im Upload: Meldung „Verbindung verloren“ bzw. „Upload kam nicht voran und
    wurde abgebrochen“ (spätestens nach 30 s), nichts gesendet, Text und Bilder bleiben; auf dem
    Rechner liegt nichts Halbes unter einem endgültigen Namen. Liegen bleiben darf höchstens eine
    `leitstand-tmp-…`-Datei (wenn die Shell auf dem Rechner hart beendet wurde); die 7-Tage-
    Bereinigung entfernt sie.
11. Tastatur offen mit zehn Vorschaubildern und der Fortschrittszeile: das Prompt-Feld bleibt
    sichtbar.
12. Auf dem Rechner: `ls -l ~/.leitstand/images/` → Ordner 700, Dateien 600, Namen
    `leitstand-…`. Eine alte Datei anlegen — macOS:
    `touch -t "$(date -v-8d +%Y%m%d%H%M)" ~/.leitstand/images/leitstand-old.png`, Linux:
    `touch -d '8 days ago' ~/.leitstand/images/leitstand-old.png`; nach dem nächsten Upload ist sie
    weg, eine fremde Datei im Ordner bleibt.
13. Grenze: im Tab ein `ssh` auf einen dritten Rechner starten und ein Bild senden → der Agent
    dort findet die Datei nicht (erwartet, die App warnt nicht).
14. Falls ein Host mit einer Login-Shell ohne sh-Syntax (fish, csh) zur Hand ist: Upload dorthin
    funktioniert.
15. Spiegelansicht, Text und ein großes Bild senden und während des Uploads das Handy drehen: der
    Upload läuft weiter, Feld bleibt gesperrt, danach geht der Prompt einmal raus und das Feld ist
    leer.
16. Direkt nach dem Tipp auf Senden drehen (in den 300 ms vor dem Enter): der Prompt geht genau
    einmal raus, das Feld ist danach leer; ein zweites Senden verdoppelt nichts.

## 7a. Verlauf in der Spiegelansicht

Wie in Abschnitt 6: ein eigenes Testfenster mit viel Ausgabe (z. B. `seq 1 3000`).

1. Handy-Format: mit einem Finger nach unten wischen → kurz der Ladebalken, dann die Zeilen, unten
   beginnend; nach oben scrollen bis „Anfang des geladenen Verlaufs“. Lange Zeilen seitlich
   scrollbar, Farben wie im Live-Bild.
2. Hinaus: „Zurück zu live“; erneut hinein und am unteren Ende weiter nach oben ziehen; erneut
   hinein und Zurück-Taste (erst Verlauf zu, beim zweiten Mal die Ansicht); erneut hinein und eine
   Taste der Tastenleiste bzw. Senden → zurück im Live-Bild, die Eingabe kommt im Tab an.
3. Im Verlauf im Tab Neues ausgeben (`date` am Mac) → Punkt am Knopf. Einen Agenten eine Frage
   stellen lassen → Knopf zeigt „Agent wartet“; die Ansicht wechselt nicht von selbst.
4. Mac-Größe ohne Tastatur und ohne Zoom: alle Zeilen passen in die Höhe, die Ansicht steht immer
   oben — jedes Wischen nach unten öffnet den Verlauf. Mit offener Tastatur (Tipp aufs Terminal):
   Ansicht nach oben verschieben (nicht ganz oben) und nach unten wischen → verschiebt wie bisher; ganz oben
   nach unten wischen → Verlauf. Seitlich wischen verschiebt, zwei Finger zoomen wie bisher; ein
   Tipp öffnet weiter die Tastatur. Nach unten wischen und während des Wischens einen zweiten
   Finger aufsetzen → kein Zoom. Während „Verbindung wird wiederhergestellt“ öffnet Wischen nichts.
5. Über Mobilfunk (WLAN aus, Tailscale): Verlauf lädt; im Flugmodus wischen → nach höchstens 5 s
   „Verlauf nicht geladen“, das Live-Bild bleibt.
6. Zweimal schnell wischen: nur eine Anfrage (Ladebalken einmal), keine doppelte Ansicht.

## 7b. Agent starten (Mac + Handy)

Vorher am Mac den Hilfsdienst aktualisieren: `mac/install.sh` (vom Tester selbst auszuführen). Ungetestet
gegen ein echtes iTerm2 sind: das Anlegen des neuen Tabs mit Startverzeichnis
(`LocalWriteOnlyProfile` mit `set_initial_directory_mode(INITIAL_WORKING_DIRECTORY_CUSTOM)` und
`set_custom_directory`, dann `window.async_create_tab(profile_customizations=…)`, ohne Fenster
`iterm2.Window.async_create(connection, profile_customizations=…)`), das Tippen nur des Befehls
(`session.async_send_text`, bevor die Shell ihren Prompt zeigt) und das Verhalten bei einem
anderen Profil im vordersten Fenster. Zusätzlich prüfen: ein Ordner `a\(b)` fehlt in der Liste;
während des Starts das Handy drehen → die App öffnet den neuen Tab genau einmal.

1. Ordner `~/tmp/leitstand test 'quote' $x` anlegen. Agent starten → Ordner suchen → Claude Code
   (Vorgabe `claude`, Schalter „Ohne Rückfragen“ aus): kein Dialog, neuer Tab in iTerm2, `pwd`
   zeigt genau diesen Ordner, Claude Code fragt vor Änderungen nach; die App zeigt den neuen Tab.
   Kein bestehender Tab hat Eingaben bekommen.
2. Einstellungen → Agenten-Befehle → „Ohne Rückfragen“ einschalten: die Felder zeigen die Befehle
   mit `--dangerously-…`. Agent starten → Claude Code: beim ersten Mal auf diesem Host der Dialog
   „Agent ohne Rückfragen“; „Verstanden, starten“ → Claude Code läuft ohne Rückfragen. Dasselbe
   mit Codex und Antigravity (kein Dialog mehr), und „Nur Tab öffnen“ (nur Shell).
3. iTerm2 ohne offenes Fenster (alle Fenster schließen, iTerm2 läuft weiter): Start öffnet ein
   neues Fenster mit dem Agenten.
4. Basisordner auf `~/projects` ändern; App neu starten → bleibt; „Zuletzt“ zeigt die Ordner von 1–2.
5. Einen zuletzt benutzten Ordner am Mac löschen → Start meldet „Diesen Ordner gibt es nicht
   mehr“, der Ordner verschwindet aus „Zuletzt“.
6. Einstellungen → Agenten-Befehle: Claude-Befehl um `--no-daemon` ergänzen → Start nutzt ihn;
   Feld leeren → Vorgabe; „Zurücksetzen“.
7. Alter Hilfsdienst (ohne `caps`): das Blatt meldet „Hilfsdienst aktualisieren“ mit dem Befehl.
7a. Hilfsdienst ab 0.3.0 nimmt nur SSH-Verbindungen an: am Mac lokal
   `echo | ~/.local/bin/leitstand-iterm serve` → `{"op":"error","code":"forbidden",…}` und im Log
   „refused a client that was not started over SSH“; vom Handy öffnet der Spiegel normal.
8. Farben: Tab-Liste und Kopfleiste der Spiegelansicht im hellen und im dunklen Design.

## 7c. Dateien (Mac + Handy)

Kein Update des Hilfsdienstes nötig: Der Dateibrowser nutzt SFTP über eine eigene SSH-Verbindung.
Automatisch geprüft sind Logik, Ansicht und SFTP gegen den Docker-sshd (`SftpIntegrationTest`).
Ungetestet gegen einen echten Mac sind: Pfade mit Umlauten, macOS-Schutz von Dokumente/
Schreibtisch/Downloads, große PDFs auf dem Handy, Teilen und Speichern über Android.

1. Host-Karte → Ordner-Symbol → der Home-Ordner erscheint, Ordner zuerst, versteckte Dateien aus;
   Auge-Symbol zeigt sie. Brotkrumen `~ › claude › …` springen zurück, die Zurück-Taste geht einen
   Ordner nach oben und verlässt die Ansicht im Home-Ordner.
2. Eine README mit Bildern, Tabelle und Codeblock öffnen: Markdown gerendert, relative Bilder
   geladen, Web-Bilder nur als Text; ein relativer Link auf eine andere `.md` öffnet sie.
3. Eine PDF mit mehreren Seiten, ein großes Foto (HEIC und JPEG) und eine Quelltextdatei öffnen;
   zoomen mit zwei Fingern, Doppeltippen setzt zurück.
4. Teilen an einen Messenger; Speichern in Downloads (Dateiname bleibt); „Öffnen mit…“ für eine
   ZIP- oder Office-Datei.
5. `~/Documents` ohne Festplattenzugriff für entfernte Benutzer → verständliche Meldung; nach dem
   Erlauben in den Einstellungen der entfernten Anmeldung → Inhalt sichtbar.
6. Eine Datei über 50 MB → „Zu groß für die Anzeige“, Teilen geht trotzdem. Mitten im Laden
   Flugmodus → Fehlermeldung mit „Erneut versuchen“, kein Absturz.
7. Symbole: Ordner (Pfeil rechts), `.md`, `.pdf`, `.sh`, `package.json`, `.zip`, `.env` (mit
   eingeblendeten versteckten Dateien blasser) haben je ein eigenes, farbiges Symbol; ein Symlink
   trägt ein Kettensymbol. In einem langen Ordner nach unten scrollen → „Hochladen“ schrumpft aufs
   Symbol, ganz oben wieder mit Text; zurück in den Elternordner → dieselbe Scrollposition.
8. Unbekannter Host-Schlüssel (Host neu angelegt) → derselbe Fingerabdruck-Dialog wie beim
   Verbinden.

## 7d. Dateien und Sprachaufnahmen hochladen (Mac + Handy)

Automatisch geprüft sind Namen, Kopieren, Konfliktplan, Abbruch und die Anhängen-Leiste. Ungeprüft
sind Mikrofon, echte Dateiauswahl und SFTP-Schreiben gegen einen echten Mac.

1. Spiegel eines Claude-Code-Tabs → Büroklammer → Datei → eine PDF wählen → Vorschau zeigt Symbol und
   Namen → Senden. Am Mac: `ls -l ~/.leitstand/uploads/` → `leitstand-…-<name>.pdf`, 600; Claude
   Code liest die Datei (einmalige Ordnerfrage erlaubt).
2. Büroklammer → Sprachaufnahme → beim ersten Mal Mikrofon erlauben → 5 s sprechen → Anhängen →
   Senden → `.m4a` liegt im Ordner und spielt am Mac ab (`afplay`).
3. Mikrofon ablehnen → verständliche Meldung, kein Absturz. Aufnahme sofort beenden → „zu kurz“.
4. Terminal (Shell) → Büroklammer → Datei → Pfad wird an der Eingabe eingetippt, ohne Enter.
5. Dateibrowser → Ordner → Hochladen → zwei Dateien, eine mit vorhandenem Namen → Dialog →
   „Beide behalten“ → `name (1).ext` erscheint; nochmal mit „Ersetzen“ → Datei ersetzt;
   „Überspringen“ → nur die neue.
6. Große Datei hochladen und abbrechen → kein `*.leitstand-part` im Ordner (`ls -la`).
7. Ordner ohne Schreibrecht (z. B. `/`) → „Keine Schreibrechte in diesem Ordner“.

## 7e. Antworten aus der Benachrichtigung (Mac + Handy)

Automatisch geprüft sind das Erkennen von Frage und Auswahl, der Fingerabdruck, die Prüfung vor dem
Tippen und das Offenhalten der Verbindung. Ungeprüft ist der Weg über ein echtes Handy und iTerm2.

1. In einem Claude-Code-Tab eine Aufgabe starten, die eine Rückfrage auslöst (Start ohne „Ohne
   Rückfragen“) → App in den Hintergrund. Die Benachrichtigung zeigt Frage und Auswahl, Knöpfe
   „1 · …“, „2 · …“, „Antworten“.
2. Handy gesperrt → Sperrbildschirm zeigt nur den Titel; ein Knopf verlangt erst das Entsperren.
3. „1 · Ja“ → am Mac geht der Agent weiter; die Benachrichtigung sagt „An Claude Code gesendet“ (o. ä.) und verschwindet nach wenigen Sekunden.
4. Dieselbe Frage am Mac selbst beantworten, dann in der alten Benachrichtigung „1“ tippen → nichts
   wird getippt, die Benachrichtigung sagt „Der Agent zeigt diese Frage nicht mehr …“.
5. „Antworten“ → Text eingeben → kommt als ein Prompt mit Enter an.
6. Agent beendet einen Lauf im Hintergrund → Benachrichtigung zeigt die letzten Zeilen.

## 7f. Änderungen, Kurzbefehle, Widget, Kachel, App-Sperre (Mac + Handy)

1. Spiegel eines Tabs in einem Git-Projekt → Änderungen-Symbol → Zweig, Dateien mit +/−, neue
   Dateien „neu“, Commits; eine Datei aufklappen zeigt farbige Zeilen; ein Commit öffnet seinen
   Diff, Zurück schließt ihn.
2. Tab in einem Ordner ohne Git → „… ist kein Git-Repository.“
3. Einstellungen → Kurzbefehle → „Beispiele hinzufügen“ → im Spiegel stehen drei Knöpfe vorn in der
   Tastenleiste. „/compact“ antippen → kommt mit Enter an. Einen Kurzbefehl mit „Sofort senden“
   aus anlegen → Antippen legt den Text ins Eingabefeld. Langes Drücken öffnet die Bearbeitung.
4. Widget auf den Startbildschirm legen → bei laufender App „Alles ruhig“ oder die Zahl der
   wartenden Agenten; App 31 min im Hintergrund ohne laufenden Agenten → „Nicht verbunden“.
   Mit genau einem wartenden Tab öffnet Antippen dessen Spiegel.
5. Schnelleinstellungen bearbeiten → Kachel „Leitstand“ hinzufügen → Untertitel zeigt dasselbe wie
   das Widget.
6. Einstellungen → Sicherheit → „Mit Fingerabdruck sperren“ → Bestätigen. App 2 min in den
   Hintergrund → beim Zurückkehren Sperrbildschirm, Fingerabdruck entsperrt, dieselbe Ansicht wie
   vorher. „Zuletzt verwendet“ zeigt keinen Inhalt. Unter 1 min zurück → keine Sperre.

## 7f-2. Zusammenfassung, Bilder, Dateien und Links (Mac + Handy)

1. ⋮ → „Stand und nächster Schritt“ in einer Claude-Sitzung → nach 10 bis 30 s Überschrift, Listen
   und ein bis drei Vorschläge; „Prompt kopieren“ legt den Text in die Zwischenablage. Erneut öffnen,
   ohne dass sich der Tab geändert hat → dieselbe Fassung sofort.
2. In einer Sitzung einen Ordner mit Bildern nennen lassen (`Liste mir den Pfad …`) → die Zeile ist
   unterstrichen, ein Tipp zeigt Kacheln, ein Bild öffnet sich, Wischen zeigt das nächste, Schließen
   führt zu den Kacheln und Zurück in die Sitzung.
3. Dasselbe mit einer Logdatei (Betrachter; Schließen führt direkt in die Sitzung), einem Weblink
   (Browser) und einem Pfad, der im Mac-Fenster umbricht.
4. Einen Ordner löschen und die Zeile antippen → „… nicht gefunden“, Zurück führt in die Sitzung.
5. Ein Bild in Claude Code einfügen → `[Image #1]` antippen zeigt es. Danach liegt auf dem Rechner
   eine Kopie unter `~/.cache/leitstand/images` (Ordner 700, Datei 600).
6. Scrollen, mit zwei Fingern zoomen und im Verlauf Zeilen markieren gehen wie vorher; während einer
   Markierung öffnet ein Tipp nichts.
7. Auto-Format aus → Tippen öffnet die Tastatur, ⋮ → „Bilder, Dateien und Links“ zeigt dieselben Ziele.
8. „Fire“ einschalten → Flamme am Tab; nach einer Stunde fragt der Helfer nach, bei „alles fertig“
   geht die Flamme aus.

## 7f-3. Code-Ansicht, Vorschläge und langsamer Rechner (Mac + Handy)

1. Eine Quelltext-Datei öffnen → Zeilennummern und Farben; seitlich schieben lässt die Nummern
   stehen. Der Umbruch-Knopf bricht lange Zeilen um; die nächste Code-Datei öffnet sich genauso.
2. Text markieren und kopieren → die Zwischenablage enthält den Code ohne Zeilennummern.
3. Eine JSON-Datei in einer einzigen Zeile öffnen → aufgeteilt und eingerückt; „Teilen“ liefert das
   Original.
4. In einem Claude-Code-Tab mit Vorschlag im leeren Eingabefeld Enter in der Tastenleiste antippen →
   der Vorschlag geht sofort ab. Mit Tab landet er stattdessen im Eingabefeld der App.
5. In einem Shell-Tab mit Vorschlag Enter antippen → der Vorschlag läuft nicht.
6. Rechner aus → Meldung nach 10 s. Rechner unter hoher Last (z. B. mehrere Builds) → die Verbindung
   kommt später zustande, spätestens nach 40 s steht dort, dass er ausgelastet ist.

## 7f-4. Sitzungen nach einem Neustart zurückholen (Mac + Handy)

1. Hilfsdienst 0.15.2 oder neuer, mehrere Tabs mit Claude Code, Codex und Antigravity und eine Shell in
   einem Projektordner. Eine Minute warten, dann den Mac neu starten und anmelden.
2. In der App zeigt der Host „… Sitzungen von vor dem Neustart“. Antippen → Agenten angehakt, Shell nicht.
3. „… wiederherstellen“ → je Eintrag ein Tab im richtigen Ordner, mit Namen, Farbe und altem Gespräch;
   kein Agent arbeitet von selbst los. Die Zeile verschwindet, wenn nichts mehr übrig ist.
4. Einen Tab von Hand schließen, vier Minuten warten, iTerm2 beenden und öffnen → er wird nicht angeboten.
5. Ein Gespräch am Mac selbst mit `claude --resume` öffnen → es verschwindet aus der Liste.
6. „Verwerfen“ → die Zeile ist weg und kommt auch nach einem Neustart der App nicht wieder.

## 7g. Linux mit tmux

1. Am Linux-Rechner den Befehl aus der App ausführen (`curl … install.sh | sh`) → am Ende stehen Adresse und Benutzer,
   und was noch fehlt (tmux, SSH-Server).
2. In der App verbinden, ohne dass tmux läuft → Hinweis, dass in tmux noch nichts läuft; „Agent starten“ geht.
3. `tmux new -s test` mit zwei Fenstern, eines mit `claude` → in der App heißt der Bereich „tmux“,
   beide Fenster erscheinen, Claude mit Logo.
4. Spiegel öffnen, tippen (auch Umlaute), Handy-Format → das tmux-Fenster wird kleiner, nach dem Verlassen wieder
   groß. Agent starten → neues Fenster in der Sitzung.
5. Fire einschalten, App schließen, wieder öffnen → Fire ist noch an.
6. Nach einer Minute `tmux kill-server` (oder den Rechner neu starten) → Zeile „… Sitzungen von vor dem Neustart“;
   wiederherstellen → dieselben tmux-Sitzungen, Agent im alten Gespräch, Fire aus.
7. Ohne tmux (`apt remove tmux`) → Meldung, dass tmux fehlt, mit Installationshinweis.

## 7h. Live-Details und Teilen

- [ ] Auf macOS und Linux die Ressourcenbalken öffnen, dann auf das Diagramm tippen.
      CPU und RAM ändern sich auch im offenen Blatt. Mittelwert und Maximum beziehen sich
      auf höchstens 30 Messungen. Bis zur letzten Prozesszeile scrollen.
- [ ] Restplatz mit `df -Pk .` vergleichen. Swap mit `sysctl -n vm.swapusage` auf dem Mac
      bzw. `SwapTotal` und `SwapFree` in `/proc/meminfo` auf Linux vergleichen.
- [ ] Während einer Übertragung Empfang und Versand je Schnittstelle prüfen. Nach einer
      längeren Pause darf die erste Messung keine künstliche Verkehrsspitze erzeugen.
- [ ] Die [Website](https://leitstand.celox.io/) mit einem URL-Parameter öffnen und teilen.
      Der Link enthält nur die kanonische Adresse. Beim Abbrechen bleibt die Zwischenablage
      unverändert. Ohne Systemmenü den Kopierknopf und die Bestätigung prüfen.
- [ ] In der Linkvorschau auf Titel, Beschreibung und das 1200 × 630 Pixel große Motiv achten.
      Vorschau-Dienste können eine frühere Fassung zwischenspeichern.

## 7i. Verlauf

- [ ] Diagramm-Knopf über der Hostliste → beim ersten Mal zählt der Rechner (Prozent laufen), danach stehen Zahlen da.
      Ein zweites Öffnen ist sofort da.
- [ ] Zeitraum, Anbieter und Rechner wechseln; die Summe der Anbieter ergibt die Gesamtkosten.
- [ ] Balken antippen und mit dem Finger darüberfahren → die Zahlen darüber folgen; der Bildschirm scrollt dabei nicht.
- [ ] Denselben Mac unter zwei Einträgen verbinden → die Zahlen verdoppeln sich nicht.
- [ ] Rechner ausschalten → der Verlauf bleibt stehen, mit dem Hinweis, dass der Rechner nicht geantwortet hat.
- [ ] Eine Überschrift antippen → Karte klappt ein; App schließen und wieder öffnen → bleibt eingeklappt. Unten steht, wann die Preise zuletzt geprüft wurden.
- [ ] Zeitraum-Menü öffnen → 1 Tag (Vergleich mit gestern), 7, 30, 90, 180 Tage, 1 Jahr und Alles wechseln; unter „Codezeilen“ zeigt die Tabelle je Anbieter Neu, Geändert und Gelöscht mit proportionalem Balken.

## 7j. Daten und Sicherung

- [ ] Als Datei speichern, öffnen und ansehen: keine Schlüssel, keine Passwörter, Projekte nur nummeriert.
- [ ] Automatisch sichern für einen Rechner einschalten → „Gesichert gerade eben“; die Datei liegt dort mit Rechten 600.
- [ ] Zweites Handy oder Emulator: Rechner mit Schlüssel anlegen, einmal verbinden, „Von …“ → Auswahl → Verlauf und Rechner sind da.
- [ ] Dieselbe Sicherung noch einmal → „Alles … ist schon da“.
- [ ] Prompt kopieren und mit einem Export von token-tracker ausprobieren; die Summen vergleichen.

## 7k. Mac steuern, entsperren und Foto aufnehmen

- [ ] Hostkarte eines Macs (Hilfsdienst 0.17.0+) → Steuerungs-Knopf öffnet das Blatt mit aktuellem Zustand (gesperrt, Bildschirm, Lautstärke); „Rechner bearbeiten“ liegt darin.
- [ ] Lautstärke ändern und stummschalten, Bildschirm aus/an und sperren prüfen; funktioniert auch, wenn iTerm2 gerade nicht antwortet.
- [ ] Gesperrten Mac entsperren (Hilfsdienst 0.18.0+): „Entsperren einrichten“ → am Mac „Leitstand Unlock“ unter Bedienungshilfen erlauben; einmaliges Eingeben und verschlüsseltes Speichern hinter Fingerabdruck/Displaysperre prüfen, falsches Passwort wird nicht wiederholt.
- [ ] Büroklammer im Terminal und im Spiegel → „Foto aufnehmen“ öffnet die Kamera-App ohne Kamera-Berechtigung; Foto hängt am Prompt und landet nicht in der Galerie.

## 8. Handy (manuell, nicht automatisieren)

Der Weg zum Mac über ein Overlay-Netz (z. B. Tailscale) wird auf einem echten Handy geprüft; nichts davon automatisiert installieren.
