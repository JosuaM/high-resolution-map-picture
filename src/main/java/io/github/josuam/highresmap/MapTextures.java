package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ImageRenderer;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/**
 * The images of the map: one texture per map tile (one pixel per block, or coarser when zoomed out) and, zoomed in, small
 * pieces with the real block textures. Computed in the background, uploaded on the game thread. Together they hold at most
 * {@link #MAX_PIXELS} pixels.
 */
final class MapTextures {
    private static final long MAX_PIXELS = 32L << 20;
    /** Side of a small detailed piece in blocks. High-resolution pieces cover fewer blocks, so one texture stays at most about 1024 × 1024 pixels. */
    private static final int PIECE = 32;

    /** Blocks of one detailed piece for this texture resolution (powers of two, so pieces always lie inside one map tile). */
    static int pieceBlocks(int px) {
        if (px >= 128) return 8;
        if (px >= 64) return 16;
        return PIECE;
    }
    /** Side of an overview image in pixels (the website's picture has 1024; it is shown far out only). */
    static final int OVERVIEW = 256;

    /** {@code px} 0: a whole map tile; otherwise the piece {@code rx, rz} with {@code px} pixels per block. */
    private record Key(String dimension, int rx, int rz, int lod, int px) {}

    private static final class Entry {
        Identifier id;
        GpuImage texture;
        int version = -1;
        boolean loading;
        boolean empty;
        /** The tile was filled from outside: draw it again, even if the store no longer holds it in memory. */
        boolean stale;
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
    }

    private static final Map<Key, Entry> ENTRIES = new HashMap<>();
    private static ExecutorService pool;
    private static long clock;
    /** Value of {@link #clock} at the start of the frame being drawn and of the one before; what was used since is never thrown out. */
    private static long thisFrame, previousFrame;
    private static int generation;
    /** Draws the detailed pieces; only touched on the thread of {@link #pool}. */
    private static ImageRenderer.Piece piece;
    private static MapStore pieceStore;

    private MapTextures() {}

