package de.ccinsel.karte.kern;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Die Palette einer Welt: welche Texturen es gibt und wie sie behandelt werden. Jede Spalte der Karte verweist nur mit einer
 * kleinen Nummer hierher. Die Palette wird nur erweitert (Nummern bleiben für immer gültig) und als Textdatei gespeichert.
 */
public final class Palette {
    /** Der Block deckt alles darunter ab (nach ihm muss nicht weitergesucht werden). */
    public static final int UNDURCHSICHTIG = 1;
    /** Wasser: wird mit der Tiefe dunkler und deckender. */
    public static final int WASSER = 2;
    /** Blätter: durchlöcherte Textur, wird trotzdem als geschlossene Fläche gezeichnet. */
    public static final int BLATT = 4;

    /** Ein Eintrag; {@code textur} ist die Datei unter {@code texturen/} ohne Endung, zum Beispiel {@code minecraft/block/grass_block_top}. */
    public record Eintrag(String textur, int flags, int mittel, String name) {
        public boolean undurchsichtig() { return (flags & UNDURCHSICHTIG) != 0; }
        public boolean wasser() { return (flags & WASSER) != 0; }
        public boolean blatt() { return (flags & BLATT) != 0; }
    }

    private final Path datei;
    /** Lesen ohne Sperre (mehrere Bild-Threads), Schreiben nur selten unter der Sperre von {@link #holen}. */
    private final List<Eintrag> eintraege = new CopyOnWriteArrayList<>();
    private final Map<String, Integer> schluessel = new HashMap<>();

    public Palette(Path datei) throws IOException {
        this.datei = datei;
        eintraege.add(null); // Nummer 0 = leer
        if (Files.isRegularFile(datei)) {
            for (String zeile : Files.readAllLines(datei, StandardCharsets.UTF_8)) {
                String[] t = zeile.split("\t", -1);
                if (t.length < 4) { eintraege.add(null); continue; } // Nummer trotzdem belegen
                try {
                    Eintrag e = new Eintrag(t[0], Integer.parseInt(t[1]), Integer.parseInt(t[2]), t[3]);
                    eintraege.add(e);
                    schluessel.put(schluessel(e.textur, e.flags), eintraege.size() - 1);
                } catch (NumberFormatException ignoriert) {
                    // Beschädigte Zeile überspringen. Die Nummer wird trotzdem belegt, damit alle folgenden Nummern stimmen.
                    eintraege.add(null);
                }
            }
        }
    }

    private static String schluessel(String textur, int flags) { return textur + "|" + flags; }

    /** Liefert die Nummer des Eintrags, legt ihn bei Bedarf neu an. Die Nummer passt in 15 Bit. */
    public synchronized int holen(String textur, int flags, int mittel, String name) {
        Integer vorhanden = schluessel.get(schluessel(textur, flags));
        if (vorhanden != null) return vorhanden;
        if (eintraege.size() >= Short.MAX_VALUE) return 0;
        Eintrag e = new Eintrag(textur, flags, mittel, name);
        eintraege.add(e);
        int nr = eintraege.size() - 1;
        schluessel.put(schluessel(textur, flags), nr);
        try {
            Files.createDirectories(datei.getParent());
            String zeile = textur + "\t" + flags + "\t" + mittel + "\t" + name.replace('\t', ' ') + "\n";
            Files.writeString(datei, zeile, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignoriert) {
            // Nur das Nachspeichern schlug fehl; im Speicher ist der Eintrag da. Beim nächsten Neueintrag wird erneut versucht.
        }
        return nr;
    }

    public Eintrag get(int nr) {
        return nr > 0 && nr < eintraege.size() ? eintraege.get(nr) : null;
    }

    public int groesse() { return eintraege.size(); }
}
