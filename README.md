# Insel Karte

Clientseitige Fabric-Mod für Minecraft Java (26.3). Sie merkt sich beim Spielen die **Oberfläche** der Welt (so, wie man sie von oben sieht) und rendert gewählte Ausschnitte als hochauflösendes PNG, viel schärfer als ein normaler Karten-Export.

*Client-side Fabric mod. It remembers the surface of the world as seen from above and renders selected areas as high-resolution PNG images.*

## Was die Mod tut und nicht tut

- **Nur Client.** `"environment": "client"`, es gibt keinen Server-Teil.
- **Kein Netzwerk.** Der Quelltext enthält keinen Netzwerkcode (kein HTTP, keine Sockets, keine Pakete). Es wird nichts gesendet, auch nicht an den Entwickler.
- **Keine Mixins.** Die Mod greift nicht in die Kommunikation mit dem Server oder in das Spiel ein, sie liest nur geladene Chunks.
- **Nur die Oberfläche.** Gespeichert wird, was man von oben sieht (dazu durchsichtige Schichten wie Wasser, Pflanzen, Glas). Keine Höhlen, keine Innenräume, keine Erze, kein Blick durch Wände.
- **Nur 2D von oben.**
- Daten liegen lokal unter `<Minecraft>/insel-karte/`, Exporte unter `<Minecraft>/insel-karte/exporte/`.

## Bedienung

- Taste **K** (änderbar) oder `/karte` öffnet die Übersicht. Dunkel = noch nicht besucht.
- Linke Maustaste ziehen = verschieben, Mausrad = zoomen, rechte Maustaste ziehen = Rechteck wählen.
- „Bild rendern“ speichert das Rechteck als PNG (2 bis 128 Pixel pro Block) mit gleichnamiger `.json` (Koordinaten, Maßstab).
- Ohne Maus: `/karte rendern x1 z1 x2 z2 [Pixel pro Block]`, `/karte ordner`.
- Einstellungen (Schattenstärke und -länge, Auflösung) liegen in `config/insel-karte.properties`.

## Voraussetzungen

Minecraft Java 26.3, Fabric Loader ab 0.19.5, Fabric API, Java 25.

## Selbst bauen

```
./gradlew jar
```

Die JAR liegt danach unter `build/libs/`. Der Kern (`de.ccinsel.karte.kern`) kommt ohne Minecraft-Klassen aus und hat einen Selbsttest: `./gradlew selbsttest`.

## Lizenz

MIT, siehe [LICENSE](LICENSE).

---

Dieses Repository wird automatisch aus dem Entwicklungsstand gespiegelt. Jede Änderung an der Mod erscheint hier als neuer Commit.
