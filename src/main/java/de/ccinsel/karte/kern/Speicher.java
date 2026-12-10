package de.ccinsel.karte.kern;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Der Ordner einer Welt (ein Server oder eine Einzelspielerwelt): Palette, Texturen und die Kartenstücke aller Dimensionen.
 * Kartenstücke bleiben begrenzt im Speicher; ältere werden vorher gesichert, wenn sie verändert wurden.
 */
public final class Speicher {
    private static final Pattern DATEI = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.ikr");

    private final Path wurzel;
    public final Palette palette;
    private final int maxRegionen;
    private final Map<String, Region> cache = new LinkedHashMap<>(32, 0.75f, true);

    public Speicher(Path wurzel, int maxRegionen) throws IOException {
        this.wurzel = wurzel;
        this.maxRegionen = Math.max(4, maxRegionen);
        Files.createDirectories(wurzel);
        this.palette = new Palette(wurzel.resolve("palette.txt"));
    }

    public Path wurzel() { return wurzel; }

    /** Dimensionsnamen wie {@code minecraft:overworld} werden zu Ordnernamen. */
    public static String ordnerName(String dimension) { return dimension.replaceAll("[^A-Za-z0-9_.-]", "_"); }

    public Path texturDatei(String textur) { return wurzel.resolve("texturen").resolve(textur + ".png"); }

    private Path regionDatei(String dim, int rx, int rz) {
        return wurzel.resolve(ordnerName(dim)).resolve("r." + rx + "." + rz + ".ikr");
    }

    private static String key(String dim, int rx, int rz) { return dim + "/" + rx + "/" + rz; }

    /** Lädt das Kartenstück oder legt es neu an ({@code anlegen}); sonst {@code null}, wenn es noch keines gibt. */
    public synchronized Region region(String dim, int rx, int rz, boolean anlegen) {
        String k = key(dim, rx, rz);
        Region r = cache.get(k);
        if (r != null) return r;
        Path datei = regionDatei(dim, rx, rz);
        if (Files.isRegularFile(datei)) {
            try {
                r = Region.lesen(datei, rx, rz);
            } catch (IOException e) {
                // Beschädigte Datei: sichern und neu beginnen, damit die Erfassung nicht dauerhaft ausfällt.
                try { Files.move(datei, datei.resolveSibling(datei.getFileName() + ".defekt"), java.nio.file.StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignoriert) { /* nichts zu retten */ }
                r = null;
            }
        }
        if (r == null && anlegen) r = new Region(rx, rz);
        if (r == null) return null;
        cache.put(k, r);
        verdraengen();
        return r;
    }

    /**
     * Liest ein Kartenstück nur zum Zeichnen: liegt es schon im Speicher, wird dieses genommen, sonst wird die Datei
     * <b>ohne die gemeinsame Sperre</b> gelesen und nicht zwischengespeichert. So blockiert ein großes Bild nie die laufende
     * Erfassung im Spiel-Takt. {@code null}, wenn es das Kartenstück nicht gibt.
     */
    public Region regionLesen(String dim, int rx, int rz) {
        Region r;
        synchronized (this) { r = cache.get(key(dim, rx, rz)); }
        if (r != null) return r;
        Path datei = regionDatei(dim, rx, rz);
        if (!Files.isRegularFile(datei)) return null;
        try {
            return Region.lesen(datei, rx, rz);
        } catch (IOException e) {
            return null;
        }
    }

    /** Die Änderungsnummer eines Kartenstücks, das schon im Speicher liegt (ohne es zu laden); sonst -1. */
    public synchronized int cacheVersion(String dim, int rx, int rz) {
        Region r = cache.get(key(dim, rx, rz));
        return r == null ? -1 : r.version;
    }

    private void verdraengen() {
        while (cache.size() > maxRegionen) {
            var it = cache.entrySet().iterator();
            var aeltestes = it.next();
            if (aeltestes.getValue().schmutzig) {
                // Lieber ein unverändertes Stück verdrängen: Schreiben dauert und blockiert sonst den Spieltakt.
                for (var kandidat : cache.entrySet()) {
                    if (!kandidat.getValue().schmutzig) { aeltestes = kandidat; break; }
                }
            }
            Region r = aeltestes.getValue();
            if (r.schmutzig) {
                try {
                    r.schreiben(regionDatei(dimVonKey(aeltestes.getKey()), r.rx, r.rz));
                } catch (IOException e) {
                    // Nicht speicherbar: im Speicher lassen (sonst gingen die Daten verloren) und die Grenze überschreiten.
                    return;
                }
            }
            cache.remove(aeltestes.getKey());
        }
    }

    private static String dimVonKey(String k) {
        int b = k.lastIndexOf('/');
        int a = k.lastIndexOf('/', b - 1);
        return k.substring(0, a);
    }

    /** Sichert alle veränderten Kartenstücke. Gibt die Anzahl der geschriebenen zurück. */
    public int alleSpeichern() {
        List<Map.Entry<String, Region>> liste;
        synchronized (this) {
            liste = new ArrayList<>(cache.entrySet());
        }
        int n = 0;
        for (var e : liste) {
            Region r = e.getValue();
            if (!r.schmutzig) continue;
            try {
                r.schreiben(regionDatei(dimVonKey(e.getKey()), r.rx, r.rz));
                n++;
            } catch (IOException ignoriert) {
                // Bleibt schmutzig, der nächste Durchlauf versucht es erneut.
            }
        }
        return n;
    }

    /** Alle Kartenstücke einer Dimension, die auf der Platte oder im Speicher liegen: {rx, rz}. */
    public List<int[]> regionen(String dim) {
        List<int[]> ergebnis = new ArrayList<>();
        java.util.Set<String> gesehen = new java.util.HashSet<>();
        Path ordner = wurzel.resolve(ordnerName(dim));
        if (Files.isDirectory(ordner)) {
            try (Stream<Path> s = Files.list(ordner)) {
                for (Path p : (Iterable<Path>) s::iterator) {
                    Matcher m = DATEI.matcher(p.getFileName().toString());
                    if (m.matches()) {
                        int rx = Integer.parseInt(m.group(1));
                        int rz = Integer.parseInt(m.group(2));
                        if (gesehen.add(rx + "/" + rz)) ergebnis.add(new int[] {rx, rz});
                    }
                }
            } catch (IOException ignoriert) {
                // Ordner nicht lesbar: nur die Stücke im Speicher.
            }
        }
        synchronized (this) {
            for (Region r : cache.values()) {
                if (gesehen.add(r.rx + "/" + r.rz)) ergebnis.add(new int[] {r.rx, r.rz});
            }
        }
        return ergebnis;
    }
}