    private static synchronized ExecutorService pool() {
        if (pool == null) {
            pool = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "hrmp-images");
                t.setDaemon(true);
                return t;
            });
        }
        return pool;
    }

    /**
     * The shared map built or changed this map tile: its images are drawn again. Without this, a tile that the store had
     * already dropped from memory again stayed empty or old until the next world change. May be called from any thread.
     */
    static void changed(int rx, int rz) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> ENTRIES.forEach((key, e) -> {
            if (!key.dimension().endsWith(MapStore.SHARED)) return;
            int side = pieceBlocks(key.px());
            int x = key.px() == 0 ? key.rx() : Math.floorDiv(key.rx(), Region.SIZE / side);
            int z = key.px() == 0 ? key.rz() : Math.floorDiv(key.rz(), Region.SIZE / side);
            if (x != rx || z != rz) return;
            e.stale = true;
            e.empty = false;
            e.failedReads = 0;
        }));
    }

    /** Releases everything (on world change). Runs on the game thread, or is moved there. */
    static void discardAll() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            generation++;
            for (Entry e : ENTRIES.values()) release(mc, e);
            ENTRIES.clear();
            if (pool != null) pool.submit(() -> { piece = null; pieceStore = null; });
        });
    }

    private static void release(Minecraft mc, Entry e) {
        if (e.texture != null) e.texture.close();
        e.id = null;
        e.texture = null;
    }

    /**
     * Called by the map screen before it draws a frame. Without it, a view with more than {@link #MAX_TEXTURES} tiles (a large map
     * zoomed out) would throw out the tiles it has just drawn, and every frame would compute them again.
     */
    static void newFrame() {
        previousFrame = thisFrame;
        thisFrame = clock;
    }

    /** Returns the texture, or {@code null} while it is still being computed. Call on the game thread only. */
    static Identifier get(MapStore store, String dimension, int rx, int rz, int lod) {
        Key key = new Key(dimension, rx, rz, lod, 0);
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        int current = store.cachedVersion(dimension, rx, rz);
        if (e.empty && current >= 0) e.empty = false; // the tile exists by now
        boolean outdated = current >= 0 && current != e.version;
        if (!e.loading && (e.stale || !e.empty && (e.id == null || outdated))) {
            e.loading = true;
            e.stale = false;
            int gen = generation;
            Minecraft mc = Minecraft.getInstance();
            pool().submit(() -> {
                try {
                    // Read without the lock of the store: the recording on the game tick must not wait for a file.
                    Region region = store.readRegion(dimension, rx, rz);
                    if (region == null) {
                        // A file that is there but could not be read is not an empty tile: try again on a later frame (a few times).
                        boolean there = store.tileFileExists(dimension, rx, rz);
                        mc.execute(() -> { if (!there || ++e.failedReads >= 3) e.empty = true; });
                        return;
                    }
                    int version = region.version;
                    int[] full = Overview.colors(region, store.palette);
                    int[] image = lod == 1 ? full : Overview.downscaled(full, lod);
                    int size = Region.SIZE / lod;
                    mc.execute(() -> upload(mc, key, e, image, size, version, gen));
                } catch (RuntimeException ex) {
                    HighResMapClient.LOG.warn("Could not compute map image", ex);
                } finally {
                    mc.execute(() -> e.loading = false);
                }
            });
        }
        trim(Minecraft.getInstance());
        return e.id;
    }

    /**
     * The website's overview image of a shared map tile (512 blocks), drawn smoothly. Shown while the tile itself is still
     * being built, so zooming in never shows a bare gray square. {@code needed}: whether it is worth decoding now (far out,
     * or the tile is not ready); a cached image is returned either way.
     */
    static Identifier overview(String layer, int rx, int rz, boolean needed) {
        Key key = new Key(layer, rx, rz, -1, 0);
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        Path file = SharedMap.overview(layer, rx, rz);
        if (file == null) return e.id;
        if (needed && !e.loading && e.retryAt <= System.currentTimeMillis() && (e.id == null || !file.equals(e.source))) {
            e.loading = true;
            int gen = generation;
            Minecraft mc = Minecraft.getInstance();
            pool().submit(() -> {
                try {
                    if (gen != generation) return;
                    int[] image = overviewImage(file);
                    mc.execute(() -> uploadOverview(mc, key, e, image, file, gen));
                } catch (RuntimeException ex) {
                    HighResMapClient.LOG.warn("Could not read map overview", ex);
                    e.retryAt = System.currentTimeMillis() + 10_000;
                } finally {
                    mc.execute(() -> e.loading = false);
                }
            });
        }
        trim(Minecraft.getInstance());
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
        if (gen != generation) return;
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
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        int side = pieceBlocks(px);
        int rx = Math.floorDiv(bx, Region.SIZE / side), rz = Math.floorDiv(bz, Region.SIZE / side);
        int current = store.cachedVersion(dimension, rx, rz);
        if (e.empty && current >= 0 && current != e.version) e.empty = false;
        int shadow = Settings.shadowStrength, shadowLength = Settings.shadowLength, shadows = shadow * 1000 + shadowLength;
        boolean outdated = current >= 0 && current != e.version || e.id != null && e.shadows != shadows;
        if (!e.loading && (e.stale || !e.empty && (e.id == null || outdated))) {
            e.loading = true;
            e.stale = false;
            e.shadows = shadows;
            int gen = generation;
            Minecraft mc = Minecraft.getInstance();
            pool().submit(() -> {
                try {
                    if (gen != generation) return;
                    int version = Math.max(0, store.cachedVersion(dimension, rx, rz));
                    if (!store.tileFileExists(dimension, rx, rz) && store.cachedVersion(dimension, rx, rz) < 0) {
                        mc.execute(() -> { e.empty = true; e.version = version; });
                        return;
                    }
                    if (piece == null || pieceStore != store) {
                        piece = new ImageRenderer.Piece(store);
                        pieceStore = store;
                    }
                    int[] image = piece.draw(dimension, bx * side, bz * side, side, px, shadow, shadowLength);
                    mc.execute(() -> upload(mc, key, e, image, side * px, version, gen));
                } catch (RuntimeException ex) {
                    HighResMapClient.LOG.warn("Could not draw map detail", ex);
                } finally {
                    mc.execute(() -> e.loading = false);
                }
            });
        }
        trim(Minecraft.getInstance());
        return e.id;
    }

    private static void upload(Minecraft mc, Key key, Entry e, int[] argb, int size, int version, int gen) {
        if (gen != generation) return;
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
        if (pixels <= MAX_PIXELS && ENTRIES.size() <= 2048) return;
        List<Map.Entry<Key, Entry>> list = new ArrayList<>(ENTRIES.entrySet());
        list.sort((a, b) -> Long.compare(a.getValue().lastUsed, b.getValue().lastUsed));
        for (var entry : list) {
            if (pixels <= MAX_PIXELS * 3 / 4 && ENTRIES.size() <= 2048) break;
            if (entry.getValue().loading || entry.getValue().lastUsed > previousFrame) continue;
            pixels -= (long) entry.getValue().size * entry.getValue().size;
            release(mc, entry.getValue());
            ENTRIES.remove(entry.getKey());
        }
    }
}
