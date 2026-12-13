package io.github.josuam.highresmap.core;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Updates for the website. Only chunks inside the areas of the website maps count. Each update is a folder
 * {@code outbox/<time>/<dimension>/<cx>_<cz>.png} with only the tiles that changed; {@code ready.json} is written last. Whoever
 * uploads the tiles deletes the folder. {@code state/} remembers how every tile looked, so that the next update skips what is
 * the same.
 */
public final class WebExport {
    /** A part of a website map, in blocks of its own dimension. */
    public record Area(String name, String dimension, int x1, int z1, int x2, int z2) {
        public boolean containsChunk(int cx, int cz) {
            return cx >= Math.floorDiv(x1, 16) && cx <= Math.floorDiv(x2, 16) && cz >= Math.floorDiv(z1, 16) && cz <= Math.floorDiv(z2, 16);
        }
    }

    /** The maps of cc-insel.de (from their {@code meta.js}); the nether ones are the same places divided by eight. */
    public static final List<Area> AREAS = List.of(
            new Area("Insel Ozean", "overworld", 3280, -22210, 13739, -14261),
            new Area("Insel Ozean", "nether", 410, -2777, 1717, -1783),
            new Area("Projekt Fallschaden", "overworld", -7184, -30080, -6593, -29585),
            new Area("Projekt Fallschaden", "nether", -892, -3758, -843, -3695));

    private WebExport() {}

    /** The website dimension of a map layer, or {@code null} if the layer is not on the website (nether roof, end). */
    public static String dimensionOf(String layer) {
        if (Names.isRoof(layer)) return null;
        String dimension = Names.dimensionLabel(layer);
        return dimension.equals("overworld") || dimension.equals("nether") ? dimension : null;
    }

    public static boolean wanted(List<Area> areas, String layer, int cx, int cz) {
        String dimension = dimensionOf(layer);
        if (dimension == null) return false;
        for (Area a : areas) if (a.dimension().equals(dimension) && a.containsChunk(cx, cz)) return true;
        return false;
    }

    /** Every recorded chunk that could belong to a website map (for a complete check). */
    public static Map<String, Set<Long>> recorded(MapStore store, List<Area> areas) {
        Map<String, Set<Long>> result = new HashMap<>();
        for (String layer : store.layers()) {
            if (dimensionOf(layer) == null) continue;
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

    /** Writes the tiles of these chunks that changed and returns their number. Nothing is kept if it fails or is cancelled. */
    public static int update(MapStore store, Path web, String world, List<Area> areas, Map<String, ? extends Collection<Long>> chunks,
            int shadow, int shadowLength, ImageRenderer.Progress progress) throws IOException {
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss.SSS"));
        Path folder = web.resolve("outbox").resolve(time);
        Map<String, Map<Long, Long>> states = new HashMap<>();
        int written = 0, done = 0;
        final int parts = Math.max(1, chunks.size() * areas.size());
        try {
            for (var layer : chunks.entrySet()) {
                String dimension = dimensionOf(layer.getKey());
                Map<Long, Long> seen = dimension == null ? null : read(stateFile(web, world, layer.getKey()));
                if (seen != null) states.put(layer.getKey(), seen);
                for (Area area : areas) {
                    final int part = done++;
                    if (seen == null || !area.dimension().equals(dimension)) continue;
                    // One area at a time: areas lie far apart and only their own tiles are loaded.
                    List<Long> inside = new ArrayList<>();
                    for (long key : layer.getValue()) if (area.containsChunk((int) (key >> 32), (int) key)) inside.add(key);
                    ImageRenderer.Progress slice = progress == null ? null : new ImageRenderer.Progress() {
                        @Override public void report(double fraction) { progress.report((part + fraction) / parts); }
                        @Override public boolean cancelled() { return progress.cancelled(); }
                    };
                    written += ImageRenderer.webTiles(store, layer.getKey(), inside, shadow, shadowLength, seen, folder.resolve(dimension), slice);
                }
            }
            if (written == 0) return 0;
            Files.writeString(folder.resolve("ready.tmp"), "{\n  \"format\": 1,\n  \"world\": " + Names.json(world) + ",\n  \"pixelsPerBlock\": "
                    + ImageRenderer.WEB_PIXELS + ",\n  \"tiles\": " + written + "\n}\n", StandardCharsets.UTF_8);
            Files.move(folder.resolve("ready.tmp"), folder.resolve("ready.json"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            delete(folder);
            throw e;
        }
        for (var state : states.entrySet()) write(stateFile(web, world, state.getKey()), state.getValue());
        return written;
    }

    private static Path stateFile(Path web, String world, String layer) {
        return web.resolve("state").resolve(world).resolve(MapStore.folderName(layer) + ".txt");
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
