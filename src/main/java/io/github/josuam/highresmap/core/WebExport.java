package io.github.josuam.highresmap.core;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.GZIPOutputStream;
import java.util.stream.Stream;

/**
 * Updates for the website, as block data instead of pictures: the website draws the map itself from the textures. Only chunks
 * inside the areas of the website maps count. Each update is a folder {@code outbox/<time>} with {@code <dimension>/blocks.bin}
 * (gzip; per chunk: x, z, then for three layers 256 palette ids, 256 heights and 256 colours), {@code <dimension>/spalten.bin}
 * (gzip; per chunk whose changed columns are known: x, z and 32 bytes with one bit per column), {@code palette.tsv} and
 * {@code textures/}; {@code ready.json} is written last. Whoever uploads the data deletes the folder. {@code state2/} remembers
 * which blocks and heights every chunk had, so that the next update skips what is the same (a different shade
 * of grass or water alone is not a change). See WEBSITE.md.
 */
public final class WebExport {
    /** A part of a website map (one of your areas), in blocks of its own dimension. */
    public record Area(String name, String dimension, int x1, int z1, int x2, int z2) {
        public boolean containsChunk(int cx, int cz) {
            return cx >= Math.floorDiv(x1, 16) && cx <= Math.floorDiv(x2, 16) && cz >= Math.floorDiv(z1, 16) && cz <= Math.floorDiv(z2, 16);
        }
    }

    private WebExport() {}

    /**
     * The folder of the tiles of a map layer: {@code overworld}, {@code nether}, {@code end} … The Nether of a website is always its
     * roof; the ground below a height is recorded for the game only ({@code nether-below}, which no area asks for).
     */
    public static String dimensionOf(String layer) {
        String label = Names.dimensionLabel(layer);
        if (label.equals("nether")) return Names.isRoof(layer) ? label : "nether-below";
        return Names.isRoof(layer) ? label + "-roof" : label;
    }

    /** What an area saved in this layer asks for: a Nether area means the roof, whatever height was shown when it was saved. */
    public static String areaDimension(String layer) {
        return Names.dimensionLabel(layer).equals("nether") ? "nether" : dimensionOf(layer);
    }

    public static boolean wanted(List<Area> areas, String layer, int cx, int cz) {
        String dimension = dimensionOf(layer);
        for (Area a : areas) if (a.dimension().equals(dimension) && a.containsChunk(cx, cz)) return true;
        return false;
    }

    /** Every recorded chunk that could belong to a website map (for a complete check). */
    public static Map<String, Set<Long>> recorded(MapStore store, List<Area> areas) {
        Map<String, Set<Long>> result = new HashMap<>();
        for (String layer : store.layers()) {
            for (int[] r : store.regions(layer)) {
                for (int cz = r[1] * 32; cz < r[1] * 32 + 32; cz++) {
                    for (int cx = r[0] * 32; cx < r[0] * 32 + 32; cx++) {
                        if (wanted(areas, layer, cx, cz)) result.computeIfAbsent(layer, l -> new LinkedHashSet<>()).add(ImageRenderer.chunkKey(cx, cz));
                    }
                }
            }
        }
        return result;
    }

    /** Writes the data of these chunks that changed and returns their number. Nothing is kept if it fails or is cancelled. */
    public static int update(MapStore store, Path web, String world, List<Area> areas, Map<String, ? extends Collection<Long>> chunks,
            int shadow, int shadowLength, boolean manual, ImageRenderer.Progress progress) throws IOException {
        return update(store, web, world, areas, chunks, Map.of(), shadow, shadowLength, manual, progress);
    }

