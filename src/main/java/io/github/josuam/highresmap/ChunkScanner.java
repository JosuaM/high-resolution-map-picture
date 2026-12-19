package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ChunkTimes;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.core.Region;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Remembers what you see from above while you play. Newly loaded chunks are read right away; chunks near the player are read
 * again in turn (so that new buildings reach the map). Each game tick has a small time budget.
 */
final class ChunkScanner {
    private static final long BUDGET_IDLE = 1_000_000L;   // 1 ms per tick for the quiet re-check
    private static final long BUDGET_NEW = 2_500_000L;    // 2.5 ms per tick while new chunks are waiting
    private static final long BUDGET_BACKLOG = 6_000_000L; // 6 ms per tick on a large backlog (e.g. after teleporting)
    private static final int BACKLOG_FROM = 24;           // this many waiting chunks count as a backlog
    private static final int REFRESH_RADIUS = 32;         // chunks around the player that are checked for changes all the time
    private static final int REFRESH_INTERVAL = 100;      // rebuild the list every 5 seconds
    private static final int FULL_READ_AFTER_TICKS = 3600; // read a chunk completely again at least every 3 minutes
    private static final int NEAR_RADIUS = 2;             // the chunks around the player, where you build
    private static final int NEAR_INTERVAL = 20;          // they are checked every second, so that a new block is noticed at once

    private final MapStore store;
    private final PaletteBuilder palette;
    private final ArrayDeque<ChunkPos> queue = new ArrayDeque<>();
    private final Set<Long> queued = new HashSet<>();
    private List<ChunkPos> refreshList = new ArrayList<>();
    private int refreshPos;
    private ChunkPos listCenter;
    private int lastListBuild;
    /** Per chunk: fingerprint of the surface at the last read and the tick of that read. Game thread only. */
    private final Map<Long, long[]> state = new HashMap<>();
    /** Chunks whose biome colours were read while a neighbour was still missing; they are read again once all are there. */
    private final Set<Long> untinted = new HashSet<>();
    private int ticks;
    private String dimension = "";
    /** The recorded layers of the current dimension: one, or roof and ground below a height (dimensions with a ceiling). */
    private List<String> layers = List.of();
    private long scanned;
    private int reportedErrors;

    /** Hears about changed chunks for the website. */
    private final WebQueue web;

    private final ChunkTimes times;

    ChunkScanner(MapStore store, ChunkTimes times, WebQueue web) {
        this.times = times;
        this.web = web;
        this.store = store;
        this.palette = new PaletteBuilder(store);
    }

    long scannedChunks() { return scanned; }

    String dimension() { return dimension; }

    /** Called every tick: notices a change of dimension, or of the height chosen for the layer below the ceiling. */
    void dimensionChanged(ClientLevel level) {
        String dim = level.dimension().identifier().toString();
        List<String> wanted = level.dimensionType().hasCeiling()
                ? List.of(Names.roofLayer(dim), Names.belowLayer(dim, Settings.netherY))
                : List.of(MapStore.folderName(dim));
        if (dim.equals(dimension) && wanted.equals(layers)) return;
        dimension = dim;
        layers = wanted;
        if (level.dimensionType().hasCeiling()) adoptOldGround(dim, wanted.get(1));
        queue.clear();
        queued.clear();
        refreshList = new ArrayList<>();
        refreshPos = 0;
        ticks = 0;
        lastListBuild = 0;
        listCenter = null;
        state.clear();
        untinted.clear();
    }

    /** Before version 0.4.0 there was one layer below the ceiling; it becomes the layer below the chosen height. */
    private void adoptOldGround(String dim, String below) {
        Path old = store.root().resolve(MapStore.folderName(dim)), now = store.root().resolve(below);
        try {
            if (Files.isDirectory(old) && !Files.exists(now)) Files.move(old, now);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not move the old map of {}", dim, e);
        }
    }

    void chunkLoaded(ChunkPos pos) {
        state.remove(pos.pack()); // a freshly loaded chunk is always read completely
        if (queued.add(pos.pack())) queue.add(pos);
    }

