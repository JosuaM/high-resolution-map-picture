package io.github.josuam.highresmap.share;

import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.share.core.Look;
import io.github.josuam.highresmap.share.core.Outbox;
import io.github.josuam.highresmap.share.core.Reconciler;
import io.github.josuam.highresmap.share.core.Sender;
import io.github.josuam.highresmap.share.core.Worlds;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The game's side of {@link Reconciler}: looks at every chunk that gets loaded and takes a picture of it, without ever asking
 * anything of the player, and hands the ones the map server wants to the outbox. What was only flown past is sent too: the
 * picture stays when the chunk is gone. Game thread only. Looking gets a small slice of a tick and no more, so the game never
 * notices; what is sent goes into the background lane of the outbox, which is paced separately.
 */
final class MapSync {
    /** Part of every chunk's hash, see {@link #hash}. */
    private static final long FORMAT = 2;
    /** Mixed into the hash of blocks that only show since 0.7.1: only chunks with such a block count as different once. */
    private static final int SHOWN_SINCE_071 = 0x5bd1e995;
    /** Mixed into the hash of blocks in another than their usual state: they only show as they look since 0.7.2. */
    private static final int SHOWN_SINCE_072 = 0x1b873593;
    /** How far around the player chunks are looked at again and again. Every chunk is looked at once anyway, when it is loaded. */
    private static final int RADIUS_MIN = 4, RADIUS_MAX = 12;
    /** Per tick at least this many chunks are looked at, more as long as the slice of time lasts. */
    private static final int NEW_MIN = 4, NEW_MAX = 32, AGAIN_MIN = 2, AGAIN_MAX = 24, SENDS_MAX = 4;
    private static final long NEW_NANOS = 3_000_000, AGAIN_NANOS = 500_000;
    /** How many columns the background lane holds at most: the rest waits packed. */
    private static final int HAND_OVER = 4000;
    private static final long DELIVERY_CHECK_MS = 1000;
    private static final int ON_THE_WAY_SECONDS = 15;
    private static final int[][] AROUND = around();
    /** How many entries of AROUND lie within each radius. */
    private static final int[] WITHIN = within();

    /** Per dimension what was seen and may not be on the map yet. */
    private static final Map<String, Reconciler> stock = new LinkedHashMap<>();
    /** Per dimension the chunks the map server asked for and that are not in the outbox yet. */
    private static final Map<String, LinkedHashSet<Long>> toSend = new LinkedHashMap<>();
    /** Chunks that were loaded, or got a neighbour, and have not been looked at since. */
    private static final LinkedHashSet<Long> fresh = new LinkedHashSet<>();
    private static ClientLevel freshLevel;
    /** By name and properties, not by the game's numbers: every player must get the same hash for the same blocks. */
    private static final Map<BlockState, Integer> stateHashes = new IdentityHashMap<>();
    /** The level being shared, {@code null} while none is. */
    private static ClientLevel level;
    private static String dimension;
    private static Worlds.World where;
    private static String askedDimension;
    private static int connection, next;
    /** Parts the map server refused and columns the outbox gave up, as last seen. */
    private static int trouble;
    private static long deliveryCheckAt;

    private MapSync() {}

    static void register() {
        ClientChunkEvents.CHUNK_LOAD.register(MapSync::loaded);
        ClientChunkEvents.CHUNK_UNLOAD.register(MapSync::unloading);
    }

    private static void loaded(ClientLevel world, LevelChunk chunk) {
        if (world != freshLevel) {
            fresh.clear();
            freshLevel = world;
        }
        int cx = chunk.getPos().getMinBlockX() >> 4, cz = chunk.getPos().getMinBlockZ() >> 4;
        Reconciler here = world == level ? of(dimension) : null;
        // Replaced by the server: it counts as new.
        if (here != null) here.detach(Reconciler.key(cx, cz));
        // Mini: nothing is compared in the background.
        if (Settings.mini) {
            fresh.clear();
            return;
        }
        for (int x = cx - 1; x <= cx + 1; x++) {
            for (int z = cz - 1; z <= cz + 1; z++) {
                long key = Reconciler.key(x, z);
                // Only what is there: a neighbour that never comes would stay in the list for ever.
                if ((x != cx || z != cz) && world.getChunk(x, z, ChunkStatus.FULL, false) == null) continue;
                if (here == null || !here.watched(key)) fresh.add(key);
            }
        }
    }

