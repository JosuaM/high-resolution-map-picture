package io.github.josuam.milosmap.share;

import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.share.core.Column;
import io.github.josuam.milosmap.share.core.Look;
import io.github.josuam.milosmap.share.core.Outbox;
import io.github.josuam.milosmap.share.core.Worlds;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Notices columns whose look from above changes. Right before a block changes, the column is remembered as it was; shortly
 * after, it is looked at again, and only if something visible from above is different it goes into the outbox. Digging
 * underground therefore sends nothing. What changed while nobody was watching is found by {@link MapSync}. Game thread only.
 */
public final class ChangeWatcher {
    private static final long QUIET_MS = 250, LATEST_MS = 1500;
    private static final int LIMIT = 20_000, PER_TICK = 512;
    /** So many blocks of air under rock count as the cave one wants to see. */
    private static final int CAVE_AIR = 5;
    /** What a mountain is made of. Built roofs (planks, bricks, wool, sandstone …) are none of these and are never taken off. */
    private static final Set<Block> ROCK = Set.of(Blocks.STONE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE, Blocks.DEEPSLATE, Blocks.TUFF,
            Blocks.CALCITE, Blocks.DRIPSTONE_BLOCK, Blocks.SMOOTH_BASALT, Blocks.GRAVEL, Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.ROOTED_DIRT,
            Blocks.GRASS_BLOCK, Blocks.PODZOL, Blocks.MOSS_BLOCK, Blocks.SNOW_BLOCK, Blocks.POWDER_SNOW, Blocks.ICE, Blocks.PACKED_ICE, Blocks.BLUE_ICE);

    private static final class Pending {
        final long before, first;
        long last;

        Pending(long before, long now) {
            this.before = before;
            first = last = now;
        }
    }

    private static final Map<Long, Pending> pending = new LinkedHashMap<>();
    private static BlockLooks looks = new BlockLooks();
    private static ClientLevel level;
    private static Outbox outbox;
    /** The world being shared: only columns in its areas are looked at. */
    private static Worlds.World where;
    private static boolean warned;
    private static boolean paused;

    private ChangeWatcher() {}

    /**
     * @param target where changed columns go, or {@code null} to notice nothing
     * @param world the world whose areas count
     */
    static void watch(Outbox target, Worlds.World world) {
        if (target != null && outbox == null) looks = new BlockLooks(); // the resource pack may have changed
        outbox = target;
        where = world;
        paused = false;
        if (target == null) {
            pending.clear();
            level = null;
        }
    }

    /** The areas that count right now: they change when the map server says what else it takes, or locks something. */
    static void scope(Worlds.World world) {
        where = world;
    }

    static boolean watching() {
        return outbox != null && !paused;
    }

    /**
     * While the world after a change of level is not recognised yet, nothing new is noticed. What was already noticed in the
     * world before goes into the outbox right away.
     */
    static void pause() {
        flush();
        paused = true;
    }

    static void resume() {
        paused = false;
    }