    /**
     * Called once per game tick. New chunks come first (with more time on a large backlog); the rest of the budget is used to
     * check in turn whether the loaded chunks have changed. Unchanged chunks cost almost nothing.
     */
    void tick(Minecraft mc, ClientLevel level) {
        if (mc.player == null) return;
        ticks++;
        ChunkPos here = mc.player.chunkPosition();
        boolean listDone = refreshPos >= refreshList.size();
        boolean movedAway = listCenter == null || Math.abs(here.x() - listCenter.x()) >= 4 || Math.abs(here.z() - listCenter.z()) >= 4;
        // A new round only starts after a pause; whoever walked far gets a list around the new place right away.
        if (movedAway || (listDone && ticks - lastListBuild >= REFRESH_INTERVAL) || ticks - lastListBuild >= 6 * REFRESH_INTERVAL) buildRefreshList(mc, level);

        long start = System.nanoTime();
        long budget = queue.size() >= BACKLOG_FROM ? BUDGET_BACKLOG : queue.isEmpty() ? BUDGET_IDLE : BUDGET_NEW;
        long end = start + budget;
        while (System.nanoTime() < end && !queue.isEmpty()) {
            ChunkPos p = queue.poll();
            queued.remove(p.pack());
            safeRead(mc, level, p, true);
        }
        if (ticks % NEAR_INTERVAL == 0) {
            for (int dz = -NEAR_RADIUS; dz <= NEAR_RADIUS; dz++) {
                for (int dx = -NEAR_RADIUS; dx <= NEAR_RADIUS; dx++) {
                    if (System.nanoTime() < end + BUDGET_IDLE) safeRead(mc, level, new ChunkPos(here.x() + dx, here.z() + dz), false);
                }
            }
        }
        // Use the rest of the budget to re-check in turn (near before far).
        while (System.nanoTime() < end && refreshPos < refreshList.size()) {
            safeRead(mc, level, refreshList.get(refreshPos++), false);
        }
    }

    /** An error in one chunk must never crash the game tick (and with it the game). */
    private void safeRead(Minecraft mc, ClientLevel level, ChunkPos p, boolean fresh) {
        try {
            readChunk(mc, level, p, fresh);
        } catch (RuntimeException e) {
            if (reportedErrors++ < 5) HighResMapClient.LOG.warn("Could not scan chunk {}", p, e);
        }
    }

    private void buildRefreshList(Minecraft mc, ClientLevel level) {
        ChunkPos center = mc.player.chunkPosition();
        List<ChunkPos> list = new ArrayList<>();
        Set<Long> present = new HashSet<>();
        for (int dz = -REFRESH_RADIUS; dz <= REFRESH_RADIUS; dz++) {
            for (int dx = -REFRESH_RADIUS; dx <= REFRESH_RADIUS; dx++) {
                ChunkPos p = new ChunkPos(center.x() + dx, center.z() + dz);
                ChunkAccess c = level.getChunk(p.x(), p.z(), ChunkStatus.FULL, false);
                if (c instanceof LevelChunk) { list.add(p); present.add(p.pack()); }
            }
        }
        list.sort(Comparator.comparingInt(p -> (p.x() - center.x()) * (p.x() - center.x()) + (p.z() - center.z()) * (p.z() - center.z())));
        state.keySet().retainAll(present); // forget unloaded chunks
        untinted.retainAll(present);
        refreshList = list;
        refreshPos = 0;
        listCenter = center;
        lastListBuild = ticks;
    }

    private void readChunk(Minecraft mc, ClientLevel level, ChunkPos p, boolean fresh) {
        ChunkAccess access = level.getChunk(p.x(), p.z(), ChunkStatus.FULL, false);
        if (!(access instanceof LevelChunk chunk)) return;
        int minY = level.getMinY();
        int maxY = minY + level.getHeight() - 1;
        long[] previous = state.get(p.pack());
        // Near a neighbour that has not arrived yet the biome is unknown (it would count as plains).
        boolean surrounded = surrounded(level, p);
        boolean repaint = surrounded && untinted.contains(p.pack());
        boolean full = previous == null || fresh || repaint || ticks - previous[0] > FULL_READ_AFTER_TICKS;
        boolean recompute = previous == null || fresh || repaint;
        long[] now = new long[layers.size() + 1];
        now[0] = full ? ticks : previous[0];
        boolean read = false;
        for (int n = 0; n < layers.size(); n++) {
            Integer below = Names.belowY(layers.get(n));
            int upperLimit = below == null ? maxY : Math.min(maxY, below);
            now[n + 1] = readLayer(mc, level, chunk, p, layers.get(n), upperLimit, minY, maxY, full, previous == null ? null : previous[n + 1], recompute, surrounded);
            if (full || previous == null || previous[n + 1] != now[n + 1]) read = true;
        }
        state.put(p.pack(), now);
        if (surrounded) untinted.remove(p.pack());
        else if (recompute) untinted.add(p.pack());
        if (read) scanned++;
    }