    /** Right before a chunk goes: the last chance for one that was not looked at yet. */
    private static void unloading(ClientLevel world, LevelChunk chunk) {
        int cx = chunk.getPos().getMinBlockX() >> 4, cz = chunk.getPos().getMinBlockZ() >> 4;
        long key = Reconciler.key(cx, cz);
        boolean missed = fresh.remove(key);
        if (world != level) return;
        if (missed && !Settings.mini && ChangeWatcher.watching() && surrounded(cx, cz)) look(Minecraft.getInstance(), chunk, cx, cz, System.currentTimeMillis());
        of(dimension).detach(key);
    }

    /** A column of the level being shared goes out live. */
    static void changed(ClientLevel world, int x, int z) {
        if (world != level) return;
        of(dimension).changed(Reconciler.key(x >> 4, z >> 4), (x & 15) << 4 | z & 15);
    }

    static void reset() {
        stock.clear();
        toSend.clear();
        fresh.clear();
        freshLevel = null;
        connection = 0;
        level = null;
        askedDimension = null;
        deliveryCheckAt = 0;
    }

    /** Everything that waits, to put it aside. */
    static Map<String, List<Reconciler.Kept>> kept() {
        Map<String, List<Reconciler.Kept>> kept = new LinkedHashMap<>();
        stock.forEach((name, chunks) -> kept.put(name, chunks.kept()));
        return kept;
    }

    static void restore(Map<String, List<Reconciler.Kept>> kept) {
        kept.forEach((name, chunks) -> chunks.forEach(of(name)::restore));
    }

    /** How many chunks still wait to be compared or sent. */
    static int waiting() {
        return stock.values().stream().mapToInt(Reconciler::waiting).sum();
    }

    static void answer(JsonObject answer) {
        if (askedDimension == null) return;
        List<Long> wanted = of(askedDimension).answer(answer, System.currentTimeMillis());
        toSend.computeIfAbsent(askedDimension, name -> new LinkedHashSet<>()).addAll(wanted);
    }

    static void tick(Minecraft mc, Sender sender, Outbox outbox, Worlds.World shared, int now) {
        if (mc.player == null || mc.level == null || !ChangeWatcher.watching()) return;
        if (mc.level != level) {
            stock.values().forEach(Reconciler::detachAll);
            level = mc.level;
            dimension = ChangeWatcher.dimension(level);
            loadedAlready(mc);
        }
        where = shared;
        long time = System.currentTimeMillis();
        lookAround(mc, time);
        if (now == 0) return;
        if (now != connection) {
            connection = now;
            toSend.clear();
            askedDimension = null;
            stock.values().forEach(Reconciler::reconnect);
            trouble = sender.refused() + outbox.lost();
        }
        // No more on their way than can go out within half the time the map server keeps them for us.
        int room = outbox.backgroundPerSecond() * ON_THE_WAY_SECONDS / Look.COLUMNS;
        for (Reconciler chunks : stock.values()) {
            chunks.room(room);
            chunks.ages(sender.aging());
        }
        handOver(outbox, time);
        if (time >= deliveryCheckAt) {
            deliveryCheckAt = time + DELIVERY_CHECK_MS;
            if (sender.refused() + outbox.lost() != trouble) {
                trouble = sender.refused() + outbox.lost();
                stock.values().forEach(chunks -> chunks.failed(time));
                toSend.clear();
            } else {
                tellDelivered(sender, outbox);
            }
        }
        ask(mc, sender, time);
    }

