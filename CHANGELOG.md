# Änderungen

## 0.43.0
**Großes Update**

- Höhlenkarte stufenlos: Der Regler wählt jede Höhe von Y -60 bis 99 und zeigt an jeder Stelle den höchsten Höhlenboden darunter, im Spiel und auf der Webseite.
- Auf der großen Karte sitzt der Regler unter der Ebenenauswahl; die Minimap folgt unter der Erde deiner Höhe.
- Höhlen übereinander bleiben erhalten, auch Höhlen in Bergen bis Y 99.

## 0.42.0
**Großes Update**

- Gemeinsame Höhlenkarte in drei Höhen (Y 40, 0, -40): Wer unter der Erde ist, zeichnet die Höhlen um sich mit auf.
- Sehen können sie nur angemeldete Mitglieder, auf der großen Karte, auf der Minimap und mit dem Höhenregler auf der Webseite.
- Abschalten: „Höhlen teilen“ bei „Teilen“, „Höhlenkarte“ bei den Minimap-Einstellungen.

## 0.41.0
**Großes Update**

- Beim ersten Betreten eines Servers fragt die Mod, ob sie Xaeros Karte übernehmen soll, falls es eine gibt.
- Die Minimap kann sich mit der Blickrichtung drehen; mit gehaltener Taste H wird sie groß.
- Eigene Wegpunkte (Taste J, Rechtsklick auf die Karte, /map point) und Todespunkte, auch ohne Kartenserver.
- Auf Wunsch Chunk-Gitter, Schleim-Chunks (auf Servern mit /map seed) sowie Biom, Lichtstufe und Uhrzeit unter der Minimap.

## 0.40.0
**Großes Update**

- Neuer Name: Die Mod heißt jetzt Milo’s Map. Karte, Einstellungen, Verbindung und eigene Tasten ziehen beim ersten Start mit um; die alte Datei „High Resolution Map Picture“ darf nicht daneben liegen.
- Sets vom Kartenserver heißen in Xaero „[Online] …“. Im Reiter Wegpunkte zeigt ein Haken, was in Xaero ist, und ein Kreispfeil, was live mitläuft.
- /playtime wird richtig gelesen: Gesamtzeit und alle Server einzeln, auch auf der Stats-Seite. Die bisher falschen Werte sind weg; einmal /playtime eingeben.
- Fehler melden geht jetzt auch ohne Kartenverbindung.
- Kreaturen auf Karte und Minimap: Monster, Tiere, Dorfbewohner und auf Wunsch Gegenstände, mit ihrem Gesicht, kleiner als Spielerköpfe. Alles einstellbar unter /map creatures.
- Server können Funktionen verbieten (Karte, Minimap, Kreaturen, Höhlenansicht, Wegpunkte, Spieler). Xaeros Verbote gelten auch hier.

## 0.39.1
**Fehlerbehebung**

- Todespunkte zeigen auf der Minimap und in der Welt wieder das richtige Zeichen; Wegpunktnamen ragen nicht mehr hinter der Minimap hervor.
- Aufgaben, Zonen, Suche und Verlauf stimmen jetzt auch in Event-Welten.
- Angefangene Zeichnungen bleiben nicht mehr hängen; die Suche verdeckt die Ebenenwahl nicht mehr.
- Updates aus dem Spiel bleiben nicht mehr hängen und stellen bei Problemen die alte Version zuverlässiger wieder her.
- „Mit Xaero synchronisieren“ übersteht kurze Verbindungsabbrüche; beim Teilen gehen keine wartenden Änderungen mehr verloren.
- Biome: keine falschen Bilder nach einem Weltwechsel, Sperrzonen werden beachtet.
- Clan-Stats: Ernten mit Neupflanzen und benutzte Gegenstände zählen richtig, keine falschen Überholt-Meldungen.

## 0.39.0
**Großes Update**

- Neuer Kartenschirm: Ebenenwahl oben links, Suche unten links, Knöpfe rechts am Rand.
- Die Suche findet Spieler, Orte, Wegpunkte und Biome, zeigt „zuletzt online“ und springt zur Base. Taste J öffnet sie.
- Neue Minimap: frei verschiebbar, eckig bis rund, mit Rahmen, Zoom und Randmarken.
- Wegpunkte und Tode siehst du auf Wunsch auch in der Welt.
- Biome auf der Karte: Grenzen und Namen, einzeln einschaltbar.
- Clan-Stats mit /mapstats: Ranglisten, Profile, Events und Meldungen, wenn dich jemand überholt. Hochgeladen wird erst, wenn du zustimmst.
- Die Post sieht aus wie ein E-Mail-Programm.
- Bilder renderst du per Rechtsklick auf einen markierten Bereich.
- Die Karte lädt auch weit herausgezoomt sofort; „Mit Xaero synchronisieren“ lädt fehlende Gebiete hoch.
- Neue Versionen meldet die Karte im Spiel; ein Klick lädt sie, beim nächsten Start sind sie aktiv.
- Behoben: Beim Verschieben zittert nichts mehr, eine Auswahl wirst du leicht wieder los.

