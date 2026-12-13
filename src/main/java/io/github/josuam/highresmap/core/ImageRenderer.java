package io.github.josuam.highresmap.core;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Draws a rectangular area of the recorded map as a top-down PNG, using the real block textures, height relief, shadows and
 * translucent water. Every block becomes {@code px × px} pixels.
 */
public final class ImageRenderer {
    /** The PNG format limits the length of one side (the counter is 31 bit). Below that only memory decides. */
    public static final long MAX_SIDE = Integer.MAX_VALUE - 16L;
    /** How far (in blocks) to the north-west the renderer looks for shadow casters, at most. */
    private static final int MAX_SHADOW_REACH = 48;
    /** Space (bytes) for the two row buffers together; large images are drawn in narrow bands. */
    static volatile long bufferBytes = 48L << 20;
    /** Memory of one full tile in the renderer (palette ids, heights, tints) plus the height field. */
    private static final long REGION_BYTES = 7L << 20;
    /** Width of one work packet in blocks. */
    private static final int PACKET = 32;

    /**
     * The area in block coordinates (both corners included) and the render settings.
     * {@code shadow}: strength of the shadows in percent (0 = none). {@code shadowLength}: how far they reach, in percent
     * (100 = sun at 45 degrees, 200 = twice as long, 50 = half as long).
     */
    public record Request(int x1, int z1, int x2, int z2, int px, int shadow, int shadowLength) {
        public Request(int x1, int z1, int x2, int z2, int px, int shadow) { this(x1, z1, x2, z2, px, shadow, 100); }

        public Request {
            if (x1 > x2) { int t = x1; x1 = x2; x2 = t; }
            if (z1 > z2) { int t = z1; z1 = z2; z2 = t; }
            shadow = Math.max(0, Math.min(100, shadow));
            shadowLength = Math.max(10, Math.min(400, shadowLength));
        }
        public int blocksWide() { return x2 - x1 + 1; }
        public int blocksHigh() { return z2 - z1 + 1; }
        public long pixelWidth() { return ((long) x2 - x1 + 1) * px; }
        public long pixelHeight() { return ((long) z2 - z1 + 1) * px; }
    }

    /** Progress callback; also lets the caller cancel. */
    public interface Progress {
        void report(double fraction);
        boolean cancelled();
    }

    public record Result(Path image, Path info, int pixelWidth, int pixelHeight, long bytes, long knownBlocks) {}

    /** A request that cannot be rendered: a translation key plus its arguments, so the UI can show it in the player's language. */
    public record Problem(String key, Object... args) {}

    /** Thrown when the caller cancelled the render. */
    public static final class CancelledException extends IOException {
        public CancelledException() { super("Cancelled"); }
    }

    private ImageRenderer() {}

    /**
     * Checks the request and returns the problem, or {@code null} if it is fine. There is no fixed size limit: drawing happens
     * in strips, so only a row of tiles and two image rows have to fit into memory.
     */
    public static Problem check(Request r) {
        if (r.px() < 1 || r.px() > 128) return new Problem("high_resolution_map_picture.problem.resolution");
        if (r.pixelWidth() > MAX_SIDE / 4 || r.pixelHeight() > MAX_SIDE) {
            return new Problem("high_resolution_map_picture.problem.too_large", r.pixelWidth(), r.pixelHeight());
        }
        long available = Runtime.getRuntime().maxMemory();
        long needed = memoryNeeded(r);
        if (needed > available * 7 / 10) {
            return new Problem("high_resolution_map_picture.problem.memory", r.pixelWidth(), r.pixelHeight(), needed >> 20, available >> 20);
        }
        return null;
    }

    /** Rough memory need in bytes: one row of tiles side by side, three image rows and the buffers. */
    static long memoryNeeded(Request r) {
        long tiles = (r.blocksWide() + 2L * MAX_SHADOW_REACH) / Region.SIZE + 2;
        return tiles * REGION_BYTES + r.pixelWidth() * 12L + Math.min(bufferBytes, r.pixelWidth() * 4L * r.px() * 2) + (24L << 20);
    }

    public static Result render(MapStore store, String dimension, Request r, Path target, Progress progress) throws IOException {
        return render(store, dimension, r, target, progress, "", "");
    }

