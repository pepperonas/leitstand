<div align="center">

<a href="https://leitstand.celox.io"><img src="docs/banner.webp" alt="Leitstand: die Coding-Agenten vom Handy aus im Blick" width="100%"></a>

# Leitstand

**Deine Coding-Agenten in der Hosentasche.** Ein SSH-Terminal für Android, das die iTerm2-Tabs
deines Macs (oder die tmux-Fenster eines Linux-Servers) spiegelt. Du siehst, welcher Agent wartet, antwortest ihm, startest einen neuen und
schickst ihm Screenshots. Quelloffen, ohne Werbung, ohne Tracking, ohne Konto.

<p>
  <a href="https://leitstand.celox.io"><img alt="Download von leitstand.celox.io" height="56" src="https://img.shields.io/badge/%E2%AC%87%EF%B8%8F_Download-leitstand.celox.io-2C6E6A?style=for-the-badge&logo=android&logoColor=white"></a>
  &nbsp;
  <a href="https://www.paypal.com/donate/?business=martin.pfeffer@celox.io&currency_code=EUR&item_name=Leitstand"><img alt="Mit PayPal spenden" height="56" src="https://img.shields.io/badge/%E2%9D%A4%EF%B8%8F_Donate-PayPal-F5BF48?style=for-the-badge&logo=paypal&logoColor=white"></a>
</p>

