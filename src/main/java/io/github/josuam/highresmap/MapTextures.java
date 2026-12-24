package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ImageCache;
import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.Light;
import io.github.josuam.highresmap.core.Textures;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Overview;
import io.github.josuam.highresmap.core.Region;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/**
 * The images of the map: one texture per map tile (one pixel per block, or coarser when zoomed out) and, zoomed in, small
 * pieces with the real block textures. Computed in the background on several threads at once, uploaded on the game thread
 * in small portions so neither opening the map nor the game itself ever stutters. Together they hold at most
 * {@link #MAX_PIXELS} pixels.
 */
final class MapTextures {
    private static final long MAX_PIXELS = 32L << 20;
    /** Bei offener Karte mehr: die scharfen Kacheln weit herausgezoomt sollen beim Hin und Her da bleiben. */
    private static final long MAX_PIXELS_OPEN = 48L << 20;
    /** Side of a detailed piece in blocks from 8 pixels per block on; see {@link #pieceBlocks}. */
    private static final int PIECE = 32;
    /** Computing threads: the tiles of a view no longer wait for each other. */
    private static final int THREADS = Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() / 2));
    /**
     * Reihenfolge der wartenden Aufträge: erst abgelegte Bilder holen (Millisekunden, die Karte ist sofort da), dann zeichnen,
     * was noch gar nicht zu sehen ist, zuletzt das auffrischen, was schon mit altem Stand im Bild liegt.
     */
    private static final int PEEK = 0, DRAW = 1, REFRESH = 2;
    private static final AtomicLong JOB_NUMBER = new AtomicLong();

    private record Job(int rank, long number, Runnable work) implements Runnable, Comparable<Job> {
        @Override
        public void run() {
            work.run();
        }

        @Override
        public int compareTo(Job other) {
            return rank != other.rank ? Integer.compare(rank, other.rank) : Long.compare(number, other.number);
        }
    }

    /** Blocks of one detailed piece for this texture resolution (powers of two, so pieces always lie inside one map tile). */
    static int pieceBlocks(int px) {
        if (px >= 128) return 8;
        if (px >= 64) return 16;
        if (px >= 8) return PIECE;
        // Weit herausgezoomt: größere Stücke. Sonst liegen hunderte winzige Texturen im Bild, jede mit eigenem Zeichenaufruf.
        return px >= 4 ? 2 * PIECE : 4 * PIECE;
    }
    /** Ein Bild, das nur wegen neuer Blöcke veraltet ist, wird höchstens so oft neu gezeichnet (Felder, Wasser, Live-Änderungen). */
    private static final long REDRAW_PAUSE = 1_500_000_000L;
    /** Side of an overview image in pixels (the website's picture has 1024; it is shown far out only). */
    static final int OVERVIEW = 256;

    /** {@code px} 0: a whole map tile; otherwise the piece {@code rx, rz} with {@code px} pixels per block. */
    private record Key(String dimension, int rx, int rz, int lod, int px) {}

    /** A texture that can be drawn: its id and its real side length in pixels (for the texture coordinates). */
    record Tex(Identifier id, int size) {}

    private static final class Entry {
        Identifier id;
        GpuImage texture;
        /** Zählerstand ({@link #changes}), für den das Bild gezeichnet ist; -1: ein altes Bild, das nur bis zum neuen dasteht. */
        long state = -1;
        /** Bei diesem Stand aller Änderungen war das Bild noch aktuell. */
        long checked = -1;
        boolean loading;
        /** Liegt noch beim Vorwärm-Faden in der Warteschlange; wird es vorher gebraucht, übernehmen die Rechenfäden. */
        volatile boolean queued;
        /** Stück, das vorab gezeichnet wurde, vielleicht bevor alle Blöcke da waren: beim ersten Ansehen einmal auffrischen. */
        boolean early;
        boolean empty;
        /** Gestrichen oder verworfen: bei der nächsten Anforderung sofort neu zeichnen. */
        boolean stale;
        /** Wann das Zeichnen zuletzt begann. */
        long computedAt;
        int size;
        /** The shadow settings a detailed piece was drawn with. */
        int shadows;
        /** Reads that failed although the file is there (a file in the moment of being replaced); after a few the tile counts as empty. */
        int failedReads;
        /** The file an overview image was made of (the website's version changes give a new path). */
        Path source;
        /** A failed read is not tried again before this time (a missing picture plugin would spam the log otherwise). */
        volatile long retryAt;
        long lastUsed;
        /** When this entry was asked for and the computing started (for the measure of how long a visible piece takes). */
        long requestedAt;
    }

    private static final Map<Key, Entry> ENTRIES = new HashMap<>();
    private static ExecutorService pool, warmPool;
    /** Uploads waiting for the game thread: what is looked at right now first, the warmed tiles behind it. */
    private static final ConcurrentLinkedQueue<Runnable> UPLOADS = new ConcurrentLinkedQueue<>(), UPLOADS_WARM = new ConcurrentLinkedQueue<>();
    private static long clock;
    /** Value of {@link #clock} at the start of the frame being drawn and of the one before; what was used since is never thrown out. */
    private static long thisFrame, previousFrame;
    /** Ob gerade Kartenbilder gezeichnet werden; ohne sie sind nur die zuletzt genutzten wenigen geschützt. */
    private static boolean viewOpen;
    /** Zählerstand, ab dem Genutztes zur Minimap gehört; ohne Minimap ohne Wirkung. */
    private static long miniShown = Long.MAX_VALUE;
    /** Bei geschlossener Karte werden so viele zuletzt genutzte Texturen nie verworfen (die Kacheln ringsum und ein paar). */
    private static final int KEPT_CLOSED = 16;
    private static volatile int generation;
    /** In welchem Kartenbild ein Schlüssel zuletzt angefordert wurde; Helferthreads lesen das nur. */
    private static final Map<Key, Integer> VISIBLE = new ConcurrentHashMap<>();
    private static volatile int viewFrame;
    private static MapStore textureStore;
    private static Textures textureCache;
    private static MapStore textureWarmStore;
    private static int textureWarmSize = -1;

    /** Ein Texturzwischenlager je Welt: sonst lädt und skaliert jedes sichtbare Kartenstück dieselben PNGs erneut. */
    private static synchronized Textures texturesFor(MapStore store) {
        if (textureStore != store) {
            textureStore = store;
            textureCache = new Textures(store);
        }
        return textureCache;
    }

    /**
     * Liest und skaliert die Palettenbilder einmal auf dem langsamen Vorwärm-Thread. Sonst macht das erste Detailstück
     * genau beim Öffnen der Karte für Dutzende Texturen dieselbe Arbeit. Neue Paletteneinträge wiederholen den Lauf;
     * schon zwischengelagerte kosten dann fast nichts.
     */
    static void warmTextures(MapStore store) {
        int size = store.palette.size();
        if (textureWarmStore == store && textureWarmSize == size) return;
        textureWarmStore = store;
        textureWarmSize = size;
        warmPool().submit(() -> {
            Textures textures = texturesFor(store);
            for (int id = 1; id < store.palette.size(); id++) {
                if (store.palette.get(id) != null) textures.scaled(id, 2);
            }
        });
    }

    /** The detailed pieces of one computing thread; a new one when the world (and with it the store) changes. */
    private static final class PieceHolder {
        ImageRenderer.Piece piece;
        MapStore store;
    }
    private static final ThreadLocal<PieceHolder> PIECES = ThreadLocal.withInitial(PieceHolder::new);

    private MapTextures() {}

    private static synchronized ExecutorService pool() {
        if (pool == null) {
            pool = new ThreadPoolExecutor(THREADS, THREADS, 0, TimeUnit.MILLISECONDS, new PriorityBlockingQueue<>(), r -> {
                Thread t = new Thread(r, "hrmp-images");
                t.setDaemon(true);
                return t;
            });
        }
        return pool;
    }

    private static void queue(int rank, Runnable run) {
        queue(rank, JOB_NUMBER.incrementAndGet(), run);
    }

    /** {@code number}: der Platz in der Reihe; ein Auftrag, der weitergereicht wird, behält seinen. */
    private static void queue(int rank, long number, Runnable run) {
        pool().execute(new Job(rank, number, run)); // execute: submit() würde die Reihenfolge verpacken
    }

    /** One slow thread for the tiles kept ready around the player: it never holds up what is on screen right now. */
    private static synchronized ExecutorService warmPool() {
        if (warmPool == null) {
            warmPool = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "hrmp-images-warm");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });
        }
        return warmPool;
    }

    /**
     * Zählerstand von allem, was in dieses Bild hineinwirkt: die eigene Fläche und, wo Schatten und Gelände über den Rand
     * reichen, ein Streifen ringsum (die Sonne steht im Nordwesten). Ändert sich anderswo etwas, bleibt das Bild, wie es ist.
     */
    private static long changes(MapStore store, Key key) {
        boolean tile = key.px() == 0, lit = Settings.lightingOn();
        int side = tile ? Region.SIZE : pieceBlocks(key.px()), x = key.rx() * side, z = key.rz() * side;
        int before = 0, after = 0;
        if (!tile || key.lod() == 1 && lit) {
            before = lit ? Light.margin(Settings.shadowLength) : ImageRenderer.MAX_SHADOW_REACH;
            after = Light.RING + 1;
        }
        return store.changes(key.dimension(), x - before, z - before, x + side - 1 + after, z + side - 1 + after);
    }

    /** Ob sich seit dem Zeichnen etwas geändert hat, das im Bild zu sehen ist. Steht alles still, kostet die Frage nichts. */
    private static boolean outOfDate(MapStore store, Key key, Entry e) {
        long all = Region.changes();
        if (e.state >= 0 && e.checked == all) return false;
        if (changes(store, key) != e.state) return true;
        e.checked = all;
        return false;
    }

    /** Eine Kachel, die es nicht gab, wird erst wieder gefragt, wenn sich dort etwas tut; eine nur unlesbare nach einer Pause. */
    private static void wake(MapStore store, Key key, Entry e, long now) {
        if (!e.empty) return;
        boolean unreadable = e.failedReads >= 3;
        if (unreadable ? now - e.computedAt > 10_000_000_000L : outOfDate(store, key, e)) {
            e.empty = false;
            e.failedReads = 0;
        }
    }

    /**
     * Die Mod bringt den WebP-Leser für die Übersichtsbilder der Webseite mit, aber Java sucht von selbst nur in seinen eigenen
     * Bibliotheken: ohne diese Anmeldung bliebe jedes Übersichtsbild unlesbar.
     */
    static void registerImageReaders() {
        try {
            var reader = Class.forName("com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi").getDeclaredConstructor().newInstance();
            javax.imageio.spi.IIORegistry.getDefaultInstance().registerServiceProvider(reader);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            HighResMapClient.LOG.warn("Could not register the WebP reader", e);
        }
    }

    /** Releases everything (on world change). Runs on the game thread, or is moved there. */
    static void discardAll() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            generation++;
            for (Entry e : ENTRIES.values()) release(mc, e);
            ENTRIES.clear();
            UPLOADS.clear();
            UPLOADS_WARM.clear();
            textureStore = null;
            textureCache = null;
            textureWarmStore = null;
            textureWarmSize = -1;
            releaseThreads();
        });
    }

    /** Die Rechenfäden behalten Kacheln der alten Welt (je rund 40 MB): neue Fäden beginnen ohne sie. */
    private static synchronized void releaseThreads() {
        if (pool != null) pool.shutdown(); // was noch wartet, sieht die neue Generation und endet sofort
        pool = null;
    }

    private static void release(Minecraft mc, Entry e) {
        if (e.texture != null) e.texture.close();
        e.id = null;
        e.texture = null;
    }

    /**
     * Called by the map screen before it draws a frame. Without it, a view with more than {@link #MAX_PIXELS} pixels of tiles
     * (a large map zoomed out) would throw out the tiles it has just drawn, and every frame would compute them again.
     */
    static void newFrame() {
        nextFrame();
        viewOpen = true;
    }

    /**
     * Ein Bild der Minimap: die Karte selbst ist zu, es gilt also das kleine Budget; nur was die Minimap gerade zeigt,
     * wird nie verworfen.
     */
    static void miniFrame() {
        nextFrame();
        viewOpen = false;
        miniShown = previousFrame;
    }

    private static void nextFrame() {
        previousFrame = thisFrame;
        thisFrame = clock;
        viewFrame++;
        if ((viewFrame & 255) == 0) VISIBLE.values().removeIf(frame -> frame < viewFrame - 2);
    }

    private static void seen(Key key) {
        VISIBLE.put(key, viewFrame);
    }

    /** Die Karte ist zu: nichts davon ist noch sichtbar, auch wenn keine neue Bildnummer mehr kommt. */
    static void closeView() {
        viewOpen = false;
        miniShown = Long.MAX_VALUE;
        VISIBLE.clear();
    }

    /** Das laufende oder gerade erst vergangene Bild zählt noch als sichtbar; so kostet ein Bildwechsel keine gültigen Aufträge. */
    private static boolean visible(Key key) {
        Integer frame = VISIBLE.get(key);
        return frame != null && frame >= viewFrame - 1;
    }

    /** Ein Rechenauftrag, der nie begonnen oder vor dem teuren Teil abgebrochen wurde. */
    private static void cancelCompute(Minecraft mc, Entry e) {
        mc.execute(() -> {
            e.loading = false;
            e.stale = true; // wieder angefordert, wird neu gerechnet: sonst bliebe ein altes Bild für immer
            e.requestedAt = 0;
            Messung.gestrichen();
        });
    }

    /**
     * Führt wartende Uploads im Spielthread innerhalb eines kleinen Zeitbudgets aus: wenig während des Spielens (die Karte
     * wird ohne Ruckler bereitgehalten), mehr pro Bild bei geöffneter Karte. Kleine Stücke warten deshalb nicht mehr hinter
     * einer künstlichen festen Uploadzahl. Räumt außerdem bei jedem Aufruf den Zwischenlager auf.
     */
    static void pump(long nanos) {
        long start = System.nanoTime();
        boolean first = true;
        while (first || System.nanoTime() - start < nanos) {
            first = false;
            Runnable r = UPLOADS.poll();
            if (r == null) r = UPLOADS_WARM.poll();
            if (r == null) break;
            try {
                r.run();
            } catch (RuntimeException e) {
                HighResMapClient.LOG.warn("Could not upload map image", e);
            }
        }
        trim(Minecraft.getInstance());
    }

    /** The texture of a map tile, or one of the same tile in another resolution while this one is still being computed. Call on the game thread only. */
    static Tex get(MapStore store, String dimension, int rx, int rz, int lod) {
        Key key = new Key(dimension, rx, rz, lod, 0);
        seen(key);
        if (lod < 4 && !ENTRIES.containsKey(key)) peekCoarse(store, dimension, rx, rz);
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        takeOver(e);
        if (prepare(store, key, e)) {
            int gen = generation;
            Minecraft mc = Minecraft.getInstance();
            long number = JOB_NUMBER.incrementAndGet();
            if (e.id == null) queue(PEEK, number, () -> computeTile(mc, store, key, e, gen, false, number));
            else queue(REFRESH, number, () -> computeTile(mc, store, key, e, gen, false, 0));
        }
        if (e.id != null) return new Tex(e.id, e.size);
        if (lod < 4) {
            // Das Viertelbild gilt als sichtbar, solange es unterwegs ist: sonst würde es bei der Ankunft verworfen und nie mehr geholt.
            Key coarse = new Key(dimension, rx, rz, 4, 0);
            Entry waiting = ENTRIES.get(coarse);
            if (waiting != null && waiting.loading) seen(coarse);
        }
        // Nothing of this resolution yet: the same tile coarser or finer is far better than a gray square while zooming.
        // The nearest resolution first, the finer ones before the coarser ones.
        for (int other = lod >> 1; other >= 1; other >>= 1) {
            Tex tex = loaded(dimension, rx, rz, other);
            if (tex != null) return tex;
        }
        for (int other = lod << 1; other <= 16; other <<= 1) {
            Tex tex = loaded(dimension, rx, rz, other);
            if (tex != null) return tex;
        }
        return null;
    }

    private static Tex loaded(String dimension, int rx, int rz, int lod) {
        Entry f = ENTRIES.get(new Key(dimension, rx, rz, lod, 0));
        if (f == null || f.id == null) return null;
        f.lastUsed = ++clock;
        return new Tex(f.id, f.size);
    }

    /**
     * Holt das abgelegte Viertel-Bild der Kachel (vorab gezeichnet, siehe {@link #prebuild}), ohne zu rechnen: es steht da,
     * bis das scharfe Bild fertig ist. Game thread.
     */
    private static void peekCoarse(MapStore store, String dimension, int rx, int rz) {
        Key key = new Key(dimension, rx, rz, 4, 0);
        if (ENTRIES.containsKey(key)) return;
        Entry e = new Entry();
        ENTRIES.put(key, e);
        seen(key);
        e.lastUsed = ++clock;
        e.loading = true;
        int gen = generation, size = Region.SIZE / 4;
        Minecraft mc = Minecraft.getInstance();
        queue(PEEK, () -> {
            ImageCache.Held held = gen == generation ? ImageCache.load(store.imageFile(dimension, rx, rz, 4), size) : null;
            UPLOADS.add(() -> {
                e.loading = false;
                // Stand -1: wird die Kachel in dieser Auflösung gebraucht, wird sie neu gezeichnet.
                if (held != null) upload(mc, key, e, held.argb(), size, -1, gen, false);
            });
        });
    }

    /**
     * Keeps the texture of a map tile ready without anyone looking at it: the map lies open in a moment and everything is
     * already there. Computed on the slow warm-up thread, uploaded spread over many ticks. Game thread.
     */
    static void warm(MapStore store, String dimension, int rx, int rz, int lod) {
        Key key = new Key(dimension, rx, rz, lod, 0);
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        if (prepare(store, key, e)) {
            e.requestedAt = 0; // nobody waits for a warmed tile: it must not count as the time a visible piece takes
            int gen = generation;
            Minecraft mc = Minecraft.getInstance();
            e.queued = true;
            warmPool().submit(() -> {
                if (!e.queued) return; // inzwischen von den Rechenfäden übernommen
                e.queued = false;
                computeTile(mc, store, key, e, gen, true, 0);
            });
        }
    }

    /** Die Karte braucht es jetzt, es wartet aber noch beim langsamen Vorwärmen: gleich selbst rechnen. */
    private static void takeOver(Entry e) {
        if (!e.queued || e.id != null) return;
        e.queued = false;
        e.loading = false;
    }

    private static volatile boolean prebuilding;
    /** Nur für den Vorwärm-Faden: die Kacheln, deren Übersichtsbilder noch zu prüfen sind. */
    private static final ArrayDeque<int[]> TO_BUILD = new ArrayDeque<>();
    private static MapStore builtStore;
    private static String builtLayer;
    private static long builtListed;

    /**
     * Legt nebenbei für jede Kachel das herausgezoomte Bild auf die Platte (je Aufruf höchstens eines): beim ersten Öffnen
     * weit herausgezoomt ist dann alles sofort da. Game thread.
     */
    static void prebuild(MapStore store, String layer) {
        if (prebuilding) return;
        prebuilding = true;
        int gen = generation;
        warmPool().submit(() -> {
            try {
                boolean other = builtStore != store || !layer.equals(builtLayer);
                if (other || TO_BUILD.isEmpty() && System.nanoTime() - builtListed > 60_000_000_000L) {
                    builtStore = store;
                    builtLayer = layer;
                    builtListed = System.nanoTime();
                    TO_BUILD.clear();
                    TO_BUILD.addAll(store.regions(layer));
                }
                for (int[] r = TO_BUILD.poll(); r != null && gen == generation; r = TO_BUILD.poll()) {
                    if (keepImages(store, layer, r[0], r[1])) break;
                }
            } catch (RuntimeException ex) {
                HighResMapClient.LOG.warn("Could not prepare map images", ex);
            } finally {
                prebuilding = false;
            }
        });
    }

    /** Die herausgezoomten Bilder einer Kachel, falls sie fehlen; {@code false}: nichts zu tun. */
    private static boolean keepImages(MapStore store, String layer, int rx, int rz) {
        boolean all = true;
        for (int lod = 2; lod <= 16; lod <<= 1) all &= Files.exists(store.imageFile(layer, rx, rz, lod));
        if (all) return false;
        boolean lit = Settings.lightingOn();
        int strength = Settings.shadowStrength, length = Settings.shadowLength;
        Key key = new Key(layer, rx, rz, 4, 0);
        long stamp = imageStamp(store, key, lit, strength, length);
        Region region = stamp == 0 ? null : store.readRegion(layer, rx, rz);
        if (region == null) return false;
        for (int lod = 2; lod <= 16; lod <<= 1) {
            int[] image = Overview.colors(region, texturesFor(store), lod, lit ? new Overview.Shading(strength, length, null) : null);
            if (stamp != imageStamp(store, key, lit, strength, length)) break; // währenddessen neu geschrieben
            try {
                ImageCache.write(store.imageFile(layer, rx, rz, lod), stamp, Region.SIZE / lod, image);
            } catch (IOException ex) {
                HighResMapClient.LOG.warn("Could not keep the map image", ex);
            }
        }
        return true;
    }

    /**
     * Whether the entry has to be (re)computed; if so {@link Entry#loading} is set and the caller submits the task.
     * Game thread.
     */
    private static boolean prepare(MapStore store, Key key, Entry e) {
        long now = System.nanoTime();
        wake(store, key, e, now);
        int look = Settings.look();
        boolean outdated = !e.loading && !e.empty && now - e.computedAt > REDRAW_PAUSE && outOfDate(store, key, e)
                || e.id != null && e.shadows != look;
        if (e.loading || !(e.stale || !e.empty && (e.id == null || outdated))) return false;
        e.loading = true;
        e.stale = false;
        e.shadows = look;
        e.computedAt = e.requestedAt = now;
        return true;
    }

    /**
     * Reads the tile and draws its image, on one of the computing threads; the upload itself waits for the game thread.
     * {@code first} not 0: nothing of it is shown yet, so only the kept image is fetched now; drawing is queued again, at the
     * same place in the line (the number {@code first}), behind the kept images of the others.
     */
    private static void computeTile(Minecraft mc, MapStore store, Key key, Entry e, int gen, boolean warm, long first) {
        try {
            if (gen != generation) {
                mc.execute(() -> e.loading = false);
                return;
            }
            // Read without the lock of the store: the recording on the game tick must not wait for a file.
            if (!warm && !visible(key)) {
                cancelCompute(mc, e);
                return;
            }
            int size = Region.SIZE / key.lod();
            // Zuerst das abgelegte Bild: gleicher Stand der Kacheldateien, dann ist nichts zu rechnen.
            long state = changes(store, key); // vor dem Lesen: was danach kommt, macht das Bild wieder veraltet
            boolean lit = Settings.lightingOn();
            int strength = Settings.shadowStrength, length = Settings.shadowLength;
            long stamp = imageStamp(store, key, lit, strength, length);
            Path cached = store.imageFile(key.dimension(), key.rx(), key.rz(), key.lod());
            if (stamp != 0) {
                int[] image = ImageCache.read(cached, stamp, size);
                if (image != null) {
                    (warm ? UPLOADS_WARM : UPLOADS).add(() -> {
                        try {
                            upload(mc, key, e, image, size, state, gen, warm);
                        } finally {
                            e.loading = false; // auch wenn das Hochladen scheitert: sonst würde die Kachel nie mehr gerechnet
                        }
                    });
                    return;
                }
            }
            if (first != 0) {
                // Ein älteres Bild dieser Kachel (vor dem Neustart, vor den letzten Blöcken) ist viel besser als eine graue Fläche.
                ImageCache.Held old = store.cachedVersion(key.dimension(), key.rx(), key.rz()) >= 0
                        || store.tileFileExists(key.dimension(), key.rx(), key.rz()) ? ImageCache.load(cached, size) : null;
                if (old != null) UPLOADS.add(() -> {
                    if (gen != generation || !visible(key)) return;
                    upload(mc, key, e, old.argb(), size, -1, gen, false); // Stand -1: bleibt veraltet, bis neu gezeichnet ist
                });
                queue(old != null ? REFRESH : DRAW, first, () -> computeTile(mc, store, key, e, gen, false, 0));
                return;
            }
            // Die Rechenfäden teilen sich gelesene Kacheln: jede sind 6 MB, die sonst je Bild neu entstehen.
            Region region = store.viewRegion(key.dimension(), key.rx(), key.rz());
            if (region == null) {
                // A file that is there but could not be read is not an empty tile: try again on a later frame (a few times).
                boolean there = store.tileFileExists(key.dimension(), key.rx(), key.rz());
                mc.execute(() -> {
                    if (!there && e.id != null) { // die Kachel gibt es nicht mehr: auch kein altes Bild davon zeigen
                        release(mc, e);
                        e.size = 0;
                    }
                    if (!there || ++e.failedReads >= 3) e.empty = true;
                    if (!there) e.failedReads = 0;
                    e.state = state;
                    e.loading = false;
                });
                return;
            }
            if (!warm && !visible(key)) {
                cancelCompute(mc, e);
                return;
            }
            // In voller Auflösung reichen Schatten und Gelände über den Kachelrand: dann gehören die Nachbarn dazu.
            Overview.Shading shading = !lit ? null : new Overview.Shading(strength, length,
                    key.lod() > 1 ? null : (dx, dz) -> store.heights(key.dimension(), key.rx() + dx, key.rz() + dz));
            int[] image = Overview.colors(region, texturesFor(store), key.lod(), shading);
            (warm ? UPLOADS_WARM : UPLOADS).add(() -> {
                try {
                    upload(mc, key, e, image, size, state, gen, warm);
                } finally {
                    e.loading = false;
                }
            });
            // Erst nach dem Einreihen ablegen, und nur, wenn sich die Dateien beim Zeichnen nicht geändert haben.
            if (stamp != 0 && stamp == imageStamp(store, key, lit, strength, length)) {
                try {
                    ImageCache.write(cached, stamp, size, image);
                } catch (IOException ex) {
                    HighResMapClient.LOG.warn("Could not keep the map image", ex);
                }
            }
        } catch (RuntimeException ex) {
            HighResMapClient.LOG.warn("Could not compute map image", ex);
            mc.execute(() -> e.loading = false);
        }
    }

    /** Stand, für den ein abgelegtes Kachelbild gilt; {@code 0}: nichts ablegen und nichts Abgelegtes nehmen. */
    private static long imageStamp(MapStore store, Key key, boolean lit, int strength, int length) {
        long stamp = key.lod() > 1 || !lit ? store.fileStamp(key.dimension(), key.rx(), key.rz()) : store.surroundingStamp(key.dimension(), key.rx(), key.rz());
        if (stamp == 0) return 0;
        if (lit) stamp = stamp * 1_000_003 + strength * 1000L + length;
        return stamp * 31 + Overview.LOOK;
    }

    /**
     * The website's overview image of a shared map tile (512 blocks), drawn smoothly. Shown while the tile itself is still
     * being built, so zooming in never shows a bare gray square. {@code needed}: whether it is worth decoding now (far out,
     * or the tile is not ready); a cached image is returned either way.
     */
    static Identifier overview(String layer, int rx, int rz, boolean needed) {
        Key key = new Key(layer, rx, rz, -1, 0);
        seen(key);
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        Path file = SharedMap.overview(layer, rx, rz);
        if (file == null) return e.id;
        if (needed && !e.loading && e.retryAt <= System.currentTimeMillis() && (e.id == null || !file.equals(e.source))) {
            e.loading = true;
            e.requestedAt = System.nanoTime();
            int gen = generation;
            Minecraft mc = Minecraft.getInstance();
            queue(DRAW, () -> {
                try {
                    if (gen != generation) return;
                    if (!visible(key)) {
                        cancelCompute(mc, e);
                        return;
                    }
                    // Das Entpacken der 1024er-WebP dauert spürbar: die verkleinerte Fassung liegt daneben. Der Dateiname nennt den
                    // Stand, und beim nächsten Stand räumt die Gemeinschaftskarte beide weg.
                    Path small = file.resolveSibling(file.getFileName() + ".small");
                    int[] held = ImageCache.read(small, 2, OVERVIEW);
                    int[] image = held != null ? held : overviewImage(file);
                    UPLOADS.add(() -> {
                        try {
                            uploadOverview(mc, key, e, image, file, gen);
                        } finally {
                            e.loading = false;
                        }
                    });
                    if (held == null) {
                        try {
                            ImageCache.write(small, 2, OVERVIEW, image);
                        } catch (IOException ex) {
                            HighResMapClient.LOG.warn("Could not keep the map overview", ex);
                        }
                    }
                } catch (RuntimeException ex) {
                    HighResMapClient.LOG.warn("Could not read map overview", ex);
                    e.retryAt = System.currentTimeMillis() + 10_000;
                    mc.execute(() -> e.loading = false);
                }
            });
        }
        return e.id;
    }

    /** The overview file as {@link #OVERVIEW} × {@link #OVERVIEW} ARGB pixels, smoothly scaled down like a browser does. */
    private static int[] overviewImage(Path file) {
        BufferedImage src;
        try {
            src = ImageIO.read(file.toFile());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        if (src == null) throw new IllegalArgumentException("Not an image: " + file);
        // Schrittweise halbieren: in einem Zug sieht die Glättung nur jeden vierten Bildpunkt, und das Bild rauscht.
        BufferedImage small = src;
        for (int side = src.getWidth(); small == src || side > OVERVIEW; ) {
            side = Math.max(OVERVIEW, side / 2);
            BufferedImage half = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = half.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(small, 0, 0, side, side, null);
            g.dispose();
            small = half;
        }
        return small.getRGB(0, 0, OVERVIEW, OVERVIEW, null, 0, OVERVIEW);
    }

    private static void uploadOverview(Minecraft mc, Key key, Entry e, int[] argb, Path file, int gen) {
        if (gen != generation || !visible(key)) {
            e.requestedAt = 0;
            Messung.verworfen();
            return;
        }
        Messung.upload();
        if (e.requestedAt != 0) {
            Messung.stueck(Messung.UEBERSICHT, System.nanoTime() - e.requestedAt);
            e.requestedAt = 0;
        }
        if (e.texture != null) {
            e.texture.update(argb);
        } else {
            String name = "overview/" + MapStore.folderName(key.dimension()).toLowerCase(Locale.ROOT) + "_" + key.rx() + "_" + key.rz();
            Identifier id = Identifier.fromNamespaceAndPath(HighResMapClient.MOD_ID, name);
            e.texture = GpuImage.smooth(id, HighResMapClient.MOD_ID + " " + name, OVERVIEW, OVERVIEW, argb);
            e.id = id;
            e.size = OVERVIEW;
        }
        e.source = file;
        e.failedReads = 0;
    }

    /** The piece {@code bx, bz} (in pieces of {@link #PIECE} blocks) with real block textures; {@code null} until it is drawn. */
    static Identifier detail(MapStore store, String dimension, int bx, int bz, int px) {
        Key key = new Key(dimension, bx, bz, 1, px);
        seen(key);
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        takeOver(e);
        boolean refresh = e.early && !e.loading;
        if (refresh) {
            e.early = false;
            e.stale = true;
        }
        piece(store, key, e, false);
        if (refresh) e.requestedAt = 0; // es ist schon zu sehen: zählt nicht als Wartezeit
        return e.id;
    }

    /**
     * Zeichnet ein Stück rund um dich schon während des Spielens (nur, was es noch gar nicht gibt): die Karte ist beim Öffnen
     * sofort scharf. Game thread.
     */
    static void warmPiece(MapStore store, String dimension, int bx, int bz, int px) {
        Key key = new Key(dimension, bx, bz, 1, px);
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        if (e.id == null) piece(store, key, e, true);
    }

    /** Stößt das Zeichnen eines Stücks an, wenn es fehlt oder veraltet ist. */
    private static void piece(MapStore store, Key key, Entry e, boolean warm) {
        String dimension = key.dimension();
        int bx = key.rx(), bz = key.rz(), px = key.px(), side = pieceBlocks(px);
        int rx = Math.floorDiv(bx, Region.SIZE / side), rz = Math.floorDiv(bz, Region.SIZE / side);
        int shadow = Settings.shadowStrength, shadowLength = Settings.shadowLength, shadows = Settings.look();
        boolean lit = Settings.lightingOn();
        long now = System.nanoTime();
        wake(store, key, e, now);
        boolean outdated = !e.loading && !e.empty && now - e.computedAt > REDRAW_PAUSE && outOfDate(store, key, e)
                || e.id != null && e.shadows != shadows;
        if (e.loading || !(e.stale || !e.empty && (e.id == null || outdated))) return;
        e.loading = true;
        e.stale = false;
        e.shadows = shadows;
        e.computedAt = now;
        e.requestedAt = warm ? 0 : now;
        int gen = generation;
        Minecraft mc = Minecraft.getInstance();
        BooleanSupplier gone = () -> !warm && !visible(key);
        Runnable draw = () -> {
            try {
                if (gen != generation) {
                    mc.execute(() -> e.loading = false);
                    return;
                }
                if (gone.getAsBoolean()) {
                    cancelCompute(mc, e);
                    return;
                }
                long state = changes(store, key); // vor dem Lesen, wie bei den Kacheln
                if (!store.tileFileExists(dimension, rx, rz) && store.cachedVersion(dimension, rx, rz) < 0) {
                    mc.execute(() -> { e.empty = true; e.state = state; e.loading = false; });
                    return;
                }
                PieceHolder holder = PIECES.get();
                if (holder.piece == null || holder.store != store) {
                    holder.piece = new ImageRenderer.Piece(store, texturesFor(store));
                    holder.store = store;
                }
                if (gone.getAsBoolean()) {
                    cancelCompute(mc, e);
                    return;
                }
                int[] image = holder.piece.draw(dimension, bx * side, bz * side, side, px, shadow, shadowLength, lit, gone);
                if (image == null) {
                    cancelCompute(mc, e);
                    return;
                }
                (warm ? UPLOADS_WARM : UPLOADS).add(() -> {
                    try {
                        upload(mc, key, e, image, side * px, state, gen, warm);
                    } finally {
                        e.loading = false;
                    }
                });
            } catch (RuntimeException ex) {
                HighResMapClient.LOG.warn("Could not draw map detail", ex);
                mc.execute(() -> e.loading = false);
            }
        };
        if (!warm) {
            queue(e.id == null ? DRAW : REFRESH, draw);
            return;
        }
        e.queued = true;
        warmPool().submit(() -> {
            if (!e.queued) return;
            e.queued = false;
            draw.run();
        });
    }

    private static void upload(Minecraft mc, Key key, Entry e, int[] argb, int size, long state, int gen, boolean warm) {
        if (gen != generation || !warm && !visible(key)) {
            e.stale = true; // verworfen: die nächste Anforderung rechnet es neu
            e.requestedAt = 0;
            Messung.verworfen();
            return;
        }
        Messung.upload();
        if (e.requestedAt != 0) {
            Messung.stueck(key.px() == 0 ? Messung.KACHEL : Messung.DETAIL, System.nanoTime() - e.requestedAt);
            e.requestedAt = 0;
        }
        if (e.texture != null) {
            e.texture.update(argb);
        } else {
            String name = (key.px() == 0 ? "region/" : "piece" + key.px() + "/")
                    + MapStore.folderName(key.dimension()).toLowerCase(Locale.ROOT) + "_" + key.rx() + "_" + key.rz() + "_" + key.lod();
            Identifier id = Identifier.fromNamespaceAndPath(HighResMapClient.MOD_ID, name);
            e.texture = new GpuImage(id, HighResMapClient.MOD_ID + " " + name, size, size, argb);
            e.id = id;
            e.size = size;
        }
        e.state = state;
        e.failedReads = 0;
        e.early = warm && key.px() != 0;
    }

    private static void trim(Minecraft mc) {
        long pixels = 0;
        for (Entry e : ENTRIES.values()) pixels += (long) e.size * e.size;
        Messung.texturen(pixels, ENTRIES.size());
        long most = viewOpen ? MAX_PIXELS_OPEN : MAX_PIXELS;
        if (pixels <= most && ENTRIES.size() <= 2048) return;
        // Solange die Karte gezeichnet wird, bleibt, was die letzten Bilder nutzten. Geschlossen rückt kein Bild diese Marke
        // weiter: sie schützte dann jede unterwegs vorbereitete Kachel und die Texturen wüchsen endlos.
        long kept = viewOpen ? previousFrame : Math.min(clock - KEPT_CLOSED, miniShown);
        List<Map.Entry<Key, Entry>> list = new ArrayList<>(ENTRIES.entrySet());
        list.sort((a, b) -> Long.compare(a.getValue().lastUsed, b.getValue().lastUsed));
        for (var entry : list) {
            if (pixels <= most * 3 / 4 && ENTRIES.size() <= 2048) break;
            if (entry.getValue().loading || entry.getValue().lastUsed > kept) continue;
            pixels -= (long) entry.getValue().size * entry.getValue().size;
            release(mc, entry.getValue());
            ENTRIES.remove(entry.getKey());
        }
    }
}
