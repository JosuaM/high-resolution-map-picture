package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ImageCache;
import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.Textures;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Overview;
import io.github.josuam.highresmap.core.Region;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
    /** Side of a detailed piece in blocks from 8 pixels per block on; see {@link #pieceBlocks}. */
    private static final int PIECE = 32;
    /** Computing threads: the tiles of a view no longer wait for each other. */
    private static final int THREADS = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 3));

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
        int version = -1;
        boolean loading;
        boolean empty;
        /** Gestrichen oder verworfen: bei der nächsten Anforderung sofort neu zeichnen. */
        boolean stale;
        /** The tile was filled from outside: draw it again (after {@link #REDRAW_PAUSE}), even if the store no longer holds it in memory. */
        boolean changed;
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
            pool = Executors.newFixedThreadPool(THREADS, r -> {
                Thread t = new Thread(r, "hrmp-images");
                t.setDaemon(true);
                return t;
            });
        }
        return pool;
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
     * The shared map built or changed this map tile: its images are drawn again. Without this, a tile that the store had
     * already dropped from memory again stayed empty or old until the next world change. May be called from any thread.
     */
    static void changed(int rx, int rz) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> ENTRIES.forEach((key, e) -> {
            if (!key.dimension().endsWith(MapStore.SHARED)) return;
            if (key.px() == 0) {
                // In voller Auflösung werfen Höhen Schatten auf die Kachel südlich und östlich davon.
                int east = key.rx() - rx, south = key.rz() - rz, reach = key.lod() == 1 && Settings.lightingOn() ? 1 : 0;
                if (east < 0 || south < 0 || east > reach || south > reach) return;
            } else {
                // Auch Stücke knapp neben der Kachel: Schatten und Gelände reichen über ihren Rand.
                int side = pieceBlocks(key.px()), x = key.rx() * side, z = key.rz() * side, near = 32;
                if (x + side + near <= rx * Region.SIZE || x - near >= (rx + 1) * Region.SIZE
                        || z + side + near <= rz * Region.SIZE || z - near >= (rz + 1) * Region.SIZE) return;
            }
            e.changed = true;
            e.empty = false;
            e.failedReads = 0;
        }));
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
        previousFrame = thisFrame;
        thisFrame = clock;
        viewFrame++;
        viewOpen = true;
        if ((viewFrame & 255) == 0) VISIBLE.values().removeIf(frame -> frame < viewFrame - 2);
    }

    private static void seen(Key key) {
        VISIBLE.put(key, viewFrame);
    }

    /** Die Karte ist zu: nichts davon ist noch sichtbar, auch wenn keine neue Bildnummer mehr kommt. */
    static void closeView() {
        viewOpen = false;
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
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        if (prepare(store, key, e)) {
            int gen = generation;
            Minecraft mc = Minecraft.getInstance();
            pool().submit(() -> computeTile(mc, store, key, e, gen, false));
        }
        if (e.id != null) return new Tex(e.id, e.size);
        // Nothing of this resolution yet: the same tile coarser or finer is far better than a gray square while zooming.
        for (int other = 1; other <= 16; other <<= 2) {
            if (other == lod) continue;
            Entry f = ENTRIES.get(new Key(dimension, rx, rz, other, 0));
            if (f != null && f.id != null) {
                f.lastUsed = ++clock;
                return new Tex(f.id, f.size);
            }
        }
        return null;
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
            warmPool().submit(() -> computeTile(mc, store, key, e, gen, true));
        }
    }

    /**
     * Whether the entry has to be (re)computed; if so {@link Entry#loading} is set and the caller submits the task.
     * Game thread.
     */
    private static boolean prepare(MapStore store, Key key, Entry e) {
        int current = store.cachedVersion(key.dimension(), key.rx(), key.rz());
        if (e.empty && current >= 0) e.empty = false; // the tile exists by now
        long now = System.nanoTime();
        int look = Settings.look();
        boolean outdated = (e.changed || current >= 0 && current != e.version) && now - e.computedAt > REDRAW_PAUSE
                || e.id != null && e.shadows != look;
        if (e.loading || !(e.stale || !e.empty && (e.id == null || outdated))) return false;
        e.loading = true;
        e.stale = false;
        e.changed = false;
        e.shadows = look;
        e.computedAt = e.requestedAt = now;
        return true;
    }

    /** Reads the tile and draws its image, on one of the computing threads; the upload itself waits for the game thread. */
    private static void computeTile(Minecraft mc, MapStore store, Key key, Entry e, int gen, boolean warm) {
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
            int held = Math.max(0, store.cachedVersion(key.dimension(), key.rx(), key.rz()));
            boolean lit = Settings.lightingOn();
            int strength = Settings.shadowStrength, length = Settings.shadowLength;
            long stamp = imageStamp(store, key, lit, strength, length);
            Path cached = store.imageFile(key.dimension(), key.rx(), key.rz(), key.lod());
            if (stamp != 0) {
                int[] image = ImageCache.read(cached, stamp, size);
                if (image != null) {
                    (warm ? UPLOADS_WARM : UPLOADS).add(() -> {
                        upload(mc, key, e, image, size, held, gen, warm);
                        e.loading = false;
                    });
                    return;
                }
            }
            Region region = store.readRegion(key.dimension(), key.rx(), key.rz());
            if (region == null) {
                // A file that is there but could not be read is not an empty tile: try again on a later frame (a few times).
                boolean there = store.tileFileExists(key.dimension(), key.rx(), key.rz());
                mc.execute(() -> {
                    if (!there || ++e.failedReads >= 3) e.empty = true;
                    e.loading = false;
                });
                return;
            }
            if (!warm && !visible(key)) {
                cancelCompute(mc, e);
                return;
            }
            int version = region.version;
            // In voller Auflösung reichen Schatten und Gelände über den Kachelrand: dann gehören die Nachbarn dazu.
            Overview.Shading shading = !lit ? null : new Overview.Shading(strength, length,
                    key.lod() > 1 ? null : (dx, dz) -> store.heights(key.dimension(), key.rx() + dx, key.rz() + dz));
            int[] image = Overview.colors(region, store.palette, key.lod(), shading);
            (warm ? UPLOADS_WARM : UPLOADS).add(() -> {
                upload(mc, key, e, image, size, version, gen, warm);
                e.loading = false;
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
        if (!lit) return store.fileStamp(key.dimension(), key.rx(), key.rz());
        long stamp = key.lod() > 1 ? store.fileStamp(key.dimension(), key.rx(), key.rz()) : store.surroundingStamp(key.dimension(), key.rx(), key.rz());
        return stamp == 0 ? 0 : stamp * 1_000_003 + strength * 1000L + length;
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
            pool().submit(() -> {
                try {
                    if (gen != generation) return;
                    if (!visible(key)) {
                        cancelCompute(mc, e);
                        return;
                    }
                    // Das Entpacken der 1024er-WebP dauert spürbar: die verkleinerte Fassung liegt daneben. Der Dateiname nennt den
                    // Stand, und beim nächsten Stand räumt die Gemeinschaftskarte beide weg.
                    Path small = file.resolveSibling(file.getFileName() + ".small");
                    int[] held = ImageCache.read(small, 1, OVERVIEW);
                    int[] image = held != null ? held : overviewImage(file);
                    UPLOADS.add(() -> {
                        uploadOverview(mc, key, e, image, file, gen);
                        e.loading = false;
                    });
                    if (held == null) {
                        try {
                            ImageCache.write(small, 1, OVERVIEW, image);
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
        BufferedImage small = new BufferedImage(OVERVIEW, OVERVIEW, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = small.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, OVERVIEW, OVERVIEW, null);
        g.dispose();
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
        int side = pieceBlocks(px);
        int rx = Math.floorDiv(bx, Region.SIZE / side), rz = Math.floorDiv(bz, Region.SIZE / side);
        int current = store.cachedVersion(dimension, rx, rz);
        if (e.empty && current >= 0 && current != e.version) e.empty = false;
        int shadow = Settings.shadowStrength, shadowLength = Settings.shadowLength, shadows = Settings.look();
        boolean lit = Settings.lightingOn();
        long now = System.nanoTime();
        boolean outdated = (e.changed || current >= 0 && current != e.version) && now - e.computedAt > REDRAW_PAUSE
                || e.id != null && e.shadows != shadows;
        if (!e.loading && (e.stale || !e.empty && (e.id == null || outdated))) {
            e.loading = true;
            e.stale = false;
            e.changed = false;
            e.shadows = shadows;
            e.computedAt = e.requestedAt = now;
            int gen = generation;
            Minecraft mc = Minecraft.getInstance();
            pool().submit(() -> {
                try {
                    if (gen != generation) {
                        mc.execute(() -> e.loading = false);
                        return;
                    }
                    if (!visible(key)) {
                        cancelCompute(mc, e);
                        return;
                    }
                    int version = Math.max(0, store.cachedVersion(dimension, rx, rz));
                    if (!store.tileFileExists(dimension, rx, rz) && store.cachedVersion(dimension, rx, rz) < 0) {
                        mc.execute(() -> { e.empty = true; e.version = version; e.loading = false; });
                        return;
                    }
                    PieceHolder holder = PIECES.get();
                    if (holder.piece == null || holder.store != store) {
                        holder.piece = new ImageRenderer.Piece(store, texturesFor(store));
                        holder.store = store;
                    }
                    if (!visible(key)) {
                        cancelCompute(mc, e);
                        return;
                    }
                    int[] image = holder.piece.draw(dimension, bx * side, bz * side, side, px, shadow, shadowLength, lit, () -> !visible(key));
                    if (image == null) {
                        cancelCompute(mc, e);
                        return;
                    }
                    UPLOADS.add(() -> {
                        upload(mc, key, e, image, side * px, version, gen, false);
                        e.loading = false;
                    });
                } catch (RuntimeException ex) {
                    HighResMapClient.LOG.warn("Could not draw map detail", ex);
                    mc.execute(() -> e.loading = false);
                }
            });
        }
        return e.id;
    }

    private static void upload(Minecraft mc, Key key, Entry e, int[] argb, int size, int version, int gen, boolean warm) {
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
        e.version = version;
        e.failedReads = 0;
    }

    private static void trim(Minecraft mc) {
        long pixels = 0;
        for (Entry e : ENTRIES.values()) pixels += (long) e.size * e.size;
        Messung.texturen(pixels, ENTRIES.size());
        if (pixels <= MAX_PIXELS && ENTRIES.size() <= 2048) return;
        // Solange die Karte gezeichnet wird, bleibt, was die letzten Bilder nutzten. Geschlossen rückt kein Bild diese Marke
        // weiter: sie schützte dann jede unterwegs vorbereitete Kachel und die Texturen wüchsen endlos.
        long kept = viewOpen ? previousFrame : clock - KEPT_CLOSED;
        List<Map.Entry<Key, Entry>> list = new ArrayList<>(ENTRIES.entrySet());
        list.sort((a, b) -> Long.compare(a.getValue().lastUsed, b.getValue().lastUsed));
        for (var entry : list) {
            if (pixels <= MAX_PIXELS * 3 / 4 && ENTRIES.size() <= 2048) break;
            if (entry.getValue().loading || entry.getValue().lastUsed > kept) continue;
            pixels -= (long) entry.getValue().size * entry.getValue().size;
            release(mc, entry.getValue());
            ENTRIES.remove(entry.getKey());
        }
    }
}