    /** Like above; {@code name} (typed by the player, may be empty) and {@code world} are noted in the file next to the image. */
    public static Result render(MapStore store, String dimension, Request r, Path target, Progress progress, String name, String world) throws IOException {
        Problem problem = check(r);
        if (problem != null) throw new IOException("Request cannot be rendered: " + problem.key());
        final int s = r.px();
        final int blocksWide = r.blocksWide();
        final int blocksHigh = r.blocksHigh();
        final int pw = (int) r.pixelWidth();
        final int ph = (int) r.pixelHeight();
        final Textures textures = new Textures(store);
        // A band is as high as two buffers fit into bufferBytes (at least one pixel row).
        final int band = (int) Math.max(1, Math.min(s, bufferBytes / 2 / (4L * pw)));
        final int workers = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 3));
        final ExecutorService pool = Executors.newFixedThreadPool(workers, daemonThreads("hrmp-draw"));
        final ExecutorService writer = Executors.newSingleThreadExecutor(daemonThreads("hrmp-write"));
        final ThreadLocal<Scratch> scratch = ThreadLocal.withInitial(() -> new Scratch(s));
        final LongAdder known = new LongAdder();
        final Terrain terrain = new Terrain(store, dimension, pool, Math.floorDiv(r.x1() - MAX_SHADOW_REACH, Region.SIZE), Math.floorDiv(r.x2(), Region.SIZE));
        Files.createDirectories(target.getParent());
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        try (OutputStream fileOut = Files.newOutputStream(temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
             PngWriter png = new PngWriter(new BufferedOutputStream(fileOut, 1 << 16), pw, ph)) {
            int[][][] buffers = {new int[band][pw], new int[band][pw]};
            @SuppressWarnings("unchecked")
            Future<Void>[] pending = new Future[2];
            int flip = 0;
            try {
                for (int bz = r.z1(); bz <= r.z2(); bz++) {
                    if (progress != null && progress.cancelled()) throw new CancelledException();
                    terrain.useStrip(Math.floorDiv(bz, Region.SIZE));
                    for (int py0 = 0; py0 < s; py0 += band) {
                        final int py1 = Math.min(s, py0 + band);
                        final int blockZ = bz, bandStart = py0;
                        int b = flip++ & 1;
                        await(pending[b]);
                        pending[b] = null;
                        final int[][] rows = buffers[b];
                        List<Callable<Void>> packets = new ArrayList<>();
                        for (int packetStart = r.x1(); packetStart <= r.x2(); packetStart += PACKET) {
                            final int from = packetStart, to = (int) Math.min((long) r.x2(), (long) packetStart + PACKET - 1);
                            packets.add(() -> {
                                if (progress != null && progress.cancelled()) return null;
                                Scratch k = scratch.get();
                                for (int bx = from; bx <= to; bx++) {
                                    Region region = terrain.full(bx, blockZ);
                                    if (drawBlock(store.palette, textures, terrain, region, bx, blockZ, s, bandStart, py1, r.shadow(), r.shadowLength(), k) && bandStart == 0) known.increment();
                                    int ox = (bx - r.x1()) * s;
                                    for (int py = bandStart; py < py1; py++) {
                                        int[] row = rows[py - bandStart];
                                        int q0 = py * s;
                                        for (int px = 0; px < s; px++) {
                                            row[ox + px] = argb(k, q0 + px);
                                        }
                                    }
                                }
                                return null;
                            });
                        }
                        for (Future<Void> future : pool.invokeAll(packets)) await(future);
                        if (progress != null && progress.cancelled()) throw new CancelledException();
                        final int rowCount = py1 - py0;
                        // While the writer compresses this band, the workers already draw the next one.
                        pending[b] = writer.submit(() -> {
                            for (int row = 0; row < rowCount; row++) png.writeRow(rows[row], 0);
                            return null;
                        });
                        if (progress != null) progress.report((bz - r.z1() + py1 / (double) s) / blocksHigh);
                    }
                }
                for (int i = 0; i < 2; i++) await(pending[i]);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancelledException();
            } finally {
                pool.shutdownNow();
                writer.shutdown();
                try { writer.awaitTermination(30, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        } catch (IOException | RuntimeException e) {
            try { Files.deleteIfExists(temp); } catch (IOException ignored) { /* nothing to do */ }
            throw e;
        }
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        Path info = target.resolveSibling(target.getFileName().toString().replaceAll("\\.png$", "") + ".json");
        long total = (long) blocksWide * blocksHigh;
        Integer below = Names.belowY(MapStore.folderName(dimension));
        String json = "{\n"
                + "  \"format\": 2,\n"
                + "  \"name\": " + Names.json(Names.sanitize(name)) + ",\n"
                + "  \"world\": " + Names.json(world) + ",\n"
                + "  \"dimension\": " + Names.json(Names.dimensionLabel(dimension)) + ",\n"
                + "  \"layer\": " + Names.json(Names.label(dimension)) + ",\n"
                + "  \"netherRoof\": " + Names.isRoof(MapStore.folderName(dimension)) + ",\n"
                + (below == null ? "" : "  \"belowY\": " + below + ",\n")
                + "  \"x1\": " + r.x1() + ", \"z1\": " + r.z1() + ", \"x2\": " + r.x2() + ", \"z2\": " + r.z2() + ",\n"
                + "  \"pixelsPerBlock\": " + s + ",\n"
                + "  \"texturePixels\": " + textures.largestSize() + ",\n"
                + "  \"widthPixels\": " + pw + ", \"heightPixels\": " + ph + ",\n"
                + "  \"unknownBlocks\": " + (total - known.sum()) + ",\n"
                + "  \"created\": \"" + OffsetDateTime.now() + "\"\n}\n";
        // Written last and in one step: who finds this file knows that the image next to it is complete.
        Path infoTemp = info.resolveSibling(info.getFileName() + ".tmp");
        Files.writeString(infoTemp, json, StandardCharsets.UTF_8);
        Files.move(infoTemp, info, StandardCopyOption.REPLACE_EXISTING);
        return new Result(target, info, pw, ph, Files.size(target), known.sum());
    }

    // ----- Tiles for a website ---------------------------------------------------------------------------------------------

    /** Pixels per block of a website tile: block textures have at most this much detail, more would only repeat pixels. */
    public static final int WEB_PIXELS = 32;
    /** Raised when tiles start to look different (version 2: biome colours blended), so that all of them are drawn again. */
    private static final int WEB_LOOK = 2;
    /** A website tile is one chunk. */
    public static final int WEB_BLOCKS = 16;

    /**
     * Draws the given chunks (keys of {@link #chunkKey}) as single PNG files {@code <cx>_<cz>.png}, but only those that look
     * different than at the last update: {@code seen} holds a fingerprint of everything that goes into each tile and is brought
     * up to date for every tile written. Returns how many files were written.
     */
    public static int webTiles(MapStore store, String dimension, java.util.Collection<Long> chunks, int shadow, int shadowLength,
            Map<Long, Long> seen, Path folder, Progress progress) throws IOException {
        if (chunks.isEmpty()) return 0;
        final int s = WEB_PIXELS, size = WEB_BLOCKS * s;
        final java.util.TreeMap<Integer, List<Integer>> rows = new java.util.TreeMap<>();
        int cx1 = Integer.MAX_VALUE, cx2 = Integer.MIN_VALUE;
        for (long key : chunks) {
            int cx = (int) (key >> 32), cz = (int) key;
            rows.computeIfAbsent(cz, z -> new ArrayList<>()).add(cx);
            cx1 = Math.min(cx1, cx);
            cx2 = Math.max(cx2, cx);
        }
        final Textures textures = new Textures(store);
        final int workers = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 3));
        final ExecutorService pool = Executors.newFixedThreadPool(workers, daemonThreads("hrmp-web"));
        final ThreadLocal<Scratch> scratch = ThreadLocal.withInitial(() -> new Scratch(s));
        final Terrain terrain = new Terrain(store, dimension, pool,
                Math.floorDiv(cx1 * WEB_BLOCKS - MAX_SHADOW_REACH, Region.SIZE), Math.floorDiv(cx2 * WEB_BLOCKS + WEB_BLOCKS - 1, Region.SIZE));
        int written = 0, row = 0;
        try {
            for (var entry : rows.entrySet()) {
                final int cz = entry.getKey();
                if (progress != null && progress.cancelled()) throw new CancelledException();
                terrain.useStrip(Math.floorDiv(cz * WEB_BLOCKS, Region.SIZE));
                final int chunkZ = cz;
                List<Callable<long[]>> tasks = new ArrayList<>();
                for (int chunkX : entry.getValue()) {
                    final long key = chunkKey(chunkX, cz);
                    final Long before = seen.get(key);
                    tasks.add(() -> {
                        final int x0 = chunkX * WEB_BLOCKS, z0 = chunkZ * WEB_BLOCKS;
                        Long hash = fingerprint(terrain, x0, z0, shadow, shadowLength);
                        if (hash == null || hash.equals(before)) return null;
                        Scratch k = scratch.get();
                        int[] image = new int[size * size];
                        for (int bz = 0; bz < WEB_BLOCKS; bz++) {
                            for (int bx = 0; bx < WEB_BLOCKS; bx++) {
                                drawBlock(store.palette, textures, terrain, terrain.full(x0 + bx, z0 + bz), x0 + bx, z0 + bz, s, 0, s, shadow, shadowLength, k);
                                for (int py = 0; py < s; py++) {
                                    for (int px = 0; px < s; px++) image[(bz * s + py) * size + bx * s + px] = argb(k, py * s + px);
                                }
                            }
                        }
                        Path temp = folder.resolve(chunkX + "_" + chunkZ + ".tmp");
                        Files.createDirectories(folder);
                        try (PngWriter png = new PngWriter(new BufferedOutputStream(Files.newOutputStream(temp)), size, size)) {
                            for (int y = 0; y < size; y++) png.writeRow(image, y * size);
                        }
                        Files.move(temp, folder.resolve(chunkX + "_" + chunkZ + ".png"), StandardCopyOption.REPLACE_EXISTING);
                        return new long[] {key, hash};
                    });
                }
                for (Future<long[]> future : pool.invokeAll(tasks)) {
                    long[] done = future.get();
                    if (done == null) continue;
                    seen.put(done[0], done[1]);
                    written++;
                }
                if (progress != null) progress.report(++row / (double) rows.size());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancelledException();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof OutOfMemoryError oom) throw oom;
            throw new IOException("Web tile failed: " + e.getCause(), e.getCause());
        } finally {
            pool.shutdownNow();
        }
        return written;
    }

    public static long chunkKey(int cx, int cz) { return ((long) cx << 32) | (cz & 0xFFFFFFFFL); }

    /** A number for everything that shows in this chunk, including the heights to the north-west that cast shadows; null if nothing is known. */
    private static Long fingerprint(Terrain terrain, int x0, int z0, int shadow, int shadowLength) {
        long hash = (1125899906842597L * 31 + WEB_LOOK) * 31 + shadow * 1009L + shadowLength;
        boolean known = false;
        for (int z = z0; z < z0 + WEB_BLOCKS; z++) {
            for (int x = x0; x < x0 + WEB_BLOCKS; x++) {
                Region region = terrain.full(x, z);
                if (region == null) continue;
                int i = Region.index(x, z);
                if (!region.isKnown(i)) continue;
                known = true;
                for (int layer = 0; layer < Region.LAYERS; layer++) {
                    hash = hash * 31 + region.paletteId[layer][i];
                    hash = hash * 31 + region.height[layer][i];
                    // The blended colour, so a biome change just outside the chunk counts as well.
                    hash = hash * 31 + (region.paletteId[layer][i] == 0 ? 0 : Tints.blended(terrain::full, region, x, z, layer));
                }
                hash = hash * 31 + i;
            }
        }
        if (!known) return null;
        for (int z = z0 - MAX_SHADOW_REACH; z < z0 + WEB_BLOCKS; z++) {
            for (int x = x0 - MAX_SHADOW_REACH; x < x0 + WEB_BLOCKS; x++) hash = hash * 31 + terrain.height(x, z);
        }
        return hash;
    }

    /** One pixel of a drawn block: from premultiplied colour back to ARGB. */
    private static int argb(Scratch k, int p) {
        float alpha = k.pa[p];
        if (alpha <= 0.003f) return 0;
        return (Math.min(255, (int) (alpha * 255f + 0.5f)) << 24) | (clamp(k.pr[p] / alpha) << 16) | (clamp(k.pg[p] / alpha) << 8) | clamp(k.pb[p] / alpha);
    }

    /** Waits for a task and passes its failure on as an {@link IOException}. */
    private static void await(Future<Void> future) throws IOException, InterruptedException {
        if (future == null) return;
        try {
            future.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) throw io;
            if (cause instanceof OutOfMemoryError oom) throw oom;
            if (cause instanceof RuntimeException re) throw re;
            throw new IOException(String.valueOf(cause), cause);
        }
    }

    /** Workers run at the lowest priority so the game and the server connection never starve. */
    private static ThreadFactory daemonThreads(String name) {
        AtomicInteger counter = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + "-" + counter.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        };
    }

    /** Work buffers of one worker for one block (s × s, premultiplied). */
    private static final class Scratch {
        final float[] pr, pg, pb, pa;
        Scratch(int s) { pr = new float[s * s]; pg = new float[s * s]; pb = new float[s * s]; pa = new float[s * s]; }
    }

    private static int clamp(float v) { return v < 0 ? 0 : Math.min(255, (int) (v + 0.5f)); }

    /**
     * The tiles the renderer currently needs: the whole row (512 blocks high) of the current block row in full, plus the height
     * field of the row before it for relief and shadows to the north-west. Each row is read from disk exactly once.
     */
    private static final class Terrain {
        private final MapStore store;
        private final String dimension;
        private final ExecutorService pool;
        private final int rxFrom, rxTo;
        private Map<Long, Region> full = new HashMap<>();
        private final Map<Long, short[]> heights = new HashMap<>();
        private final Set<Integer> heightRowsLoaded = new HashSet<>();
        private int currentRow = Integer.MIN_VALUE;

        Terrain(MapStore store, String dimension, ExecutorService pool, int rxFrom, int rxTo) {
            this.store = store; this.dimension = dimension; this.pool = pool; this.rxFrom = rxFrom; this.rxTo = rxTo;
        }

        private static long key(int rx, int rz) { return ((long) rx << 32) ^ (rz & 0xFFFFFFFFL); }

        /** Switches to tile row {@code rz} if needed. Only call from the coordinator, never while the workers run. */
        void useStrip(int rz) throws IOException, InterruptedException {
            if (rz == currentRow) return;
            currentRow = rz;
            full = new HashMap<>();
            heights.keySet().removeIf(k -> (int) (long) k < rz - 1);
            heightRowsLoaded.removeIf(row -> row < rz - 1);
            load(rz, true);
            if (heightRowsLoaded.add(rz - 1)) load(rz - 1, false);
            heightRowsLoaded.add(rz);
        }

        private void load(int rz, boolean keepFull) throws IOException, InterruptedException {
            List<Callable<Object[]>> tasks = new ArrayList<>();
            for (int rx = rxFrom; rx <= rxTo; rx++) {
                final int x = rx;
                tasks.add(() -> {
                    Region r = store.readRegion(dimension, x, rz);
                    return new Object[] {x, r, r == null ? null : heightField(r, store.palette)};
                });
            }
            try {
                for (Future<Object[]> future : pool.invokeAll(tasks)) {
                    Object[] e = future.get();
                    long k = key((Integer) e[0], rz);
                    heights.put(k, (short[]) e[2]);
                    if (keepFull && e[1] != null) full.put(k, (Region) e[1]);
                }
            } catch (ExecutionException e) {
                if (e.getCause() instanceof OutOfMemoryError oom) throw oom;
                throw new IOException("Map tile not readable: " + e.getCause(), e.getCause());
            }
        }

        private static short[] heightField(Region r, Palette palette) {
            short[] out = new short[Region.CELLS];
            for (int i = 0; i < Region.CELLS; i++) out[i] = (short) r.surfaceHeight(i, palette);
            return out;
        }

        Region full(int x, int z) { return full.get(key(Math.floorDiv(x, Region.SIZE), Math.floorDiv(z, Region.SIZE))); }

        int height(int x, int z) {
            short[] field = heights.get(key(Math.floorDiv(x, Region.SIZE), Math.floorDiv(z, Region.SIZE)));
            return field == null ? Short.MIN_VALUE : field[Region.index(x, z)];
        }
    }

    /**
     * Computes the pixel rows {@code py0} to {@code py1 - 1} of one block (s pixels wide, premultiplied, into {@code k})
     * and returns whether anything was known there.
     */
    private static boolean drawBlock(Palette palette, Textures textures, Terrain terrain, Region region, int bx, int bz, int s, int py0, int py1, int shadow, int shadowLength, Scratch k) {
        final float[] pr = k.pr, pg = k.pg, pb = k.pb, pa = k.pa;
        final int from = py0 * s, to = py1 * s;
        Arrays.fill(pr, from, to, 0f);
        Arrays.fill(pg, from, to, 0f);
        Arrays.fill(pb, from, to, 0f);
        Arrays.fill(pa, from, to, 0f);
        if (region == null) return false;
        int i = Region.index(bx, bz);
        if (!region.isKnown(i)) return false;

        for (int layer = Region.LAYERS - 1; layer >= 0; layer--) {
            int id = region.paletteId[layer][i];
            if (id == 0) continue;
            Palette.Entry entry = palette.get(id);
            if (entry == null) continue;
            int[] tex = textures.scaled(id, s);
            int tint = Tints.blended(terrain::full, region, bx, bz, layer);
            float tr = ((tint >> 16) & 255) / 255f, tg = ((tint >> 8) & 255) / 255f, tb = (tint & 255) / 255f;
            float alphaFactor = 1f;
            float darkness = 1f;
            if (entry.isWater()) {
                int depth = 6;
                for (int below = layer + 1; below < Region.LAYERS; below++) {
                    if (region.paletteId[below][i] != 0) { depth = Math.max(1, region.height[layer][i] - region.height[below][i]); break; }
                }
                alphaFactor = 0.55f + 0.37f * Math.min(depth, 16) / 16f;
                darkness = (float) Math.max(0.40, Math.pow(0.94, depth));
            }
            for (int p = from; p < to; p++) {
                int c = tex[p];
                float alpha = (c >>> 24) / 255f * alphaFactor;
                if (alpha <= 0f) continue;
                float r = ((c >> 16) & 255) * tr, g = ((c >> 8) & 255) * tg, b = (c & 255) * tb;
                float rest = 1f - alpha;
                if (darkness != 1f) rest *= darkness; // what lies below shines through darker
                pr[p] = r * alpha + pr[p] * rest;
                pg[p] = g * alpha + pg[p] * rest;
                pb[p] = b * alpha + pb[p] * rest;
                pa[p] = alpha + pa[p] * (1f - alpha);
            }
        }

        // Light from the north-west: higher edges get brighter, hollows and shadows darker.
        int h0 = terrain.height(bx, bz);
        if (h0 != Short.MIN_VALUE) {
            boolean flat = false;
            int top = region.paletteId[0][i];
            if (top != 0) { Palette.Entry topEntry = palette.get(top); flat = topEntry != null && topEntry.isWater(); }
            float factor = 1f;
            if (!flat) {
                int hNorth = terrain.height(bx, bz - 1), hWest = terrain.height(bx - 1, bz);
                if (hNorth == Short.MIN_VALUE) hNorth = h0;
                if (hWest == Short.MIN_VALUE) hWest = h0;
                float d = (h0 - hNorth) + (h0 - hWest);
                factor += Math.max(-0.30f, Math.min(0.20f, d * 0.055f));
            }
            if (shadow > 0) {
                float darkening = 0.28f * shadow / 100f;
                // A higher neighbour to the north-west casts a shadow as long as (height difference × length) exceeds its distance.
                int reach = Math.max(2, Math.min(MAX_SHADOW_REACH, Math.round(16f * shadowLength / 100f)));
                float slope = shadowLength / 100f;
                for (int q = 1; q <= reach; q++) {
                    int nh = terrain.height(bx - q, bz - q);
                    if (nh != Short.MIN_VALUE && (nh - h0) * slope > q) { factor *= 1f - darkening; break; }
                }
            }
            if (factor != 1f) {
                for (int p = from; p < to; p++) { pr[p] *= factor; pg[p] *= factor; pb[p] *= factor; }
            }
        }
        return true;
    }
}