## 0.38.4
**Fehlerbehebung**

- Die Karte hat weit draußen dieselben Farben wie nah: Wasser ist nicht mehr zu blau, Blumen sprenkeln keine Wiesen mehr, Laub und Glas passen.
- Beim ersten Öffnen zeichnet die Karte ihre Übersicht dafür einmal neu.

## 0.38.3
**Fehlerbehebung**

- Teilen geht von Anfang an etwa fünfmal so schnell: Das Tempo steht jetzt auf „Schnell“. Wer es ruhiger mag, stellt es unter Teilen zurück.

## 0.38.2
**Fehlerbehebung**

- Die Karte zeichnet nur noch neu, wo sich wirklich etwas geändert hat, und braucht weniger Speicher.
- Neue Blöcke unter der Netherdecke und in der Höhenansicht erscheinen gleich statt erst nach Minuten.
- Kein Hänger mehr beim Betreten und Wechseln der Welt.
- Teilen: Was in deiner Nähe ist, geht zuerst hinaus. Eine abgerissene Verbindung wird schneller bemerkt.
- Sicherer beim Speichern: Kartenteile gehen beim Beenden oder bei kurzzeitig gesperrten Dateien nicht mehr verloren.

## 0.38.1
**Fehlerbehebung**

- Wartende Änderungen gehen beim Wechsel in eine andere Welt nicht mehr verloren.
- Ein Absturz beim Speichern kann die Zeile des Kartenservers nicht mehr löschen.
- Behoben: Die Verwaltung speichert kein falsches Gebiet mehr und überträgt keine Discord-ID auf den nächsten Spieler.
- Behoben: Schnelle Zeichenstriche, der eigene Verlauf und Aufgaben-Formulare verlieren nichts mehr.
- Stabiler bei beschädigten Dateien, hängenden Kartenkacheln, sehr großen Aufgabenbildern und beim Weltwechsel.
- Die Galerie hängt nicht mehr, wenn sich ein Bildausschnitt nicht lesen lässt.

## 0.38.0
**Großes Update**

- Klick auf einen Kopf: Die Karte folgt dieser Person, bis du sie wieder ziehst.
- Köpfe und Marker sind kleiner; Namen erscheinen, wenn du mit der Maus darauf zeigst.
- Stirbst du, während du 10 Sekunden nichts bewegt hast, ruft die Mod nach 20 Sekunden die Mitglieder um Hilfe. Bewegen bricht ab.
- Rechtsklick auf die Karte: Koordinaten an ein Mitglied schicken.
- Im Nether wechselt die Karte je nach deiner Höhe zwischen Netherdecke und darunter. Deine aktuelle Ebene ist mit „(Aktuell)“ markiert.
- Die Karte öffnet sich immer bei dir.
- Neu in den Einstellungen: Sprache der Mod und „Zuletzt gesehen“ (von Haus aus aus).
- Zoomen mit zwei Fingern auf dem Touchpad.
- Behoben: Kacheln verschieben sich beim Bewegen nicht mehr, kein Raster mehr auf großen gleichen Flächen, kein doppelter Gebietsrahmen, Nether lädt nach dem Wechsel richtig, Wegpunkte speichern (Fehler stehen jetzt im Fenster).

## 0.37.0
**Großes Update**

- Zeichnungen sehen die anderen schon, während du noch ziehst.
- Aufgaben: Bilder direkt im Spiel ansehen.
- Aufgaben: Titel, Beschreibung und Material im Spiel bearbeiten.
- Die angepinnte Aufgabenliste schiebst du mit der Maus an ihren Platz.

## 0.36.0
**Großes Update**

