package io.github.josuam.milosmap.share;

import io.github.josuam.milosmap.ServerRules;
import io.github.josuam.milosmap.share.core.Caves;
import io.github.josuam.milosmap.share.core.Column;
import io.github.josuam.milosmap.share.core.Outbox;
import io.github.josuam.milosmap.share.core.Worlds;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The shared cave map: only while you are underground yourself, only the band of height you are in (two next to a border) and
 * only the few chunks around you are looked at, one chunk at a time, and a chunk goes out again only when something in it has
 * changed. Game thread only.
 */
public final class CaveWatcher {
    private static final int RADIUS = 2, EVERY_TICKS = 5, KEPT = 4096;
    private static final long AGAIN_MS = 30_000;

    private record Key(int x, int z, int band) {}

    private record Sent(long hash, long at) {}

    private static final Map<Key, Sent> sent = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Sent> eldest) {
            return size() > KEPT;
        }
    };
    private static int ticks, next;

    private CaveWatcher() {}

    /** Whether the map server keeps caves for you and the server you play on allows looking below ground. */
    public static boolean available() {
        return Members.caves() && !ServerRules.caveBlocked(false);
    }

    /** Whether you are under rock without sky light, in the overworld and not above the highest band. */
    public static boolean underground(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || !ChangeWatcher.dimension(level).equals("overworld")) return false;
        BlockPos head = mc.player.blockPosition().above();
        return level.getBrightness(LightLayer.SKY, head) == 0 && !Caves.around(mc.player.getBlockY()).isEmpty();
    }

    static void reset() {
        sent.clear();
    }

    static void tick(Minecraft mc, Outbox outbox, Worlds.World where) {
        // A server that forbids the cave view (or a map server without it) gets nothing, not even what was already waiting.
        if (ServerRules.caveBlocked(false) || Members.extended() && !Members.caves()) {
            outbox.removeCaves();
            sent.clear();
            return;
        }
        if (++ticks % EVERY_TICKS != 0 || !ShareConfig.caves || !available() || !ChangeWatcher.watching()) return;
        if (!underground(mc) || outbox.size() > Outbox.LIMIT / 2) return;
        int side = 2 * RADIUS + 1;
        next = (next + 1) % (side * side);
        int cx = (mc.player.getBlockX() >> 4) + next % side - RADIUS, cz = (mc.player.getBlockZ() >> 4) + next / side - RADIUS;
        for (int band : Caves.around(mc.player.getBlockY())) record(mc, outbox, where, cx, cz, band);
    }

    private static void record(Minecraft mc, Outbox outbox, Worlds.World where, int cx, int cz, int band) {
        String dimension = Caves.dimension(band);
        if (!where.touchesChunk(dimension, cx, cz)) return;
        if (!(mc.level.getChunk(cx, cz, ChunkStatus.FULL, false) instanceof LevelChunk chunk)) return;
        Key key = new Key(cx, cz, band);
        long now = System.currentTimeMillis();
        Sent before = sent.get(key);
        if (before != null && now - before.at < AGAIN_MS) return;
        Outbox.Item[] items = new Outbox.Item[256];
        int n = 0;
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < 256; i++) {
            int x = cx << 4 | i >> 4, z = cz << 4 | i & 15;
            if (where.areaAt(dimension, x, z) == null) continue;
            Column column = read(mc, mc.level, chunk, x, z, band);
            boolean empty = true;
            for (int layer = 0; layer < Column.LAYERS; layer++) {
                var texture = column.textures()[layer];
                hash = (hash ^ (texture == null ? 0 : (long) texture.key().hashCode() << 16 | column.heights()[layer] & 0xFFFF)) * 0x100000001b3L;
                empty &= texture == null;
            }
            if (!empty) items[n++] = new Outbox.Item(dimension, x, z, column, now, true);
        }
        sent.put(key, new Sent(hash, now));
        if (before != null && before.hash == hash) return;
        for (int i = 0; i < n; i++) outbox.offer(items[i]);
    }

    /**
     * One column of a band: the floors of the caves in it, the highest first, each as seen from above (water and plants with
     * what lies under them), as many as fit into the three places. Only what lies under rock counts, so nothing of the surface
     * shows; solid rock stays empty.
     */
    private static Column read(Minecraft mc, ClientLevel level, LevelChunk chunk, int x, int z, int band) {
        int low = Math.max(level.getMinY(), Caves.low(band)), high = Caves.high(band);
        int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Column out = Column.empty();
        boolean covered = false, inFluid = false;
        int open = 0, start = 0, filled = 0;
        for (int y = surface; y >= low && filled < Column.LAYERS; y--) {
            var state = chunk.getBlockState(pos.set(x, y, z));
            if (state.isAir() || !state.getFluidState().isEmpty()) {
                if (inFluid) continue;
                if (open == 0) start = y;
                if (++open < 2 || !covered) continue;
                Column floor = ChangeWatcher.column(mc, level, chunk, x, z, true, start, low);
                if (floor.textures()[Column.LAYERS - 1] == null) break; // the ground lies in a lower band
                int ground = floor.heights()[Column.LAYERS - 1];
                if (ground <= high) filled = append(out, filled, floor);
                // A lake of lava is a floor itself: nothing more is looked for before its bottom.
                inFluid = !chunk.getBlockState(pos.set(x, ground, z)).getFluidState().isEmpty();
                y = ground;
                open = 0;
            } else {
                open = 0;
                inFluid = false;
                if (ChangeWatcher.rock(state)) covered = true;
            }
        }
        return out;
    }

    /** Puts a floor behind those already there, if all of it fits. */
    private static int append(Column out, int filled, Column floor) {
        int need = 0;
        for (var texture : floor.textures()) if (texture != null) need++;
        if (filled + need > Column.LAYERS) return filled;
        for (int l = 0; l < Column.LAYERS; l++) {
            if (floor.textures()[l] == null) continue;
            out.textures()[filled] = floor.textures()[l];
            out.heights()[filled] = floor.heights()[l];
            out.colors()[filled] = floor.colors()[l];
            filled++;
        }
        return filled;
    }
}
