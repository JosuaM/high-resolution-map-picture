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
    private boolean changed;

    WebQueue(Path file) {
        this.file = file;
        if (!Files.isRegularFile(file)) return;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] parts = line.split(" ");
                if (parts.length == 2) waiting.computeIfAbsent(parts[0], l -> new HashSet<>()).add(Long.parseLong(parts[1]));
            }
        } catch (IOException | NumberFormatException e) {
            HighResMapClient.LOG.warn("Could not read the website queue", e);
        }
    }

    /** A chunk changed. Its shadow reaches into the chunks to the south-east, so those are checked as well. */
    synchronized void add(List<WebExport.Area> areas, String layer, int cx, int cz) {
        if (areas.isEmpty()) return;
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                if (WebExport.wanted(areas, layer, cx + dx, cz + dz)
                        && waiting.computeIfAbsent(layer, l -> new HashSet<>()).add(ImageRenderer.chunkKey(cx + dx, cz + dz))) changed = true;
            }
        }
    }

    synchronized boolean isEmpty() { return waiting.isEmpty(); }

    synchronized Map<String, Set<Long>> take() {
        Map<String, Set<Long>> taken = waiting;
        waiting = new HashMap<>();
        running = taken;
        changed = true;
        return taken;
    }

    /** The update that took chunks is through; they do not wait any more. */
    synchronized void finished() {
        running = new HashMap<>();
        changed = true;
    }

    synchronized void giveBack(Map<String, Set<Long>> chunks) {
        chunks.forEach((layer, keys) -> waiting.computeIfAbsent(layer, l -> new HashSet<>()).addAll(keys));
        running = new HashMap<>();
        changed = true;
    }

    synchronized void save() {
        if (!changed) return;
        List<String> lines = new ArrayList<>();
        waiting.forEach((layer, keys) -> keys.forEach(key -> lines.add(layer + " " + key)));
        running.forEach((layer, keys) -> keys.forEach(key -> lines.add(layer + " " + key)));
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, lines, StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            changed = false;
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not save the website queue", e);
        }
    }
}