    private static boolean surrounded(ClientLevel level, ChunkPos p) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx != 0 || dz != 0) && !(level.getChunk(p.x() + dx, p.z() + dz, ChunkStatus.FULL, false) instanceof LevelChunk)) return false;
            }
        }
        return true;
    }

    /** Reads one layer of a chunk (unless its surface is unchanged) and returns the fingerprint of its surface. */
    private long readLayer(Minecraft mc, ClientLevel level, LevelChunk chunk, ChunkPos p, String layerId, int upperLimit, int minY, int maxY,
            boolean full, Long before, boolean recomputeTints, boolean surrounded) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // Colours come from the biome itself, unblended; the renderer blends them (see core/Tints).
        BlockAndTintGetter biomeColors = BiomeColors.of(level, p, surrounded);

        // An area with a height range (set by the owner of the map, not the usual rule) is a cross-section: only the blocks from its
        // lower to its upper height count, as if the roof above were taken off.
        int[] cut = Settings.slice(HighResMapClient.worldKey(), layerId, p.x(), p.z());
        if (cut != null) {
            upperLimit = Math.min(upperLimit, cut[1]);
            minY = Math.max(minY, cut[0]);
        }

        // Quick check: same surface (height and top block per column) as at the last read? Then nothing has changed.
        // In a cross-section the first block below the upper height counts instead (what is above is cut away).
        long fingerprint = 1125899906842597L;
        if (cut != null) fingerprint = fingerprint * 31 + cut[0] * 1000L + cut[1];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int start = Math.min(upperLimit, Math.min(maxY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz)));
                int top = Math.max(minY, start - 1);
                pos.set(p.x() * 16 + lx, top, p.z() * 16 + lz);
                BlockState first = chunk.getBlockState(pos);
                if (cut != null) {
                    while (top > minY && first.isAir()) {
                        pos.setY(--top);
                        first = chunk.getBlockState(pos);
                    }
                    fingerprint = fingerprint * 31 + top;
                } else {
                    fingerprint = fingerprint * 31 + start;
                }
                fingerprint = fingerprint * 31 + first.hashCode();
            }
        }
        Region region = store.region(layerId, Math.floorDiv(p.x(), 32), Math.floorDiv(p.z(), 32), true);
        times.mark(layerId, region, p.x(), p.z(), System.currentTimeMillis() / 1000);
        if (!full && before != null && before == fingerprint) return fingerprint;

        // A chunk that is already on the map keeps its tints (biomes do not change) as long as block and height are the same.
        // Tinting by biome is the most expensive step. A freshly loaded chunk recomputes everything, but only once all neighbours
        // are there: at the edge of the view the biome is only a guess and would replace a correct colour.
        short[] ids = new short[Region.LAYERS];
        short[] heights = new short[Region.LAYERS];
        int[] tints = new int[Region.LAYERS];
        boolean blocksChanged = false;
        long[] columns = new long[4]; // which of the 256 columns changed: bit z * 16 + x
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int wx = p.x() * 16 + lx, wz = p.z() * 16 + lz;
                int idx = Region.index(wx, wz);
                Arrays.fill(ids, (short) 0);
                Arrays.fill(heights, (short) 0);
                Arrays.fill(tints, 0);
                // WORLD_SURFACE is the first free height above the topmost block.
                int start = Math.min(upperLimit, Math.min(maxY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz)));
                int seeThrough = 0;
                for (int y = start; y >= minY; y--) {
                    pos.set(wx, y, wz);
                    BlockState blockState = chunk.getBlockState(pos);
                    PaletteBuilder.Info info = palette.info(mc, blockState);
                    if (info == null) continue;
                    int layer;
                    if (info.opaque()) {
                        layer = Region.LAYERS - 1;
                    } else {
                        if (seeThrough >= Region.LAYERS - 1) continue;
                        // Water under water (and the same plant twice in a row) only counts once.
                        if (seeThrough > 0 && ids[seeThrough - 1] == info.paletteId()) continue;
                        layer = seeThrough;
                    }
                    int tint;
                    if (info.tint() == null) {
                        tint = 0xFFFFFF;
                    } else if (!(recomputeTints && surrounded) && region.paletteId[layer][idx] == info.paletteId() && region.height[layer][idx] == y) {
                        tint = region.tint[layer][idx];
                    } else {
                        tint = info.tint().colorInWorld(blockState, biomeColors, pos) & 0xFFFFFF;
                    }
                    ids[layer] = (short) info.paletteId();
                    heights[layer] = (short) y;
                    tints[layer] = tint;
                    if (info.opaque()) break;
                    seeThrough++;
                }
                // Only other blocks or heights are news for the website; a new shade of grass is not.
                if (region.blocksDiffer(idx, ids, heights)) {
                    blocksChanged = true;
                    columns[lz >> 2] |= 1L << ((lz & 3) * 16 + lx);
                }
                region.set(idx, ids, heights, tints);
            }
        }
        if (blocksChanged && web != null) web.add(Website.areas(), layerId, p.x(), p.z(), columns);
        return fingerprint;
    }
}