- Die Karte bleibt beim Herauszoomen scharf. Grob wird sie erst, wenn sehr viel Land ins Bild passt.
- Suche: Kopf neben dem Namen, Clan-Tag in seiner Farbe, und auch Spieler außerhalb der Karte, sobald der Kartenserver das anbietet.
- „Teilen“ ist aufgeräumt: Geteilte Bereiche und Erklärungen klappen erst auf Klick auf.
- Die gelben Meldungen beim Betreten eines Servers sind weg. Ob geteilt wird, zeigt der Punkt am Teilen-Knopf.
- Knöpfe zeigen ihre neue Beschriftung sofort, und jeder Knopf klickt.
- Der Name eines geteilten Gebiets bleibt im Bild, auch wenn nur eine seiner Kanten zu sehen ist.

## 0.35.0
**Fehlerbehebung**

- Die Karte lädt spürbar schneller: Was du schon einmal gesehen hast, ist sofort da, auch nach einem Neustart oder wenn dort inzwischen gebaut wurde. Es wird gleich danach aufgefrischt.
- Die Umgebung wird schon beim Spielen vorbereitet, dadurch ist die Karte beim Öffnen meist gleich scharf.
- Beim ersten Ansehen wird mit mehr Kernen und weniger Aufwand gerechnet.

## 0.34.1
**Fehlerbehebung**

- Die Karte ruckelt nicht mehr, wenn auf dem Kartenserver viele Wegpunkte, Zeichnungen, Aufgaben oder Todespunkte liegen.
- Die angehefteten Aufgaben und die Inventarliste kosten beim Spielen kaum noch Rechenzeit.
- Beim Betreten einer Welt wartet das Spiel nicht mehr darauf, dass deine Spur gelesen ist.

## 0.34.0
**Fehlerbehebung**

- Karten nur für Angemeldete: Als Mitglied siehst du im Spiel jetzt auch die gespeicherte Gemeinschaftskarte, nicht nur, was gerade live kommt.

## 0.33.0
**Großes Update**

- Verlauf: neuer Reiter in der Karte, auch mit `/map history`. „Dieser PC“ zeigt deine Spur (Wege, Blöcke, Kisten, Tode) auf der Karte; du kannst sie abschalten, als CSV speichern und löschen. Sie bleibt auf deinem PC.
- „Kartenserver“ zeigt, was beim Teilen aufgezeichnet wurde. Du siehst deinen Verlauf, das Team alle; jede Einsicht in fremde Verläufe wird vermerkt. Löschen kann nur das Team.
- Neu im Verlauf: was du aus Kisten, Fässern oder Öfen nimmst oder hineinlegst. Solche Einträge sind als unsicher gekennzeichnet.

## 0.32.0
**Großes Update**

- Aufgaben: Reiter mit offen, übernommen und erledigt, Marker auf der Karte, „Ich mach das“ und Abhaken. Helfer und Team legen sie per Rechtsklick auf die Karte an, das Team löscht. `/map tasks` öffnet den Reiter.
- Aufgabenliste links neben dem Inventar (in den Einstellungen einschalten) und angepinnt im Spiel: links, rechts oder frei.
- Events: `/map event start <Name>` und `/map event stop` (Team). Während eines Events steht die Liste von selbst am Inventar, und Tode erscheinen mit Koordinaten im Chat.
- Todespunkte auf der Karte für Mitglieder; deinen eigenen löschst du per Rechtsklick.

## 0.31.0
**Großes Update**

- Postfach für Mitglieder: Nachrichten lesen und schreiben in der Karte, `/map mail` öffnet es. Beim Verbinden meldet der Chat neue Nachrichten. Absender lassen sich stummschalten. Nachrichten sind nicht privat: Das Team der Karte kann sie sehen, und nach 2 Tagen ungelesen gehen sie auf Discord weiter.
- Zeichnen auf der Karte: Stift, Linie, Rechteck in Farben, für alle Mitglieder sichtbar. Eigene Striche löschst du mit dem Radierer, das Team alle. Ausblenden geht auch.
- Tag und Nacht: kleines Symbol unten rechts mit der Uhrzeit (abschaltbar in den Einstellungen).
- Team: Neue Tickets aus Discord erscheinen im Chat, auch beim nächsten Verbinden.

## 0.30.0
**Großes Update**

- Fehlerbericht neu: `/map report` oder „Fehler melden“ zeigt erst alles, was gesendet wird, mit Feld für eine Notiz. Dabei sind jetzt Modliste und Log. Chatzeilen, Schlüssel, IP-Adressen und Benutzerordner werden vorher entfernt.
- Xaero-Freunde: Schickt ein Server geteilte Freunde an Xaero, erscheinen sie auch auf unserer Karte (abschaltbar in den Einstellungen). Ihre Standorte bleiben auf deinem Rechner.

