package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Overview;
import io.github.josuam.highresmap.core.Region;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/**
 * The images of the overview map: one texture per map tile (one pixel per block, or coarser when zoomed out). Computed in the
 * background, uploaded on the game thread. At most {@link #MAX_TEXTURES} textures stay in memory.
 */
final class MapTextures {
    private static final int MAX_TEXTURES = 96;

    private record Key(String dimension, int rx, int rz, int lod) {}

    private static final class Entry {
        Identifier id;
        GpuImage texture;
        int version = -1;
        boolean loading;
        boolean empty;
        /** Reads that failed although the file is there (a file in the moment of being replaced); after a few the tile counts as empty. */
        int failedReads;
        long lastUsed;
    }

    private static final Map<Key, Entry> ENTRIES = new HashMap<>();
    private static ExecutorService pool;
    private static long clock;
    /** Value of {@link #clock} at the start of the frame being drawn and of the one before; what was used since is never thrown out. */
    private static long thisFrame, previousFrame;
    private static int generation;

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

    /** Releases everything (on world change). Runs on the game thread, or is moved there. */
    static void discardAll() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            generation++;
            for (Entry e : ENTRIES.values()) release(mc, e);
            ENTRIES.clear();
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
        Key key = new Key(dimension, rx, rz, lod);
        Entry e = ENTRIES.computeIfAbsent(key, k -> new Entry());
        e.lastUsed = ++clock;
        int current = store.cachedVersion(dimension, rx, rz);
        if (e.empty && current >= 0) e.empty = false; // the tile exists by now
        boolean outdated = current >= 0 && current != e.version;
        if (!e.loading && !e.empty && (e.id == null || outdated)) {
            e.loading = true;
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

    private static void upload(Minecraft mc, Key key, Entry e, int[] argb, int size, int version, int gen) {
        if (gen != generation) return;
        if (e.texture != null) {
            e.texture.update(argb);
        } else {
            String name = "region/" + MapStore.folderName(key.dimension()).toLowerCase(Locale.ROOT) + "_" + key.rx() + "_" + key.rz() + "_" + key.lod();
            Identifier id = Identifier.fromNamespaceAndPath(HighResMapClient.MOD_ID, name);
            e.texture = new GpuImage(id, HighResMapClient.MOD_ID + " " + name, size, size, argb);
            e.id = id;
        }
        e.version = version;
        e.failedReads = 0;
    }

    private static void trim(Minecraft mc) {
        if (ENTRIES.size() <= MAX_TEXTURES) return;
        List<Map.Entry<Key, Entry>> list = new ArrayList<>(ENTRIES.entrySet());
        list.sort((a, b) -> Long.compare(a.getValue().lastUsed, b.getValue().lastUsed));
        int excess = ENTRIES.size() - MAX_TEXTURES;
        for (var entry : list) {
            if (excess <= 0) break;
            if (entry.getValue().loading || entry.getValue().lastUsed > previousFrame) continue;
            release(mc, entry.getValue());
            ENTRIES.remove(entry.getKey());
            excess--;
        }
    }
}
