package io.github.josuam.highresmap.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Updates for a website. Each update is a folder {@code outbox/<time>/<dimension>/<cx>_<cz>.png} with only the chunks that
 * changed; {@code ready.json} is written last. Whoever uploads the tiles deletes the folder. {@code state/} remembers how every
 * tile looked, so that the next update skips what is the same.
 */
public final class WebExport {
    /** An area that belongs on the website, on one layer of the map. */
    public record Area(int x1, int z1, int x2, int z2, String layer) {}

    private WebExport() {}

    /** Writes the changed tiles of all areas and returns their number. Nothing is kept if the update fails or is cancelled. */
    public static int update(MapStore store, Path web, String world, List<Area> areas, int shadow, int shadowLength,
            ImageRenderer.Progress progress) throws IOException {
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss.SSS"));
        Path folder = web.resolve("outbox").resolve(time);
        Map<String, Map<Long, Long>> states = new HashMap<>();
        int written = 0;
        try {
            for (int n = 0; n < areas.size(); n++) {
                Area area = areas.get(n);
                if (Names.isRoof(area.layer())) continue; // the website has no map of the nether roof
                String dimension = Names.dimensionLabel(area.layer());
                Map<Long, Long> seen = states.get(area.layer());
                if (seen == null) {
                    seen = read(stateFile(web, world, area.layer()));
                    states.put(area.layer(), seen);
                }
                final int done = n;
                ImageRenderer.Progress part = progress == null ? null : new ImageRenderer.Progress() {
                    @Override public void report(double fraction) { progress.report((done + fraction) / areas.size()); }
                    @Override public boolean cancelled() { return progress.cancelled(); }
                };
                written += ImageRenderer.webTiles(store, area.layer(),
                        new ImageRenderer.Request(area.x1(), area.z1(), area.x2(), area.z2(), ImageRenderer.WEB_PIXELS, shadow, shadowLength),
                        seen, folder.resolve(dimension), part);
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
