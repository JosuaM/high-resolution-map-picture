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
 * The shared cave map: only while you are underground yourself, only the level you are in and only the few chunks around you
 * are looked at, one chunk at a time, and a chunk goes out again only when something in it has changed. Game thread only.
 */
public final class CaveWatcher {
    private static final int RADIUS = 2, EVERY_TICKS = 5, KEPT = 4096;
    private static final long AGAIN_MS = 30_000;

    private record Key(int x, int z, int level) {}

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

    /** The level you are underground in, {@code -1} in daylight, outside the overworld or above the highest level. */
    public static int level(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || !ChangeWatcher.dimension(level).equals("overworld")) return -1;
        BlockPos head = mc.player.blockPosition().above();
        if (level.getBrightness(LightLayer.SKY, head) > 0) return -1;
        return Caves.level(mc.player.getBlockY());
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
        int level = level(mc);
        if (level < 0 || outbox.size() > Outbox.LIMIT / 2) return;
        int side = 2 * RADIUS + 1;
        next = (next + 1) % (side * side);
        int cx = (mc.player.getBlockX() >> 4) + next % side - RADIUS, cz = (mc.player.getBlockZ() >> 4) + next / side - RADIUS;
        String dimension = Caves.dimension(level);
        if (!where.touchesChunk(dimension, cx, cz)) return;
        if (!(mc.level.getChunk(cx, cz, ChunkStatus.FULL, false) instanceof LevelChunk chunk)) return;
        Key key = new Key(cx, cz, level);
        long now = System.currentTimeMillis();
        Sent before = sent.get(key);
        if (before != null && now - before.at < AGAIN_MS) return;
        Outbox.Item[] items = new Outbox.Item[256];
        int n = 0;
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < 256; i++) {
            int x = cx << 4 | i >> 4, z = cz << 4 | i & 15;
            if (where.areaAt(dimension, x, z) == null) continue;
            Column column = read(mc, mc.level, chunk, x, z, level);
            boolean empty = true;
            for (int layer = 0; layer < Column.LAYERS; layer++) {
                var texture = column.textures()[layer];
                hash = (hash ^ (texture == null ? 0 : (long) texture.key().hashCode() << 16 | column.heights()[layer] & 0xFFFF)) * 0x100000001b3L;
                empty &= texture == null;
            }
            if (!empty) items[n++] = new Outbox.Item(dimension, x, z, column, now, true);
        }
        if (before != null && before.hash == hash) {
            sent.put(key, new Sent(hash, now));
            return;
        }
        sent.put(key, new Sent(hash, now));
        for (int i = 0; i < n; i++) outbox.offer(items[i]);
    }

    /**
     * One column of a level: the floor of the highest cave that reaches into it. Only what lies under rock counts, so nothing
     * of the surface shows; solid rock stays empty.
     */
    private static Column read(Minecraft mc, ClientLevel level, LevelChunk chunk, int x, int z, int caveLevel) {
        int low = Math.max(level.getMinY(), Caves.low(caveLevel)), high = Caves.high(caveLevel);
        int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean covered = false;
        int open = 0, start = 0;
        for (int y = surface; y >= low; y--) {
            var state = chunk.getBlockState(pos.set(x, y, z));
            if (state.isAir() || !state.getFluidState().isEmpty()) {
                if (open == 0) start = y;
                if (++open >= 2 && covered && y <= high) return ChangeWatcher.column(mc, level, chunk, x, z, true, Math.min(start, high), low);
            } else {
                open = 0;
                if (ChangeWatcher.rock(state)) covered = true;
            }
        }
        return Column.empty();
    }
}
