# Wo habe ich noch Kontingent frei?

Die Kontingentübersicht zeigt die verbleibende Zeit bis zum Reset direkt neben der Uhrzeit. Die Anzeige wird alle 30 Sekunden aktualisiert.

„Abo prüfen“ erscheint bei der betroffenen Claude-Session und in den Kontingenten. Aktualisiere dafür den Hilfsdienst auf 0.11.1. Tippe auf „Freie Kontingente“, um die Abrechnung zu öffnen.

Wenn Claude Code das Abo nicht nutzen kann, zeigt das Live-Terminal einen Hinweis mit Link zur Abrechnung. Die Meldung allein belegt keine offene Zahlung.

Bei 0 % zeigt die Host-Karte direkt unter der Modellgruppe, wann sie wieder frei ist. Wenn mehrere Limits ausgeschöpft sind, zählt der letzte Reset. Fehlt eine Zeitangabe, bleibt die Uhrzeit offen.

Tippe auf der Host-Karte auf **Freie Kontingente**. Oben siehst du die Modellgruppe mit der größten relativen Reserve. Tippe auf die Karte eines Anbieters für einzelne Limits, Reset-Zeiten und Verlauf. **So liest du die Kontingente** öffnet die Kurzanleitung.

Das Handy merkt sich den letzten Stand je Host. Streifen und Hintergrund erscheinen deshalb sofort beim Start, noch bevor der Hilfsdienst antwortet. Ein gemerkter Stand behält seine ursprüngliche Uhrzeit; ein alter Wert bleibt also als alt gekennzeichnet, bis eine neue Messung ihn ersetzt.

## Sessionliste und Tab-Wechsler

Eine Zeile nennt nur, was ihre Session aufhält, immer in derselben Form: ein farbiger Punkt und eine Zeile. Rot **Aufgebraucht · wieder ab 04:58** (oder **· Stand veraltet** bei altem Stand), gelb **Gemini Models aufgebraucht · Rest frei**, wenn nur einzelne Modelle leer sind. Die Session bleibt in jedem Fall bedienbar. Solange ein Limit noch Reserve hat, zeigt die Zeile keinen Prozentwert: Die Zahlen stehen im Streifen der Host-Karte und in der Kontingentübersicht. Die Uhrzeit bei „Aufgebraucht“ berücksichtigt alle betroffenen Gruppen. „Nur letzter Stand“ ist keine Sperre.

<img src="screenshots/de-usage.webp" width="350" alt="Beispiel mit einer freien und einer ausgeschöpften Antigravity-Gruppe">

## Der Hintergrund

Hinter der Hostliste und in der Kontingentübersicht atmet die Oberfläche 1:1 wie das
`MarketBackdrop` der stocks-App, während Karten als dunkles Frost-Glas mit stimmungsgefärbter
1-dp-Kontur darüberliegen. Haben alle aktiven Agenten mehr als 20 % frei, leuchtet der Hintergrund
von oben in Smaragd-Mint und warmem Gold mit Lichtstrahlen, aufsteigenden Mint-/Gold-Funken und
sanftem Randschein – kräftiger, je höher die Reserve ist. Liegen alle bei 20 % oder darunter,
brennt er von unten in Karminrot und Orange mit Magmazungen, Glutspuren und rot pulsierendem
Bildschirmrand. Hat mindestens ein Agent noch Komfortreserve, während ein anderer knapp oder leer
ist (oder liegen zwei gesunde Reserven weit auseinander), teilt eine organisch atmende, dreistufig
leuchtende S-Welle in der Mitte beide Welten: links die beste freie Reserve, rechts das engste bzw.
brennende Limit. Je schneller ein Limit sich in der letzten Stunde gefüllt hat, desto schneller
strömt seine Seite. Hat ein Agent mehrere Modellgruppen, zählt die, mit der man noch arbeiten kann;
abgelaufene Reset-Zeiten schalten den Hintergrund alle 30 Sekunden automatisch frei. „Animationen
entfernen“ (Bedienungshilfen) oder der Energiesparmodus halten das Bild still.

## Die kürzere Reserve zählt

| Beispiel | 5 Stunden frei | Woche frei | Für den Vergleich |
|---|---:|---:|---:|
| Antigravity · Claude und GPT | 95 % | 80 % | **80 %** |
| Claude Code | 58 % | 29 % | **29 %** |
| Codex | 82 % | 14 % | **14 %** |
| Antigravity · Gemini | – | 0 % | **Leer** |

Die Balken zeigen den **freien** Anteil. Bei Codex sind kurzfristig noch 82 % frei, doch die Woche begrenzt den Spielraum auf 14 % ihres Budgets. Die Prozente beziehen sich auf unterschiedliche Budgets. Aus ihnen lässt sich keine Anzahl von Nachrichten ableiten.

- **Grün** bedeutet mehr als 20 % frei, **Gelb** höchstens 20 % und **Rot** höchstens 5 %. Ein Strich steht für eine fehlende Angabe.
- Jedes Modell muss auch in die gemeinsamen Limits passen. Die Host-Karte zeigt pro Werkzeug die Gruppe mit der größten Reserve. Die Übersicht trennt die Gruppen. Inaktive Limits und bezahlte Extras erscheinen nur in den Details.
- Sind mehrere Limits leer, zählt der letzte bekannte Reset der betroffenen Limits. Fehlt eine der Zeiten, bleibt der Zeitpunkt offen.
- **Nur letzter Stand** kennzeichnet ältere oder zwischengespeicherte Messungen. Nach 15 Minuten, bei unbekanntem Alter oder bei einer Abfragebegrenzung zählen die Werte nicht für den Vergleich. Nach einem Reset wartet die App auf eine neue Messung.
- Die Empfehlung vergleicht pro Modellgruppe alle aktiven Limits einschließlich gemeinsamer Grenzen. Reicht ein Limit voraussichtlich nur für die Hälfte der Zeit bis zum Reset, zählt die Hälfte seines freien Anteils. Der kleinste so gewichtete Anteil entscheidet. Ohne Trend zählt der aktuelle freie Anteil. Bei Gleichstand zählt zuerst eine gedeckte Woche, dann der frühere Reset des engsten Limits. Veraltete Werte und Abo-Warnungen bleiben außen vor.
- Für die Woche zählen bis zu 24 Stunden seit dem letzten Reset. Erforderlich sind drei Messzeitpunkte über mindestens eine Stunde oder zwei über mindestens sechs Stunden. Ohne erkennbaren Anstieg bleibt die Prognose offen.
- Die Prognose ist eine Schätzung. Sie braucht einen bekannten Reset, steigenden Verbrauch und mindestens zehn Minuten Verlauf für das Fünf-Stunden-Limit bzw. eine Stunde für längere Zeiträume. Die gestrichelte Vergleichslinie markiert 20 % Rest.

Der Hilfsdienst auf dem Rechner fragt Claude bei Anthropic ab, liest Codex aus dem letzten Sitzungsprotokoll und nutzt für Antigravity `agy usage`. Die Anmeldung bleibt auf dem Rechner. Benachrichtigungen bei 80 % Verbrauch und bei ausgeschöpftem Limit kannst du in den Einstellungen aktivieren.
