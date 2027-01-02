# Änderungen

Alle nennenswerten Änderungen an Leitstand. Das Format folgt
[Keep a Changelog](https://keepachangelog.com/de/1.1.0/), die Versionen folgen
[Semantic Versioning](https://semver.org/lang/de/). English: [CHANGELOG.md](CHANGELOG.md).

## [0.40.0] - 2027-01-02

- **Tagesansicht und Zeitraum-Dropdown im Verlauf:** Wähle 1 Tag, 7, 30, 90 oder 180 Tage, 1 Jahr oder Alles über ein kompaktes Menü, mit der genauen Datumsspanne daneben. Bei 1 Tag vergleicht die Gesamtkarte direkt mit gestern, und das Kostendiagramm zeigt die Anteile je Anbieter ohne zusätzlichen Tipp.
- **Codezeilen nach Anbieter:** Die Karte „Codezeilen“ schlüsselt jetzt jeden Anbieter in übersichtlichen Spalten nach neu, geändert und gelöscht auf – jeweils mit proportionalem Balken darunter. Ein Tipp auf einen Balken im Diagramm aktualisiert die Anbieter-Werte für diesen Tag oder diese Woche; ein Tipp auf einen Anbieter filtert darauf.

## [0.39.0] - 2027-01-02

- **Karten im Verlauf einklappen:** Ein Tipp auf die Überschrift (Kosten im Verlauf, Anbieter, Codezeilen, Tokenarten, Modelle, Projekte) klappt die Karte ein, ein weiterer wieder auf. Anfangs ist alles aufgeklappt, und die App merkt sich, was du eingeklappt hast.
- „Jetzt sichern“ direkt nach einer anderen Sicherung geht nicht mehr gelegentlich ins Leere.

## [0.38.0] - 2027-01-02

- **Preise mit Datum:** Im Verlauf zählt jetzt jeder Tag mit dem Preis, der an ihm galt. Bisher kannte die App nur die aktuellen Preise, und Tage vor einer Änderung stimmten nicht: GPT-5.6 Sol kostete bis Ende November ein Drittel weniger, Gemini 4 Carbon die Hälfte.
- **Preise bleiben von selbst aktuell:** Ein Dienst liest alle drei Stunden die offiziellen Preisseiten von Anthropic, OpenAI und Google und trägt jede Änderung mit ihrem Datum ein; Altes wird nie überschrieben. Die App holt neue Preise, wenn du den Verlauf öffnest, höchstens einmal am Tag und nur, solange die Update-Suche eingeschaltet ist. Für ein neues Modell oder einen geänderten Preis braucht es kein App-Update.
- Mehr Modelle haben einen Preis, darunter Opus 5, 4.7 und 4.5, Fable 5 und 5.1 sowie Haiku 4.5. Unten im Verlauf steht, wann die Preise zuletzt geprüft wurden.

## [0.37.0] - 2027-01-02

- **Daten aufs neue Handy mitnehmen:** Einstellungen → „Daten und Sicherung“ speichert den Verlauf, deine Rechner (Name, Adresse, Benutzer), Startbefehle und Kürzel als Datei und liest sie wieder ein. Bevor sich etwas ändert, siehst du, was darin ist, und wählst aus. Nichts zählt doppelt, und dieselbe Datei noch einmal einzulesen ändert nichts.
- **Automatisch sichern**, wenn du willst: Schalte es je Rechner ein, dann geht einmal am Tag eine Kopie dorthin, sobald die App mit ihm verbunden ist. Die neuesten drei bleiben, nur für dich lesbar. Auf einem neuen Handy legst du diesen Rechner mit Schlüssel an und holst dir alles von dort. Ändert sich seine Adresse, geht der Schalter aus.
- Schlüssel, Passwörter und Hostschlüssel sind nie in einer Sicherung, auch nicht, was du und die Agenten in Sitzungen geschrieben habt. Projekte sind nur nummeriert, außer du erlaubst ihre Namen. Ein Startbefehl oder Kürzel, das nach einem Passwort aussieht, bleibt draußen, und die App sagt es dir.
- **Daten aus anderen Programmen:** Mit einem fertigen Prompt wandelt deine eigene KI den Export eines anderen Werkzeugs, etwa von token-tracker, in eine Datei um, die Leitstand liest. Das Format steht in `docs/backup-format.md`.

## [0.36.0] - 2027-01-01

- **Verlauf:** Der Diagramm-Knopf über der Hostliste zeigt, was deine Agenten verbraucht haben: Kosten zu API-Preisen, Tokens, Anfragen und Codezeilen, für 7, 30 oder 90 Tage, ein Jahr oder alles. Zuerst insgesamt, dann nach Anbieter, Modell und Projekt. Tippe auf einen Balken für seinen Tag, auf einen Anbieter, um nur ihn zu sehen. Mehrere Rechner werden zusammengezählt, und einer, der zweimal in der Liste steht, zählt einmal.
- Gezählt wird auf dem Rechner, aus den Protokollen, die Claude Code, Codex und Antigravity ohnehin führen, zurück bis zum ältesten noch vorhandenen. Aufs Handy kommen nur Summen und der Name des Projektordners, nie der Inhalt. Dort bleiben sie, auch wenn der Rechner aus ist oder seine Protokolle gelöscht sind.
- Die Kosten sind das, was die API berechnet hätte, nach den Preisseiten der Anbieter. Mit einem Abo bezahlst du sie nicht. Ein Modell ohne veröffentlichten Preis steht als solches da, statt geraten zu werden. Codezeilen sind das, was Claude Code und Codex mit ihren eigenen Werkzeugen ändern, nicht per Shell-Befehl; Antigravity hält keine fest.
- Änderst du die Adresse eines Rechners, endet auch ein Update des Hilfsdienstes, das dort noch läuft. So geht nichts mit der alten Adresse weiter.
- Braucht den Hilfsdienst 0.19.0; die App bietet das Update an. Das erste Zählen dauert bei 13 GB Protokollen etwa eine Minute und läuft mit niedrigster Priorität.

## [0.35.0] - 2027-01-01

- **Den Mac entsperren:** Ist der Mac gesperrt, steht in seinem Steuerungs-Blatt „Entsperren“. Du hast die Wahl: das Passwort des Macs jedes Mal eingeben oder auf diesem Handy speichern. Ein gespeichertes Passwort ist verschlüsselt, verlangt vor jeder Benutzung Fingerabdruck oder Displaysperre, liegt in keinem Backup und lässt sich dort wieder löschen. Der Mac selbst speichert es nie.
- Einmal einrichten: Hilfsdienst auf 0.18.0 aktualisieren, das Blatt bei entsperrtem Mac öffnen, „Entsperren einrichten“ antippen und am Mac unter Datenschutz & Sicherheit → Bedienungshilfen „Leitstand Unlock“ einschalten. Dieses kleine Programm tippt nur bei gesperrtem Bildschirm. Ein falsches Passwort wird nie von selbst noch einmal versucht.

## [0.34.0] - 2026-12-31

- **Ein Foto für den Agenten aufnehmen:** An der Büroklammer im Terminal und im Spiegel gibt es jetzt „Foto aufnehmen“. Das öffnet die Kamera-App des Handys, und das Foto hängt am Prompt wie jedes andere Bild. Es landet nicht in der Galerie, wird vor dem Senden verkleinert, und Orts- und Kameradaten bleiben weg. Leitstand braucht dafür keine Kamera-Berechtigung.

## [0.33.0] - 2026-12-31

- **Den Mac von der Hostkarte aus steuern:** Bildschirm aus- und einschalten, sperren, lauter, leiser und stumm. Ein neuer Knopf öffnet ein Blatt, das zeigt, wie es am Mac wirklich steht: gesperrt oder nicht, Bildschirm an oder aus, wie laut. Das geht auch von unterwegs, und auch, wenn iTerm2 gerade nicht antwortet.
- Der Stift ist in dieses Blatt umgezogen („Rechner bearbeiten“). Rechner ohne die neuen Funktionen (Linux, Windows, ältere Hilfsdienste) behalten den Stift auf der Karte.
- Entsperren geht vom Handy aus nicht, mit Absicht: macOS hat dafür keinen Befehl, und die App müsste das Passwort des Mac kennen. „Bildschirm an“ weckt den Mac bis zur Anmeldung.
- Braucht den Hilfsdienst 0.17.0 auf dem Mac; die App bietet das Update an.

## [0.32.4] - 2026-12-31

- **iTerm2 antwortet öfter, wenn der Mac viel zu tun hat.** Der Hilfsdienst verlangt ihm viel weniger ab: eine Anfrage je Tab statt fünf, Farben nur alle fünf Sekunden, den Bildschirm eines arbeitenden Agenten höchstens alle 1,5 Sekunden. Die Liste von acht Tabs zu lesen dauerte vorher 103 ms, jetzt 6 ms. Bei gesperrtem Bildschirm lässt macOS iTerm2 wenig Rechenzeit, und es kam mit unseren Fragen nicht mehr nach.
- Der Hilfsdienst wartet länger auf eine langsame Antwort, statt die Verbindung zu trennen und neu aufzubauen, was alles noch schlimmer machte. Die App zeigt so lange die zuletzt bekannten Tabs.
- Antwortet iTerm2 trotzdem nicht, sagt die App genau das, bietet dafür nicht mehr die Installation an und versucht es bei offener Liste von selbst wieder.
- Braucht den Hilfsdienst 0.16.3; die App bietet das Update an.

## [0.32.3] - 2026-12-31

- **Ein Wort je Sache.** Ein Agent „läuft“ jetzt überall: in der Liste (kein „läuft noch“ mehr, wenn die Runde vorbei ist, aber etwas Gestartetes weiterläuft), im Widget und in der Schnelleinstellungs-Kachel. Auch sonst gilt überall derselbe Begriff: Hilfsdienst, Sitzung, Hochladen, Hostschlüssel, „Erneut versuchen“, mit gleicher Zeichensetzung.

## [0.32.2] - 2026-12-31

- **Das Zurückholen von Sitzungen hält auch einem Absturz des Rechners stand.** Die Notiz des Hilfsdienstes, was offen ist, wird jetzt jedes Mal auf die Platte erzwungen, die vorige bleibt als Ersatz liegen, und eine beschädigte steht im Protokoll des Hilfsdienstes, statt stillschweigend verworfen zu werden.
- Auf einem Mac schreibt ein Hilfsdienst für tmux, der neben dem für iTerm2 läuft, nicht mehr in dieselbe Notiz. Er leerte sie nach drei Minuten, und nach einem Neustart hatte die App nichts anzubieten. Das konnte nur passieren, wo beide liefen, zum Beispiel durch die eigenen Tests des Hilfsdienstes; die rühren den installierten Hilfsdienst jetzt nicht mehr an.
- Braucht den Hilfsdienst 0.16.2; die App bietet das Update an.

## [0.32.1] - 2026-12-30

- **Das Terminal verbindet sich selbst neu**, wenn die Verbindung abbricht, zum Beispiel beim Wechsel zwischen WLAN und Mobilfunk oder wenn das VPN seinen Tunnel neu aufbaut. Es versucht es bis zu zehn Minuten lang, sofort bei einem Netzwechsel oder wenn du die App öffnest, danach über „Neu verbinden“. Ist beim Host „tmux-Sitzung fortsetzen“ an, bist du wieder in derselben Shell; ohne tmux ist es eine neue im selben Terminal, und was in der alten lief, kann beendet sein.
- Was du während der Unterbrechung tippst, wird nicht nachträglich gesendet. Ein geänderter Host-Schlüssel oder ein abgelehnter Schlüssel beendet die Sitzung weiterhin.
- Das Verbindungsprotokoll hält jeden Abbruch fest, auch die, die die App selbst behebt.

## [0.32.0] - 2026-12-30

- **Verbindungsprotokoll** (Einstellungen → Verbindungsprotokoll): fehlgeschlagene, abgebrochene und langsame Verbindungen, jeweils mit Netz, VPN und DNS-Servern in diesem Moment, ob jeder einzelne DNS-Server geantwortet hat, und der wahrscheinlichen Ursache in Klartext. Es unterscheidet DNS-Fehler, an denen die Verbindung scheitert, von solchen, die nur andere Apps merken. Auch Netzwechsel stehen darin. Als Text teilbar; es bleibt auf dem Handy und fehlt in Sicherungen.
- **Windows:** Agenten in WSL, dem Linux in Windows, lassen sich beobachten und beantworten wie am Mac oder unter Linux: Tabs, Spiegel, Agenten starten, Bilder, Dateien, Änderungen, Fire und Sitzungen zurückholen. Ein PowerShell-Befehl richtet Windows' SSH-Server, tmux und den Hilfsdienst ein, fragt nach der Schlüsselzeile deines Handys und hält das Linux am Laufen, wenn kein Handy verbunden ist. Der Schlüssel führt nur ins Linux, ohne Administratorrechte in Windows. Was in der PowerShell selbst läuft, lässt sich nicht anzeigen.
- Die App erkennt einen Windows-Rechner, der noch nicht eingerichtet ist, und zeigt den Befehl dafür.
- Bei jeder Änderung auf einem echten Windows geprüft (Server 2025, WSL 2, Ubuntu 24.04), über dessen SSH-Server; noch nicht mit einem echten Handy.

## [0.31.1] - 2026-12-30

- **Zurückgeholte Sitzungen kommen an ihren alten Platz:** Die App öffnet die ausgewählten Tabs in der Reihenfolge von vorher, zwischen denen, die schon wieder offen sind, mit Namen und Farbe. Alle in einem Fenster, wie bisher.
- Ein zweiter Absturz direkt nach dem Zurückholen kostet eine Sitzung nicht mehr ihr Gespräch: Der Hilfsdienst liest es aus dem Befehl, bis Claude Code, Codex oder Antigravity es selbst vermerkt hat.
- Braucht den Hilfsdienst 0.16.1. Er merkt sich offene Sitzungen ab dem Moment, in dem er installiert ist; ein älterer merkt sich nichts oder keine Reihenfolge.

## [0.31.0] - 2026-12-29

- **Linux kann jetzt so viel wie der Mac:** Fire und das Zurückholen von Sitzungen nach einem Neustart gehen auch mit tmux. Der Hilfsdienst läuft im Hintergrund weiter, wenn die App getrennt ist; er startet von selbst, ohne Root und ohne systemd. Zurückgeholte Sitzungen landen wieder in ihrer tmux-Sitzung.
- **Ein Befehl installiert den Hilfsdienst**, am Mac und unter Linux. Linux braucht nur `python3` und `tmux`, und das Skript sagt, was fehlt und wie man es dort installiert. Die App zeigt und kopiert diesen Befehl.
- **Behoben: keine Tabs mit tmux 3.4 und 3.5** (Ubuntu 24.04, Debian 13).
- Behoben: Umlaute und Symbole erschienen auf Linux-Systemen ohne Spracheinstellung als `_`; mit npm installierte Agenten wurden nicht erkannt; ein Fenster konnte nach einem Verbindungsabbruch schmal bleiben.
- Die App erklärt, dass unter Linux nur sichtbar ist, was in tmux läuft.
- Ausprobiert auf Debian 12 und 13, Ubuntu 22.04 und 24.04, Fedora, Rocky Linux 9, openSUSE Tumbleweed, Arch und Alpine (in Containern, über eine echte SSH-Verbindung). Braucht den Hilfsdienst 0.16.0.

## [0.30.2] - 2026-12-29

- Eine zurückgeholte Sitzung behält auch die Einschränkungen, mit denen sie gestartet wurde, etwa „nur lesen“. Braucht den Hilfsdienst 0.15.2.

## [0.30.1] - 2026-12-29

- Sichereres Zurückholen: Eine Sitzung, die mit einer dem Hilfsdienst unbekannten Option gestartet wurde, kommt mit den üblichen Rückfragen des Agenten zurück statt ohne Rückfragen, und ein Ordner, dessen Namen iTerm2 auswerten würde, wird nicht geöffnet. Braucht den Hilfsdienst 0.15.1.

## [0.30.0] - 2026-12-29

- **Sitzungen nach einem Neustart zurückholen:** Wurde der Mac neu gestartet (etwa für ein macOS-Update) oder iTerm2 beendet, zeigt der Host, wie viele Sitzungen vorher offen waren. Antippen, auswählen, und jede kommt als Tab in ihrem Ordner zurück, mit Namen und Farbe. Claude Code, Codex oder Antigravity macht mit dem eigenen Gespräch weiter und wartet auf dich. Einen abgebrochenen Schritt musst du neu anstoßen, bei einer normalen Shell kommt nur der Ordner zurück, und Fire bleibt aus. Von selbst öffnet sich nichts. Braucht den Hilfsdienst 0.15.0; er merkt sich ab dann, was offen ist. Nur Mac mit iTerm2.

## [0.29.3] - 2026-12-27

- **Enter schickt den Vorschlag von Claude Code ab:** Schlägt Claude Code in seiner Eingabezeile einen Prompt vor, übernimmt die Enter-Taste in der Tastenleiste ihn und sendet ihn ab. Claude Code selbst ignoriert Enter dort seit 2.1.136. Tab holt den Vorschlag weiterhin zum Bearbeiten ins Prompt-Feld, und in einer normalen Shell führt Enter nie einen Vorschlag aus.

## [0.29.2] - 2026-12-27

- **Mehr Geduld mit einem ausgelasteten Rechner:** Ist ein Rechner an, antwortet aber langsam, wartet die App jetzt bis zu 40 statt 10 Sekunden. Auf einem Mac unter hoher Last brauchte die erste Antwort des SSH-Servers bis zu 19 Sekunden. Ein ausgeschalteter Rechner wird weiterhin nach 10 Sekunden gemeldet.
- Dauert es noch länger, sagt die Meldung, dass der Rechner an und vermutlich stark ausgelastet ist, statt zu fragen, ob er wach ist. Im Dateibrowser nennt die Meldung den Rechner wieder beim Namen.

## [0.29.1] - 2026-12-27

- Eine böswillig gebaute Shell-Datei kann das Handy nicht mehr mit dem Einfärben beschäftigen: Das Vorausschauen ist begrenzt, sehr lange Zeilen bleiben auch in „Änderungen“ ohne Farben, und beim Schließen einer Datei endet die Arbeit daran.

## [0.29.0] - 2026-12-27

- **Code liest sich wie im Editor:** Textdateien öffnen mit Zeilennummern und Syntaxfarben für rund 40 Sprachen und Formate, darunter Kotlin, TypeScript, Python, Go, Rust, Shell, SQL, HTML, CSS, JSON und YAML. Code behält seine Zeilen und Einrückungen und lässt sich seitlich schieben, die Nummern bleiben dabei stehen. Ein Knopf bricht lange Zeilen stattdessen um, und jede geht unter ihrer eigenen Einrückung weiter. Die App merkt sich das, für Code und für normalen Text getrennt. Auch Codeblöcke in Markdown sind farbig, und „Änderungen“ kennt mehr Sprachen.
- JSON in einer einzigen Zeile wird mit Umbrüchen und Einrückung gezeigt; beim Teilen und Speichern bleibt es die Originaldatei.
- Dateien, die nicht in UTF-8 gespeichert sind, zeigen ihre Umlaute, Tabulatoren stehen in Spalten, und eine Datei mit einer einzigen sehr langen Zeile öffnet, ohne zu hängen.

## [0.28.0] - 2026-12-26

- **Eingefügte Bilder öffnen:** `[Image #20]` in einer Sitzung von Claude Code ist unterstrichen, ein Tipp zeigt das Bild dahinter, und es steht auch in der Liste „Bilder, Dateien und Links“. Claude Code hebt diese Bilder nur in seinem eigenen Protokoll auf; der Helfer kopiert das angetippte in einen privaten Ordner auf dem Rechner und löscht die Kopie nach zwei Tagen. Braucht den Helfer 0.14.0.
- Wege zu einem bestimmten Bildschirm, die eine andere App mitschickt, werden aus eingehenden Aufrufen entfernt.

## [0.27.0] - 2026-12-26

- **Bilder, Dateien und Links einer Sitzung öffnen:** Nennt eine Antwort einen Ordner, eine Datei oder eine Webseite, ist das in der Sitzung und im Verlauf unterstrichen, und ein Tipp auf die Zeile öffnet es. Ein Ordner mit Bildern erscheint als Kacheln, im Bild wischst du zum nächsten, und Schließen führt zurück in die Sitzung. Auch Pfade, die über zwei Zeilen gehen, werden erkannt. Der neue Eintrag „Bilder, Dateien und Links“ im ⋮-Menü listet alles, was in der Sitzung vorkommt, das Neueste zuerst. Die Dateien kommen über deine SSH-Verbindung; der Helfer muss dafür nicht aktualisiert werden.
- Im Dateibrowser lassen sich Ordner mit Bildern als Kacheln zeigen, und im Bildbetrachter wischst du durch den Ordner.
- „Änderungen“, Zusammenfassung und KI-Knopf schalten auch Git-Filter ab, deren Name kein gültiger Text ist. Für die Zusammenfassung braucht es den Helfer 0.13.3.

## [0.26.2] - 2026-12-26

- „Änderungen“, Zusammenfassung und KI-Knopf lassen Git beim Lesen eines Ordners nichts mehr nachladen; ein präpariertes Repository konnte dafür ein Programm angeben. Auch ein Git-Filter ohne Namen wird abgelehnt. Für die Zusammenfassung braucht es den Helfer 0.13.2.

## [0.26.1] - 2026-12-26

- Zusammenfassung und KI-Knopf sind abgeriegelt: Text in einer Sitzung kann Codex oder Antigravity beim Schreiben nicht mehr dazu bringen, Dateien zu lesen, Befehle auszuführen oder Webseiten zu öffnen (Antigravity behält seine eigene Websuche), und die Git-Einstellungen eines Ordners können keine Programme starten. Geheimnisse werden unkenntlich gemacht, bevor lange Befehle gekürzt werden, und auch in Titel und Ordner. Braucht den Helfer 0.13.1.

## [0.26.0] - 2026-12-26

- **Stand und nächster Schritt** im ⋮-Menü einer Sitzung: Ein Blatt sagt in einfachen Worten, wo die Sitzung steht, was zuletzt erledigt wurde, was noch offen ist und wie belastbar das ist. Darunter stehen ein bis drei Vorschläge für den nächsten Prompt, der sinnvollste zuerst. Ein Tipp kopiert ihn. Geschrieben wird das von einem KI-Programm, bei dem du auf dem Rechner angemeldet bist (Claude Code, Codex oder Antigravity, das der Sitzung zuerst), und zwar aus dem Protokoll der Sitzung, das viel weiter zurückreicht als der Bildschirm. Geht mit iTerm2 und tmux; braucht den Helfer 0.13.0.
- Das Optimieren eines Prompts klappt wieder mit Antigravity; das Programm wurde mit einem Schalter aufgerufen, den es für den Prompt hielt.

## [0.25.1] - 2026-12-25

- Nach einem abgebrochenen Download oder Upload scheitert die nächste Aktion im Dateibrowser nicht mehr mit „Failure“. Die abgebrochene Übertragung schloss ihre Datei zweimal, und das zweite Mal konnte die danach geöffnete Datei oder den Ordner treffen.
- Fire sieht vor dem Enter noch einmal nach: Ist inzwischen eine Rückfrage des Agenten, ein anderes Programm oder eigener Text dazwischengekommen, wird nichts abgeschickt. Ein Agent, der „esc to interrupt“ blass anzeigt, gilt nicht mehr als fertig. Braucht den Helfer 0.12.1.

## [0.25.0] - 2026-12-25

- **Fire** im Menü beim langen Drücken auf eine Sitzung: Der Helfer fragt den Agenten stündlich, ob alles fertig ist, und lässt ihn sonst weitermachen, auch bei geschlossener App. Eine Flamme markiert die Sitzung. Getippt wird nur, wenn der Agent fertig und sein Eingabefeld leer ist, nie in eine Rückfrage, einen Entwurf oder eine Shell. Meldet der Agent, dass alles fertig ist, schaltet sich Fire ab. Braucht den Helfer 0.12.0; nur Mac mit iTerm2.

## [0.24.4] - 2026-12-25

- Das Tasten-Blatt fährt nur noch halb hoch, der Bildschirm des Agenten bleibt darüber lesbar: Esc bis Enter, Ziffern, Pfeile und Shift/Ctrl/Alt sind sofort da, Buchstaben und F-Tasten nach dem Hochziehen. Im Querformat öffnet es weiter ganz.

## [0.24.3] - 2026-12-25

- Ist eine Sitzung mit ihrer Antwort fertig, arbeitet aber noch etwas im Hintergrund (Claude Code: „1 shell“, Monitore, Agenten; Codex: „5 background terminals running“), steht dort jetzt „läuft noch…“ statt „fertig“. Widget und Kachel zählen sie als laufend. Braucht den Helfer 0.11.4, die App bietet das Update an.

## [0.24.2] - 2026-12-22

- Das Tasten-Blatt ist nach Häufigkeit sortiert, in festen Blöcken: zuerst Esc, Tab, ⌫, Del und Enter, dann die Ziffern in zwei Reihen, dann die Pfeile als Kreuz mit Home, End, PgUp und PgDn daneben. Shift, Ctrl und Alt stehen direkt über den Buchstaben, die F-Tasten ganz unten.

## [0.24.1] - 2026-12-22

- Zifferntasten für nummerierte Auswahlen: Fragt ein Agent etwas, hat die Tastenzeile neben den Pfeilen jetzt 1–9, und das Tasten-Blatt beginnt mit 0–9. Hinweise und Abfragen wie „1: Learn more  2: …“ lassen sich so mit einem Tipp beantworten.

## [0.24.0] - 2026-12-22

- **Google-Kontingente (`Gemini Models`) bei Antigravity oben in der Übersicht (`Availability`, `UsageUi`):** Im Kontingent-Streifen oben auf der Hostkarte der Session-Übersicht sowie ganz oben in der Antigravity-Detailkarte werden für Antigravity jetzt vorrangig die Google-/Gemini-Kontingente (`Gemini Models`) angezeigt statt ungenutzter Drittanbieter-Buckets (`Claude and GPT models`).
- **Dateimanager mit Sortierung nach Name & Datum (auf- und absteigend) sowie Suche (`FilesScreen`, `FilesViewModel`):** Im SFTP-Dateimanager lassen sich Einträge jetzt über das Sortier-Menü nach **Name (A–Z / Z–A)** oder **Datum (neueste / älteste zuerst)** sortieren (Ordner weiterhin vor Dateien) sowie über die neue Suchleiste sofort im aktuellen Ordner und optional auch in Unterordnern durchsuchen.

## [0.23.1] - 2026-12-21

- **Deutlich sichtbarere, neutral-gräuliche Provider-Wasserzeichen (`UsageBackdrop`):** Alle drei Provider-Icons im Hintergrund (`Claude`, `Codex`, `Antigravity`) werden jetzt komplett farblos in neutralem Milchglas-Silbergrau dargestellt (kein Grün-auf-Grün-Verschwinden und kein Verfärben auf rotem Grund mehr), mit weichem dunklem Kontrastschatten sowie klarer silbergrauer Kante rund um das `>_`-Symbol in der Codex-Wolke gezeichnet und auch bei `0 %` Kontingent gleichwertig groß und kräftig gehalten; zusätzlich die Karten-Deckkraft leicht auf `0.80` / `0.82` reduziert, damit die Logos auch hinter Karten gut erkennbar durchscheinen.

## [0.23.0] - 2026-12-21

- Wochenprognosen für Claude Code, Codex und Antigravity zeigen, ob die Reserve bis zum Reset reicht. Die Empfehlung vergleicht freie Anteile und Verbrauchstempo je Modellgruppe und nennt Datenlücken.

## [0.22.0] - 2026-12-21

- **Prompt-Entwürfe bleiben pro Session erhalten (`PromptDrafts`):** Ungesendeter Text im Eingabefeld einer Session bleibt beim Zurückgehen in die Host-Übersicht sowie beim Tab-Wechsel innerhalb der Spiegelansicht pro `(hostId, tabId)` erhalten und wird erst nach erfolgreichem Senden, Leeren oder Schließen der Session verworfen.
- **Rücksetz-Countdown statt „Stand veraltet“ bei 0 % & verfeinerter `UsageBackdrop`:** Ein ausgeschöpftes Kontingent (`0 %` frei) mit bekannter zukünftiger Rücksetz-Zeit (`resetsAt > now`, z. B. bei Codex) zeigt auf der Hostkarte und im Kontingent-Blatt durchgehend die Rücksetz-Zeit (`Aufgebraucht · bis …`) statt nach 15 Minuten auf „Zuletzt 0 % frei · Stand veraltet“ zurückzufallen. Im 3-Zellen-`UsageBackdrop` wurden harte `clipPath`-Kanten, helle Trennlinien und weiße Logo-Konturen durch weich ineinanderfließende 5-Stop-Radialpools, Gauß-gefilterte Energieadern, weiche Lichtfahnen, Diamant-Glanzsterne und dezente Glas-Wasserzeichen außerhalb von Hostkarte und FAB ersetzt.
- **Gründlicher Bugfix-Sweep in App und Hilfsdienst (`0.11.3`):** Foreground-Service-Start/Stop-Rennen auf Android 12–15 abgesichert (`SessionService`), überholte „wartet“-Benachrichtigungen beim Beantworten oder Schließen von Tabs zuverlässig abgebrochen (`AppContainer`, `BackgroundSupervisor`), `Watch`/`Unwatch`-Reihenfolge in `ItermBridge` serialisiert, `SshjConnection.exec` sofort abbrechbar gemacht, nummerierte Listen über einer normalen Text-Eingabebox nicht mehr als Ein-Tasten-Menü fehlinterpretiert (`PromptExcerpt`), Recents-Replays und Rotations-Signale in `MainActivity` geschützt, parallele Downloads in `FileCache` sowie große PDF-Seiten (`FileViewers`) abgesichert und im Hilfsdienst (`0.11.3`) u. a. den Reconnect nach iTerm2-Neustart (`App.instance`-Reset), RPC-Timeouts, tmux-Resize-Tracking über mehrere SSH-Prozesse (`@leitstand-owners`), DEC-ACS-Rahmenzeichen, gewrappte Spinner-/Codex-Queue-Erkennung sowie Hex-Keychain- und >512-KB-Codex-Log-Parsing behoben.

## [0.21.0] - 2026-12-21

- Neuer Schalter **„Hintergrund-Animation“** unter **Einstellungen → Darstellung** (`BackdropPrefs`), mit dem sich der animierte Kontingent-Hintergrund hinter der Hostliste und im Kontingent-Blatt jederzeit komplett deaktivieren und wieder einschalten lässt.
- `UsageBackdrop` auf ein organisches **3-Zellen-Y-Wellen-Feld** für **alle drei Provider gleichzeitig** erweitert (Claude oben-links, Codex oben-rechts, Antigravity unten; bei zwei aktiven Providern S-Wellen-Split, bei einem Vollbild): Jede Zelle atmet und verändert ihre Fläche dynamisch je nach verbleibendem Kontingent, leuchtet im Stocks-Stil in Smaragdgrün/Gold (`> 20 %` frei) bzw. brennt als Karmin-/Orange-Magma mit aufsteigender Glut (`≤ 20 %` frei) im Tempo des aktuellen Verbrauchs und zeigt im Zentrum jeder Sektion das hochauflösende Vektor-Wasserzeichen-Logo des jeweiligen Providers dezent in seiner Markenfarbe.

## [0.20.0] - 2026-12-21

- Die wiederholte Prozentanzeige (`Noch 88 % frei` samt kleinem Balken) aus den einzelnen Session-Karten entfernt: Session-Zeilen bleiben damit ruhig und einheitlich (nur echte „Kontingent aufgebraucht“-Warnungen erscheinen an der Zeile; die freien Prozente stehen gesammelt im Kontingent-Streifen der Hostkarte und im Kontingent-Blatt).
- Sofortiges Laden (`0 ms`) von Hintergrund und Kontingent-Streifen: Den letzten Kontingent-Stand pro Host lokal gecacht (`UsageCache`), sodass Hintergrundanimation und Kontingente beim Öffnen und Zurückkehren sofort ohne Warten auf SSH-Handshake da sind; zusätzlich Start-Intensität ohne Einblend-Verzögerung gesetzt und die Abfragen von `claude`, `codex` und `agy` im Mac-Hilfsdienst per `asyncio.gather` parallelisiert.
- Den Kontingent-Hintergrund (`UsageBackdrop`) auf natives QHD+-Pixel-Rendering mit Hardware-Dithering (`Paint.DITHER_FLAG`) und farbgetreuen Zero-Alpha-Verläufen umgestellt (kein 8-Bit-Banding, kein milchig-grauer Schleier mehr), die wabernden Ellipsen-Pools auf Hochformat-OLED kalibriert, scharfe Bokeh-Glanzpunkte ergänzt, den Mittel-Split auf echte `Bloom | Fire`-Kontraste beschränkt (kein künstlicher Trennstrich mehr zwischen zwei grünen Bereichen) und die Energienaht als 96-stufige glatte Kurve mit echtem Gauß-Schein (`BlurMaskFilter`) gezeichnet.

## [0.19.1] - 2026-12-20

- Hintergrund-Benachrichtigungen („ist fertig“ / „wartet“) zeigen jetzt zuverlässig die eigentliche letzte Antwort bzw. Frage des Agenten statt TUI-Rahmen, Statusleisten oder nur des Tab-Titels: `PromptExcerpt` schneidet die Eingabebox samt benannter Session-Trennlinien, geschützter Leerzeichen nach dem Prompt (`❯\u00a0`), Update-Hinweisen, Laufzeit-Zeilen, vorheriger Tool-Aufrufe/Prompts sowie mehrzeiliger Custom-Statusleisten (Quota-Balken, Diff-Statistik) strukturell ab. Zudem halten `AppContainer` und `BackgroundSupervisor` die SSH-Bridge beim Übergang des letzten laufenden Agenten nach Ablauf der 30-Sekunden-Hintergrundfrist so lange offen, bis der Bildschirmauszug für die Benachrichtigung gelesen wurde.

## [0.19.0] - 2026-12-20

- Neuer KI-Optimierungs-Button (`✨`) direkt unter der Büroklammer links neben dem Prompt-Eingabefeld in der Spiegelansicht: Formuliert grobe oder per Sprache diktierte Entwürfe anhand des gesamten Session-Verlaufs, angehängter Dateien/Bilder und des Projekt-/Git-Kontexts (`git status`, letzte Commits, Dateien, `CLAUDE.md` / `AGENTS.md`) über ein angemeldetes KI-CLI auf dem Host (`claude`, `codex` oder `agy`, mit automatischem Fallback bei erschöpftem Kontingent) optimal aus – inklusive Abbrechen während des Laufs und „Rückgängig“-Aktion.

## [0.18.1] - 2026-12-20

- Den Kontingent-Hintergrund optisch 1:1 an das `MarketBackdrop` der stocks-App angeglichen: Freie Reserven (> 20 %) leuchten jetzt im typischen Smaragd-Mint und warmen Sonnengold mit Lichtstrahlen und Mint-/Gold-Bokeh-Funken, knappe Limits (≤ 20 %) brennen in Karminrot und Orange mit aufsteigender Glut. Statt drei unclippter Tool-Farben zeigt ein gemischter Zustand wie in stocks den klaren Zwei-Welten-Split (links freie Reserve, rechts engstes/brennendes Limit), sauber entlang der atmenden S-Welle geclippt, mit der kräftigen dreistufigen Energienaht und geteiltem Bildschirmrand-Schein.

## [0.18.0] - 2026-12-20

- Den animierten Kontingent-Hintergrund komplett neu im Stil der stocks-App aufgebaut – hinter der Hostliste und jetzt auch im Kontingent-Blatt. Jeder aktive Agent formt einen zäh wabernden, elliptisch atmenden Bereich, der entlang einer dreistufig leuchtenden Energiewelle weich in Nachbarbereiche überfließt (ohne harte Schnittkanten). Karten und Sitzungszeilen liegen als leicht transluzentes Frost-Glas mit feiner stimmungsgefärbter Kontur darüber. Über 20 % Reserve wogen die Farbmassen in der Farbe des Agenten mit goldenen Lichtstrahlen, funkelnden Partikeln und sanftem Randschein; ab 20 % oder darunter brodeln Magmazungen mit leuchtenden Glutspuren von unten, während der Bildschirmrand rot pulsiert. Abgelaufene Reset-Zeiten aktualisieren den Hintergrund alle 30 Sekunden von selbst; gecachte Radial-Brushes vermeiden jegliche Shader-Allokationen im Render-Loop.

## [0.17.0] - 2026-12-19

- Der Hintergrund der Hostliste sieht jetzt aus wie in der stocks-App: Jeder Agent bekommt eine eigene Zone, getrennt durch langsam atmende Grenzen. Viel frei leuchtet von oben in der Farbe des Agenten, mit aufsteigenden Funken; wenig frei (20 % oder weniger) brennt von unten mit Glut, und der Bildschirmrand glüht rot. Ein gerade stark genutzter Agent bewegt sich schneller. Bei Antigravity zählt die Modellgruppe, die noch geht: Ein leeres Gemini-Limit setzt es nicht in Brand, solange Claude- und GPT-Modelle frei sind.
- Codex zeigt bei aufgebrauchtem Limit nicht mehr „Inaktiv“. Codex schreibt inzwischen weitere, leere Limit-Einträge hinter seinen eigenen, und der Hilfsdienst las den letzten. Die Übersicht zeigt Codex' eigene letzte Meldung (etwa „You've hit your usage limit … try again at 6:32 PM“) mit einem Knopf zur Codex-Nutzungsseite. Braucht Hilfsdienst 0.11.2.

## [0.16.0] - 2026-12-19

- Die Hostliste hat einen lebendigen Hintergrund: je Agent eine langsame, zähe Farbmasse in seiner Farbe (Claude orange, Codex grün, Antigravity blau). Größe und Sättigung zeigen, wie viel vom knappsten Limit noch frei ist, das Tempo, wie schnell gerade verbraucht wird. Ein ausgeschöpftes Limit sinkt grau nach unten. Nahe Massen fließen ineinander, eine neue Messung lässt sie fließend wachsen oder schrumpfen. Mit „Animationen entfernen“ oder im Energiesparmodus steht das Bild still, und es läuft nur, solange die App vorne ist, mit 30 Bildern pro Sekunde.

## [0.15.5] - 2026-12-19

- Die Kontingentübersicht zeigt die verbleibende Zeit bis zum Reset direkt neben der Uhrzeit. Die Anzeige wird alle 30 Sekunden aktualisiert.

## [0.15.4] - 2026-12-19

- „Abo prüfen“ erscheint bei der betroffenen Claude-Session und in den Kontingenten. Aktualisiere dafür den Hilfsdienst auf 0.11.1. Tippe auf „Freie Kontingente“, um die Abrechnung zu öffnen.

## [0.15.3] - 2026-12-19

- Ein älterer Kontingent-Stand (Codex meldet nur, solange es benutzt wird) zeigt auf der Host-Karte weiter seine Balken statt nur „Nur letzter Stand“, darunter die Uhrzeit des Standes. Ein Fenster, dessen Reset seitdem vorbei ist, gilt als frei.

## [0.15.2] - 2026-12-19

- Wenn Claude Code das Abo nicht nutzen kann, zeigt das Live-Terminal einen Hinweis mit Link zur Abrechnung. Die Meldung allein belegt keine offene Zahlung.

## [0.15.1] - 2026-12-19

- Das alte Erdmännchen-Bild ist vollständig entfernt und wird nicht mehr mit der App ausgeliefert. Über Leitstand zeigt den Roboter-Agenten, App-Symbol und Sperrbildschirm zeigen das Terminal-Zeichen.

## [0.15.0] - 2026-12-19

- Der Spiegel bricht die Zeilen des Mac-Terminals jetzt selbst auf Handybreite um, in lesbarer Schrift und ohne seitliches Verschieben. Trennlinien werden auf Handybreite gekürzt, kurze Bildschirme stehen unten am Eingabefeld. Zwei Finger ändern die Schriftgröße, Ziehen nach unten öffnet den Verlauf. Das Mac-Fenster bleibt unverändert, die echte Terminalansicht gibt es weiter über Menü → Auto-Format.
- Der Verlauf nutzt dieselbe Festbreitenschrift wie das Terminal. Auf manchen Handys stand er vorher in einer Proportionalschrift.
- Das Kontingent einer Session steht in der Tab-Liste als kleiner Balken mit Text. Die Fläche mit Kante hinter dem Titel ist entfernt, ein leeres Kontingent sieht genauso aus und hat keinen roten Chip mehr.
- Die Tab-Farben sind dieselben sieben wie im Tab-Color-Menü von iTerm2, in derselben Reihenfolge. Eine am Mac gesetzte Farbe wird als die passende erkannt.
- „/model“ wird bei Claude Code mit Leerzeichen eingefügt, damit der Modellname nicht direkt am Befehl klebt.
- Wenn Anthropic die Abfrage der Claude-Limits ablehnt, wartet der Hilfsdienst so lange, wie Anthropic verlangt, statt alle fünf Minuten neu zu fragen und die Sperre zu verlängern. Bis dahin zeigt die App den letzten bekannten Stand und nennt die Uhrzeit der nächsten Abfrage. Der Stand überlebt einen Neustart, abgelaufene Fenster zählen als zurückgesetzt (Hilfsdienst 0.11.0).

## [0.14.11] - 2026-12-18

- Die statische Kontingentansicht aus 0.14.8 ist zurück. Die Freigabezeiten bleiben sichtbar.

## [0.14.10] - 2026-12-18

- Auf der Startseite bewegen sich jetzt große Farbflächen hinter den Karten. Unter Einstellungen → Kontingent-Animation zeigt eine Vorschau die Bewegung auch ohne aktuelle Messwerte.

## [0.14.9] - 2026-12-18

- Die Farbfläche zeigt den freien Anteil. Unter Einstellungen → Kontingent-Animation wählst du Aus, Dezent oder Lebendig. Bei unklaren Modellkontingenten bleibt die Session neutral.

## [0.14.8] - 2026-12-18

- Die Host-Übersicht zeigt für jede ausgeschöpfte Modellgruppe, wann sie wieder frei ist, sofern alle nötigen Reset-Zeiten bekannt sind.

## [0.14.7] - 2026-12-18

- Die Slash-Palette ist vorübergehend deaktiviert. Befehle lassen sich weiterhin direkt eingeben.

## [0.14.6] - 2026-12-18

- Kontingentkarten unterscheiden freien und verbrauchten Anteil klarer. Auto-Format passt ausschließlich die Handyansicht an.
- Empfehlungen nennen die Modellgruppe. Jedes Limit zeigt seine eigene Reset-Zeit. Hinweise erklären Claude-Abo-Probleme und den Modellwechsel bei Antigravity.

## [0.14.5] - 2026-12-18

- Quota-Resetmeldungen von Antigravity sind im Verlauf direkt auffindbar. Störende Sparkline-Fragmente in Session-Karten entfallen.

## [0.14.4] - 2026-12-18

- Reset-Zeiten nennen das zugehörige Limit. Bei nicht erreichbaren Messwerten erscheint der letzte erfolgreiche Abruf, sofern bekannt.

## [0.14.3] - 2026-12-18

- Die Farbfläche in jeder Session zeigt den freien Anteil. Die feine Linie zeigt den Verlauf des knappsten Limits, sofern Messwerte vorliegen.

## [0.14.2] - 2026-12-18

- Beim Entsperren erscheint jetzt das Terminalsymbol des App-Icons.
- Der Verlauf fasst leere Zeilen zusammen. „Zurück zu live“ hat einen eigenen Platz unter dem Text.
- Auto-Format und Zoom ändern nur die Ansicht auf dem Handy. Das Desktop-Terminal behält seine Größe.

## [0.14.1] - 2026-12-18

- Die Übersicht zeigt erschöpfte Modellgruppen vor verfügbaren Alternativen. Ausgegraute Sessions zeigen leere Kontingente an. Veraltete Messwerte sind separat gekennzeichnet.

## [0.14.0] - 2026-12-18

- Eingeklappte Codex-Fragen öffnen, mit Pfeiltasten auswählen und Befehle pro Agent anheften.
- Im Verlauf zu Fragen, Fehlern und Prompts springen. Der Hilfsdienst 0.10.0 erkennt eingeklappte Fragen für Benachrichtigungen.

## [0.13.1] - 2026-12-18

- Die Sessionliste und der Tab-Wechsler zeigen knappe und leere Kontingente sowie bekannte Reset-Zeiten. Alle Sessions bleiben bedienbar.

## [0.13.0] - 2026-12-18

- Die Balken zeigen jetzt den freien Anteil. Die Übersicht vergleicht das engste Limit jeder Modellgruppe und nennt die Gruppe mit der größten Reserve.
- Tippe auf eine Karte für Verlauf, Reset und Prognose. Die Anleitung erklärt die Farben. Alte und zwischengespeicherte Messungen lösen keine Empfehlung oder Prognose aus.

## [0.12.0] - 2026-12-18

- Tippe auf das aufgeklappte Ressourcendiagramm für Netzwerkdurchsatz, Swap, freien Speicher, CPU- und RAM-Spitzen sowie bis zu zehn Prozessgruppen.
- Bei HTTP 429 zeigt der Hilfsdienst den letzten bekannten Claude-Verbrauch mit Zeitstempel und verlängert die Abfragepause.
- Die Website lässt sich über das Systemmenü oder per Link teilen.

## [0.11.0] - 2026-12-17

### Neu

- Lebendig, solange du hinschaust, sparsam, wenn nicht. Ist die App vorne, kommen Tabs und ihr Status doppelt so schnell (alle 0,5 s), CPU/RAM/SSD alle 2 s (mit offenen Details jede Sekunde) und die Kontingente alle 30 s; Balken gleiten zu neuen Werten. Im Hintergrund prüft der Hilfsdienst Tabs nur alle 3 s, Kontingente werden alle 5 Minuten gelesen und Ressourcen gar nicht; beim Zurückkehren wird sofort alles aufgefrischt. Braucht Hilfsdienst 0.9.0 (ein Tippen auf „Aktualisieren“ auf der Host-Karte).
- Antippen einer Host-Karte klappt ihre Details (Kontingente und Ressourcen) ein und wieder aus; die Karte merkt sich das, und ein eingeklappter Host wird nicht gemessen. Die Shell öffnet der neue Terminal-Knopf im Kartenkopf (er ersetzt den Tacho, dessen Aufgabe jetzt das Antippen übernimmt).

### Geändert

- Das „läuft…“-Abzeichen: Das Wort steht still, und ein weicher Lichtschein gleitet darüber, statt Buchstabe für Buchstabe umgefärbt zu werden (dabei zuckte der Text).
- Einstellungen, Über: ein Coding-Agent statt des Erdmännchens.

## [0.10.1] - 2026-12-17

### Behoben

- Einstellungen, Über: Die Link-Chips kleben nicht mehr Zeile an Zeile aneinander, und „Open-Source-Lizenzen“ fluchtet mit dem Text darüber.

## [0.10.0] - 2026-12-17

### Neu

- Den Hilfsdienst aus der App aktualisieren. Im Bearbeiten-Blatt eines Hosts steht die Version des Hilfsdienstes („Hilfsdienst 0.8.0 · aktuell“); ist er älter als die App, zeigt die Host-Karte das an und bietet „Aktualisieren“. Der Hilfsdienst holt dann das Paket aus dem Release der App von GitHub, prüft es gegen die SHA-256-Summen des Releases, installiert es und startet neu; die App verbindet sich von selbst wieder. Angenommen werden nur Release-Versionen, und ist er schon aktuell, startet nichts neu.

Hilfsdienst 0.7.0 und älter kann sich noch nicht selbst aktualisieren: Die App zeigt dafür ein letztes Mal den Befehl. Im Ordner, in den du Leitstand geklont hast: `git pull && mac/install.sh`. Ab Hilfsdienst 0.8.0 kommen Updates aus der App.

## [0.9.2] - 2026-12-17

### Geändert

- Das Blatt mit den Kontingenten ist wie eine Android-Liste aufgebaut: Jedes Limit hat einen Namen („5-Stunden-Limit“, „Wochenlimit“), darunter das Modell, für das es gilt, und rechts, wie viel verbraucht ist. Zeiten und Prozente kommen in den Formaten des Handys und mit seiner 12/24-Stunden-Einstellung: „Neu ab So., 00:00 (noch 2 Tage, 2 Stunden)“ statt „2 d 2 h“, „Aktualisiert vor 3 Minuten“, und überall dasselbe „81 %“, im Ring, in den Zeilen, auf der Host-Karte und in der Warnung. Bei Codex steht „Zuletzt genutzt …“, weil seine Zahlen vom letzten Einsatz stammen.

## [0.9.1] - 2026-12-17

### Geändert

- Ressourcen: Balken und Anzeige für den Speicher heißen jetzt „SSD“ oder „HDD“, je nachdem, was der Rechner hat (einmal je Host gelesen: `diskutil` auf macOS, `lsblk` auf Linux), statt fest „SSD“ und „Speicher“. Kann er es nicht sagen, steht „Disk“ da.

## [0.9.0] - 2026-12-17

### Neu

- Kontingente von Claude Code, Codex und Antigravity. Die Host-Karte zeigt je Werkzeug sein Logo und zwei Balken, 5 Stunden und Woche, grün, ab 80 % bernstein, ab 95 % rot. Antippen (oder „Kontingente“ im ⋮-Menü der Spiegelansicht) öffnet das Blatt: jedes Limit, auch je Modell, wie voll es ist, wann es zurückgesetzt wird, eine Kurve der letzten 24 Stunden und eine Prognose („bei diesem Tempo aufgebraucht um etwa 16:40“, oder dass es bis zum Zurücksetzen reicht). Aktualisiert jede Minute, solange die App offen ist.
- Eine Benachrichtigung warnt, wenn ein Limit 80 % überschreitet und wenn es aufgebraucht ist, je Limit und Zeitraum einmal. Abschalten unter Einstellungen → Benachrichtigungen.

Die Zahlen kommen vom Rechner: Codex aus seinen Sitzungsprotokollen, Antigravity aus `agy usage`, Claude Code bei Anthropic mit Claude Codes eigener Anmeldung. Diese Anmeldung bleibt auf dem Rechner; aufs Handy kommen nur Prozentwerte. Dafür braucht es den Hilfsdienst 0.7.0 (er enthält auch die Tab-Farben aus 0.6.0). Im Ordner, in den du Leitstand geklont hast: `git pull && mac/install.sh`.

## [0.8.0] - 2026-12-17

### Neu

- Tab-Farben: Die Farben der Tabs aus iTerm2 erscheinen in der App als Rahmen der Zeile, in der Tabliste wie im Tab-Wechsel der Spiegelansicht. Eine Farbe setzt du per langem Drücken auf einen Tab („Farbe“) oder im ⋮-Menü der Spiegelansicht („Tab-Farbe“); sie gilt dann auch in iTerm2. Was du am Mac färbst, erscheint umgekehrt auf dem Handy. Neben neun Farben gibt es „Keine Farbe“. Bei tmux merkt sich das Fenster die Farbe und färbt seinen Eintrag in der Statuszeile.

### Geändert

- Spiegelansicht: Das Handy-Format heißt jetzt Auto-Format, steht ganz unten im ⋮-Menü und ist von Anfang an eingeschaltet, auch bei dir nach dem Update einmal. Schaltest du es aus, bleibt es aus.

Dafür braucht es den Hilfsdienst 0.6.0. Im Ordner, in den du Leitstand geklont hast: `git pull && mac/install.sh`.

## [0.7.1] - 2026-12-17

### Geändert

- Tabs: Das Zeichen, das Claude Code vor den Titel setzt („✳“, beim Arbeiten wechselnde Punkte), zeigt die App nicht mehr, weder in der Liste noch in der Spiegelansicht oder beim Umbenennen. Vor dem Namen steht nur noch das farbige Logo des Werkzeugs.

## [0.7.0] - 2026-12-17

### Neu

- Tabliste: Der Pfeile-Knopf neben „iTerm2“ schaltet den Sortiermodus ein. Mit den Pfeilen an jedem Tab verschiebst du ihn nach oben oder unten, und zwar in iTerm2 selbst (bei tmux die Fenster). Die Liste folgt umgekehrt immer der Reihenfolge am Mac: was du dort verschiebst, steht auch auf dem Handy so. Wartende Tabs stehen deshalb nicht mehr oben, der Zähler bleibt.
- Tabliste: Der Pfeil rechts klappt die Tabs eines Hosts ein und aus. Offen ist der Standard, beim nächsten Start gilt für jeden Host der zuletzt gewählte Zustand.
- Spiegelansicht: Oben rechts sitzt ein ⋮-Menü mit Änderungen, Handy-Format (abgehakt, solange es an ist) und „Tab umbenennen“.

### Geändert

- Umbenennen: Der neue Name steht in iTerm2 allein, ohne angehängtes „(claude)“. Das Eingabefeld startet entsprechend ohne den Werkzeugnamen.

Für Sortieren und das Umbenennen ohne Zusatz braucht es den Hilfsdienst 0.5.0. Im Ordner, in den du Leitstand geklont hast: `git pull && mac/install.sh`.

## [0.6.5] - 2026-12-17

### Geändert

- Spiegelansicht: Das Handy-Format schaltet jetzt ein Symbol ohne Text. Es zeigt ein Handy, solange das Handy-Format an ist, und einen Monitor für die Fenstergröße des Rechners; eingeschaltet ist der Knopf gefüllt. Der Titel des Tabs hat dadurch mehr Platz.

## [0.6.4] - 2026-12-17

### Neu

- Änderungen: Unter den Zählern steht dezent, ob der Branch gepusht ist („Gepusht nach origin/main“, „2 Commits nicht nach origin/main gepusht“ oder „Kein Remote-Branch“), dazu wie viele neue Commits dort liegen. Nicht gepushte Commits tragen in der Liste ein kleines Wolken-Symbol. Leitstand fragt dafür nicht beim Server nach, es zählt der Stand des letzten Push oder Fetch auf dem Rechner.

## [0.6.3] - 2026-12-17

### Sicherheit

- Änderungen: Das Markieren geänderter Wörter hat jetzt eine feste Obergrenze an Rechenarbeit je Datei und läuft im Hintergrund. Ein sehr großer oder absichtlich gebauter Diff konnte das Handy vorher minutenlang beschäftigen und die App einfrieren lassen; jetzt bleiben übrige Zeilen nur ohne Wortmarkierung.

## [0.6.2] - 2026-12-17

### Geändert

- Spiegelansicht: Die Pfeiltasten hoch und runter stehen jetzt ganz links in der Tastenleiste, direkt vor Enter. So liegen Auswahl und Bestätigen in einem Menü des Agenten nebeneinander.
- Änderungen: Der Diff zeigt alte und neue Zeilennummern, Syntaxfarben (Kotlin, Java, JavaScript/TypeScript, Python, Go, Rust, Swift, C/C++, Shell, SQL, CSS, YAML) und in bearbeiteten Zeilen die geänderten Wörter kräftiger hinterlegt. Umgebrochene Zeilen bleiben rechts der Zeilennummern, Tabs werden zu vier Leerzeichen, jeder Abschnitt nennt Zeile und Funktion. Farben für helles und dunkles Design.

## [0.6.1] - 2026-12-17

### Behoben

- Einstellungen → Kurzbefehle bei großer Schrift: „Beispiele hinzufügen“ stand gequetscht neben „Kurzbefehl hinzufügen“ und brach Buchstabe für Buchstabe um; die Knöpfe stehen jetzt untereinander, wenn der Platz nicht reicht. Namen von Kurzbefehlen dürfen zwei Zeilen haben, statt abgeschnitten zu werden.

## [0.6.0] - 2026-12-17

### Hinzugefügt

- Antworten aus der Benachrichtigung: Wartet ein Agent im Hintergrund, zeigt der Hinweis seine Frage und die Auswahl. „1 · Ja“, „Enter“ oder „Antworten“ (freier Text) beantworten sie, ohne die App zu öffnen; bei gesperrtem Handy erst nach dem Entsperren. Vor dem Tippen liest Leitstand den Tab neu und schickt nur, wenn er noch genau diese Frage zeigt. Beendet ein Agent seinen Lauf, stehen seine letzten Zeilen im Hinweis.
- Änderungen: Ein Knopf in der Spiegelansicht zeigt, was im Ordner des Tabs passiert ist: Zweig, nicht committete Änderungen und neue Dateien mit +/−-Zählern und farbigen Zeilen, die letzten Commits zum Aufklappen. Nur lesend; git läuft so, dass ein Repository über seine Einstellungen (Hooks, fsmonitor, externes Diff, textconv, Filter, Signaturprüfung) kein Programm starten kann.
- Kurzbefehle: eigene Prompts als Knöpfe vorn in der Tastenleiste der Spiegelansicht, je Kurzbefehl sofort senden oder ins Eingabefeld legen. Verwalten mit Reihenfolge und Beispielen unter Einstellungen → Kurzbefehle, langes Drücken in der Leiste bearbeitet.
- Widget für den Startbildschirm und eine Kachel für die Schnelleinstellungen: wie viele Agenten warten oder arbeiten, nur als Zahl. Antippen öffnet den einen wartenden Tab oder die App.
- App-Sperre (optional, Einstellungen → Sicherheit): Fingerabdruck, Gesicht oder Displaysperre, wenn die App länger als eine Minute im Hintergrund war. „Zuletzt verwendet“ zeigt dann keinen Inhalt.
- Linux-Server: Der Hilfsdienst 0.4.0 spiegelt auf Linux (und auf einem Mac ohne iTerm2) die Fenster deiner tmux-Sitzungen, ohne Hintergrunddienst. `mac/install.sh` erkennt Linux selbst. In der App heißt der Bereich dann „tmux“.

### Geändert

- Einstellungen in der Reihenfolge des Gebrauchs: Agenten, Kurzbefehle, Benachrichtigungen, Sicherheit, Updates, Über.
- Texte sagen „Rechner“ statt „Mac“, wo es um beide Arten von Hosts geht.

### Behoben

- Umlaute, die macOS zerlegt liefert (Buchstabe und Punkte als zwei Zeichen), kommen jetzt als ein Zeichen an: in Tab-Titeln, Ordnernamen, im Spiegel und in Benachrichtigungen. Vorher konnten die Punkte fehlen, etwa „Uber“ statt „Über“.

Den Hilfsdienst am Mac aktualisieren, im Ordner, in den du Leitstand geklont hast (laut Anleitung `~/leitstand`): `git pull && mac/install.sh`.

## [0.5.2] - 2026-12-16

### Geändert

- Agenten starten standardmäßig mit ihren Rückfragen: `claude`, `codex`, `agy`. Der neue Schalter „Ohne Rückfragen“ unter Einstellungen → Agenten-Befehle holt die bisherigen Befehle zurück (`claude --dangerously-skip-permissions` und Ähnliche). Selbst eingetragene Befehle bleiben, wie sie sind. Die Warnung vor dem ersten Start auf einem Host erscheint nur noch bei Befehlen, die die Rückfragen des Agenten abschalten. Wer die alten Vorgaben genutzt hat, schaltet den Schalter ein, um wie bisher weiterzuarbeiten.

### Sicherheit

- Mac-Hilfsdienst 0.3.0: Er bedient nur noch Verbindungen, die über SSH kommen. Bisher konnte jedes Programm, das auf dem Mac unter deinem Benutzer läuft, seinen Socket öffnen und mit der Freigabe des Hilfsdiensts jeden iTerm2-Tab lesen und darin tippen. Aktualisiere den Hilfsdienst auf dem Mac mit `mac/install.sh`.
- Agenten-Spiegel: Ein Prompt kann das Einfügen nicht mehr vorzeitig beenden. Steuerzeichen außer Zeilenumbruch und Tab werden vor dem Senden entfernt, sodass eingefügter Text mit versteckter Escape-Sequenz nicht zu getippten Tasten wird (und etwa zu einem Shell-Befehl im Agenten).
- Dateien: Gerätedateien, Pipes und Sockets werden nicht geöffnet, und jeder Download liest höchstens so viel, wie die Datei beim Öffnen groß war. Ein Markdown-Bild auf `/dev/zero` konnte den Speicher des Handys füllen.
- Uploads: Dateinamen verlieren Steuerzeichen, Backslashes und ein führendes `-`.

## [0.5.1] - 2026-12-16

### Geändert

- Dateien: Jeder Eintrag zeigt ein Symbol für das, was er ist, auf einer Kachel in eigener Farbe: Ordner, Code, Shell-Skripte, Daten und Konfiguration, Build- und Lock-Dateien, Markdown, Text, Dokumente, Tabellen, Folien, PDF, Bilder, Audio, Video, 3D-Modelle, Archive, Pakete, Datenbanken, Schlüssel und Geheimnisse (`.env`, `id_ed25519`, `.pem`). Bekannte Namen zählen mehr als die Endung (`package.json`, `Dockerfile`, `LICENSE`, `CHANGELOG`). Versteckte Einträge sind blasser, Symlinks tragen ein Kettensymbol, Ordner einen Pfeil.
- Dateien: Der Knopf „Hochladen“ verhält sich wie „Agent starten“: oben in der Liste mit Text, beim Scrollen nur noch das Symbol. Die letzte Zeile lässt sich unter dem Knopf hervorscrollen, und jeder Ordner behält seine Scrollposition, wenn man zurückgeht.

## [0.5.0] - 2026-12-16

### Hinzugefügt

- Anhänge: Die Büroklammer im Terminal und im Agenten-Spiegel öffnet ein Menü mit Bild, Datei und Sprachaufnahme. Dateien jeden Typs (bis 100 MB) und in der App aufgenommene Sprachaufnahmen (`.m4a`, bis 10 Minuten) gehen unverändert raus; der Agent bekommt den Pfad. Uploads landen jetzt in `~/.leitstand/uploads/` und behalten einen lesbaren Teil des Originalnamens; der alte Ordner `~/.leitstand/images/` wird weiter aufgeräumt. Nach dem Mikrofon fragt die App beim ersten Aufnehmen.
- Dateien: „Hochladen“ legt Dateien vom Handy über SFTP in den offenen Ordner, bis zum vollständigen Empfang unter einem versteckten Zwischennamen. Gibt es den Namen schon, fragt die App: beide behalten (`name (1).ext`, vorausgewählt), ersetzen oder überspringen.
- Dateien: Das Ordner-Symbol auf der Host-Karte öffnet die Dateien des Rechners über SFTP, auf einer eigenen SSH-Verbindung Ordner zuerst, versteckte Dateien auf Wunsch, Brotkrumen ab dem Home-Ordner. Markdown (Überschriften, Listen, Code, Tabellen, Zitate, Bilder vom Rechner), PDF, Bilder und Text öffnet die App selbst, mit Zoom per zwei Fingern; jede Datei lässt sich teilen, über den Speichern-Dialog von Android ablegen oder mit einer anderen App öffnen. Der Mac-Hilfsdienst braucht dafür kein Update.
- commonmark-java (BSD-2-Clause) rendert das Markdown; die Lizenz steht unter Einstellungen → Über.

### Behoben

- Ein Test des Bild-Aufräumens schlägt nicht mehr gelegentlich fehl, wenn das Aufräumen beim App-Start gleichzeitig läuft.

## [0.4.5] - 2026-12-15

### Geändert

- Das Badge einer laufenden Sitzung heißt jetzt „läuft…“ und sitzt mittig: Wörter ohne Unterlängen werden ein Stück tiefer gesetzt, damit sie im Badge zentriert wirken.
- Die Einrichtungsanleitung (README, README des Mac-Hilfsdienstes, Website) empfiehlt, den Hilfsdienst von einem KI-Agenten wie Claude Code oder Codex aus dem Repo installieren zu lassen, mit Beispiel-Prompt, und nennt die zwei Befehle für die Installation von Hand.
- Neue Screenshots auf der Website und im README.

## [0.4.4] - 2026-12-15

### Geändert

- Das „läuft“ einer laufenden Sitzung schimmert: Ein heller Streifen wandert vom ersten bis zum letzten Buchstaben über das Wort, so wie KI-Werkzeuge laufende Arbeit zeigen. Mit ausgeschalteten System-Animationen bleibt es ruhig.
- Die obere Leiste der Host-Liste zeigt nur noch das Einstellungs-Symbol. Schlüssel und „Host hinzufügen“ erreichst du über die Einstellungen.

## [0.4.3] - 2026-12-15

### Behoben

- Dem Codex-Zeichen fehlte auf Android die halbe Wolke: Sein Pfad schrieb SVG-Bögen in Kurzform, die Androids Pfad-Leser falsch liest. Alle Markenzeichen nutzen jetzt eindeutige Trennzeichen, ein Render-Test prüft die Codex-Wolke.

## [0.4.2] - 2026-12-15

### Geändert

- Das Codex-Zeichen in der Tab-Liste hat ein kräftigeres `>_`, damit es in Listengröße lesbar bleibt.

## [0.4.1] - 2026-12-15

### Behoben

- 0.4.0 stürzte bei jedem Start ab: Die Hintergrundüberwachung las ein Feld, bevor es gesetzt war. Die App startet wieder.

## [0.4.0] - 2026-12-15

### Hinzugefügt

- Agenten aus der App starten: Der schwebende Aktionsknopf „Agent starten“ auf der Hostliste öffnet ein Blatt
  mit den Projektordnern am Mac (je Host, Vorgabe `~`; frei in beliebige Unterordner und wieder
  aufwärts navigieren, neue Ordner direkt aus der App anlegen, Suche, die letzten 8
  oben, versteckte Ordner ausgelassen, höchstens 500). Danach Claude Code, Codex oder Antigravity,
  jeweils ohne Rückfragen in einem NEUEN iTerm2-Tab in diesem Ordner gestartet, oder „Nur Tab
  öffnen“. Die App öffnet dann die Spiegelansicht des neuen Tabs. Der erste Agenten-Start auf einem
  Host erklärt, was „ohne Rückfragen“ heißt. Die Befehle sind vollständige Befehle, keine
  Shell-Aliase, und unter Einstellungen → Agenten-Befehle änderbar (leer = Vorgabe, Zurücksetzen).
  Braucht den aktualisierten Mac-Hilfsdienst (Protokoll v1 mit `caps`, Anfragen `dirs`, `mkdir` und
  `launch`); ein älterer meldet stattdessen „Hilfsdienst aktualisieren“. Der Hilfsdienst listet und
  betritt nur Ordner im Home-Verzeichnis des Nutzers (auch über Symlinks nicht hinaus); der neue Tab
  startet im Ordner (sein Startverzeichnis), getippt wird nur der Befehl. Ordner mit Steuer- oder
  Formatzeichen oder einem Backslash fehlen und werden abgelehnt; Steuer- und Formatzeichen im
  Befehl werden abgelehnt. Ein Start übersteht das Drehen, das Blatt bleibt offen, solange er
  läuft, und ein Start ohne rechtzeitige Antwort meldet „Start unklar“. Kommt die Antwort binnen
  60 s doch noch, öffnet sich der Tab.
- Jeder iTerm2-Tab zeigt das originale Markenlogo seines Werkzeugs in dessen Farbe (Claude orange,
  Codex grün, Antigravity blau, Shell neutral); die Kopfleiste der Spiegelansicht zeigt es neben
  dem schnellen Tab-Umschalter, und die Statuserkennung behandelt NUL-Zellen von iTerm2, eigene
  Claude-Statuszeilen / Spinner über dem Eingabefeld sowie mehrzeilige Codex-Fußzeilen zuverlässig.
- iTerm2-Tabs vom Handy aus umbenennen und schließen: Langes Drücken auf einen Tab in der
  Hostliste oder im Tab-Umschalter der Spiegelansicht bietet „Umbenennen“ (ein Dialog mit dem Titel
  vorbelegt; leere Namen werden abgelehnt, Steuer- und Formatzeichen entfallen, höchstens 80
  Zeichen) und „Schließen“ (nach einer Rückfrage, die den Tab nennt, weil ein laufender Agent
  beendet wird). Beides wirkt in iTerm2 selbst: Der Hilfsdienst setzt den Namen der Session oder
  schließt sie, die Änderung kommt über die normale Tab-Liste zurück; wird der Tab geschlossen, der
  gerade gespiegelt wird, geht es zurück zur Hostliste. Beides gibt es auch als
  Bedienungshilfen-Aktion. Braucht den aktualisierten Mac-Hilfsdienst (caps `rename` und `close`);
  bei einem älteren fehlen die Einträge. Der Hilfsdienst fasst nur Sessions an, die in seiner
  aktuellen Tab-Liste stehen.
- Live-Ressourcen direkt auf jeder Host-Karte: kompakte Live-Balken für CPU, RAM und Speicher auf
  einen Blick, per Tipp aufklappbar zu Radial-Anzeigen, einem Live-Verlaufsdiagramm (30 Messpunkte
  für CPU und RAM), Systemlast, Laufzeit und Top-Prozessen über SSH für macOS und Linux; zudem hebt
  sich `Tab` in der Spiegelansicht hervor, sobald Shell oder Agent einen Prompt vorschlagen, und
  übernimmt ihn zum Ergänzen oder Abschicken direkt ins Eingabefeld.
- Bilder in Sessions senden. Spiegelansicht: Eine Büroklammer neben dem Prompt-Feld öffnet die
  Fotoauswahl; die Bilder stehen als Vorschau über dem Feld, jedes mit einem Entfernen-Knopf. Senden
  geht mit Text, mit Bildern oder mit beidem. Zuerst laden die Bilder hoch, dann geht jeder Pfad als
  eigenes Einfügen in den Tab, danach der Text, und Enter folgt 300 ms später als eigener Schritt.
  So hängen Claude Code und Codex die Bilder an, statt nachzufragen, ob sie eine Datei lesen dürfen.
  Kommt nur das Enter nicht an, sagt die App das, und du drückst im Tab selbst Enter. Der Versand
  läuft weiter, wenn das Handy gedreht wird; das Feld leert sich, sobald der Prompt raus ist.
  Scheitert ein Bild, das beim Tippen auf Senden noch vorbereitet wurde, geht nichts raus, und Text
  und übrige Bilder bleiben stehen.
- SSH-Terminal: ein Bild-Knopf in der Kopfleiste. Der Upload startet sofort, mit Fortschritt und
  Abbrechen; die Pfade landen ohne Enter an der Cursorposition, als Einfügen, wenn das laufende
  Programm Bracketed Paste eingeschaltet hat (Agenten tun das), sonst getippt. Immer nur ein Stapel
  gleichzeitig.
- Aus anderen Apps teilen: Leitstand steht im Teilen-Dialog für Bilder. Die Startseite zeigt ein
  Hinweisband zur Wahl einer Session; ist schon eine Session offen, bietet eine Snackbar „Hier
  anhängen“ an. Angenommen werden nur `content://`-URIs anderer Apps, nie Daten der App selbst.
- Bilder gehen über die bestehende SSH-Verbindung der Session (kein SFTP, nichts zu installieren)
  nach `~/.leitstand/images/` auf dem Rechner (700/600); Dateien namens `leitstand-*`, die älter als
  7 Tage sind, werden bei jedem Upload gelöscht. Höchstens 10 Bilder je Prompt; PNG bis 8 MB geht
  unverändert raus, alles andere wird JPEG (Qualität 85, lange Kante 2000 px); ein Ergebnis über
  10 MB wird abgelehnt, eine Quelle über 64 MB schon beim Kopieren. Eine Datei bekommt ihren
  endgültigen Namen erst, wenn die Byte-Zahl auf dem Rechner zum Gesendeten passt, ein abgebrochener
  oder gestörter Upload hinterlässt also nichts. Ein Upload bricht nach 30 s ohne Fortschritt oder
  120 s ohne Antwort ab, und Abbrechen wirkt sofort, auch bei einer toten Verbindung. Bilder brauchen
  keine eigene Berechtigung.

- Spiegelansicht: Verlauf. Wischt man mit einem Finger nach unten, während die Ansicht oben steht,
  lädt die App die letzten 1000 Zeilen des Tabs (der sichtbare Bildschirm eingeschlossen) und zeigt
  sie eingefroren, in Schrift und Farben des Terminals, beginnend bei der letzten Zeile; sie lassen
  sich frei scrollen, auch seitlich. „Zurück zu live“, weiter nach oben ziehen nach der letzten
  Zeile, die Zurück-Taste oder jede Eingabe (Tastenleiste, Tastatur, Prompt) führen zum Live-Bild
  zurück. Ein Punkt auf dem Knopf zeigt einen neueren Bildschirm an, „Agent wartet“ einen Agenten,
  der etwas fragt. Kommt binnen 5 s nichts an: „Verlauf nicht geladen“, die Ansicht bleibt live.
  Zeilen lassen sich per langem Druck zusammenhängend markieren und kopieren; keine Suche, nichts älter als die 1000 Zeilen.
- Einstellungen (Zahnrad in der Kopfleiste der Hostliste) mit Hosts, Updates, Benachrichtigungen, Agenten-Befehlen und Über. Neue Hosts werden über das Menü oben rechts oder unter Einstellungen → Hosts angelegt. Updates: „Automatisch
  nach Updates suchen“ (Standard an; einmal täglich mit Netz und beim Öffnen der App), der Stand
  („Aktuell“, „Version x ist verfügbar“, letzte Prüfung) und „Jetzt prüfen“. Ist eine neuere
  Version bekannt, bietet eine Karte auf der Hostliste (und in den Einstellungen) „Installieren“ an:
  Laden in den Cache mit Fortschritt, Prüfung von SHA-256 und Größe, dann der Android-Installer (der
  zusätzlich die Signatur gegen die installierte App prüft). Fehlt „Unbekannte Apps installieren“,
  führt die Karte in die Systemeinstellung und macht danach weiter; Fehler sagen, was passiert ist,
  und bieten die Download-Seite an. „Abbrechen“ während des Kopierens in den Installer verwirft die
  Sitzung vor ihrem Commit (es erscheint keine Bestätigung); ein spätes Ergebnis oder Verwerfen einer
  früheren Sitzung berührt nie die aktuelle. Angenommen werden nur stabile SemVer-Versionen von
  `leitstand-vX.Y.Z.apk` aus `leitstand.celox.io/files/` oder den GitHub-Releases dieses Repos;
  Anfragen tragen keine Kennung des Geräts. Ausgeschaltet fragt die App nie nach Updates.
  Benachrichtigungen: Hinweise im Hintergrund, wenn ein Agent auf Eingabe wartet oder fertig wird
  (einzeln schaltbar; Antippen öffnet die Spiegelansicht des Tabs), gestützt durch einen
  Vordergrunddienst, solange SSH-Shells oder überwachte iTerm2-Brücken aktiv sind.
  Über: Version, was die App ist, Autor, Verweise (Produktseite, Quelltext, Änderungen, Lizenz,
  celox.io), Open-Source-Lizenzen der Bibliotheken, Spenden-Knopf. Lizenz: MIT (`LICENSE`).
- Versionen folgen streng SemVer 2.0.0: versionName und jede Überschrift im Changelog müssen sich
  parsen lassen, und das Release-Workflow bricht ab, wenn der Tag nicht `v` + versionName ist.
- Neue Berechtigungen: `REQUEST_INSTALL_PACKAGES`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_SPECIAL_USE`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`; WorkManager bringt
  `RECEIVE_BOOT_COMPLETED` mit.
- Doku auf Englisch und Deutsch (README, Changelog), Anleitung für Beiträge, Sicherheitsrichtlinie
  mit dem Fingerabdruck der Releases, Verhaltenskodex.

### Geändert

- Das App-Icon ist das `>_`-Prompt-Zeichen (adaptiv, mit einfarbiger Fassung für Themen-Icons und
  24-dp-Statusleisten-Silhouette); „Über“, das README-Banner und die Produktseite zeigen das neu
  gestaltete Leitstand-Erdmännchen im dunklen Leitstand. Alles davon zeichnet `scripts/art.py`.

### Entfernt

- Spiegelansicht: die Tasten 1, 2 und 3 in der Tastenleiste. Menüs beantwortest du mit den Pfeilen
  und Enter.

## [0.2.1] - 2026-12-14

### Geändert

- Spiegelansicht, „Handy-Format“: Die Schrift hat eine eigene lesbare Größe (11, etwa 58 Spalten
  auf einem 1080 px breiten Handy; die System-Schriftgröße schrumpft das Raster nicht mehr auf etwa
  30 Spalten), und der Tab bekommt genau die Zellen, die passen, gemessen wie termlib misst: keine
  abgeschnittene rechte Spalte, keine halbe Zeile unten. Zoomen mit zwei Fingern ändert die Größe,
  stellt den Tab um, wenn die Finger loslassen, und wird gemerkt.
- Spiegelansicht in Mac-Größe: Alle Zeilen füllen die Höhe in lesbarer Größe, statt die ganze
  Breite auf den Bildschirm zu quetschen; die Ansicht verschiebt sich mit einem Finger und folgt dem
  Cursor (5 s Pause nach eigenem Verschieben). Auch der Zoom wird gemerkt.
- Der grüne Rahmen, den termlib um ein Terminal fester Größe zeichnete, ist weg.
- ANSI-Palette mit lesbaren Farben auf dem dunklen Hintergrund (jede Farbe außer Schwarz ≥ 4,5:1);
  blaue Links lagen bei 2,2:1. Gilt auch für das SSH-Terminal; 256-Farben- und Truecolor-Werte
  werden gezeichnet, wie sie kommen.
- Agent-Leiste: blendet mit einem Pfeil an einem Rand aus, hinter dem es weitere Tasten gibt, so
  liest sich eine angeschnittene Taste als „hier geht es weiter“.
- iTerm2-Tabliste: Das Status-Abzeichen hält Abstand zu langen Ordnerpfaden; der Knopf „Host
  hinzufügen“ schrumpft auf sein Symbol, sobald die Liste gescrollt ist, und die Liste endet weiter
  oberhalb davon.

## [0.2.0] - 2026-12-13

### Hinzugefügt

- iTerm2-Brücke: Der Mac-Hilfsdienst `leitstand-iterm` (`mac/`, installiert mit `mac/install.sh`)
  listet und spiegelt iTerm2-Tabs über einen SSH-Kanal ohne PTY und ohne offenen Port.
- Aktion „iTerm2-Tabs suchen“ auf der Host-Karte; Hosts, auf denen der Hilfsdienst geantwortet hat,
  merkt sich die App und öffnet ihre Brücke mit der Startseite von selbst. Die Gruppe „iTerm2“ zeigt
  je Tab Werkzeug, Titel, Ordner und Status (wartet / läuft / fertig), wartende Tabs zuerst, mit
  Zähler. Herunterziehen oder „Erneut versuchen“ verbindet sofort neu (höchstens alle 2 s);
  automatische Versuche, wenn die Startseite wiederkommt, warten zunehmend von 5 s bis zu einer
  Minute.
- Spiegelansicht: der Bildschirm des Tabs, gezeichnet von termlib, auf die Breite eingepasst,
  Zoomen und Verschieben mit zwei Fingern; Tastatur, Agent-Leiste (1, 2, 3, Enter, Esc, ⇧Tab,
  Strg+C, Pfeile) und ein Prompt-Feld (gesendet als Bracketed Paste mit Enter) tippen in den Tab.
- „Handy-Format“ stellt das Fenster des Tabs auf das Handy um (die eingeblendete Tastatur
  verkleinert es nicht, Größenwechsel entprellt); Ausschalten, Verlassen der Ansicht oder 30 s im
  Hintergrund geben dem Fenster seine Größe zurück, und nach einem Neuverbinden wird es wieder
  angewendet. Ein Handy, das nur verstummt (Flugmodus), deckt der Hilfsdienst ab: Die App meldet sich
  alle 15 s, der Hilfsdienst stellt nach 45 s ohne Anfrage wieder her, also binnen etwa einer Minute.
- Eingaben, die nicht ankommen, melden eine Snackbar; ein Prompt bleibt im Feld stehen.
- Klare Meldungen statt endlosem Laden: Hilfsdienst nicht installiert (mit dem Installationsbefehl),
  iTerm2 läuft nicht, Mac nicht erreichbar, Tab am Mac geschlossen. „iTerm2 läuft nicht“ nennt den
  Hilfsdienst und `mac/install.sh` und zeigt den Grund des Mac; kommt binnen 20 s keine Tab-Liste,
  gibt die App mit dieser Meldung auf.
- Der Mac-Hilfsdienst läuft als LaunchAgent (`io.celox.leitstand-iterm`) in der grafischen Sitzung
  des Nutzers, wo die AppleScript-Anmeldung bei iTerm2 funktioniert; `leitstand-iterm serve` über
  SSH reicht nur an seinen Unix-Socket weiter (`~/.local/share/leitstand/iterm.sock`, 0600). Jede
  Verbindung stellt beim Ende die Größe ihrer umgestellten Fenster wieder her, auch wenn die
  SSH-Seite getötet wird. `serve --direct` behält den alten Betrieb im eigenen Prozess.
  `mac/install.sh` installiert den Dienst und lädt ihn neu; `--uninstall` entfernt ihn.
- Der Hilfsdienst blockiert nie an einer vollen SSH-Leitung (Handy nicht im Netz, Tab voller
  Ausgabe): Die Ausgabe ist nicht blockierend, Bildschirme pausieren ab 1 MB Rückstand, und die
  Wiederherstellung im Leerlauf findet trotzdem statt. Danach wendet die App das Handy-Format wieder
  an, sobald sie zurück ist.

### Hinweise

- Noch nicht auf einem Gerät oder gegen einen echten Mac über SSH geprüft; die Schritte stehen in
  `docs/e2e-checkliste.md`. Der Weg über den Dienst wurde am Mac aus einem Prozess außerhalb von
  iTerm2 (launchd) geprüft, noch nicht aus einer echten SSH-Anmeldung.
- Der Hilfsdienst beantwortet `history` (Verlauf), die App zeigt ihn aber noch nicht.

## [0.1.0] - 2026-12-06

### Hinzugefügt

- Projektgerüst: Android-App `io.celox.leitstand` (Kotlin, Compose, Material 3 Expressive),
  Texte auf Englisch und Deutsch.
- Sicherungen enthalten nie die Datenbank oder den Schlüsseltresor.
- Der vollständige Bouncy-Castle-Provider wird beim App-Start installiert (die SSH-Bibliothek
  braucht ihn).
- CI: Unit-Tests und Lint bei jedem Push auf `main`; signierte Release-APK bei einem `v*`-Tag.
- Hostliste, Host-Editor, Schlüsselverwaltung (erzeugen, importieren, öffentlichen Schlüssel kopieren
  und teilen) und ein Terminal-Bildschirm (termlib). Offene Shells laufen weiter, wenn das Handy
  gedreht wird oder du zur Hostliste zurückgehst; ein geänderter Host-Schlüssel wird mit beiden
  Fingerabdrücken abgelehnt.
- Hosts und Schlüssel: Private Schlüssel liegen in der App-Datenbank, versiegelt mit AES-256-GCM
  unter einem nicht exportierbaren Schlüssel im Android Keystore (AndroidKeyVault); der
  unverschlüsselte Schlüssel berührt nie den Speicher.
- „Trennen“ schließt SSH-Kanal und Verbindung abseits des Haupt-Threads, die Shell auf dem Rechner
  endet also wirklich; das Löschen eines Hosts schließt auch seine Sitzungen.
- Trust on first use: Der Fingerabdruck des Host-Schlüssels wird einmal gezeigt und gespeichert; ein
  geänderter Schlüssel, auch ein anderer Schlüsseltyp, wird mit beiden Fingerabdrücken abgelehnt.
- SSH-Shell über sshj mit der Terminal-Ansicht von termlib.

### Hinweise

- Die Prüfung auf einem Gerät steht aus: Noch nichts lief auf einem Emulator oder Handy. Die
  Checkliste steht in `docs/e2e-checkliste.md`.
