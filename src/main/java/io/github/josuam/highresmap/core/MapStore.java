package io.github.josuam.highresmap.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The folder of one world (a server or a single-player world): palette, textures and the map tiles of all dimensions.
 * Only a limited number of tiles stay in memory; older ones are written out first if they were modified.
 */
public final class MapStore {
    private static final Pattern TILE_FILE = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.hrm");

    private final Path root;
    public final Palette palette;
    private final int maxTiles;
    private final Map<String, Region> cache = new LinkedHashMap<>(32, 0.75f, true);
    /** Die Änderungszähler jeder Kachel, die einmal im Speicher war (je 1 KB); sie überdauern das Verdrängen. */
    private final Map<String, Region.Track> tracks = new ConcurrentHashMap<>();
    /** So viele nur zum Zeichnen gelesene Kacheln (je rund 6 MB) teilen sich die Rechenfäden. */
    private static final int VIEW_TILES = 12;
    private static final class Viewed {
        long stamp;
        Region region;
        boolean read;
    }
    private final Map<String, Viewed> viewed = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Viewed> eldest) { return size() > VIEW_TILES; }
    };

    public MapStore(Path root, int maxTiles) throws IOException {
        this.root = root;
        this.maxTiles = Math.max(4, maxTiles);
        Files.createDirectories(root);
        this.palette = new Palette(root.resolve("palette.txt"));
    }

    public Path root() { return root; }

    /** A layer with this ending is drawn from the own map with the shared map of the server laid on top. Never written. */
    public static final String SHARED = "+shared";

    /**
     * What stands between {@code shared_} and the layer name: map and world prefix of the shared map that is shown now,
     * with a trailing {@code _}; empty for the map of the own line in its main world (the names it always had).
     * Set by the shared map; another map or world prefix never writes into the same folders.
     */
    public static volatile String sharedTag = "";

    /** The layer in which the shared map of the server is kept, next to your own. */
    public static String sharedLayer(String layer) { return "shared_" + sharedTag + folderName(layer); }

    private static String own(String layer) { return layer.substring(0, layer.length() - SHARED.length()); }

    /** A new tile: the own one with every column the shared map knows on top. */
    private Region combined(String layer, int rx, int rz) {
        Region mine = readRegion(layer, rx, rz);
        Region shared = readRegion(sharedLayer(layer), rx, rz);
        // Nur die Gemeinschaftskarte hat die Kachel: nichts zusammenzulegen (und nichts zu kopieren). Wie oben: nur lesen.
        if (shared == null) return mine;
        if (mine == null) return shared;
        Region out = new Region(rx, rz);
        for (int i = 0; i < Region.CELLS; i++) {
            Region from = shared.isKnown(i) ? shared : mine;
            for (int l = 0; l < Region.LAYERS; l++) {
                out.paletteId[l][i] = from.paletteId[l][i];
                out.height[l][i] = from.height[l][i];
                out.tint[l][i] = from.tint[l][i];
            }
        }
        out.version = mine.version + shared.version;
        return out;
    }

    private static final Pattern UNSAFE = Pattern.compile("[^A-Za-z0-9_.-]");

    /** Turns a dimension name like {@code minecraft:overworld} into a folder name. */
    public static String folderName(String dimension) { return UNSAFE.matcher(dimension).replaceAll("_"); }

    /** All layers that have recorded tiles, on disk or in memory. */
    public List<String> layers() {
        Set<String> result = new java.util.TreeSet<>();
        try (Stream<Path> folders = Files.list(root)) {
            for (Path p : (Iterable<Path>) folders::iterator) {
                String name = p.getFileName().toString();
                if (Files.isDirectory(p) && !name.equals("textures") && !name.equals("images") && !regions(name).isEmpty()) result.add(name);
            }
        } catch (IOException ignored) {
            // Folder not readable: only what is in memory.
        }
        synchronized (this) {
            for (String key : cache.keySet()) result.add(folderName(dimensionOf(key)));
        }
        return new ArrayList<>(result);
    }

    public Path textureFile(String texture) { return root.resolve("textures").resolve(texture + ".png"); }

    private Path tileFile(String dim, int rx, int rz) {
        return root.resolve(folderName(dim)).resolve("r." + rx + "." + rz + ".hrm");
    }

    private static String key(String dim, int rx, int rz) { return dim + "/" + rx + "/" + rz; }

    /**
     * Lädt die Kachel oder erstellt sie bei gesetztem {@code create}; sonst {@code null}, wenn es noch keine gibt.
     * Die Datei selbst wird ohne die Sperre des Zwischenlagers gelesen: Eine langsame Platte darf den Spieltick nie aufhalten,
     * der nur fragt, was schon im Speicher ist. Zwei parallele Lesevorgänge derselben Kachel sind harmlos; wer zuerst im Zwischenlager ist, gewinnt.
     */
    public Region region(String dim, int rx, int rz, boolean create) {
        String k = key(dim, rx, rz);
        synchronized (this) {
            Region r = cache.get(k);
            if (r != null) return r;
        }
        Region r = readForGood(tileFile(dim, rx, rz), rx, rz);
        if (r == null && create) r = new Region(rx, rz);
        if (r == null) return null;
        synchronized (this) {
            Region first = cache.get(k);
            if (first != null) return first;
            r.track = track(k);
            cache.put(k, r);
        }
        evict(k);
        return r;
    }

    private Region.Track track(String key) { return tracks.computeIfAbsent(key, k -> new Region.Track()); }

    /**
     * Liest eine Kachel, in die danach geschrieben wird; {@code null}: Es gibt keine. Nur eine wirklich kaputte Datei wird beiseitegelegt
     * und neu begonnen. Kann sie gerade nur nicht gelesen werden (Virenscanner, Cloud-Abgleich, zu viele offene Dateien), wäre das
     * der Verlust einer guten Karte: dann einige Male neu versuchen und sonst scheitern ({@link UncheckedIOException}).
     */
    private static Region readForGood(Path file, int rx, int rz) {
        for (int attempt = 1; ; attempt++) {
            if (!Files.exists(file)) return null;
            try {
                return Region.read(file, rx, rz);
            } catch (Region.Damaged e) {
                setAside(file);
                return null;
            } catch (IOException e) {
                if (attempt >= 4) throw new UncheckedIOException(e);
                try {
                    Thread.sleep(50L * attempt);
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    /** Eine kaputte Datei bekommt einen freien Namen: Auch eine frühere, vielleicht noch zu rettende bleibt liegen. */
    private static void setAside(Path file) {
        for (int n = 1; n < 100; n++) {
            Path aside = file.resolveSibling(file.getFileName() + ".broken" + (n == 1 ? "" : n));
            if (Files.exists(aside)) continue;
            try {
                Files.move(file, aside);
            } catch (IOException ignored) {
                // Nothing to rescue.
            }
            return;
        }
    }

    /** Die Kachel, falls sie schon im Speicher ist, ohne Dateizugriff. Damit langsame Erstleser aus dem Spielthread herausbleiben. */
    public synchronized Region cachedRegion(String dim, int rx, int rz) {
        return cache.get(key(dim, rx, rz));
    }

    /**
     * Speichert eine von außen gefüllte Kachel und legt sie wieder in den Speicher (sie kann inzwischen verdrängt sein).
     * Das Schreiben dauert eine Zehntelsekunde und geschieht ohne Sperre: der Spiel-Thread fragt in jedem Bild, was im
     * Speicher liegt. Erst schreiben, damit diese Kachel gewinnt, falls inzwischen jemand die alte Datei gelesen hat.
     */
    public void keep(String dim, Region r) throws IOException {
        String k = key(dim, r.rx, r.rz);
        Path file = tileFile(dim, r.rx, r.rz);
        try {
            // Unverändert und noch die Kachel im Speicher: nichts zu schreiben, abgelegte Bilder gelten weiter.
            if (r.dirty() || cachedRegion(dim, r.rx, r.rz) != r || !Files.isRegularFile(file)) r.write(file);
        } finally {
            // Auch wenn das Schreiben scheiterte: die Kachel bleibt als geändert markiert, der nächste Durchgang speichert sie.
            synchronized (this) {
                Region before = cache.put(k, r);
                Region.Track track = track(k);
                r.track = track;
                // War sie verdrängt, kann inzwischen jemand die alte Datei gezeichnet haben.
                if (before != r) track.replaced();
            }
            evict(k);
        }
    }

    /**
     * Reads a tile for drawing only: if it is already in memory, that one is used; otherwise the file is read
     * <b>without the shared lock</b> and not cached. This way a large image never blocks the recording that runs on the game
     * tick. {@code null} if the tile does not exist.
     */
    public Region readRegion(String dim, int rx, int rz) {
        if (dim.endsWith(SHARED)) return combined(own(dim), rx, rz);
        Region r;
        synchronized (this) { r = cache.get(key(dim, rx, rz)); }
        if (r != null) return r;
        Path file = tileFile(dim, rx, rz);
        if (!Files.isRegularFile(file)) return null;
        try {
            return Region.read(file, rx, rz);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Wie {@link #readRegion}, aber für die Kartenansicht: gelesene (und für „+shared“ zusammengelegte) Kacheln bleiben in einem
     * kleinen Zwischenlager, das alle Rechenfäden teilen. Sonst liest beim Schieben jeder Faden dieselben Dateien und legt je
     * Kachel 6 MB neu an, was das Spiel in Aufräumpausen treibt. Nur lesen, nie hineinschreiben.
     */
    public Region viewRegion(String dim, int rx, int rz) {
        boolean both = dim.endsWith(SHARED);
        if (!both) {
            Region held = cachedRegion(dim, rx, rz);
            if (held != null) return held;
        }
        Viewed v;
        synchronized (viewed) { v = viewed.computeIfAbsent(key(both ? sharedTag + dim : dim, rx, rz), k -> new Viewed()); }
        synchronized (v) { // zwei Fäden, die dieselbe Kachel wollen, lesen sie nur einmal
            long stamp = stamp(dim, rx, rz, true);
            if (!v.read || v.stamp != stamp) {
                v.region = readRegion(dim, rx, rz);
                v.stamp = stamp;
                v.read = v.region != null || !tileFileExists(dim, rx, rz); // ein gescheitertes Lesen nicht behalten
            }
            return v.region;
        }
    }

    /** Höhen ganzer Kacheln (je 512 KB) für die Beleuchtung über Kachelränder hinweg. */
    private static final int HEIGHT_TILES = 40;
    private final Map<String, Levels> levels = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Levels> eldest) { return size() > HEIGHT_TILES; }
    };
    private static final class Levels {
        long stamp;
        short[] heights;
        boolean read;
    }

    /** Die Höhen aller Säulen einer Kachel ({@link Overview#heights}), oder {@code null}, wenn es sie nicht gibt. Nur lesen. */
    public short[] heights(String dim, int rx, int rz) {
        Levels l;
        synchronized (levels) { l = levels.computeIfAbsent(key(dim.endsWith(SHARED) ? sharedTag + dim : dim, rx, rz), k -> new Levels()); }
        synchronized (l) {
            long stamp = stamp(dim, rx, rz, true);
            if (!l.read || l.stamp != stamp) {
                Region region = viewRegion(dim, rx, rz);
                l.heights = region == null ? null : Overview.heights(region, palette);
                l.stamp = stamp;
                l.read = true;
            }
            return l.heights;
        }
    }

    /** Wie {@link #fileStamp}, aber zusammen mit den acht Nachbarkacheln: ihre Höhen wirken in die Beleuchtung hinein. */
    public long surroundingStamp(String dim, int rx, int rz) {
        long stamp = fileStamp(dim, rx, rz);
        if (stamp == 0) return 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx != 0 || dz != 0) stamp = stamp * 1_000_003 + fileStamp(dim, rx + dx, rz + dz);
            }
        }
        return stamp == 0 ? 1 : stamp;
    }

    /**
     * Kennzeichen des Stands einer Kachel auf der Platte, für abgelegte Bilder; über einen Neustart gleich. {@code 0}: es gibt
     * keine Datei, oder im Speicher liegen Änderungen, die noch nicht geschrieben sind, dann darf kein abgelegtes Bild gelten.
     */
    public long fileStamp(String dim, int rx, int rz) {
        return stamp(dim, rx, rz, false);
    }

    /** {@code memory}: auch Kacheln im Speicher zählen mit (ihr Änderungszähler), sonst nur unveränderte Dateien. */
    private long stamp(String dim, int rx, int rz, boolean memory) {
        if (dim.endsWith(SHARED)) {
            long a = stamp(own(dim), rx, rz, memory), b = stamp(sharedLayer(own(dim)), rx, rz, memory);
            if (!memory) {
                if (a == 0 && dirty(own(dim), rx, rz) || b == 0 && dirty(sharedLayer(own(dim)), rx, rz)) return 0;
                if (a == 0 && b == 0) return 0;
            }
            return a * 1_000_003 + b + sharedLayer(own(dim)).hashCode();
        }
        Region held = cachedRegion(dim, rx, rz);
        if (held != null) {
            if (memory) return System.identityHashCode(held) * 1_000_003L + held.version + 1;
            if (held.dirty()) return 0;
        }
        try {
            var file = Files.readAttributes(tileFile(dim, rx, rz), java.nio.file.attribute.BasicFileAttributes.class);
            long stamp = (file.lastModifiedTime().to(java.util.concurrent.TimeUnit.NANOSECONDS) * 31 + file.size()) * 31 + palette.revision();
            return stamp == 0 ? 1 : stamp;
        } catch (IOException e) {
            return 0;
        }
    }

    private boolean dirty(String dim, int rx, int rz) {
        Region held = cachedRegion(dim, rx, rz);
        return held != null && held.dirty();
    }

    /** Wo das fertige Bild einer Kachel in einer Vergröberung liegt. */
    public Path imageFile(String dim, int rx, int rz, int lod) {
        return root.resolve("images").resolve(folderName(dim)).resolve("r." + rx + "." + rz + "." + lod + ".img");
    }

    /** Whether there is a file for the tile (it may still be unreadable). Tells a missing tile from a read that failed. */
    public boolean tileFileExists(String dim, int rx, int rz) {
        if (dim.endsWith(SHARED)) return tileFileExists(own(dim), rx, rz) || tileFileExists(sharedLayer(own(dim)), rx, rz);
        return Files.isRegularFile(tileFile(dim, rx, rz));
    }

    /** The change counter of a tile that is already in memory (without loading it); otherwise -1. */
    public synchronized int cachedVersion(String dim, int rx, int rz) {
        if (dim.endsWith(SHARED)) {
            int a = cachedVersion(own(dim), rx, rz), b = cachedVersion(sharedLayer(own(dim)), rx, rz);
            return a < 0 && b < 0 ? -1 : Math.max(a, 0) + Math.max(b, 0);
        }
        Region r = cache.get(key(dim, rx, rz));
        return r == null ? -1 : r.version;
    }

    /**
     * Zählerstand aller Änderungen in einer Fläche (Blöcke, einschließlich), auch über Kachelgrenzen. Er steigt mit jeder Änderung
     * dort und bleibt gleich, wenn Kacheln nur verdrängt und wieder gelesen werden. Nur Speicher, keine Datei.
     */
    public long changes(String dim, int x0, int z0, int x1, int z1) {
        if (dim.endsWith(SHARED)) return changes(own(dim), x0, z0, x1, z1) + changes(sharedLayer(own(dim)), x0, z0, x1, z1);
        long sum = 0;
        int last = Region.SIZE - 1;
        for (int rz = Math.floorDiv(z0, Region.SIZE); rz <= Math.floorDiv(z1, Region.SIZE); rz++) {
            for (int rx = Math.floorDiv(x0, Region.SIZE); rx <= Math.floorDiv(x1, Region.SIZE); rx++) {
                Region.Track track = tracks.get(key(dim, rx, rz));
                if (track == null) continue;
                int left = rx * Region.SIZE, top = rz * Region.SIZE;
                sum += track.sum(Math.max(0, x0 - left), Math.max(0, z0 - top), Math.min(last, x1 - left), Math.min(last, z1 - top));
            }
        }
        return sum;
    }

    /**
     * Hält das Zwischenlager klein: am längsten unbenutzte Kacheln zuerst, unveränderte vor geänderten. Muss eine geänderte weichen,
     * wird sie ohne die Sperre geschrieben (der Spieltick fragt derweil weiter) und bleibt bis dahin im Speicher. Nie die gerade
     * angeforderte ({@code newest}): Wer sie geholt hat, schreibt gleich hinein, und das wäre sonst verloren.
     */
    private void evict(String newest) {
        for (int round = 0; round < 8; round++) {
            Map.Entry<String, Region> oldest = null;
            synchronized (this) {
                for (var it = cache.entrySet().iterator(); it.hasNext() && cache.size() > maxTiles; ) {
                    var candidate = it.next();
                    if (candidate.getKey().equals(newest)) continue;
                    if (!candidate.getValue().dirty()) it.remove();
                    else if (oldest == null) oldest = Map.entry(candidate.getKey(), candidate.getValue());
                }
                if (cache.size() <= maxTiles || oldest == null) return;
            }
            Region r = oldest.getValue();
            try {
                r.save(tileFile(dimensionOf(oldest.getKey()), r.rx, r.rz));
            } catch (IOException e) {
                return; // Cannot be saved: keep it in memory (otherwise the data would be lost) and exceed the limit.
            }
        }
    }

    private static String dimensionOf(String key) {
        int b = key.lastIndexOf('/');
        int a = key.lastIndexOf('/', b - 1);
        return key.substring(0, a);
    }

    /** Writes all modified tiles. Returns how many were written. */
    public int saveAll() {
        palette.flush();
        List<Map.Entry<String, Region>> snapshot;
        synchronized (this) {
            snapshot = new ArrayList<>(cache.entrySet());
        }
        int written = 0;
        for (var e : snapshot) {
            Region r = e.getValue();
            if (!r.dirty()) continue;
            try {
                r.save(tileFile(dimensionOf(e.getKey()), r.rx, r.rz));
                written++;
            } catch (IOException ignored) {
                // Stays dirty; the next pass tries again.
            }
        }
        return written;
    }

    /** All tiles of a dimension that are on disk or in memory: {rx, rz}. */
    public List<int[]> regions(String dim) {
        if (dim.endsWith(SHARED)) {
            List<int[]> both = regions(own(dim));
            Set<String> have = new HashSet<>();
            for (int[] r : both) have.add(r[0] + "/" + r[1]);
            for (int[] r : regions(sharedLayer(own(dim)))) if (have.add(r[0] + "/" + r[1])) both.add(r);
            return both;
        }
        List<int[]> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Path folder = root.resolve(folderName(dim));
        if (Files.isDirectory(folder)) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path p : (Iterable<Path>) files::iterator) {
                    Matcher m = TILE_FILE.matcher(p.getFileName().toString());
                    if (m.matches()) {
                        int rx = Integer.parseInt(m.group(1));
                        int rz = Integer.parseInt(m.group(2));
                        if (seen.add(rx + "/" + rz)) result.add(new int[] {rx, rz});
                    }
                }
            } catch (IOException ignored) {
                // Folder not readable: only the tiles in memory.
            }
        }
        synchronized (this) {
            // Nur die Kacheln dieser Ebene: im Speicher liegen die aller Ebenen nebeneinander.
            for (var held : cache.entrySet()) {
                Region r = held.getValue();
                if (folderName(dimensionOf(held.getKey())).equals(folderName(dim)) && seen.add(r.rx + "/" + r.rz)) result.add(new int[] {r.rx, r.rz});
            }
        }
        return result;
    }
}
