# Dateien und Sprachaufnahmen hochladen — Design (kurz)

Stand 2026-12-16, freigegeben im Gespräch („Go“).

## Absicht

Vom Handy nicht nur Bilder, sondern beliebige Dateien und Sprachaufnahmen an den Rechner geben:
im Terminal und im Spiegel eines Agenten-Tabs als Anhang (der Agent bekommt den Pfad), und im
Dateibrowser direkt in den offenen Ordner.

## Ziele

- Terminal und Spiegel: das Anhängen-Symbol öffnet ein Menü **Bild · Datei · Sprachaufnahme**.
  - Bild: unverändert (Aufbereitung, JPEG/PNG).
  - Datei: Android-Dateiauswahl, beliebiger Typ, Datei bleibt byteweise gleich, bis 100 MB.
  - Sprachaufnahme: in der App aufnehmen (AAC in `.m4a`), Antippen startet, Antippen beendet,
    Abbrechen verwirft. Höchstens 10 Minuten. Braucht die Mikrofon-Berechtigung, erst beim ersten
    Aufnehmen gefragt.
  - Alle Anhänge gehen in denselben Sammelordner auf dem Rechner, `~/.leitstand/uploads/`
    (Ordner 700, Dateien 600, nach 7 Tagen gelöscht). Der Dateiname behält einen lesbaren Teil des
    Originalnamens (`leitstand-20261216-101500-ab12-bericht.pdf`), damit der Agent weiß, was er vor
    sich hat. Der alte Ordner `~/.leitstand/images/` wird beim Hochladen mit aufgeräumt.
  - Höchstens 10 Anhänge je Prompt (bisher: 10 Bilder).
- Dateibrowser: Knopf **Hochladen** unten rechts → Mehrfachauswahl → Upload in den offenen Ordner,
  mit Fortschritt und Abbrechen.
  - Namenskonflikt: ein Dialog für alle Konflikte einer Auswahl: Ersetzen, Beide behalten
    (`name (1).ext`), Überspringen. Vorausgewählt: Beide behalten.
  - Übertragung unter einem versteckten Zwischennamen, erst danach umbenennen; Abbruch oder Fehler
    räumt den Zwischennamen weg.
  - Danach wird der Ordner neu geladen, Meldung „N Dateien hochgeladen“.

## Nicht-Ziele

- Eigene Spracherkennung / Umwandlung in Text (dafür das Mikrofon der Tastatur; Whisper am Mac
  bräuchte eine Installation dort).
- Löschen, Umbenennen, Ordner anlegen im Dateibrowser.
- Teilen beliebiger Dateien aus anderen Apps in Leitstand (bleibt bei Bildern).

## Anti-Ziele

- Eine Datei, die nur halb ankommt, darf nirgends unter ihrem Namen liegen.
- Hochladen darf nie stillschweigend überschreiben.
- Ein Name vom Handy darf nie ungeprüft in ein Shell-Skript gelangen (der lesbare Namensteil ist
  auf `[a-z0-9_-]` beschränkt).

## Ansätze

1. **Gewählt:** Anhänge über den bestehenden Bildweg (Exec-Kanal mit `sh`-Skript, Prüfung der
   Bytezahl vor dem Umbenennen) erweitern; Hochladen im Dateibrowser über SFTP auf der bereits
   offenen SFTP-Verbindung.
2. Verworfen: nur im Dateibrowser hochladen — mitten in der Agentenarbeit müsste man das Terminal
   verlassen.
3. Verworfen: Spracherkennung auf dem Mac (Whisper) — Installation nötig, langsamer als die Tastatur.

## Dem Bauenden überlassen

Aufteilung der Klassen, Texte der Meldungen, Symbol der Dateianhänge in der Vorschauzeile.