<!-- Erzeugt von scripts/update-badges.py. Diese vier nie von Hand ändern (ReadmeBadgesTest). -->
[![version](https://img.shields.io/badge/version-0.40.0-2C6E6A?style=for-the-badge&logo=android&logoColor=white)](CHANGELOG.de.md)
[![unit tests](https://img.shields.io/badge/unit%20tests-1292-2E9E5B?style=for-the-badge&logo=junit5&logoColor=white)](app/src/test)
[![lines of code](https://img.shields.io/badge/lines%20of%20code-31.4k-4B6BDF?style=for-the-badge&logo=kotlin&logoColor=white)](app/src/main/java)
[![test code](https://img.shields.io/badge/test%20code-20.2k-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](app/src/test)

<p>
  <img alt="Licence MIT" src="https://img.shields.io/badge/licence-MIT-informational">
  <img alt="Platform" src="https://img.shields.io/badge/platform-Android-3DDC84?logo=android&logoColor=white">
  <img alt="minSdk" src="https://img.shields.io/badge/minSdk-26%20(Android%208)-3DDC84?logo=android&logoColor=white">
  <img alt="targetSdk" src="https://img.shields.io/badge/targetSdk-35-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white">
</p>
<p>
  <img alt="Keine Werbung" src="https://img.shields.io/badge/ads-none-2E9E5B">
  <img alt="Kein Tracking" src="https://img.shields.io/badge/tracking-none-2E9E5B">
  <img alt="Kein Konto" src="https://img.shields.io/badge/account-none-2E9E5B">
  <a href="https://keepachangelog.com/de/1.1.0/"><img alt="Keep a Changelog" src="https://img.shields.io/badge/changelog-Keep%20a%20Changelog-E05735"></a>
  <a href="https://semver.org/lang/de/"><img alt="Semantic Versioning" src="https://img.shields.io/badge/versioning-SemVer%202.0.0-3F4551"></a>
</p>

[English](README.md) · **Deutsch**

</div>

## Bilder

Claude Code wartet auf eine Antwort, während Codex noch Tests ausführt. Öffne den wartenden
Tab auf dem Handy, schick einen Screenshot mit deiner Rückfrage und prüfe anschließend die
Änderungen im Diff. Über **Agent starten** kannst du im Projektordner eine weitere Sitzung
mit Claude Code, Codex oder Antigravity öffnen.

<p align="center"><img src="docs/screenshots/de-overview.webp" alt="Hostliste mit iTerm2-Tabs, Spiegelansicht eines wartenden Agenten und das Blatt zum Agenten-Start" width="100%"></p>

<table>
  <tr>
    <td><img src="docs/screenshots/de-hosts.webp" alt="Hostliste: ein Mac mit vier iTerm2-Tabs, einer wartet, und die Kontingente seiner KI-Werkzeuge" width="160"></td>
    <td><img src="docs/screenshots/de-usage.webp" alt="Kontingente von Claude Code, Codex und Antigravity mit freien Anteilen und Reset-Zeiten" width="160"></td>
    <td><img src="docs/screenshots/de-mirror.webp" alt="Spiegelansicht eines Claude-Code-Tabs mit zwei Bildern und einem Prompt" width="160"></td>
    <td><img src="docs/screenshots/de-history.webp" alt="Verlauf des Tabs, eingefroren, mit Zurück zu live" width="160"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/de-launch.webp" alt="Agent starten: Claude Code, Codex oder Antigravity in einem Ordner" width="160"></td>
    <td><img src="docs/screenshots/de-changes.webp" alt="Änderungen: was ein Agent im Projekt geändert hat, mit farbigem Diff und letzten Commits" width="160"></td>
    <td><img src="docs/screenshots/de-files.webp" alt="Dateien: ein Projektordner am Mac mit Ordnern, Markdown, PDF und Bild" width="160"></td>
    <td><img src="docs/screenshots/de-markdown.webp" alt="Eine README im eingebauten Markdown-Viewer mit Liste, Code und Tabelle" width="160"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/de-recap.webp" alt="Stand einer Sitzung: was erledigt und offen ist, dazu ein Vorschlag für den nächsten Prompt" width="160"></td>
    <td><img src="docs/screenshots/de-refs.webp" alt="Eine Sitzung mit unterstrichenem Ordner, Datei und Link und der Liste von allem, was sie nennt" width="160"></td>
    <td><img src="docs/screenshots/de-pictures.webp" alt="Ein Ordner mit Bildern aus einer Sitzung als Kacheln" width="160"></td>
    <td><img src="docs/screenshots/de-code.webp" alt="Eine TypeScript-Datei mit Zeilennummern und Syntaxfarben" width="160"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/de-recall.webp" alt="Fünf Sitzungen von vor dem Neustart des Macs, vier davon zum Wiederherstellen ausgewählt" width="160"></td>
    <td><img src="docs/screenshots/de-ledger.webp" alt="Verlauf: Kosten zu API-Preisen über 30 Tage, ein Balken je Tag, aufgeteilt nach Anbieter" width="160"></td>
  </tr>
</table>

Die Bilder zeichnen die echten Bildschirme der App in einem Unit-Test (`ScreenshotTest`), mit
erfundenen Hosts, Ordnern und Terminal-Texten. Den Terminal-Bereich der Spiegelansicht zeichnet
der Test aus denselben Zeilen in Schrift und Farben des Terminals, weil die echte Terminal-Ansicht
ihre native Bibliothek braucht.

## Download

Leitstand steht nicht im Play Store. Jedes Release ist eine signierte APK:

- **[leitstand.celox.io](https://leitstand.celox.io)**: die Produktseite mit der neuesten APK.
- **[GitHub Releases](https://github.com/pepperonas/leitstand/releases)**: jede Version mit ihrer
  APK und einer `SHA256SUMS.txt`.

Erlaube deinem Browser oder Dateimanager einmal, unbekannte Apps zu installieren. Danach kann die
App selbst nach Updates suchen (Einstellungen → Updates). Jedes Release ist mit demselben Schlüssel
signiert; der SHA-256 des Zertifikats lautet

```
360105720de2a02073da97d35ce9bb6b03cd0ca04b7060d984275cbcc90eab1c
```

Wie du ihn prüfst, steht in [SECURITY.md](SECURITY.md).

## Funktionen

- **Hosts und Schlüssel.** Ed25519-Schlüssel in der App erzeugt, oder Ed25519- und RSA-Schlüssel
  importiert, versiegelt mit einem Schlüssel im Android Keystore. Trust on first use für
  Host-Schlüssel: Ein geänderter Schlüssel wird mit beiden Fingerabdrücken abgelehnt.
- **Live-Ressourcen.** Kompakte Live-Balken für CPU, RAM und Speicher direkt auf jeder Host-Karte;
  Antippen klappt Radial-Anzeigen, ein Live-Verlaufsdiagramm (CPU/RAM), Systemlast, Laufzeit und
  die aktivsten Prozesse auf (läuft per SSH auf macOS und Linux ohne Zusatzprogramme). Antippen des
  Kartenkopfs klappt die Details weg (die Shell öffnet der Terminal-Knopf). Ist die App vorne,
  aktualisiert sich alles schnell (Tabs alle 0,5 s, Ressourcen alle 1–2 s), im Hintergrund
  langsam (Tabs alle 3 s, keine Ressourcen-Messung): lebendig, ohne Akku zu kosten.
  Tippe auf das aufgeklappte Diagramm oder auf **Live-Details**. Das Blatt zeigt Mittel- und
  Spitzenwerte der letzten 30 Messungen, belegten und verbleibenden Speicher, Swap und bis zu
  zehn CPU-intensive Prozessgruppen. Empfang und Versand erscheinen nach zwei Messungen je
  Netzwerkschnittstelle. VPN und physische Verbindung können denselben Verkehr enthalten.
- **Den Mac steuern.** Ein Knopf auf der Hostkarte öffnet ein Blatt: Bildschirm aus- und einschalten, sperren, lauter,
  leiser, stumm, mit dem echten Zustand im Blick. Das geht auch, wenn iTerm2 nicht antwortet. Auch
  entsperren kannst du ihn: das Passwort jedes Mal eingeben oder verschlüsselt auf dem Handy speichern, geschützt durch
  Fingerabdruck oder Displaysperre. Einmal am Mac erlauben („Entsperren einrichten“ im Blatt, dann „Leitstand Unlock“ unter
  Bedienungshilfen).
- **Hilfsdienst-Updates aus der App.** Das Bearbeiten-Blatt zeigt die Version des Hilfsdienstes;
  ist er älter als die App, bietet die Host-Karte „Aktualisieren“ an. Das installiert den
  Hilfsdienst aus dem Release der App (geprüft gegen dessen SHA-256-Summen) und verbindet neu.
- **Verlauf des Verbrauchs.** Der Diagramm-Knopf über der Hostliste zeigt Tokens, Kosten zu API-Preisen und geänderte
  Codezeilen, insgesamt und nach Anbieter, Modell und Projekt – wählbar über ein kompaktes Zeitraum-Menü für 1 Tag, 7, 30,
  90 oder 180 Tage, 1 Jahr oder alles. Codezeilen werden je Anbieter nach neu, geändert und gelöscht mit proportionalen
  Balken aufgeschlüsselt. Der Hilfsdienst zählt aus den
  Protokollen, die die Agenten ohnehin führen; aufs Handy kommen nur Summen und die Namen der Projektordner. Die Kosten sind
  das, was die API nach den Preisseiten der Anbieter berechnet hätte, nicht das, was du mit einem Abo bezahlst. Jeder Tag
  zählt mit dem Preis, der an ihm galt; Änderungen kommen von selbst. Ein Modell
  ohne veröffentlichten Preis wird genannt, nicht geraten. Antigravity hält keine geänderten Zeilen fest.
  Ein Tipp auf eine Überschrift klappt die Karte ein, und die App merkt es sich.
- **Sicherung und neues Handy.** Einstellungen → „Daten und Sicherung“ exportiert Verlauf, Rechnerliste, Startbefehle und
  Kürzel in eine Datei und liest sie wieder ein, mit Vorschau und Auswahl. Wenn du es einschaltest, geht einmal am Tag eine
  Kopie auf die Rechner deiner Wahl. Nie darin: Schlüssel, Passwörter und was in Sitzungen geschrieben wurde; Projektnamen
  nur, wenn du es erlaubst. Das [Dateiformat](docs/backup-format.md) ist offen, und ein fertiger Prompt lässt deine KI Daten
  anderer Werkzeuge umwandeln.
- **Freie Kontingente.** Tippe auf die Balken der Host-Karte. Oben siehst du, welches Werkzeug
  und welche Modellgruppe den größten freien Anteil im engsten Limit haben. Tippe auf eine
  Karte für Reset-Zeiten, Verlauf und Prognose. [So liest du die Werte](docs/kontingente.md).
  Die optionalen Warnungen melden 80 % Verbrauch und ein ausgeschöpftes Limit.
  Der Hintergrund der Hostliste und der Kontingentübersicht zeigt alle aktiven Provider gleichzeitig
  in einem organischen Drei-Zellen-Y-Wellen-Feld im Stil der stocks-App (Claude oben-links, Codex
  oben-rechts, Antigravity unten): Jede Zelle wächst oder schrumpft mit ihrem freien Kontingent,
  zeigt das dezent in Markenfarbe getönte Wasserzeichen-Logo des jeweiligen Providers und leuchtet
  in Smaragd-Mint und warmem Gold (> 20 % frei) mit Lichtstrahlen und Bokeh-Funken bzw. brennt in
  Karmin-/Orange-Magma mit aufsteigender Glut (≤ 20 % frei). Mit „Animationen entfernen“ oder im
  Energiesparmodus steht das Bild still; unter Einstellungen → Darstellung lässt sich die
  Hintergrund-Animation komplett deaktivieren.
  Eine Zeile nennt nur, was ihre Sitzung aufhält, immer in derselben Form: ein farbiger Punkt und eine Zeile. Rot **Aufgebraucht · wieder ab 04:58** (oder **· Stand veraltet** bei altem Stand), gelb **Gemini Models aufgebraucht · Rest frei**, wenn nur einzelne Modelle leer sind. Die Sitzung bleibt in jedem Fall bedienbar.
- **SSH-Terminal.** Ein vollständiges Terminal (termlib, libvterm) über sshj, mit Zusatztastenleiste
  (Ctrl-Einrasten, Esc, Tab, Pfeile) und optionalem `tmux`-Fortsetzen je Host. Offene Shells laufen
  weiter, wenn du das Handy drehst oder zur Hostliste zurückgehst, und verbinden sich nach einem Abbruch selbst neu.
- **iTerm2- und tmux-Tabs.** Am Mac die Tabs von iTerm2, auf Linux-Servern (und Macs ohne iTerm2)
  die Fenster deiner tmux-Sitzungen. Jeder Tab mit dem originalen Logo seines Werkzeugs (Claude
  Code, Codex, Antigravity, Shell), Titel, Ordner und Zustand: wartet, läuft oder fertig. Die Tabs stehen
  in der Reihenfolge von iTerm2, wartende werden gezählt. Der Pfeile-Knopf schaltet den
  Sortiermodus ein: Verschieben ändert die Reihenfolge in iTerm2 selbst, und was du am Mac
  verschiebst, steht auch auf dem Handy so. Der Pfeil klappt die Liste ein, jeder Host merkt sich
  das. Langes Drücken auf einen Tab benennt ihn um, gibt ihm eine Farbe, schließt ihn oder schaltet **Fire** ein: Der Helfer fragt den Agenten stündlich, ob alles fertig ist, und lässt ihn sonst weitermachen, auch bei geschlossener App; der neue Name
  steht allein, ohne iTerm2s „(claude)“. Die Tab-Farben aus iTerm2 erscheinen als Rahmen der
  Zeile, in beide Richtungen: eine Farbe vom Mac zeigt das Handy, eine vom Handy zeigt iTerm2.
- **Sitzungen nach einem Neustart zurückholen.** Ein macOS-Update oder ein Absturz beendet jeden Tab, aber nicht die
  Gespräche. Der Host zeigt dann „7 Sitzungen von vor dem Neustart“: auswählen, und jede kommt als Tab in
  ihrem Ordner zurück, mit Claude Code, Codex oder Antigravity im alten Gespräch, wartend auf dich. Mac mit
  iTerm2, Linux mit tmux. [Schritt für Schritt](#nach-einem-neustart).
- **Stand und nächster Schritt.** Im ⋮-Menü einer Sitzung: wo sie steht, was zuletzt erledigt wurde,
  was offen ist und wie belastbar das ist, dazu ein bis drei Vorschläge für den nächsten Prompt, der
  sinnvollste zuerst und mit einem Tipp kopiert. Das schreibt ein KI-Programm auf deinem Rechner aus
  dem Protokoll der Sitzung.
- **Bilder, Dateien und Links.** Nennt eine Antwort einen Ordner, eine Datei oder eine Webseite, öffnet
  ein Tipp auf die unterstrichene Zeile sie: einen Ordner mit Bildern als Kacheln zum Durchwischen, ein
  Log im Betrachter, einen Link im Browser. Auch `[Image #20]` aus Claude Code lässt sich antippen. Das
  geht in der Live-Ansicht mit Auto-Format und im Verlauf; Pfade über zwei Zeilen werden erkannt. Das
  ⋮-Menü listet in jeder Ansicht alles, was die Sitzung nennt, das Neueste zuerst. Die Dateien kommen
  über deine SSH-Verbindung.
- **Spiegelansicht.** Der Bildschirm des Tabs auf dem Handy, mit einer Tastenleiste (Enter, Esc,
  Tab, ⇧Tab, Strg+C, Pfeile), schnellem Tab-Wechsel über die Titelleiste und einem Feld für lange
  Prompts, die du mit dem Mikrofon der Tastatur diktieren kannst. Direkt unter der Büroklammer
  optimiert ein KI-Knopf (`✨`) grobe oder diktierte Entwürfe anhand des gesamten Sitzungsverlaufs,
  angehängter Dateien und des Git-/Projekt-Kontexts über ein auf dem Host angemeldetes CLI
  (`claude`, `codex` oder `agy`) – mit „Rückgängig“ per Fingertipp. Schlägt Shell oder Agent einen
  Prompt vor, hebt sich `Tab` hervor und kopiert den Vorschlag direkt ins Eingabefeld zum Ergänzen
  oder Abschicken; bei Claude Code übernimmt `Enter` den Vorschlag und schickt ihn sofort ab. Im ⋮-Menü liegen die Zusammenfassung, die Liste der Bilder,
  Dateien und Links, die Änderungen, Umbenennen des Tabs, seine Farbe, die Kontingente und ganz unten das Auto-Format (standardmäßig an). Mit Auto-Format bricht das Handy die Zeilen auf seine Breite um, lesbar und ohne seitliches Verschieben; mit zwei Fingern änderst du die Schriftgröße. Ausgeschaltet siehst du das echte Terminal, das du zoomst und verschiebst. Das Desktopfenster behält seine Größe.
- **Kurzbefehle.** Eigene Prompts, die du oft schickst („Lass die Tests laufen“, `/compact`), als
  Knöpfe vorn in der Tastenleiste. Antippen schickt sie sofort ab oder legt sie ins Eingabefeld,
  je Kurzbefehl einstellbar; langes Drücken bearbeitet, „+“ legt neue an (auch unter
  Einstellungen → Kurzbefehle, dort mit Reihenfolge und Beispielen).
- **Änderungen.** Ein Eintrag im ⋮-Menü der Spiegelansicht zeigt, was im Ordner des Tabs passiert ist: die
  nicht committeten Änderungen und neuen Dateien mit `+`/`−`-Zählern, Zeilennummern, Syntaxfarben und
  markierten geänderten Wörtern, dazu ob der Branch gepusht ist, darunter
  die letzten Commits, jeder zum Aufklappen. Nur lesend, über dieselbe SSH-Verbindung; git läuft so,
  dass ein Repository über seine Einstellungen kein eigenes Programm starten kann.
- **Benachrichtigungen mit Antwort.** Wartet ein Agent im Hintergrund, zeigt der Hinweis seine
  Frage und die Auswahl („1. Ja / 2. Nein“). „1 · Ja“, „Enter“ oder „Antworten“ (freier Text)
  beantworten sie direkt aus der Benachrichtigung, ohne die App zu öffnen; bei gesperrtem Handy
  erst nach dem Entsperren. Vor dem Tippen liest Leitstand den Tab neu und schickt nur, wenn er
  noch genau diese Frage zeigt. Beendet ein Agent seinen Lauf, stehen seine letzten Zeilen im
  Hinweis. Unter Einstellungen → Benachrichtigungen einstellbar.
- **Widget und Schnelleinstellung.** Ein Widget für den Startbildschirm und eine Kachel für die
  Schnelleinstellungen zeigen, wie viele Agenten warten oder arbeiten, nur als Zahl, ohne Host,
  Ordner oder Text. Antippen öffnet den einen wartenden Tab oder die App.
- **Verlauf.** Oben in der Spiegelansicht nach unten wischen zeigt die letzten 1000 Zeilen des Tabs;
  Zeilen lassen sich per langem Druck kopieren, unterstrichene Pfade und Links mit einem Tipp öffnen.
- **Agenten starten.** Über den schwebenden Aktionsknopf „Agent starten“ frei durch beliebige
  Ordner und Unterordner am Mac navigieren (oder direkt einen neuen Projektordner anlegen) und
  Claude Code, Codex oder Antigravity in einem neuen iTerm2-Tab starten (mit ihren Rückfragen,
  oder ohne, wenn du das einschaltest), oder nur einen Tab öffnen.
- **Anhänge senden.** Das Büroklammer-Symbol im Terminal und in der Spiegelansicht bietet
  „Foto aufnehmen“ (mit der Kamera-App des Handys; das Foto landet nicht in der Galerie), Bild,
  Datei (jeder Typ, bis 100 MB) und Sprachaufnahme (in der App aufgenommen, als `.m4a`). Bilder
  lassen sich auch aus einer anderen App an Leitstand teilen. Alles geht über die SSH-Verbindung der
  Sitzung, und der Agent bekommt die Pfade.
- **Dateien.** Das Ordner-Symbol auf der Host-Karte öffnet die Dateien des Rechners über SFTP
  (dieselbe SSH-Verbindung). Ordner und Dateien lassen sich nach Name oder Änderungsdatum auf- und
  absteigend sortieren, sofort nach Namen filtern oder auch in Unterordnern durchsuchen. Markdown,
  PDF, Bilder und Text zeigt die App selbst an, Code mit Zeilennummern und Syntaxfarben für rund 40
  Sprachen und Formate. Code behält seine Einrückung und lässt sich seitlich schieben oder per Knopf
  umbrechen, JSON in einer einzigen Zeile wird aufgeteilt; jede Datei
  lässt sich teilen, speichern oder mit einer anderen App öffnen. Ordner mit Bildern gibt es auch als Kacheln, und im Betrachter wischst du
  von Bild zu Bild. Jeder Eintrag trägt ein Symbol für seinen Typ (Code, Daten, Dokumente,
  Tabellen, Medien, Archive, Schlüssel und Geheimnisse …). „Hochladen“ legt Dateien vom Handy in den
  offenen Ordner; gibt es den Namen schon, fragt die App: beide behalten, ersetzen oder überspringen.
- **App-Sperre.** Auf Wunsch fragt Leitstand nach Fingerabdruck, Gesicht oder Displaysperre, wenn
  die App länger als eine Minute im Hintergrund war (Einstellungen → Sicherheit). Ist sie an,
  zeigt die Übersicht „Zuletzt verwendet“ keinen Inhalt der App.
- **Updates.** Eine tägliche Prüfung gegen die Produktseite, eine SHA-256-Prüfung, bevor der
  Android-Installer übernimmt. Abschaltbar.
- **Deutsch und Englisch**, dunkles Design, Material 3.

### Fragen, Befehle und Verlauf

Oben steht die aktuell größte Reserve. „Jetzt bevorzugen“ berücksichtigt zusätzlich Verbrauchstempo und Reset-Zeiten. Tippe auf die Anbieterkarte für die Wochenprognose. Bei Antigravity können Gemini-Kontingente leer sein, während Claude und GPT noch Kapazität haben. Bei 0 % zeigt die Host-Karte direkt unter der Modellgruppe, wann sie wieder frei ist. Wenn mehrere Limits ausgeschöpft sind, zählt der letzte Reset. Fehlt eine Zeitangabe, bleibt die Uhrzeit offen.

- **Frage öffnen** sendet bei einer erkannten Codex-Rückfrage einmal ⇧←. Prüfe die Auswahl im Terminal, navigiere mit den Pfeilen und bestätige mit Enter. Unter **Tasten** findest du weitere Kombinationen und kannst die automatische Erkennung abschalten.
- Die Slash-Palette ist vorübergehend deaktiviert. Befehle lassen sich weiterhin direkt eingeben.
- **Verlauf** führt zu früheren Fragen, Fehlern und Prompts. Übernimm markierten Text in deinen Entwurf. Nur im Livebild kannst du eine offene Frage beantworten.
- **Benachrichtigungen** öffnen bei erkannten Freigaben und eingeklappten Fragen die Sitzung. Aktualisiere dafür auch den Hilfsdienst auf mindestens 0.10.0. Die Erkennung nutzt sichtbare Textmuster und kann bei abweichenden Terminalansichten ausbleiben.

## So funktioniert es

**Terminal.** Die App spricht SSH selbst (sshj mit Bouncy Castle); der Bildschirm ist die
Terminal-Ansicht von termlib auf libvterm. Auf dem Rechner wird dafür nichts installiert.

**Brücke zu iTerm2 und tmux.** Für die Tabs startet die App über SSH `leitstand-iterm serve` am Mac, in einem
Kanal ohne PTY und ohne offenen Port. Der Befehl reicht die Verbindung an einen Hilfsdienst weiter:
einen LaunchAgent in der grafischen Sitzung des Nutzers, der iTerm2 über dessen Python-API liest und
steuert. Nur dort funktioniert die Anmeldung bei iTerm2; aus einer SSH-Sitzung heraus kann sie
hängen oder auf eine Freigabe warten, die niemand anklicken kann. Der Hilfsdienst schickt
höchstens zehn Bildschirme pro Sekunde und lässt die Fenstergröße unverändert. Auf Linux startet derselbe
Befehl beim ersten Mal einen kleinen Hintergrundprozess, der tmux steuert; ein Tab ist dort ein tmux-Bereich (Pane).

**Antworten aus der Benachrichtigung.** Wechselt ein Tab im Hintergrund auf „wartet“, holt die App
die letzten 60 Zeilen des Tabs und erkennt darin die Frage und eine nummerierte Auswahl (so, wie
Claude Code und Codex sie zeigen). Ein Antwortknopf hält die Verbindung kurz offen, liest den Tab
neu und tippt nur, wenn er noch wartet und Frage und Auswahl unverändert sind; sonst sagt die
Benachrichtigung, dass sich der Tab inzwischen geändert hat. Eine Zahl tippt die Ziffer, Enter
bestätigt die Vorauswahl, freier Text geht als Bracketed Paste mit Enter.

**Änderungen.** Die Ansicht führt über die SSH-Verbindung des Spiegels `git` im Ordner des Tabs
aus: Zweig, `git diff HEAD`, neue Dateien (ohne die ignorierten) und die letzten acht Commits.
Ein Repository kann git über seine Einstellungen Programme starten lassen (fsmonitor, Hooks,
externes Diff, textconv, Filter, Signaturprüfung). Leitstand schaltet all das für diese Aufrufe ab:
feste `-c`-Schalter, `--no-ext-diff --no-textconv`, ein leerer Befehl für jeden eingetragenen
Filter, keine Untermodule. Tests mit echten Repositorys, die genau das versuchen, prüfen, dass
nichts davon läuft.

**Agenten starten.** Der Hilfsdienst listet die Ordner unter einem Basisordner im Home-Verzeichnis
des Nutzers (nie außerhalb, auch nicht über Symlinks), öffnet einen neuen Tab, der im gewählten
Ordner startet, und tippt nur den Befehl. Die Vorgaben, änderbar unter Einstellungen →
Agenten-Befehle:

| Werkzeug | Vorgabe | Mit „Ohne Rückfragen“ |
|---|---|---|
| Claude Code | `claude` | `claude --dangerously-skip-permissions` |
| Codex | `codex` | `codex --dangerously-bypass-approvals-and-sandbox` |
| Antigravity | `agy` | `agy --mode=accept-edits --dangerously-skip-permissions` |

Standardmäßig fragt der Agent nach, bevor er Dateien ändert oder Befehle ausführt. „Ohne
Rückfragen“ (aus, bis du es einschaltest) lässt ihn selbst handeln; dann warnt der erste Start auf
einem Host einmal. Ein selbst eingetragener Befehl startet in beiden Fällen so, wie er dasteht, und
bekommt dieselbe Warnung, wenn er die Rückfragen des Agenten abschaltet.

**Anhänge.** Höchstens 10 Anhänge je Prompt. Dateien und Sprachaufnahmen gehen byteweise
unverändert raus (Dateien bis 100 MB, Aufnahmen bis 10 Minuten, AAC mit 64 kbit/s); ihr Name auf
dem Rechner behält einen lesbaren Teil des Originalnamens, etwa
`leitstand-20261216-101500-ab12-bericht.pdf`. Für eine Sprachaufnahme fragt Android beim ersten
Mal nach dem Mikrofon. Claude Code und Codex können Audio nicht anhören; als Anweisung an den
Agenten taugt das Mikrofon der Tastatur, das den Text direkt ins Promptfeld schreibt.

**Bilder.** Ein PNG bis 8 MB geht unverändert raus, Screenshots
bleiben also scharf; alles andere wird JPEG mit Qualität 85 und höchstens 2000 px an der langen
Kante. Ein Ergebnis über 10 MB wird abgelehnt, eine Quelle über 64 MB schon beim Kopieren. Der
Upload ist ein kleines `sh`-Skript auf derselben SSH-Verbindung und schreibt nach
`~/.leitstand/uploads/` (Ordner 700, Dateien 600; bis Version 0.4 `~/.leitstand/images/`, das mit
aufgeräumt wird). Eine Datei bekommt ihren endgültigen Namen erst,
wenn die Byte-Zahl auf dem Rechner zum Gesendeten passt; Dateien namens `leitstand-*`, die älter
als 7 Tage sind, löscht jeder Upload. In der Spiegelansicht geht jeder Pfad als eigenes Bracketed
Paste in den Tab, danach der Text, und Enter folgt 300 ms später als eigener Schritt. So hängen
Claude Code und Codex die Bilder an, statt nachzufragen, ob sie eine Datei lesen dürfen. Andere
Dateien liest der Agent über den Pfad; Claude Code fragt dafür einmal je Sitzung nach dem Ordner.

**Hochladen im Dateibrowser.** Über SFTP in den offenen Ordner, erst unter einem versteckten
Zwischennamen (`.name.<zufall>.leitstand-part`, exklusiv angelegt), umbenannt erst nach vollständigem Empfang. Abbrechen oder ein
Fehler räumt den Zwischennamen weg. Ersetzt wird nur, wenn man „Ersetzen“ wählt.

## Was geht und was nicht

Terminal und iTerm2-Brücke (Tabliste, Spiegelansicht, Auto-Format, Prompts) sind auf einem echten
Handy im Alltag im Einsatz, im WLAN und über Mobilfunk per Tailscale; das war Version 0.2.1.

Durch Unit-Tests abgedeckt, aber noch nicht auf einem Handy oder gegen ein echtes iTerm2
ausprobiert:

- Bilder senden (der Upload selbst ist gegen einen echten sshd in Docker getestet),
- Agenten aus der App starten,
- der Verlauf und das Zoomen mit zwei Fingern in der Spiegelansicht,
- ein Update über den Android-Installer installieren,
- der Dateibrowser (SFTP selbst ist gegen einen echten sshd in Docker getestet),
- Dateien und Sprachaufnahmen anhängen sowie das Hochladen im Dateibrowser,
- Antworten aus der Benachrichtigung, Widget und Schnelleinstellung, die App-Sperre,
- die Änderungen-Ansicht (das Auslesen selbst ist gegen echte git-Repositorys getestet, auch
  gegen solche, die über ihre Einstellungen Programme starten wollen),
- das Blatt mit der Zusammenfassung und das Öffnen von Bildern, Dateien, Links und `[Image #20]` aus
  einer Sitzung (das Erkennen und die Seite des Hilfsdienstes liefen an echten Sitzungen am Mac),
- die Code-Ansicht und `Enter` auf einem Vorschlag von Claude Code (die Tastenfolge lief an einer
  echten Claude-Code-Sitzung am Mac),
- „Fire“ über eine volle Stunde,
- Export, Import und automatische Sicherung (das Skript, das sie ablegt, läuft in den Tests echt mit),
- der Verlauf (die Zählung wurde mit Claude Codes eigener Kostenaufstellung am Mac verglichen),
- Sitzungen nach einem echten Neustart zurückholen (das Erkennen der Gespräche lief an echten Sitzungen am
  Mac, das Fortsetzen mit Claude Code),
- Linux mit tmux von einem echten Handy aus. Der Hilfsdienst selbst ist auf neun Linux-Systemen in Containern
  getestet, über eine echte SSH-Verbindung: installieren, Agent starten, Fire, Neustart, zurückholen,
  aktualisieren, entfernen,
- Windows von einem echten Handy aus. Einrichten, Terminal, Dateien und derselbe Durchlauf wie unter Linux laufen
  bei jeder Änderung auf einem echten Windows (Server 2025 mit WSL 2 und Ubuntu 24.04) über dessen SSH-Server.

Die Prüfschritte stehen in [`docs/e2e-checkliste.md`](docs/e2e-checkliste.md).

Grenzen:

- Der Mac muss wach sein, iTerm2 und der Hilfsdienst müssen laufen. Auf Linux braucht es `tmux`
  und den Hilfsdienst; er startet von selbst, sobald sich die App verbindet. Unter Windows dasselbe in WSL 2.
- Einen ausgeschalteten Rechner meldet die App nach 10 Sekunden. Ist er an, aber beschäftigt, wartet
  sie bis zu 40 Sekunden auf seine Antwort und sagt danach, dass er wohl stark ausgelastet ist.
- Nach einem Neustart musst du dich einmal am Mac anmelden, erst dann laufen Hilfsdienst und iTerm2. Was
  ein Agent gerade tat, ist abgebrochen, Programme in einer Shell kommen nicht zurück, und alle Tabs
  öffnen sich in einem Fenster.
- tmux meldet Bildschirmänderungen nicht von selbst; der Hilfsdienst schaut alle 250 ms nach.
- Widget und Kachel zeigen, was Leitstand gerade beobachtet. Im Hintergrund bleiben die
  Verbindungen bis zu 30 Minuten offen, solange ein Agent läuft; danach steht dort
  „Nicht verbunden“.
- Die Änderungen-Ansicht zeigt bis 1,5 MB Änderungen und 2000 Zeilen je Datei; Repositorys mit
  einem Filternamen, der leer ist oder `=` enthält, liest sie zur Sicherheit gar nicht.
- Auto-Format bricht die Zeilen nur auf dem Handy um. Vollbild-Layouts wie Tabellen oder Fortschrittsbalken liest du besser in der echten Terminalansicht (Auto-Format aus).
- Der Verlauf zeigt die letzten 1000 Zeilen, ohne Suche; Zeilen lassen sich per langem Druck kopieren.
- Ein Bildpfad gilt auf dem Rechner, auf dem die SSH-Verbindung endet. Läuft im Tab selbst ein
  `ssh` auf einen dritten Rechner, findet der Agent die Datei dort nicht, und die App merkt das
  nicht.
- In der Spiegelansicht drückt Senden Enter: In einem Tab mit gewöhnlicher Shell würde ein Pfad
  als Befehl laufen.
- Anhänge brauchen eine POSIX-Shell auf dem Rechner. Unter Windows ist das WSL, siehe [Einrichten](#einrichten), 3c.
- Wer den SSH-Schlüssel hat, kann in jeden Tab tippen, dieselbe Vertrauensstufe wie eine Shell.
- Der Dateibrowser liest und lädt hoch; Umbenennen, Löschen und Ordner anlegen gibt es nicht. Vorschau bis
  50 MB (Text und Markdown bis 2 MB); Bilder im Markdown lädt er nur vom Rechner, nicht aus dem
  Netz. macOS schützt Dokumente, Schreibtisch und Downloads vor entfernten Anmeldungen, bis man
  in den Einstellungen der entfernten Anmeldung den vollen Festplattenzugriff erlaubt.

## Einrichten

**1. Schlüssel.** In der App: Einstellungen → Schlüssel verwalten → Schlüssel erzeugen. Die öffentliche Zeile kopieren und
auf dem Rechner in `~/.ssh/authorized_keys` eintragen.

**2. Host.** In den *Einstellungen* „Host hinzufügen“ wählen:
Name, Adresse, Port, Benutzer und Schlüssel. Den Host antippen, um zu verbinden, und beim ersten
Mal den Fingerabdruck des Hosts bestätigen.

**3. Hilfsdienst am Mac** (nur für die iTerm2-Tabs). Zuerst in iTerm2 *Settings → General → Magic →
Enable Python API* einschalten.

Am einfachsten lässt du die Installation von einem KI-Agenten erledigen, etwa Claude Code, Codex
oder einem anderen Agenten im Terminal des Macs. Er holt das Repo, liest die Anleitung, führt das
Installationsskript aus und prüft das Ergebnis. Zum Beispiel mit diesem Prompt:

```text
Installiere den Leitstand-Hilfsdienst auf diesem Mac. Klone
https://github.com/pepperonas/leitstand nach ~/leitstand (oder aktualisiere den Klon mit
git pull, falls er schon da ist), lies mac/README.md und führe mac/install.sh aus. Prüfe danach,
dass der LaunchAgent io.celox.leitstand-iterm läuft und das Log
~/Library/Logs/leitstand-iterm.log mit "connected to iTerm2" endet. Wenn die Python-API von
iTerm2 noch aus ist oder macOS eine Erlaubnis verlangt, sag mir, was ich anklicken muss.
```

Von Hand geht es mit einem Befehl:

```sh
curl -fsSL https://github.com/pepperonas/leitstand/releases/latest/download/install.sh | sh
```

Das Skript legt eine Python-Umgebung, den Befehl `leitstand-iterm` und den LaunchAgent
`io.celox.leitstand-iterm` an. Updates kommen aus der App: Ist der Hilfsdienst älter als die App,
bietet die Host-Karte „Aktualisieren“ an (ab Hilfsdienst 0.8.0); das installiert den Hilfsdienst
aus dem Release der App, geprüft gegen seine SHA-256. Von Hand: den Befehl erneut ausführen;
mit `sh -s -- --uninstall` am Ende statt `sh` entfernt er alles wieder. Details:
[`mac/README.md`](mac/README.md). Fragt macOS, ob Python iTerm2 steuern darf, einmal erlauben.
In der App auf der Host-Karte das Tab-Symbol antippen („iTerm2-Tabs suchen“); ab dann öffnet die
App die Brücke von selbst.

**3b. Linux** (statt 3). Ein Server oder ein Linux-Rechner am Schreibtisch; auf einem Mac ohne iTerm2 geht es auch,
siehe [`mac/README.md`](mac/README.md#linux--tmux). Drei Dinge braucht es: einen SSH-Server, `tmux` und `python3`.

```sh
sudo apt install openssh-server tmux     # Debian, Ubuntu; Fedora: dnf, Arch: pacman -S openssh tmux
curl -fsSL https://github.com/pepperonas/leitstand/releases/latest/download/install.sh | sh
```

Die zweite Zeile braucht kein Root. Am Ende sagt sie, was noch fehlt und welche Adresse und welchen Benutzer
du in der App einträgst. Danach auf der Host-Karte das Tab-Symbol antippen.

**Leitstand zeigt, was in tmux läuft.** Starte einen Agenten aus der App, oder gib am Rechner `tmux` ein und starte
ihn dort. Ein Agent in einem gewöhnlichen Terminalfenster lässt sich nicht anzeigen. Eine aus der App gestartete
Sitzung siehst du am Rechner mit `tmux attach -t leitstand`.

Der Hilfsdienst startet von selbst, wenn sich die App verbindet, und bleibt dann im Hintergrund (rund 25 MB), damit
Fire und das Zurückholen von Sitzungen gehen; `~/.local/bin/leitstand-iterm stop` beendet ihn. Getestet auf
Debian 12 und 13, Ubuntu 22.04 und 24.04, Fedora, Rocky Linux 9, openSUSE Tumbleweed, Arch und Alpine. Nötig sind
Python 3.9 und tmux 3.2 oder neuer.

**3c. Windows** (statt 1 und 3). Die Agenten laufen in WSL, dem Linux in Windows, und das Handy kommt über Windows'
eigenen SSH-Server dorthin. In der App zuerst einen Schlüssel erzeugen und die öffentliche Zeile kopieren. Dann am
Rechner die PowerShell **als Administrator** öffnen:

```powershell
irm https://github.com/pepperonas/leitstand/releases/latest/download/install.ps1 | iex
```

Der Befehl fragt nach der Schlüsselzeile und richtet alles ein: den SSH-Server von Windows, `tmux` und den
Hilfsdienst in WSL und eine geplante Aufgabe „Leitstand“, ohne die Windows das Linux samt Agenten beendet, sobald
niemand verbunden ist. Fehlt WSL noch, installiert er es; dann Windows neu starten, „Ubuntu“ einmal öffnen, einen
Benutzer anlegen und den Befehl noch einmal ausführen. Am Ende stehen Adresse und Benutzer für die App da.

- Claude Code, Codex und Antigravity müssen **in WSL** installiert und angemeldet sein und in `tmux` laufen. Was in der
  PowerShell oder in einem gewöhnlichen Fenster läuft, sieht Leitstand nicht.
- Der Schlüssel des Handys führt nur ins Linux. Von dort lassen sich wie in jedem WSL Windows-Programme starten, aber
  ohne Administratorrechte. Projekte unter `C:\` liegen dort in `/mnt/c`.
- Noch ein Handy oder ein Update: denselben Befehl erneut ausführen. Entfernen: davor `$env:LEITSTAND_UNINSTALL=1`.
- Nötig sind Windows 10 (ab 2004) oder 11 und WSL 2. Mit Docker Desktop allein geht es nicht, es braucht ein eigenes Linux.

**4. Unterwegs (optional).** Leitstand braucht nur SSH zum Rechner. Ein Mesh-VPN wie Tailscale
passt gut: Handy und Mac im selben Tailnet, als Host die Tailnet-Adresse des Macs. Derselbe
Host-Eintrag geht dann im WLAN und über Mobilfunk, ohne offenen Port am Router. Damit der Mac den
Schlüssel der App nur über das Tailnet annimmt, setz
`from="100.64.0.0/10,fd7a:115c:a1e0::/48"` vor seine Zeile in `authorized_keys`. Android lässt nur
ein VPN gleichzeitig zu, und im Tailscale-Admin solltest du den Ablauf des Geräteschlüssels für den
Mac abschalten.

### Wenn die Verbindung scheitert

Einstellungen → **Verbindungsprotokoll** hält die letzten 300 fehlgeschlagenen, abgebrochenen und langsamen Verbindungen fest,
mit Netz, VPN und DNS-Servern des Handys in diesem Moment und welche davon geantwortet haben. Ist der Rechner mit seiner
IP-Adresse eingetragen (auch der von Tailscale), braucht er kein DNS; das Protokoll sagt es dazu. Der Teilen-Knopf verschickt es
als Text, zum Beispiel an einen Agenten.

### Nach einem Neustart

Vorher (einmalig): den Hilfsdienst 0.15.2 (Linux: 0.16.0) oder neuer installieren; die App bietet das Update am Host an. Er
merkt sich alle 30 Sekunden, welche Sitzungen offen sind.

1. Mac: anmelden und iTerm2 öffnen, falls es nicht von selbst startet. Linux: nichts tun, tmux muss nicht laufen.
2. In der App zeigt der Host zum Beispiel „7 Sitzungen von vor dem Neustart“. Antippen.
3. Sitzungen auswählen und auf „wiederherstellen“ tippen. Jede kommt als Tab zurück, am Mac
   alle in einem Fenster, unter Linux in ihrer tmux-Sitzung, mit Namen, Farbe und in der alten Reihenfolge.
4. Die Agenten warten in ihrem alten Gespräch. Wurde einer unterbrochen, schick ihm „mach weiter“.

Bei einer normalen Shell kommt nur der Ordner zurück, und Fire bleibt aus, bis du es wieder einschaltest.

## Berechtigungen

| Berechtigung | Wozu |
|---|---|
| `INTERNET` | SSH zu deinen Rechnern; Update-Prüfung und Download |
| `REQUEST_INSTALL_PACKAGES` | ein geprüftes Update an den Android-Installer übergeben |
| `POST_NOTIFICATIONS` | „Version x ist verfügbar“, „Agent wartet“ sowie „Agent ist fertig“ im Hintergrund |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | offene SSH-Shells und laufende Agenten-Überwachung im Hintergrund verbunden halten |
| `ACCESS_NETWORK_STATE`, `WAKE_LOCK` | Neuverbinden bei Netzwechsel; tägliche Update-Prüfung über WorkManager |
| `RECORD_AUDIO` | Sprachaufnahmen als Anhang; erst beim ersten Aufnehmen gefragt |
| `USE_BIOMETRIC`, `USE_FINGERPRINT` | von AndroidX Biometric für die optionale App-Sperre mitgebracht: Sie erlauben nur, Androids eigenen Fingerabdruck-Dialog zu zeigen |
| `RECEIVE_BOOT_COMPLETED` | von WorkManager mitgebracht, nicht im eigenen Manifest der App |

Bilder und Dateien brauchen keine Berechtigung: Die Fotoauswahl, die Dateiauswahl von Android und
der Teilen-Dialog geben einzelne Dateien heraus. `ManifestTest` und `ReadmeSyncTest` halten diese Tabelle gleich mit der gebauten App.

## Datenschutz und Sicherheit

- Kein Konto, keine Werbung, keine Analyse, keine Absturzberichte, keine Google Play Services, kein
  Firebase.
- Netzverkehr: SSH zu den Hosts, die du anlegst, und, wenn eingeschaltet, die Update-Prüfung unter
  `leitstand.celox.io/latest.json` (ersatzweise die GitHub-API dieses Repos). Die Update-Anfrage
  enthält keine Kennung des Geräts. Solange sie eingeschaltet ist, fragt auch
  das Öffnen des Verlaufs höchstens einmal am Tag `leitstand.celox.io/prices.json` nach den Preisen der Modelle.
- Das Verbindungsprotokoll (Adressen, Netze, DNS-Server, Fehlertexte) bleibt auf dem Handy, außerhalb der Sicherung, bis du es
  teilst oder löschst. Scheitert eine Verbindung oder wechselt das Netz, lässt die App das Handy den Namen des Rechners
  einmal auflösen und fragt jeden seiner DNS-Server nach `example.com`, um zu sehen, welche antworten.
- Private Schlüssel liegen in der App-Datenbank, versiegelt mit AES-256-GCM unter einem nicht
  exportierbaren Schlüssel im Android Keystore. Sicherungen enthalten nie die Datenbank oder den
  Schlüsseltresor.
- Speicherst du das Passwort des Macs zum Entsperren auf dem Handy, liegt es verschlüsselt unter
  einem benutzerauthentifizierten Schlüssel im Android Keystore (Fingerabdruck oder Displaysperre
  vor jeder Nutzung), fehlt in jeder Sicherung, ist an Benutzer und Adresse dieses Hosts gebunden
  und wird am Mac nie gespeichert. `Leitstand Unlock.app` tippt nur bei gesperrtem Bildschirm und
  versucht ein falsches Passwort nie erneut.
- Der Hilfsdienst am Mac lauscht nur auf einem Unix-Socket (0600), nie auf einem Netzwerk-Port, und
  bedient nur Verbindungen, die über SSH kommen. Auf Linux darf jedes Programm deines Benutzers den
  Socket benutzen; tmux selbst steht ihnen genauso offen.
- „Stand und nächster Schritt“ und der KI-Knopf am Eingabefeld geben Text der Sitzung an ein KI-Programm, bei dem du auf dem
  Rechner angemeldet bist, und damit an dessen Anbieter; zuerst an das der Sitzung, sonst an ein anderes. Das geschieht nur,
  wenn du darauf tippst. Für die Zusammenfassung gehen deine Aufträge, die Antworten, die Namen der Befehle, der
  sichtbare Bildschirm und der Git-Stand mit; bekannte Formen von Passwörtern und Schlüsseln werden vorher unkenntlich gemacht.
- Pfade und Links in einer Sitzung erkennt das Handy selbst. Eine Datei wird erst über SSH geholt, wenn
  du sie oder die Vorschau ihres Ordners öffnest; ein Weblink geht im Browser auf. Für `[Image #20]`
  kopiert der Hilfsdienst genau dieses Bild aus dem Protokoll von Claude Code nach
  `~/.cache/leitstand/images` auf dem Rechner (nur für dich lesbar) und löscht es nach zwei Tagen.
- Für den Verlauf liest der Hilfsdienst die Protokolle von Claude Code, Codex und Antigravity und merkt sich Summen je Tag,
  Modell und Projektordner in `~/.local/share/leitstand/ledger.db` (nur für dich lesbar), dazu Prüfwerte der schon gezählten
  Einträge. Aufträge, Antworten und Code speichert er nicht. Das Handy hält die Summen in einer eigenen Datenbank, außerhalb
  der Android-Sicherung.
- Eine Sicherung enthält nur eine feste Auswahl: Summen der Nutzung, Namen und Adressen deiner Rechner, Startbefehle und
  Kürzel. Texte, die nach einem Passwort oder Schlüssel aussehen, bleiben draußen. Die Datei ist nicht verschlüsselt: Bewahre
  sie so auf, dass nur du sie lesen kannst. Kopien auf deinen Rechnern (anfangs aus) gehen per SSH nach
  `~/.local/share/leitstand/backup`, nur für dich lesbar.
- Für die Kontingente fragt der Hilfsdienst (nicht das Handy) Anthropics Nutzungs-Endpunkt mit
  Claude Codes eigener Anmeldung aus dem Schlüsselbund, höchstens alle 5 Minuten und nur solange
  die App offen ist. Die Anmeldung bleibt auf dem Rechner; aufs Handy kommen nur Prozentwerte und
  Zeiten. Den letzten Stand je Host behält es, damit die Übersicht beim nächsten Start sofort da
  ist.
- Widget und Kachel zeigen nur Zahlen. Benachrichtigungen zeigen auf dem Sperrbildschirm nur
  ihren Titel, und ihre Antwortknöpfe verlangen ein entsperrtes Handy.
- Eine Sicherheitslücke melden: [SECURITY.md](SECURITY.md).

## Bauen und testen

Voraussetzungen: JDK 17 und das Android SDK mit Plattform 37.

```bash
./gradlew :app:testDebugUnitTest      # Unit- und Robolectric-Tests auf der JVM, kein Gerät
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

Führ sie nacheinander aus; Lint neben den Tests kann am Metaspace scheitern. Die
SSH-Integrationstests brauchen einen Test-sshd in Docker:

```bash
AUTHORIZED_KEY="$(cat app/src/test/resources/fixtures/keys/ed25519.pub)" test-infra/sshd/run.sh
LEITSTAND_SSHD=localhost:2222 ./gradlew :app:testDebugUnitTest --tests '*SshjClientIntegrationTest'
```

Ohne `LEITSTAND_SSHD` werden sie übersprungen. Der Hilfsdienst am Mac hat eigene Tests:
`cd mac && python3 -m pytest`.

Erzeugte Dateien:

- `python3 scripts/art.py --check` prüft die SVG- und XML-Dateien der App-Icons.
- `python3 scripts/art.py --marketing` erzeugt Banner, Titelbild und Linkvorschau.
  `python3 scripts/art.py --mobile` erzeugt die Hochformate aus den aktuellen Screenshots.
- `LEITSTAND_SCREENSHOTS=1 ./gradlew :app:testDebugUnitTest --tests '*Screenshot*Test'`, danach
  `python3 scripts/art.py --screens`, erzeugt die Screenshots.
- `python3 scripts/update-badges.py` aktualisiert die vier Zahlen oben.

## Aufbau des Projekts

```
app/src/main/java/io/celox/leitstand/
  data/       Room-Datenbank: Hosts, Schlüssel, bekannte Hosts
  ssh/        SSH-Client (sshj), Host-Schlüssel, Trust on first use
  keys/       Schlüsseltresor und verschlüsselte Mac-Passwörter im Android Keystore
  session/    Terminal-Sitzungen, Neuverbinden und Lebensdauer
  iterm/      das Protokoll der Brücke zum Hilfsdienst (iTerm2, tmux, Mac-Steuerung)
  agents/     Agenten-Befehle und -Start
  images/     Anhänge (Bilder, Dateien, Aufnahmen) vorbereiten und hochladen, Teilen-Intents
  files/      SFTP-Dateibrowser und Betrachter
  changes/    Nur-lesendes Git-Diff und Commits über SSH
  code/       Syntaxfarben und Code-Ansicht
  usage/      Kontingente, Verlauf und Prognosen
  ledger/     Verlauf des Verbrauchs, datiertes Preisbuch und Abgleich
  backup/     Export, Import und automatische Sicherung auf eigene Rechner
  netlog/     Verbindungsprotokoll und DNS-Prüfungen
  notify/     Benachrichtigungen im Hintergrund und direkte Antworten
  status/     Startbildschirm-Widget und Schnelleinstellungs-Kachel
  security/   optionale App-Sperre
  update/     Update-Prüfung, Download, Installation
  ui/         Compose-Bildschirme: Hosts, Terminal, Spiegel, Dateien, Verlauf, Sicherung, Schlüssel, Einstellungen
mac/          der Hilfsdienst (Python, iTerm2 & tmux), install.sh, install.ps1, macOS-Entsperr-Hilfe
website/      Produktseite (leitstand.celox.io) und datierter Preisdienst
scripts/      art.py, update-badges.py, Release-Skripte
test-infra/   Test-sshd, Linux-Container und Windows-(WSL)-Prüfungen
docs/         Entscheidungen, Sicherungsformat, Prüfliste fürs Gerät, Bilder
```

## Ein Release erstellen

1. `versionName` und `versionCode` in `app/build.gradle.kts` erhöhen.
2. Oben in `CHANGELOG.md` und `CHANGELOG.de.md` einen datierten Abschnitt
   `## [x.y.z] - YYYY-MM-DD` anlegen. Ohne ihn schlägt `ChangelogTest` fehl.
3. `python3 scripts/update-badges.py` ausführen, dann die Tests.
4. Den Tag `vX.Y.Z` setzen und pushen.

Der Release-Workflow prüft, dass der Tag `v` + versionName ist (`scripts/check-version-tag.sh`),
führt Tests und Lint aus, baut und signiert die APK, lehnt jedes andere Zertifikat als das oben
genannte ab und veröffentlicht `leitstand-vX.Y.Z.apk` mit `SHA256SUMS.txt`. Die Release-Notizen
sind der passende Abschnitt aus `CHANGELOG.md`. Es braucht die Secrets `KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` und die Repository-Variable `SIGNING_CERT_SHA256`.

## Leitstand teilen

<a href="docs/marketing/feed-de.png"><img src="docs/marketing/feed-de.png" alt="Leitstand als Instagram-Beitrag" height="240"></a>
<a href="docs/marketing/story-de.png"><img src="docs/marketing/story-de.png" alt="Leitstand für den WhatsApp-Status" height="240"></a>
<a href="docs/marketing/story-terminal-de.png"><img src="docs/marketing/story-terminal-de.png" alt="Claude Code im Android-Terminal" height="240"></a>

[Alle Motive auf Deutsch und Englisch](docs/marketing) · [Linkvorschau](docs/social-preview.png)

## Dank

Leitstand baut auf [termlib](https://github.com/connectbot/termlib) vom ConnectBot-Projekt,
[libvterm](https://www.leonerd.org.uk/code/libvterm/) von Paul Evans,
[sshj](https://github.com/hierynomus/sshj), [Bouncy Castle](https://www.bouncycastle.org/),
[commonmark-java](https://github.com/commonmark/commonmark-java) und der
[Python-API von iTerm2](https://iterm2.com/python-api/). Einstellungen → Über →
Open-Source-Lizenzen nennt jede Bibliothek mit ihrer Lizenz.

## Lizenz und Spenden

MIT, siehe [LICENSE](LICENSE). Beiträge sind willkommen: [CONTRIBUTING.md](CONTRIBUTING.md) und der
[Verhaltenskodex](CODE_OF_CONDUCT.md).

Leitstand ist kostenlos und ohne Werbung. Wenn dir die App den Weg zum Schreibtisch spart,
freue ich mich über
[einen Kaffee per PayPal](https://www.paypal.com/donate/?business=martin.pfeffer@celox.io&currency_code=EUR&item_name=Leitstand).

Von Martin Pfeffer · [celox.io](https://celox.io)
