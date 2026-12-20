# Wo habe ich noch Kontingent frei?

Die Kontingentübersicht zeigt die verbleibende Zeit bis zum Reset direkt neben der Uhrzeit. Die Anzeige wird alle 30 Sekunden aktualisiert.

„Abo prüfen“ erscheint bei der betroffenen Claude-Session und in den Kontingenten. Aktualisiere dafür den Hilfsdienst auf 0.11.1. Tippe auf „Freie Kontingente“, um die Abrechnung zu öffnen.

Wenn Claude Code das Abo nicht nutzen kann, zeigt das Live-Terminal einen Hinweis mit Link zur Abrechnung. Die Meldung allein belegt keine offene Zahlung.

Bei 0 % zeigt die Host-Karte direkt unter der Modellgruppe, wann sie wieder frei ist. Wenn mehrere Limits ausgeschöpft sind, zählt der letzte Reset. Fehlt eine Zeitangabe, bleibt die Uhrzeit offen.

Tippe auf der Host-Karte auf **Freie Kontingente**. Oben siehst du die Modellgruppe mit der größten relativen Reserve. Tippe auf die Karte eines Anbieters für einzelne Limits, Reset-Zeiten und Verlauf. **So liest du die Kontingente** öffnet die Kurzanleitung.

## Sessionliste und Tab-Wechsler

Graue Symbole mit „Leer“ markieren ausgeschöpfte Kontingente. Die Session bleibt bedienbar. „Einzelne Modelle leer“ bedeutet, dass andere Modellgruppen noch frei sind. Ab 20 % Rest siehst du einen gelben Hinweis, ab 5 % einen roten. Bei mehreren Modellgruppen erscheint ein exakter Wert nur bei gleicher Reserve. Die Uhrzeit bei „Leer“ berücksichtigt alle betroffenen Gruppen. „Nur letzter Stand“ ist keine Sperre.

<img src="screenshots/de-usage.webp" width="350" alt="Beispiel mit einer freien und einer ausgeschöpften Antigravity-Gruppe">

## Der Hintergrund

Hinter der Hostliste und in der Kontingentübersicht bekommt jeder aktive Agent einen eigenen, zäh
wabernden Bereich im Stil der stocks-App – weich ineinanderfließend entlang einer organisch
atmenden, dreistufig leuchtenden Energiewelle ohne harte Schnittkanten. Karten und Zeilen liegen als
leicht transluzentes Glas mit feiner stimmungsgefärbter Kontur darüber. Ist vom knappsten Limit mehr
als 20 % frei, wogen die Farbmassen in der Farbe des Agenten (Claude orange, Codex grün,
Antigravity blau) mit goldenen Lichtstrahlen, aufsteigenden Funken und dezent pulsierendem
Bildschirmrand – umso größer und leuchtender, je mehr Reserve bleibt. Bei 20 % oder weniger brodelt
der Bereich von unten mit Magmazungen und funkensprühender Glut, während der Bildschirmrand rot
pulsiert; ein ausgeschöpftes Limit brennt am stärksten. Je schneller das Limit sich gerade füllt
(nach den Messungen der letzten Stunde), desto schneller strömt die Masse. Hat ein Agent mehrere
Modellgruppen, zählt die, mit der man noch arbeiten kann. Bei mehreren Macs zählt je Agent die
neueste Messung; abgelaufene Reset-Zeiten schalten den Hintergrund alle 30 Sekunden automatisch frei.
„Animationen entfernen“ (Bedienungshilfen) oder der Energiesparmodus halten das Bild still.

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
- Die Prognose ist eine Schätzung. Sie braucht einen bekannten Reset, steigenden Verbrauch und mindestens zehn Minuten Verlauf für das Fünf-Stunden-Limit bzw. eine Stunde für längere Zeiträume. Die gestrichelte Vergleichslinie markiert 20 % Rest.

Der Hilfsdienst auf dem Rechner fragt Claude bei Anthropic ab, liest Codex aus dem letzten Sitzungsprotokoll und nutzt für Antigravity `agy usage`. Die Anmeldung bleibt auf dem Rechner. Benachrichtigungen bei 80 % Verbrauch und bei ausgeschöpftem Limit kannst du in den Einstellungen aktivieren.
