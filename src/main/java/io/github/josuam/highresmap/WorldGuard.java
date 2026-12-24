package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Region;
import io.github.josuam.highresmap.core.Worlds;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * Keeps a lobby out of the map of your world: finds the map that belongs to the world behind a server address (see
 * {@link Worlds}). Every time the game enters a world it is looked at for a moment; until then nothing is recorded.
 */
final class WorldGuard {
    /** Ticks before anything is decided (chunks and the spawn point arrive), and how long it looks at most. */
    private static final int FIRST_LOOK = 40, KNOWN_WORLD = 60, UNKNOWN_WORLD = 300;

    private static String server = "";
    private static WeakReference<ClientLevel> entered = new WeakReference<>(null);
    private static boolean active;
    private static Worlds worlds;
    /** The folder name of the map of this world; {@code null} while the world is being looked at. */
    private static String map;
    private static Probe probe;
    /** A server nothing is known about: the world is taken at once, its fingerprint is noted as soon as it is complete. */
    private static int noteIn;

    private WorldGuard() {}

    private static String fingerprint(ClientLevel level) {
        BlockPos spawn = level.getRespawnData().pos();
        return level.dimension().identifier() + "|" + level.getSeaLevel() + "|" + level.getMinY() + "|" + level.getHeight() + "|" + spawn.getX() + "," + spawn.getZ();
    }

    /** The folder name of the map for this world, or {@code null} while that is not clear yet. Cheap; called for every chunk. */
    static synchronized String resolve(ClientLevel level, String key) {
        if (!key.startsWith("server_")) return key;
        if (active && key.equals(server) && entered.get() == level) return map;
        server = key;
        entered = new WeakReference<>(level);
        active = true;
        probe = null;
        noteIn = 0;
        map = null;
        worlds = null;
        try {
            worlds = new Worlds(HighResMapClient.dataRoot(), key);
            if (worlds.untouched()) {
                map = key;
                noteIn = FIRST_LOOK;
            } else {
                probe = new Probe();
            }
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Cannot tell the worlds of {} apart", key, e);
            map = key;
        }
        return map;
    }

    private static void settle(ClientLevel level, String found, boolean pinned) {
        map = found;
        probe = null;
        noteIn = 0;
        try {
            worlds.assign(fingerprint(level), found, pinned);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not note the map of this world", e);
        }
    }

    static synchronized boolean looking() { return active && map == null; }

    static synchronized void reset() {
        active = false;
        probe = null;
        map = null;
        worlds = null;
        server = "";
        noteIn = 0;
        entered = new WeakReference<>(null);
    }

    /** Prüft die Welt, die gerade betreten wurde. */
    static synchronized void tick(Minecraft mc, ClientLevel level) {
        if (!active || mc.player == null || entered.get() != level) return;
        if (noteIn > 0 && --noteIn == 0) settle(level, map, false);
        if (probe != null && !HighResMapClient.saving()) {
            String print = fingerprint(level);
            String found = probe.look(mc, level, print);
            if (found != null) settle(level, found, worlds.pinned(print));
        }
    }

    /**
     * Your own word on the world you are in: {@code own} gives it a map of its own, otherwise it belongs to the main map of the
     * server. Returns {@code false} when you are not on a server.
     */
    static synchronized boolean choose(boolean own) {
        ClientLevel level = entered.get();
        if (!active || worlds == null || level == null) return false;
        settle(level, !own ? server : map != null && map.startsWith(Worlds.OTHER) ? map : worlds.newMap(), true);
        return true;
    }

    /** Compares the chunks around you with the maps this server already has. */
    private static final class Probe {
        /** Die Karten dieses Servers und ihre Kacheln ringsum, nebenbei von der Platte gelesen: der Spieltick wartet nie darauf. */
        private CompletableFuture<Map<String, MapStore>> opening;
        private Map<String, MapStore> stores;
        private final Map<String, CompletableFuture<Region>> regions = new HashMap<>();
        private final Map<String, int[]> scores = new HashMap<>();
        private final Set<Long> looked = new HashSet<>();
        private List<String> maps;
        private int ticks;

