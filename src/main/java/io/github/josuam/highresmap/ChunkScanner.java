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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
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

    /** Liest Kartenkacheln von der Platte (und durch Verdrängung fällige Schreibarbeit) abseits des Spielthreads. */
    private static final ExecutorService REGION_LOADS = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "hrmp-region-load");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    private final MapStore store;
    private final PaletteBuilder palette;
    private final ArrayDeque<ChunkPos> queue = new ArrayDeque<>();
    private final Set<Long> queued = new HashSet<>();
    /** Die nahen Chunks der laufenden Sekunde, über die nächsten Ticks verteilt statt auf einmal teuer. */
    private final ArrayDeque<ChunkPos> nearQueue = new ArrayDeque<>();
    private final Set<Long> nearQueued = new HashSet<>();
    private List<ChunkPos> refreshList = new ArrayList<>();
    private int refreshPos;
    private ChunkPos listCenter;
    private int lastListBuild;
    /** Per chunk: fingerprint of the surface at the last read and the tick of that read. Game thread only. */
    private final Map<Long, long[]> state = new HashMap<>();
    /** Chunks whose biome colours were read while a neighbour was still missing; they are read again once all are there. */
    private final Set<Long> untinted = new HashSet<>();
    /** Chunks, deren Kachel gerade im Hintergrund gelesen wird; sobald sie im Speicher ist, geht es weiter. */
    private final Map<Long, ChunkPos> waitingForRegion = new HashMap<>();
    private final Set<String> loadingRegions = ConcurrentHashMap.newKeySet();
    /** Kacheln, die gerade nicht zu lesen waren, und wann es wieder versucht wird ({@link System#nanoTime}). */
    private final Map<String, Long> unreadable = new ConcurrentHashMap<>();
    private static final long READ_AGAIN_AFTER = 5_000_000_000L;
    /** Der Chunk, dessen genaues Lesen über mehrere Ticks verteilt ist; höchstens einer, damit nichts doppelt läuft. */
    private ScanWork active;
    private int ticks;
    private String dimension = "";
    /** The recorded layers of the current dimension: one, or roof and ground below a height (dimensions with a ceiling). */
    private List<String> layers = List.of();
    private long scanned;
    private int reportedErrors;

    private final ChunkTimes times;

    ChunkScanner(MapStore store, ChunkTimes times) {
        this.times = times;
        this.store = store;
        this.palette = new PaletteBuilder(store);
    }

    long scannedChunks() { return scanned; }

    String dimension() { return dimension; }

    /** Called every tick: notices a change of dimension, or of the height chosen for the layer below the ceiling. */
    void dimensionChanged(ClientLevel level) {
        String dim = level.dimension().identifier().toString();
        List<String> wanted = level.dimensionType().hasCeiling()
                ? List.of(Names.roofLayer(dim), HighResMapClient.netherLayer(dim))
                : Settings.slice ? List.of(MapStore.folderName(dim), HighResMapClient.sliceLayer(dim)) : List.of(MapStore.folderName(dim));
        if (dim.equals(dimension) && wanted.equals(layers)) return;
        dimension = dim;
        layers = wanted;
        if (level.dimensionType().hasCeiling()) adoptOldGround(dim, wanted.get(1));
        queue.clear();
        queued.clear();
        nearQueue.clear();
        nearQueued.clear();
        refreshList = new ArrayList<>();
        refreshPos = 0;
        ticks = 0;
        lastListBuild = 0;
        listCenter = null;
        state.clear();
        untinted.clear();
        waitingForRegion.clear();
        active = null;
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
        if (active != null && active.pos.pack() == pos.pack()) active = null;
        if (queued.add(pos.pack())) queue.add(pos);
    }

    /**
     * Einmal je Spieltick. Neue Chunks kommen zuerst (mit mehr Zeit bei einem großen Rückstau); mit dem Rest des Budgets
     * wird der Reihe nach geprüft, ob geladene Chunks sich geändert haben. Unveränderte Chunks kosten fast nichts. Ein geänderter
     * Chunk wird Spalte für Spalte gelesen und darf im nächsten Tick fortgesetzt werden: Ein teurer Chunk blockiert den Spielthread nicht mehr am Stück.
     */
    void tick(Minecraft mc, ClientLevel level) {
        if (mc.player == null) return;
        long tickStart = System.nanoTime();
        ticks++;
        ChunkPos here = mc.player.chunkPosition();
        boolean listDone = refreshPos >= refreshList.size();
        boolean movedAway = listCenter == null || Math.abs(here.x() - listCenter.x()) >= 4 || Math.abs(here.z() - listCenter.z()) >= 4;
        // A new round only starts after a pause; whoever walked far gets a list around the new place right away.
        if (movedAway || (listDone && ticks - lastListBuild >= REFRESH_INTERVAL) || ticks - lastListBuild >= 6 * REFRESH_INTERVAL) buildRefreshList(mc, level);

        long start = System.nanoTime();
        // Chunks, die auf ihre Kartenkachel warten, sind auch offene Arbeit: nach einem Teleport ist die Schlange lange vorher leer.
        int open = queue.size() + waitingForRegion.size();
        long budget = open >= BACKLOG_FROM ? BUDGET_BACKLOG : open == 0 ? BUDGET_IDLE : BUDGET_NEW;
        long end = start + budget;
        if (ticks % NEAR_INTERVAL == 0) {
            for (int dz = -NEAR_RADIUS; dz <= NEAR_RADIUS; dz++) {
                for (int dx = -NEAR_RADIUS; dx <= NEAR_RADIUS; dx++) {
                    ChunkPos p = new ChunkPos(here.x() + dx, here.z() + dz);
                    if (nearQueued.add(p.pack())) nearQueue.add(p);
                }
            }
        }
        boolean nothingReady = false; // die Wartenden je Tick nur einmal vergeblich durchsehen
        while (System.nanoTime() < end) {
            if (active != null) {
                try {
                    continueScan(mc, level, end);
                } catch (RuntimeException e) {
                    failed(active.pos, e);
                }
                if (active != null) break;
                continue;
            }
            if (!nothingReady && !waitingForRegion.isEmpty()) {
                ChunkPos ready = null;
                var waiting = waitingForRegion.entrySet().iterator();
                while (waiting.hasNext()) {
                    var entry = waiting.next();
                    if (regionsInMemory(entry.getValue())) {
                        ready = entry.getValue();
                        waiting.remove();
                        break;
                    }
                    preloadRegions(entry.getValue()); // after a failed read the next tick tries again
                }
                if (ready != null) {
                    safeRead(mc, level, ready, false);
                    continue;
                }
                nothingReady = true;
            }
            if (!queue.isEmpty()) {
                ChunkPos p = queue.poll();
                queued.remove(p.pack());
                safeRead(mc, level, p, true);
                continue;
            }
            if (!nearQueue.isEmpty()) {
                ChunkPos p = nearQueue.poll();
                nearQueued.remove(p.pack());
                safeRead(mc, level, p, false);
                continue;
            }
            if (refreshPos < refreshList.size()) {
                safeRead(mc, level, refreshList.get(refreshPos++), false);
                continue;
            }
            break;
        }
        Messung.scanTick(System.nanoTime() - tickStart);
    }

    /** An error in one chunk must never crash the game tick (and with it the game). */
    private void failed(ChunkPos p, RuntimeException e) {
        active = null; // denselben halb gelesenen Chunk nicht endlos neu versuchen
        if (reportedErrors++ < 5) HighResMapClient.LOG.warn("Could not scan chunk {}", p, e);
    }

    private void safeRead(Minecraft mc, ClientLevel level, ChunkPos p, boolean fresh) {
        try {
            readChunk(mc, level, p, fresh);
        } catch (RuntimeException e) {
            failed(p, e);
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

    /** Das genaue Lesen eines Chunks, über mehrere Ticks verteilt. Jede Spalte ist unabhängig; die Arrays werden nur hier wiederverwendet. */
    private static final class ScanWork {
        final ChunkPos pos;
        final long[] now;
        final boolean surrounded, recompute;
        final Region[] regions;
        final int[] upperLimits, minLimits;
        final boolean[] scanLayer;
        final BlockAndTintGetter biomeColors;
        final short[] ids = new short[Region.LAYERS];
        final short[] heights = new short[Region.LAYERS];
        final int[] tints = new int[Region.LAYERS];
        int layer, column;
        /** Höhe und durchsichtige Lagen einer halb gelesenen Spalte; erst am Spaltenende wird sie in die Region geschrieben. */
        int scanY = Integer.MIN_VALUE, seeThrough;
        long nanos, worstPiece;
        /** Der Tick der Schnellprüfung: was im selben Tick folgt, läuft ohne Pause weiter. */
        final int startedTick;

        ScanWork(ChunkPos pos, long[] now, boolean surrounded, boolean recompute, Region[] regions, int[] upperLimits, int[] minLimits,
                boolean[] scanLayer, BlockAndTintGetter biomeColors, long nanos, int startedTick) {
            this.startedTick = startedTick;
            this.pos = pos;
            this.now = now;
            this.surrounded = surrounded;
            this.recompute = recompute;
            this.regions = regions;
            this.upperLimits = upperLimits;
            this.minLimits = minLimits;
            this.scanLayer = scanLayer;
            this.biomeColors = biomeColors;
            this.nanos = nanos;
            this.worstPiece = nanos;
        }
    }

    /**
     * Der Schnellcheck eines Chunks: Er nimmt den Fingerabdruck jeder Schicht auf und merkt sich die Sichtung. Nur ein geänderter
     * (oder fälliger) Chunk wird ein {@link ScanWork}; ein unveränderter ist hier fertig und kostet einen Bruchteil einer Millisekunde.
     */
    private void readChunk(Minecraft mc, ClientLevel level, ChunkPos p, boolean fresh) {
        long chunkStart = System.nanoTime();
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
        int count = layers.size();
        int rx = Math.floorDiv(p.x(), 32), rz = Math.floorDiv(p.z(), 32);
        Region[] regions = new Region[count];
        boolean waiting = false;
        for (int n = 0; n < count; n++) {
            regions[n] = store.cachedRegion(layers.get(n), rx, rz);
            if (regions[n] == null) {
                preloadRegion(layers.get(n), rx, rz);
                waiting = true;
            }
        }
        if (waiting) {
            // Eine Kachel von mehreren Megabyte wird nie im Spielthread entpackt. Der Chunk kommt dran, sobald das langsame Lesen fertig ist.
            waitingForRegion.put(p.pack(), p);
            return;
        }
        long[] now = new long[count + 1];
        now[0] = full ? ticks : previous[0];
        int[] upperLimits = new int[count], minLimits = new int[count];
        boolean read = false;
        boolean[] scanLayer = new boolean[count];
        for (int n = 0; n < count; n++) {
            String layerId = layers.get(n);
            Integer below = Names.belowY(layerId);
            int upperLimit = below == null ? maxY : Math.min(maxY, below);
            Integer from = Names.fromY(layerId);
            int lowerLimit = from == null ? minY : Math.max(minY, from);
            int[] cut = Settings.slice(HighResMapClient.worldKey(), layerId, p.x(), p.z());
            if (cut != null) {
                upperLimit = Math.min(upperLimit, cut[1]);
                lowerLimit = Math.max(lowerLimit, cut[0]);
            }
            now[n + 1] = fingerprint(chunk, p, upperLimit, lowerLimit, maxY, cut);
            int rxTime = regions[n].rx, rzTime = regions[n].rz;
            long seenAt = System.currentTimeMillis() / 1000;
            if (times.loaded(layerId, rxTime, rzTime) != null) {
                times.mark(layerId, regions[n], p.x(), p.z(), seenAt);
            } else {
                // Erst ein kleines Zeitbild je Karte lesen: Datei und Erstaufbau gehören nicht in den Spieltick.
                Region timeRegion = regions[n];
                REGION_LOADS.submit(() -> times.mark(layerId, timeRegion, p.x(), p.z(), seenAt));
            }
            upperLimits[n] = upperLimit;
            minLimits[n] = lowerLimit;
            scanLayer[n] = full || previous == null || previous[n + 1] != now[n + 1];
            if (scanLayer[n]) read = true;
        }
        long elapsed = System.nanoTime() - chunkStart;
        Messung.scanQuick(elapsed);
        if (!read) {
            state.put(p.pack(), now);
            if (surrounded) untinted.remove(p.pack());
            else if (recompute) untinted.add(p.pack());
            Messung.scanChunk(elapsed);
            Messung.scanChunkPiece(elapsed);
            return;
        }
        active = new ScanWork(p, now, surrounded, recompute, regions, upperLimits, minLimits, scanLayer, BiomeColors.of(level, p, surrounded), elapsed, ticks);
    }

    /** Ob alle Schichtkacheln dieses Chunks schon im Speicher sind. */
    private boolean regionsInMemory(ChunkPos p) {
        int rx = Math.floorDiv(p.x(), 32), rz = Math.floorDiv(p.z(), 32);
        for (String layer : layers) if (store.cachedRegion(layer, rx, rz) == null) return false;
        return true;
    }

    private void preloadRegions(ChunkPos p) {
        int rx = Math.floorDiv(p.x(), 32), rz = Math.floorDiv(p.z(), 32);
        for (String layer : layers) if (store.cachedRegion(layer, rx, rz) == null) preloadRegion(layer, rx, rz);
    }

    /** Liest eine Kachel einmal auf dem langsamen Thread; danach fragt der Spielthread nur noch den Speicherzwischenlager. */
    private void preloadRegion(String layer, int rx, int rz) {
        String key = layer + "/" + rx + "/" + rz;
        Long failedAt = unreadable.get(key);
        if (failedAt != null && System.nanoTime() - failedAt < READ_AGAIN_AFTER) return;
        if (!loadingRegions.add(key)) return;
        REGION_LOADS.submit(() -> {
            try {
                store.region(layer, rx, rz, true);
                unreadable.remove(key);
            } catch (RuntimeException e) {
                if (unreadable.put(key, System.nanoTime()) != null) return; // schon gemeldet
                HighResMapClient.LOG.warn("Could not read map tile {} {}", layer, rx + "/" + rz, e);
            } finally {
                loadingRegions.remove(key);
            }
        });
    }

    /** Schnellcheck: Oberflächenhöhe und oberster Block jeder Spalte, genau wie vor einem genauen Lesen. */
    private static long fingerprint(LevelChunk chunk, ChunkPos p, int upperLimit, int minY, int maxY, int[] cut) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        long fingerprint = 1125899906842597L;
        if (cut != null) fingerprint = fingerprint * 31 + cut[0] * 1000L + cut[1];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz); // der oberste Block selbst
                int start = Math.min(upperLimit, Math.min(maxY, surface));
                int top = Math.max(minY, start);
                pos.set(p.x() * 16 + lx, top, p.z() * 16 + lz);
                BlockState first = chunk.getBlockState(pos);
                if (cut != null || upperLimit < surface) {
                    // Unter einer Decke oder in einem Ausschnitt liegt dort meist Luft: es zählt der Block, der zu sehen ist.
                    top = firstNonAir(chunk, pos, top, minY);
                    pos.setY(top);
                    first = chunk.getBlockState(pos);
                    fingerprint = fingerprint * 31 + top;
                } else {
                    fingerprint = fingerprint * 31 + start;
                }
                fingerprint = fingerprint * 31 + first.hashCode();
            }
        }
        return fingerprint;
    }

    /** Höchster nichtleerer Block ab {@code top}; leere Sektionen werden als Ganzes übersprungen. */
    private static int firstNonAir(LevelChunk chunk, BlockPos.MutableBlockPos pos, int top, int minY) {
        int y = top;
        while (y > minY) {
            int sectionIndex = chunk.getSectionIndex(y);
            int sectionBottom = Math.max(minY, chunk.getSectionYFromSectionIndex(sectionIndex) * 16);
            LevelChunkSection section = chunk.getSection(sectionIndex);
            if (section == null || section.hasOnlyAir()) {
                y = sectionBottom - 1;
                continue;
            }
            while (y >= sectionBottom) {
                pos.setY(y);
                if (!chunk.getBlockState(pos).isAir()) return y;
                if (y == minY) return minY;
                y--;
            }
        }
        return minY;
    }

    /** Setzt das aktive genaue Lesen fort, bis das Zeitbudget aufgebraucht ist. */
    private void continueScan(Minecraft mc, ClientLevel level, long end) {
        ScanWork work = active;
        if (work == null) return;
        long pieceStart = System.nanoTime();
        ChunkAccess access = level.getChunk(work.pos.x(), work.pos.z(), ChunkStatus.FULL, false);
        if (!(access instanceof LevelChunk chunk)) {
            active = null; // the next load starts the chunk afresh
            return;
        }
        if (dropped(work)) return;
        while (work.layer < work.regions.length && System.nanoTime() < end) {
            if (!work.scanLayer[work.layer]) {
                work.layer++;
                continue;
            }
            if (!scanColumn(mc, chunk, work, end)) break;
            work.column++;
            if (work.column >= 256) {
                work.column = 0;
                work.layer++;
            }
        }
        long piece = System.nanoTime() - pieceStart;
        work.nanos += piece;
        work.worstPiece = Math.max(work.worstPiece, ticks == work.startedTick ? work.nanos : piece);
        if (work.layer >= work.regions.length && !dropped(work)) finishScan(work);
    }

    /**
     * Zwischen zwei Ticks kann eine Kachel aus dem Speicher verdrängt worden sein: Was jetzt noch hineingeschrieben würde, käme nie
     * auf die Platte. Dann beginnt der Chunk von vorn, sobald seine Kacheln wieder da sind.
     */
    private boolean dropped(ScanWork work) {
        int rx = Math.floorDiv(work.pos.x(), 32), rz = Math.floorDiv(work.pos.z(), 32);
        for (int n = 0; n < work.regions.length; n++) {
            if (store.cachedRegion(layers.get(n), rx, rz) == work.regions[n]) continue;
            active = null;
            state.remove(work.pos.pack());
            waitingForRegion.put(work.pos.pack(), work.pos);
            return true;
        }
        return false;
    }

    private void finishScan(ScanWork work) {
        state.put(work.pos.pack(), work.now);
        if (work.surrounded) untinted.remove(work.pos.pack());
        else if (work.recompute) untinted.add(work.pos.pack());
        scanned++;
        Messung.scanChunk(work.nanos);
        Messung.scanChunkPiece(work.worstPiece);
        active = null;
    }

    /**
     * Liest eine Spalte der aktiven Schicht oder das nächste Stück davon bis {@code end}. Leere Sektionen werden als Ganzes
     * übersprungen, statt jeden Luftblock einzeln anzusehen. {@code true}: Die Spalte ist fertig und geschrieben.
     */
    private boolean scanColumn(Minecraft mc, LevelChunk chunk, ScanWork work, long end) {
        int lx = work.column & 15, lz = work.column >> 4;
        int wx = work.pos.x() * 16 + lx, wz = work.pos.z() * 16 + lz;
        int idx = Region.index(wx, wz);
        // getHeight nennt den obersten Block selbst, nicht die freie Stelle darüber.
        int start = Math.min(work.upperLimits[work.layer], chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz));
        int minY = work.minLimits[work.layer];
        Region region = work.regions[work.layer];
        int y = work.scanY;
        if (y == Integer.MIN_VALUE) {
            for (int i = 0; i < Region.LAYERS; i++) {
                work.ids[i] = 0;
                work.heights[i] = 0;
                work.tints[i] = 0;
            }
            work.seeThrough = 0;
            y = start;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean covered = false;
        while (!covered && y >= minY) {
            int sectionIndex = chunk.getSectionIndex(y);
            int sectionBottom = Math.max(minY, chunk.getSectionYFromSectionIndex(sectionIndex) * 16);
            LevelChunkSection section = chunk.getSection(sectionIndex);
            if (section == null || section.hasOnlyAir()) {
                y = sectionBottom - 1;
                continue;
            }
            while (!covered && y >= sectionBottom) {
                pos.set(wx, y, wz);
                BlockState blockState = chunk.getBlockState(pos);
                if (!blockState.isAir()) {
                    // Der teure Teil ist der erste Paletteneintrag eines Blocks. Vorher prüfen, damit selbst eine Spalte
                    // mit mehreren neuen Pflanzen hier pausieren kann statt das ganze Tickbudget zu reißen.
                    if (System.nanoTime() >= end) {
                        work.scanY = y;
                        return false;
                    }
                    PaletteBuilder.Info info = palette.info(mc, blockState);
                    if (info != null) {
                        int layer;
                        if (info.opaque()) {
                            layer = Region.LAYERS - 1;
                        } else {
                            if (work.seeThrough < Region.LAYERS - 1 && (work.seeThrough == 0 || work.ids[work.seeThrough - 1] != info.paletteId())) {
                                layer = work.seeThrough;
                            } else {
                                layer = -1;
                            }
                        }
                        if (layer >= 0) {
                            int tint;
                            if (info.tint() == null) {
                                tint = 0xFFFFFF;
                            } else if (!(work.recompute && work.surrounded) && region.paletteId[layer][idx] == info.paletteId() && region.height[layer][idx] == y) {
                                tint = region.tint[layer][idx];
                            } else {
                                tint = info.tint().colorInWorld(blockState, work.biomeColors, pos) & 0xFFFFFF;
                            }
                            work.ids[layer] = (short) info.paletteId();
                            work.heights[layer] = (short) y;
                            work.tints[layer] = tint;
                            if (info.opaque()) {
                                covered = true;
                            } else {
                                work.seeThrough++;
                            }
                        }
                    }
                }
                y--;
            }
        }
        region.set(idx, work.ids, work.heights, work.tints);
        work.scanY = Integer.MIN_VALUE;
        return true;
    }

    private static boolean surrounded(ClientLevel level, ChunkPos p) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx != 0 || dz != 0) && !(level.getChunk(p.x() + dx, p.z() + dz, ChunkStatus.FULL, false) instanceof LevelChunk)) return false;
            }
        }
        return true;
    }
}
