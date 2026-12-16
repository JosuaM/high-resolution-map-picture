package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.WebExport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The chunks of the website maps that changed and still wait for their new tile. Kept in a file, so nothing is forgotten. */
final class WebQueue {
    private final Path file;
    private Map<String, Set<Long>> waiting = new HashMap<>();
    /** Taken by the running update: still in the file, so that closing the game in the middle of it loses nothing. */
    private Map<String, Set<Long>> running = new HashMap<>();
    /** Which columns of a waiting chunk changed. A chunk without an entry is looked at as a whole. */
    private Map<String, Map<Long, long[]>> columns = new HashMap<>();
    private Map<String, Map<Long, long[]>> runningColumns = new HashMap<>();
    private final Path columnsFile;
    private boolean changed;

    WebQueue(Path file) {
        this.file = file;
        this.columnsFile = file.resolveSibling(file.getFileName() + ".columns");
        if (!Files.isRegularFile(file)) return;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] parts = line.split(" ");
                if (parts.length == 2) waiting.computeIfAbsent(parts[0], l -> new HashSet<>()).add(Long.parseLong(parts[1]));
            }
        } catch (IOException | NumberFormatException e) {
            HighResMapClient.LOG.warn("Could not read the website queue", e);
        }
        if (!Files.isRegularFile(columnsFile)) return;
        try {
            for (String line : Files.readAllLines(columnsFile, StandardCharsets.UTF_8)) {
                String[] parts = line.split(" ");
                if (parts.length != 6) continue;
                long key = Long.parseLong(parts[1]);
                Set<Long> keys = waiting.get(parts[0]);
                if (keys == null || !keys.contains(key)) continue;
                long[] mask = new long[4];
                for (int i = 0; i < 4; i++) mask[i] = Long.parseLong(parts[2 + i]);
                columns.computeIfAbsent(parts[0], l -> new HashMap<>()).put(key, mask);
            }
        } catch (IOException | NumberFormatException e) {
            HighResMapClient.LOG.warn("Could not read the changed columns", e);
            columns.clear();
        }
    }

    /** A chunk changed. Its shadow reaches into the chunks to the south-east, so those are checked as well. */
    synchronized void add(List<WebExport.Area> areas, String layer, int cx, int cz, long[] mask) {
        if (areas.isEmpty()) return;
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                if (!WebExport.wanted(areas, layer, cx + dx, cz + dz)) continue;
                long key = ImageRenderer.chunkKey(cx + dx, cz + dz);
                Map<Long, long[]> masks = columns.computeIfAbsent(layer, l -> new HashMap<>());
                if (waiting.computeIfAbsent(layer, l -> new HashSet<>()).add(key)) masks.put(key, new long[4]);
                long[] known = masks.get(key);
                if (known != null && dx == 0 && dz == 0) for (int i = 0; i < 4; i++) known[i] |= mask[i];
                changed = true;
            }
        }
    }

    /** The changed columns of the chunks that {@link #take} handed out. */
    synchronized Map<String, Map<Long, long[]>> takenColumns() { return runningColumns; }

    synchronized boolean isEmpty() { return waiting.isEmpty(); }

    synchronized Map<String, Set<Long>> take() {
        Map<String, Set<Long>> taken = waiting;
        waiting = new HashMap<>();
        running = taken;
        runningColumns = columns;
        columns = new HashMap<>();
        changed = true;
        return taken;
    }

    /** The update that took chunks is through; they do not wait any more. */
    synchronized void finished() {
        running = new HashMap<>();
        runningColumns = new HashMap<>();
        changed = true;
    }

    synchronized void giveBack(Map<String, Set<Long>> chunks) {
        chunks.forEach((layer, keys) -> {
            Set<Long> now = waiting.computeIfAbsent(layer, l -> new HashSet<>());
            Map<Long, long[]> masks = columns.computeIfAbsent(layer, l -> new HashMap<>());
            Map<Long, long[]> before = runningColumns.getOrDefault(layer, Map.of());
            for (Long key : keys) {
                long[] old = before.get(key);
                boolean fresh = now.add(key);
                long[] since = masks.get(key);
                if (old == null || (!fresh && since == null)) masks.remove(key);
                else if (since == null) masks.put(key, old);
                else for (int i = 0; i < 4; i++) since[i] |= old[i];
            }
        });
        running = new HashMap<>();
        runningColumns = new HashMap<>();
        changed = true;
    }

    synchronized void save() {
        if (!changed) return;
        List<String> lines = new ArrayList<>();
        waiting.forEach((layer, keys) -> keys.forEach(key -> lines.add(layer + " " + key)));
        running.forEach((layer, keys) -> keys.forEach(key -> lines.add(layer + " " + key)));
        // In a file of their own: older versions of the mod read the queue as it always was.
        List<String> masks = new ArrayList<>();
        Map<String, Map<Long, long[]>> all = new HashMap<>();
        for (Map<String, Map<Long, long[]>> part : List.of(runningColumns, columns)) {
            part.forEach((layer, byKey) -> byKey.forEach((key, mask) -> all.computeIfAbsent(layer, l -> new HashMap<>())
                    .merge(key, mask.clone(), (a, b) -> { for (int i = 0; i < 4; i++) a[i] |= b[i]; return a; })));
        }
        all.forEach((layer, byKey) -> byKey.forEach((key, m) -> masks.add(layer + " " + key + " " + m[0] + " " + m[1] + " " + m[2] + " " + m[3])));
        try {
            Files.createDirectories(file.getParent());
            Files.write(columnsFile, masks, StandardCharsets.UTF_8);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, lines, StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            changed = false;
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not save the website queue", e);
        }
    }
}