    /** Sharing began (again) in the middle of a world: nobody reports the chunks that are there already, also the far ones. */
    private static void loadedAlready(Minecraft mc) {
        if (level != freshLevel) {
            fresh.clear();
            freshLevel = level;
        }
        int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4, radius = mc.options.getEffectiveRenderDistance() + 1;
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                if (level.getChunk(x, z, ChunkStatus.FULL, false) != null) fresh.add(Reconciler.key(x, z));
            }
        }
    }

    private static Reconciler of(String name) {
        return stock.computeIfAbsent(name, n -> new Reconciler());
    }

    /** First the chunks that are new, then round and round those near the player, for what changed in them. */
    private static void lookAround(Minecraft mc, long time) {
        long until = System.nanoTime() + NEW_NANOS;
        Iterator<Long> it = fresh.iterator();
        for (int n = 0; n < NEW_MAX && it.hasNext() && (n < NEW_MIN || System.nanoTime() < until); n++) {
            long key = it.next();
            it.remove();
            int x = (int) (key >> 32), z = (int) key;
            // One without all its neighbours comes back when the next of them is loaded.
            if (level.getChunk(x, z, ChunkStatus.FULL, false) instanceof LevelChunk chunk && surrounded(x, z)) look(mc, chunk, x, z, time);
        }
        int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
        int radius = Math.max(RADIUS_MIN, Math.min(RADIUS_MAX, mc.options.getEffectiveRenderDistance()));
        int around = WITHIN[radius];
        until = System.nanoTime() + AGAIN_NANOS;
        for (int n = 0; n < AGAIN_MAX && (n < AGAIN_MIN || System.nanoTime() < until); n++) {
            int[] offset = AROUND[next = (next + 1) % around];
            int x = cx + offset[0], z = cz + offset[1];
            if (level.getChunk(x, z, ChunkStatus.FULL, false) instanceof LevelChunk chunk && surrounded(x, z)) look(mc, chunk, x, z, time);
        }
    }

    private static void look(Minecraft mc, LevelChunk chunk, int x, int z, long time) {
        if (!where.touchesChunk(dimension, x, z)) return;
        of(dimension).seen(Reconciler.key(x, z), hash(chunk, x, z), time, () -> Look.pack(ChangeWatcher.readChunk(mc, level, chunk, x, z, dimension, where)));
    }

    /** Puts wanted chunks into the background lane, those of the dimension the player is in first. */
    private static void handOver(Outbox outbox, long time) {
        List<String> names = new ArrayList<>(toSend.keySet());
        if (names.remove(dimension)) names.add(0, dimension);
        int sends = 0;
        for (String name : names) {
            Reconciler chunks = of(name);
            for (Iterator<Long> it = toSend.get(name).iterator(); it.hasNext();) {
                if (sends == SENDS_MAX || outbox.backgroundSize() >= HAND_OVER || outbox.size() > Outbox.LIMIT - Look.COLUMNS) return;
                long key = it.next();
                it.remove();
                if (!chunks.wanted(key)) continue;
                byte[] look = chunks.look(key);
                if (look == null) {
                    chunks.drop(key);
                    continue;
                }
                sends++;
                for (Outbox.Item item : Look.unpack(look, chunks.skip(key), name, (int) (key >> 32), (int) key, time)) {
                    if (where.areaAt(name, item.x(), item.z()) != null) outbox.offer(item);
                }
            }
        }
    }

    private static void ask(Minecraft mc, Sender sender, long time) {
        if (askedDimension != null && of(askedDimension).awaiting(time)) return;
        List<String> names = new ArrayList<>(stock.keySet());
        if (names.remove(dimension)) names.add(0, dimension);
        int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
        for (String name : names) {
            String question = of(name).ask(name, time, cx, cz);
            if (question == null) continue;
            askedDimension = name;
            sender.tell(question);
            return;
        }
    }

    /**
     * Whether all chunks around this one are loaded. Biome colours are blended across chunk borders, and a chunk that is not
     * there counts as plains: read at the edge of what is loaded, grass and water would get the wrong colour for good.
     */
    private static boolean surrounded(int cx, int cz) {
        for (int x = cx - 1; x <= cx + 1; x++) {
            for (int z = cz - 1; z <= cz + 1; z++) {
                if ((x != cx || z != cz) && level.getChunk(x, z, ChunkStatus.FULL, false) == null) return false;
            }
        }
        return true;
    }

    /** Chunks that have left the outbox with a part the map server has answered: the map is told they are complete. */
    private static void tellDelivered(Sender sender, Outbox outbox) {
        if (!sender.idle()) return;
        Map<String, Set<Long>> inOutbox = new HashMap<>();
        stock.forEach((name, chunks) -> { if (chunks.uploading()) inOutbox.put(name, outbox.chunksWaiting(name)); });
        // Asked again: the sender may just have taken a part out of the outbox, and that one has not arrived yet.
        if (!sender.idle()) return;
        inOutbox.forEach((name, waiting) -> {
            Reconciler chunks = of(name);
            Set<Long> queued = toSend.getOrDefault(name, new LinkedHashSet<>());
            List<Long> done = new ArrayList<>();
            for (long key : chunks.inFlight()) if (!waiting.contains(key) && !queued.contains(key)) done.add(key);
            if (!done.isEmpty()) sender.tell(chunks.finished(done));
        });
    }

    /** What the chunk looks like from above, as a short number: per column the blocks down to the first one that hides the rest. */
    private static String hash(LevelChunk chunk, int cx, int cz) {
        // Raised when what travels for a block changes, so that every chunk counts as different once and is sent anew
        // (0.7.0: block names instead of the pictures of the player's resource pack).
        long hash = 0xcbf29ce484222325L ^ FORMAT;
        int minY = level.getMinY(), maxY = minY + level.getHeight() - 1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                BlockState above = null;
                int counted = 0;
                // A cave area (the owner's exception) looks only between its two heights, with the rock over the cave taken off.
                Worlds.Area area = where.areaAt(dimension, cx << 4 | x, cz << 4 | z);
                int top = Math.min(maxY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z)), low = minY;
                if (area != null && area.sliced()) {
                    low = Math.max(minY, area.yMin());
                    top = ChangeWatcher.caveTop(chunk, cx << 4 | x, cz << 4 | z, low, Math.min(maxY, area.yMax()));
                    hash = (hash ^ ((long) area.yMin() * 31 + area.yMax())) * 0x100000001b3L;
                }
                for (int y = top; y >= low && counted < 6; y--) {
                    BlockState state = chunk.getBlockState(pos.set(cx << 4 | x, y, cz << 4 | z));
                    if (state.isAir() || state == above) continue;
                    above = state;
                    counted++;
                    boolean leaves = state.is(BlockTags.LEAVES);
                    // Leaves keep a distance to their tree that changes without anything looking different.
                    int what = leaves ? state.getBlock().toString().hashCode() : stateHashes.computeIfAbsent(state, MapSync::hash);
                    hash = (hash ^ ((long) what << 32 | y & 0xFFFFFFFFL)) * 0x100000001b3L;
                    if (leaves || state.canOcclude()) break;
                }
                hash = (hash ^ 0xFF) * 0x100000001b3L;
            }
        }
        return String.format("%016x", hash == 0 ? 1 : hash);
    }

    /**
     * A state that looks just like the usual one counts as the usual one: the age of cactus and sugar cane, for example, keeps
     * changing without anything to see, and every visit would send the whole chunk again.
     */
    private static int hash(BlockState state) {
        BlockState shown = ChangeWatcher.looksUsual(state) ? state.getBlock().defaultBlockState() : state;
        return shown.toString().hashCode() ^ (BlockLooks.shownSince071(shown) ? SHOWN_SINCE_071 : 0)
                ^ (shown != shown.getBlock().defaultBlockState() ? SHOWN_SINCE_072 : 0);
    }

    /** All chunk offsets within the largest radius, nearest ring first. */
    private static int[][] around() {
        List<int[]> offsets = new ArrayList<>();
        for (int ring = 0; ring <= RADIUS_MAX; ring++) {
            for (int x = -ring; x <= ring; x++) {
                for (int z = -ring; z <= ring; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) == ring) offsets.add(new int[] {x, z});
                }
            }
        }
        return offsets.toArray(int[][]::new);
    }

    private static int[] within() {
        int[] counts = new int[RADIUS_MAX + 1];
        for (int radius = 0; radius <= RADIUS_MAX; radius++) counts[radius] = (2 * radius + 1) * (2 * radius + 1);
        return counts;
    }
}