        String look(Minecraft mc, ClientLevel level, String print) {
            if (++ticks < FIRST_LOOK || ticks % 10 != 0) return null;
            if (worlds.pinned(print)) return worlds.mapOf(print);
            if (opening == null) {
                Worlds here = worlds;
                MapStore open = HighResMapClient.store();
                opening = CompletableFuture.supplyAsync(() -> open(here, open));
            }
            if (!opening.isDone()) return null;
            if (maps == null) {
                try {
                    stores = opening.join();
                } catch (RuntimeException e) {
                    HighResMapClient.LOG.warn("Cannot compare with the maps of {}", server, e);
                    return server;
                }
                maps = List.copyOf(stores.keySet());
                for (String name : maps) scores.put(name, new int[2]);
            }
            String dim = level.dimension().identifier().toString();
            String layer = level.dimensionType().hasCeiling() ? HighResMapClient.netherLayer(dim) : MapStore.folderName(dim);
            ChunkPos here = mc.player.chunkPosition();
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            boolean reading = false;
            for (int cz = here.z() - 4; cz <= here.z() + 4; cz++) {
                for (int cx = here.x() - 4; cx <= here.x() + 4; cx++) {
                    if (!(level.getChunk(cx, cz, ChunkStatus.FULL, false) instanceof LevelChunk chunk) || looked.contains(new ChunkPos(cx, cz).pack())) continue;
                    if (!loaded(layer, cx, cz)) {
                        reading = true;
                        continue;
                    }
                    looked.add(new ChunkPos(cx, cz).pack());
                    for (String name : maps) compare(chunk, name, layer, cx, cz, pos);
                }
            }
            if (reading && ticks < 2 * UNKNOWN_WORLD) return null; // erst entscheiden, wenn verglichen ist
            List<Worlds.Score> result = maps.stream().map(name -> new Worlds.Score(name, scores.get(name)[0], scores.get(name)[1])).toList();
            return worlds.decide(print, result, ticks >= (worlds.mapOf(print) != null ? KNOWN_WORLD : UNKNOWN_WORLD));
        }

        /** Off the game thread. */
        private static Map<String, MapStore> open(Worlds here, MapStore open) {
            try {
                Map<String, MapStore> result = new java.util.LinkedHashMap<>();
                for (String name : here.maps()) {
                    // The map that is open may know more than its files: it is asked itself.
                    result.put(name, open != null && open.root().getFileName().toString().equals(name) ? open : new MapStore(HighResMapClient.dataRoot().resolve(name), 4));
                }
                return result;
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        private static String key(String name, String layer, int rx, int rz) { return name + "/" + layer + "/" + rx + "/" + rz; }

        /** Ob die Kacheln aller Karten für diesen Chunk gelesen sind; fehlende werden nebenbei geholt. */
        private boolean loaded(String layer, int cx, int cz) {
            int rx = Math.floorDiv(cx, 32), rz = Math.floorDiv(cz, 32);
            boolean all = true;
            for (String name : maps) {
                MapStore store = stores.get(name);
                all &= regions.computeIfAbsent(key(name, layer, rx, rz), k -> CompletableFuture.supplyAsync(() -> store.readRegion(layer, rx, rz))).isDone();
            }
            return all;
        }

        private void compare(LevelChunk chunk, String name, String layer, int cx, int cz, BlockPos.MutableBlockPos pos) {
            MapStore store = stores.get(name);
            int rx = Math.floorDiv(cx, 32), rz = Math.floorDiv(cz, 32);
            Region region = regions.get(key(name, layer, rx, rz)).exceptionally(e -> null).join();
            if (region == null) return;
            int[] score = scores.get(name);
            int ground = Region.LAYERS - 1;
            for (int lz = 2; lz < 16; lz += 4) {
                for (int lx = 2; lx < 16; lx += 4) {
                    int i = Region.index(cx * 16 + lx, cz * 16 + lz);
                    var entry = store.palette.get(region.paletteId[ground][i]);
                    if (entry == null) continue;
                    pos.set(cx * 16 + lx, region.height[ground][i], cz * 16 + lz);
                    score[0]++;
                    if (BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(pos).getBlock()).toString().equals(entry.blockName())) score[1]++;
                }
            }
        }
    }
}