    /** Called by the mixin before a block changes in a chunk of the client's world. */
    public static void before(LevelChunk chunk, BlockPos pos) {
        if (outbox == null || paused) return;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (!mc.isSameThread() || chunk.getLevel() != mc.level) return;
            Worlds.Area area = where.areaAt(dimension(mc.level), pos.getX(), pos.getZ());
            if (area == null) return;
            if (mc.level != level) {
                flush();
                level = mc.level;
            }
            long key = (long) pos.getX() << 32 | pos.getZ() & 0xFFFFFFFFL;
            long now = System.currentTimeMillis();
            Pending known = pending.get(key);
            if (known != null) known.last = now;
            else if (pending.size() < LIMIT) pending.put(key, new Pending(fingerprint(read(mc, level, chunk, pos.getX(), pos.getZ(), false, area)), now));
        } catch (RuntimeException e) {
            warn(e);
        }
    }

    static void tick(Minecraft mc) {
        if (outbox == null || pending.isEmpty()) return;
        if (mc.level != level) {
            flush();
            return;
        }
        long now = System.currentTimeMillis();
        int done = 0;
        for (Iterator<Map.Entry<Long, Pending>> it = pending.entrySet().iterator(); it.hasNext() && done < PER_TICK;) {
            var entry = it.next();
            Pending p = entry.getValue();
            if (now - p.last < QUIET_MS && now - p.first < LATEST_MS) continue;
            it.remove();
            done++;
            look(mc, entry.getKey(), p);
        }
    }

    /**
     * Looks at everything that was noticed and not looked at yet, without waiting for it to settle: before the connection ends
     * or the level changes. The level left behind still holds its chunks.
     */
    static void flush() {
        if (outbox != null && level != null) {
            Minecraft mc = Minecraft.getInstance();
            for (var entry : pending.entrySet()) look(mc, entry.getKey(), entry.getValue());
        }
        pending.clear();
    }

    private static void look(Minecraft mc, long key, Pending p) {
        int x = (int) (key >> 32), z = (int) key;
        try {
            if (!(level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false) instanceof LevelChunk chunk)) return;
            Worlds.Area area = where.areaAt(dimension(level), x, z);
            if (area == null) return;
            if (fingerprint(read(mc, level, chunk, x, z, false, area)) == p.before) return;
            outbox.offer(new Outbox.Item(dimension(level), x, z, read(mc, level, chunk, x, z, true, area), p.first));
            MapSync.changed(level, x, z);
        } catch (RuntimeException e) {
            warn(e);
        }
    }

    /** Whether this state travels as exactly the same as the usual state of its block. Where the state decides on the tint (redstone) it does not. */
    static boolean looksUsual(BlockState state) {
        BlockState usual = state.getBlock().defaultBlockState();
        if (state == usual) return true;
        Minecraft mc = Minecraft.getInstance();
        BlockLooks.Look look = looks.of(mc, state), plain = looks.of(mc, usual);
        if (look == null || plain == null || !look.texture().equals(plain.texture())) return false;
        return look.tint() == null && plain.tint() == null || state.is(Blocks.SUGAR_CANE);
    }

    /** The columns of a chunk as they look now, {@code null} where there is nothing or the place is outside the areas. */
    static Column[] readChunk(Minecraft mc, ClientLevel level, LevelChunk chunk, int cx, int cz, String dimension, Worlds.World shared) {
        Column[] columns = new Column[Look.COLUMNS];
        try {
            for (int i = 0; i < Look.COLUMNS; i++) {
                int x = cx << 4 | i >> 4, z = cz << 4 | i & 15;
                if (shared.areaAt(dimension, x, z) == null) continue;
                Column column = read(mc, level, chunk, x, z, true, shared.areaAt(dimension, x, z));
                var textures = column.textures();
                if (textures[0] != null || textures[1] != null || textures[2] != null) columns[i] = column;
            }
        } catch (RuntimeException e) {
            warn(e);
        }
        return columns;
    }

    /** The name of the dimension on the map. A world of its own on the server (an event, for example) counts as an overworld. */
    static String dimension(ClientLevel level) {
        return switch (level.dimension().identifier().toString()) {
            case "minecraft:the_nether" -> "nether";
            case "minecraft:the_end" -> "end";
            default -> "overworld";
        };
    }

    /**
     * One column as seen from above. In a cave area ({@link Worlds.Area#sliced}) only the blocks between its two heights count, and
     * the rock over the cave is taken off ({@link #caveTop}).
     */
    static Column read(Minecraft mc, ClientLevel level, LevelChunk chunk, int x, int z, boolean colors, Worlds.Area area) {
        int minY = level.getMinY(), maxY = minY + level.getHeight() - 1;
        if (area != null && area.sliced()) {
            minY = Math.max(minY, area.yMin());
            maxY = Math.min(maxY, area.yMax());
        }
        int top = area != null && area.sliced() ? caveTop(chunk, x, z, minY, maxY)
                : Math.min(maxY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15));
        return column(mc, level, chunk, x, z, colors, top, minY);
    }

    /** The column from {@code top} down to {@code minY}, as seen from above. */
    static Column column(Minecraft mc, ClientLevel level, LevelChunk chunk, int x, int z, boolean colors, int top, int minY) {
        Column column = Column.empty();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int seeThrough = 0;
        for (int y = top; y >= minY; y--) {
            pos.set(x, y, z);
            BlockState state = chunk.getBlockState(pos);
            BlockLooks.Look look = looks.of(mc, state);
            if (look == null) continue;
            int layer;
            if (look.opaque()) {
                layer = Column.LAYERS - 1;
            } else {
                if (seeThrough >= Column.LAYERS - 1) continue;
                // Water under water (and the same plant twice in a row) only counts once.
                if (seeThrough > 0 && column.textures()[seeThrough - 1] == look.texture()) continue;
                layer = seeThrough;
            }
            column.textures()[layer] = look.texture();
            column.heights()[layer] = (short) y;
            if (colors) column.colors()[layer] = look.tint() == null ? 0xFFFFFF : look.tint().colorInWorld(state, level, pos) & 0xFFFFFF;
            if (look.opaque()) break;
            seeThrough++;
        }
        return column;
    }

    /**
     * Where a column of a cave area is looked at from: the air of the first cave (at least {@link #CAVE_AIR} blocks) that lies
     * under rock, or under anything the upper height cuts through. Without one it is the upper height or the surface, whichever
     * is lower, so open ground stays as it is.
     */
    public static int caveTop(LevelChunk chunk, int x, int z, int low, int high) {
        int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        int top = Math.min(high, surface);
        boolean covered = surface > high;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int air = 0, start = top;
        for (int y = top; y >= low; y--) {
            BlockState state = chunk.getBlockState(pos.set(x, y, z));
            if (state.isAir()) {
                if (air == 0) start = y;
                if (++air >= CAVE_AIR && covered) return start;
            } else {
                air = 0;
                if (ROCK.contains(state.getBlock())) covered = true;
            }
        }
        return top;
    }

    /** Whether a block is what mountains are made of. */
    static boolean rock(BlockState state) {
        return ROCK.contains(state.getBlock());
    }

    private static long fingerprint(Column column) {
        long hash = 1125899906842597L;
        for (int layer = 0; layer < Column.LAYERS; layer++) {
            var texture = column.textures()[layer];
            hash = (hash * 31 + (texture == null ? 0 : texture.key().hashCode())) * 31 + column.heights()[layer];
        }
        return hash;
    }

    private static void warn(RuntimeException e) {
        if (warned) return;
        warned = true;
        MilosMapClient.LOG.warn("Could not look at a changed block", e);
    }
}
