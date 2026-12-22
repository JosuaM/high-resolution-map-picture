package io.github.josuam.highresmap.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * When every chunk of the map was last seen (seconds since 1970, 0 = never). One small file {@code t.<rx>.<rz>.bin} per map
 * tile. It answers "what is still black?" and "how old is this part?" without loading the big tiles.
 */
public final class ChunkTimes {
    /** Chunks per side of a tile. */
    public static final int SIDE = Region.SIZE / 16;

    private static final class Tile {
        final int[] seconds;
        volatile boolean dirty;
        Tile(int[] seconds) { this.seconds = seconds; }
    }

    private final MapStore store;
    private final Map<String, Tile> tiles = new ConcurrentHashMap<>();

    public ChunkTimes(MapStore store) { this.store = store; }

    private static String key(String layer, int rx, int rz) { return MapStore.folderName(layer) + "/t." + rx + "." + rz + ".bin"; }

    private static int slot(int cx, int cz) { return Math.floorMod(cz, SIDE) * SIDE + Math.floorMod(cx, SIDE); }

    /** The chunk was just seen. {@code region} is the tile the chunk lies in (already in memory). */
    public void mark(String layer, Region region, int cx, int cz, long seconds) {
        Tile tile = tiles.computeIfAbsent(key(layer, region.rx, region.rz), k -> load(k, layer, region.rx, region.rz, region));
        int i = slot(cx, cz);
        // Once per minute is precise enough and keeps the files quiet.
        if (seconds - tile.seconds[i] >= 60) {
            tile.seconds[i] = (int) seconds;
            tile.dirty = true;
        }
    }

    /** When the chunk was last seen; 0 if never. May read a file, so not for the game thread in bulk. */
    public int seconds(String layer, int cx, int cz) {
        int rx = Math.floorDiv(cx, SIDE), rz = Math.floorDiv(cz, SIDE);
        return tiles.computeIfAbsent(key(layer, rx, rz), k -> load(k, layer, rx, rz, null)).seconds[slot(cx, cz)];
    }

    private Tile load(String key, String layer, int rx, int rz, Region known) {
        Path file = store.root().resolve(key);
        int[] seconds = new int[SIDE * SIDE];
        if (Files.isRegularFile(file)) {
            try {
                if (Files.size(file) != seconds.length * 4L) throw new IOException("Wrong size: " + file);
                byte[] bytes = Files.readAllBytes(file);
                for (int i = 0; i < seconds.length; i++) {
                    seconds[i] = (bytes[i * 4] << 24) | ((bytes[i * 4 + 1] & 0xFF) << 16) | ((bytes[i * 4 + 2] & 0xFF) << 8) | (bytes[i * 4 + 3] & 0xFF);
                }
                return new Tile(seconds);
            } catch (IOException e) {
                // Damaged: rebuilt from the map below.
            }
        }
        // A map recorded before this file existed: every known chunk counts with the age of its tile.
        Region region = known != null ? known : store.readRegion(layer, rx, rz);
        if (region == null) return new Tile(seconds);
        long modified = 0;
        try {
            Path map = store.root().resolve(MapStore.folderName(layer)).resolve("r." + rx + "." + rz + ".hrm");
            if (Files.isRegularFile(map)) modified = Files.getLastModifiedTime(map).toMillis() / 1000;
        } catch (IOException ignored) {
            modified = 0;
        }
        if (modified == 0) return new Tile(seconds);
        for (int cz = 0; cz < SIDE; cz++) {
            for (int cx = 0; cx < SIDE; cx++) {
                if (region.isKnown((cz * 16 + 8) * Region.SIZE + cx * 16 + 8) || region.isKnown((cz * 16 + 1) * Region.SIZE + cx * 16 + 1)
                        || region.isKnown((cz * 16 + 14) * Region.SIZE + cx * 16 + 14)) seconds[cz * SIDE + cx] = (int) modified;
            }
        }
        Tile tile = new Tile(seconds);
        tile.dirty = true;
        return tile;
    }

    /** The times of a whole tile if they are in memory already, else {@code null}; index {@code cz * 32 + cx}. */
    public int[] loaded(String layer, int rx, int rz) {
        Tile tile = tiles.get(key(layer, rx, rz));
        return tile == null ? null : tile.seconds;
    }

    /** Like {@link #loaded}, reading them if needed. Not for the game thread. */
    public int[] tile(String layer, int rx, int rz) {
        String k = key(layer, rx, rz);
        Tile tile = tiles.get(k);
        if (tile == null) {
            // Read outside the map, so the game tick never waits for it.
            Tile fresh = load(k, layer, rx, rz, null);
            Tile other = tiles.putIfAbsent(k, fresh);
            tile = other != null ? other : fresh;
        }
        return tile.seconds;
    }

    /** Writes what changed. */
    public synchronized void save() {
        List<Map.Entry<String, Tile>> all = new ArrayList<>(tiles.entrySet());
        for (var e : all) {
            Tile tile = e.getValue();
            if (!tile.dirty) continue;
            tile.dirty = false;
            Path file = store.root().resolve(e.getKey());
            try {
                Files.createDirectories(file.getParent());
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                byte[] bytes = new byte[tile.seconds.length * 4];
                for (int i = 0; i < tile.seconds.length; i++) {
                    int v = tile.seconds[i];
                    bytes[i * 4] = (byte) (v >>> 24);
                    bytes[i * 4 + 1] = (byte) (v >>> 16);
                    bytes[i * 4 + 2] = (byte) (v >>> 8);
                    bytes[i * 4 + 3] = (byte) v;
                }
                Files.write(temp, bytes);
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException x) {
                tile.dirty = true;
            }
        }
    }
}