## 0.29.0
**Großes Update**

- Wegpunkte der Karte (mit Teilen an): Reiter „Wegpunkte“ und Marker auf der Karte. Rechtsklick auf einen Marker: in Xaero übernehmen oder Koordinaten kopieren.
- `/map waypoints <Set>` holt ein Set in Xaeros Minimap, `/map coords` zeigt die Stellen zum Kopieren. Deine eigenen Xaero-Wegpunkte werden nie überschrieben, und was du löschst, bleibt gelöscht.
- Team: auf der Karte „Wegpunkt hier“, Punkte bearbeiten, verschieben, Nether entkoppeln, löschen.
- Suche nach Spielern und Wegpunkten, `/map player <Name>` mit Profil-Link.
- Team: Verwaltung in der Karte (`/map admin`) und `/map team member|helper add|remove <Spieler>`. Rechteck aufziehen: Sperrzone, öffentliches Gebiet oder Löschzone anlegen.
- Behoben: `/map team unhide` hob die falsche Zone auf.
- Behoben: Im Mini-Modus wurde im Hintergrund weiter mit dem Kartenserver abgeglichen.
- Der eigene Verlauf wird nur noch alle zwei Minuten gesendet.

## 0.28.0
**Großes Update**

- Rechtsklick auf die Karte (ohne Ziehen) öffnet ein kleines Menü: Koordinaten kopieren.
- Mini-Modus für schwache Rechner (`/map mini` oder im Reiter „Teilen“): keine eigene Karte, keine Gemeinschaftskarte, keine Beleuchtung. Standort und Meldungen laufen weiter. Alte Lücken werden nicht nachgeholt.
- Beim Spielstart verbinden (`/map autojoin` oder in den Einstellungen): einmal nach dem Start, abbrechbar, nie nach Trennung oder Kick. Von Haus aus aus.
- Knopf im Mod Menu: Teilen, Einstellungen und Hilfe auch ohne Welt.
- Die Symbole der Karte sitzen oben rechts: Teilen, Bild, Einstellungen.

## 0.27.0
**Großes Update**

- Deine Erkundung wird jetzt immer geteilt, wenn die Karte das anbietet: außerhalb der öffentlichen Gebiete sehen sie nur Mitglieder. Die Karte im Spiel zeigt beides.
- Aus Sperrzonen der Karte wird nichts mehr angesehen oder gesendet.
- Die Karte merkt sich deinen Verlauf (eigene Blöcke, grobe Bewegung), Todespunkte und die Uhrzeit der Welt. Beim Verbinden sagt die Mod das im Chat.
- Behoben: Fest eingebaute Kartenteile fehlten im Spiel auf manchen Karten.

## 0.26.0
**Großes Update**

- Andere Spieler bewegen sich auf der Karte flüssig; wer in Sichtweite ist, steht genau dort, wo du ihn siehst.
- Neuer Befehl /map changelog: zeigt, was die letzte größere Fassung gebracht hat.

## 0.25.0
**Großes Update**

- Neue Beleuchtung: Höhenstufen, Gruben und Baumkronen sind auf der Karte plastisch zu erkennen, mit weichen Schatten.
- Von Haus aus an; in den Einstellungen der Karte unter „Beleuchtung“ abschaltbar.

## 0.24.0
**Fehlerbehebung**

- Die Karte ist beim Öffnen schneller da: fertige Kartenbilder werden auf der Festplatte gemerkt.
- Die Übersichtsbilder der Gemeinschaftskarte erscheinen jetzt wirklich, noch während die Kacheln geladen werden.
- Weniger Ruckeln beim Verschieben: die Karte braucht deutlich weniger Speicher und Zeichenaufrufe.
- Die Gemeinschaftskarte und deine Aufnahme speichern Kacheln viel schneller.

## 0.23.0
**Fehlerbehebung**

- Kein Absturz mehr, wenn sich ein Chunk nicht lesen lässt (etwa durch eine kaputte Blockfarbe einer anderen Mod).
- Der Speicher wächst bei geschlossener Karte nicht mehr ohne Ende.
- Kein Stocken mehr, während Kartenkacheln gespeichert werden.
- Spieler am Kartenrand verdecken sich nicht mehr und stehen auch neben dem Seitenfeld richtig.
- Nach einem Weltwechsel öffnet die Karte bei dir.
- Die Messwerte „je Minute“ zählen jetzt wirklich eine Minute.