    /** As above, with the columns (bit z * 16 + x) that changed in a chunk, as far as they are known. */
    public static int update(MapStore store, Path web, String world, List<Area> areas, Map<String, ? extends Collection<Long>> chunks,
            Map<String, ? extends Map<Long, long[]>> columns, int shadow, int shadowLength, boolean manual, ImageRenderer.Progress progress)
            throws IOException {
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss.SSS"));
        Path folder = web.resolve("outbox").resolve(time);
        Map<String, Map<Long, Long>> states = new HashMap<>();
        Set<Integer> used = new TreeSet<>();
        int written = 0, done = 0, total = 0;
        boolean converted = false;
        for (var layer : chunks.values()) total += layer.size();
        try {
            for (var layer : chunks.entrySet()) {
                String dimension = dimensionOf(layer.getKey());
                Map<Long, Long> seen = read(stateFile(web, world, layer.getKey()));
                states.put(layer.getKey(), seen);
                List<Long> inside = new ArrayList<>();
                for (long key : layer.getValue()) if (wanted(areas, layer.getKey(), (int) (key >> 32), (int) key)) inside.add(key);
                // Region by region, so that only a few map tiles are loaded at a time.
                inside.sort((a, b) -> {
                    int x = Integer.compare((int) (a >> 32) >> 5, (int) (b >> 32) >> 5);
                    if (x != 0) return x;
                    int z = Integer.compare(a.intValue() >> 5, b.intValue() >> 5);
                    return z != 0 ? z : Long.compare(a, b);
                });
                if (inside.isEmpty()) continue;
                Path file = folder.resolve(dimension).resolve("blocks.bin");
                Files.createDirectories(file.getParent());
                Tiles tiles = new Tiles(store, layer.getKey());
                Map<Long, long[]> known = columns.containsKey(layer.getKey()) ? columns.get(layer.getKey()) : Map.of();
                List<Long> masked = new ArrayList<>();
                try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(file)), 1 << 16))) {
                    for (long key : inside) {
                        if (progress != null) {
                            if (progress.cancelled()) throw new ImageRenderer.CancelledException();
                            if ((done++ & 255) == 0) progress.report(done / (double) Math.max(1, total));
                        }
                        Long before = seen.get(key);
                        Result result = chunk(tiles, (int) (key >> 32), (int) key, out, before, used);
                        if (result == null) continue;
                        converted |= !result.written() && (before == null || before != result.hash());
                        seen.put(key, result.hash());
                        if (result.written()) {
                            written++;
                            if (known.containsKey(key)) masked.add(key);
                        }
                    }
                }
                if (!masked.isEmpty()) columns(file.resolveSibling("spalten.bin"), masked, known);
            }
            if (written == 0) {
                delete(folder);
                if (converted) for (var state : states.entrySet()) write(stateFile(web, world, state.getKey()), state.getValue());
                return 0;
            }
            textures(store, used, folder);
            Files.writeString(folder.resolve("ready.tmp"), "{\n  \"format\": 2,\n  \"world\": " + Names.json(world) + ",\n  \"shadow\": " + shadow
                    + ",\n  \"shadowLength\": " + shadowLength + ",\n  \"tiles\": " + written + ",\n  \"manual\": " + manual + "\n}\n", StandardCharsets.UTF_8);
            Files.move(folder.resolve("ready.tmp"), folder.resolve("ready.json"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            delete(folder);
            throw e;
        }
        for (var state : states.entrySet()) write(stateFile(web, world, state.getKey()), state.getValue());
        return written;
    }

    private static void columns(Path file, List<Long> chunks, Map<Long, long[]> known) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(file))))) {
            for (long key : chunks) {
                out.writeInt((int) (key >> 32));
                out.writeInt((int) key);
                for (long bits : known.get(key)) out.writeLong(Long.reverseBytes(bits));
            }
        }
    }

    /** The few map tiles around the chunk that is being written (blending colours looks into the neighbours). */
    private static final class Tiles {
        private final MapStore store;
        private final String layer;
        private final Map<Long, Region> loaded = new LinkedHashMap<>(16, 0.75f, true);

        Tiles(MapStore store, String layer) {
            this.store = store;
            this.layer = layer;
        }

        Region at(int x, int z) {
            int rx = Math.floorDiv(x, Region.SIZE), rz = Math.floorDiv(z, Region.SIZE);
            long key = ImageRenderer.chunkKey(rx, rz);
            if (loaded.containsKey(key)) return loaded.get(key);
            Region region = store.readRegion(layer, rx, rz);
            loaded.put(key, region);
            if (loaded.size() > 9) loaded.remove(loaded.keySet().iterator().next());
            return region;
        }
    }

    /** The fingerprint of a chunk's blocks and whether the chunk was written. */
    private record Result(long hash, boolean written) {}

    /**
     * Writes one chunk if it is known and its blocks or heights differ from {@code before}; {@code null} if nothing of it is
     * known. {@code before} may still be a fingerprint of version 0.8.2, which included the colours.
     */
    private static Result chunk(Tiles tiles, int cx, int cz, DataOutputStream out, Long before, Set<Integer> used) throws IOException {
        int x0 = cx * 16, z0 = cz * 16;
        Region region = tiles.at(x0, z0);
        if (region == null) return null;
        short[] ids = new short[Region.LAYERS * 256], heights = new short[Region.LAYERS * 256];
        int[] colors = new int[Region.LAYERS * 256];
        boolean known = false;
        long hash = 1125899906842597L, withColors = hash;
        for (int layer = 0; layer < Region.LAYERS; layer++) {
            for (int n = 0; n < 256; n++) {
                int x = x0 + (n & 15), z = z0 + (n >> 4), i = Region.index(x, z), at = layer * 256 + n;
                ids[at] = region.paletteId[layer][i];
                if (ids[at] == 0) continue;
                known = true;
                heights[at] = region.height[layer][i];
                colors[at] = Tints.blended(tiles::at, region, x, z, layer);
                hash = ((hash * 31 + at) * 31 + ids[at]) * 31 + heights[at];
                withColors = (((withColors * 31 + at) * 31 + ids[at]) * 31 + heights[at]) * 31 + colors[at];
            }
        }
        if (!known) return null;
        if (before != null && (before == hash || before == withColors)) return new Result(hash, false);
        out.writeInt(cx);
        out.writeInt(cz);
        for (short id : ids) {
            out.writeShort(id);
            if (id != 0) used.add((int) id);
        }
        for (short height : heights) out.writeShort(height);
        for (int color : colors) out.writeInt(color);
        return new Result(hash, true);
    }

    /** The palette entries and pictures the written chunks refer to. */
    private static void textures(MapStore store, Set<Integer> used, Path folder) throws IOException {
        StringBuilder lines = new StringBuilder();
        for (int id : used) {
            Palette.Entry e = store.palette.get(id);
            if (e == null) continue;
            lines.append(id).append('\t').append(e.texture()).append('\t').append(e.flags()).append('\n');
            Path source = store.textureFile(e.texture()), target = folder.resolve("textures").resolve(e.texture() + ".png");
            if (!Files.isRegularFile(source) || Files.exists(target)) continue;
            Files.createDirectories(target.getParent());
            Files.copy(source, target);
        }
        Files.writeString(folder.resolve("palette.tsv"), lines.toString(), StandardCharsets.UTF_8);
    }

    private static Path stateFile(Path web, String world, String layer) {
        return web.resolve("state2").resolve(world).resolve(MapStore.folderName(layer) + ".txt");
    }

    private static Map<Long, Long> read(Path file) throws IOException {
        Map<Long, Long> result = new HashMap<>();
        if (!Files.isRegularFile(file)) return result;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            int space = line.indexOf(' ');
            try {
                result.put(Long.parseLong(line.substring(0, space)), Long.parseLong(line.substring(space + 1)));
            } catch (RuntimeException ignored) {
                // A damaged line only means that this tile is drawn again.
            }
        }
        return result;
    }

    private static void write(Path file, Map<Long, Long> state) throws IOException {
        Files.createDirectories(file.getParent());
        List<String> lines = new ArrayList<>(state.size());
        state.forEach((key, hash) -> lines.add(key + " " + hash));
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(temp, lines, StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void delete(Path folder) {
        if (!Files.isDirectory(folder)) return;
        try (Stream<Path> all = Files.walk(folder)) {
            all.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // Left behind without ready.json: nobody reads it.
        }
    }
}
