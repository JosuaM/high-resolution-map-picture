package io.github.josuam.highresmap.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Which map belongs to which world behind one server address. A network has a lobby and several worlds under the same address,
 * and every one of them calls itself the overworld. A world is recognised by its blocks: they are compared with the maps the
 * server already has. Where nothing is recorded yet, the world's fingerprint decides (dimension, heights and spawn point, as
 * the server tells them); it is noted in {@code worlds.txt} in the folder of the server's main map. Further worlds get folders
 * called {@code other_<server>_<n>}.
 */
public final class Worlds {
    /** Start of the folder name of every map that is not the main map of its server. */
    public static final String OTHER = "other_";
    /** Columns compared before a decision is taken, and how many still allow one when the time for looking is over. */
    public static final int ENOUGH = 400, SOME = 64;

    /** How a map compares with the world around you: of {@code checked} recorded columns, {@code same} show the recorded block. */
    public record Score(String map, int checked, int same) {
        boolean fits() { return same * 2 >= checked; }
    }

    /** {@code pinned}: you said so yourself, then nothing is compared. */
    private record Note(String map, boolean pinned) {}

    private final Path root;
    private final String server;
    private final Map<String, Note> known = new LinkedHashMap<>();

    public Worlds(Path root, String server) throws IOException {
        this.root = root;
        this.server = server;
        Path file = file();
        if (!Files.isRegularFile(file)) return;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] parts = line.split("\t");
            if (parts.length == 3 && (parts[1].equals(server) || isOther(parts[1]))) known.put(parts[0], new Note(parts[1], parts[2].equals("1")));
        }
    }

    private Path file() { return root.resolve(server).resolve("worlds.txt"); }

    private boolean isOther(String map) {
        String start = OTHER + server + "_";
        return map.startsWith(start) && map.substring(start.length()).matches("\\d{1,6}");
    }

    /** The map noted for a fingerprint, or {@code null}. */
    public String mapOf(String fingerprint) {
        Note note = known.get(fingerprint);
        return note == null ? null : note.map();
    }

    public boolean pinned(String fingerprint) {
        Note note = known.get(fingerprint);
        return note != null && note.pinned();
    }

    public void assign(String fingerprint, String map, boolean pinned) throws IOException {
        Note note = new Note(map, pinned);
        if (note.equals(known.put(fingerprint, note))) return;
        Files.createDirectories(file().getParent());
        List<String> lines = new ArrayList<>();
        known.forEach((print, n) -> lines.add(print + "\t" + n.map() + "\t" + (n.pinned() ? 1 : 0)));
        Path temp = file().resolveSibling("worlds.txt.tmp");
        Files.write(temp, lines, StandardCharsets.UTF_8);
        Files.move(temp, file(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** The maps of this server that exist, the main map first. */
    public List<String> maps() throws IOException {
        List<String> result = new ArrayList<>();
        if (Files.isDirectory(root.resolve(server))) result.add(server);
        if (!Files.isDirectory(root)) return result;
        try (Stream<Path> folders = Files.list(root)) {
            folders.filter(Files::isDirectory).map(p -> p.getFileName().toString()).filter(this::isOther).sorted().forEach(result::add);
        }
        return result;
    }

    /** A name for one more map of this server. */
    public String newMap() {
        for (int n = 2; ; n++) {
            String name = OTHER + server + "_" + n;
            if (!Files.exists(root.resolve(name)) && known.values().stream().noneMatch(note -> note.map().equals(name))) return name;
        }
    }

    /** Whether nothing at all is known about this server yet: then the world you are in is its main world. */
    public boolean untouched() throws IOException {
        if (!known.isEmpty()) return false;
        for (String map : maps()) {
            try (Stream<Path> files = Files.walk(root.resolve(map), 2)) {
                if (files.anyMatch(f -> f.getFileName().toString().endsWith(".hrm"))) return false;
            }
        }
        return true;
    }

    /**
     * The map for the world with this fingerprint ({@code dimension|...}), from how the existing maps compare with what is
     * around you. {@code null}: keep looking. {@code timeUp}: decide with what there is.
     */
    public String decide(String fingerprint, Collection<Score> scores, boolean timeUp) {
        int needed = timeUp ? SOME : ENOUGH;
        Score best = null;
        boolean compared = false, promising = false;
        for (Score s : scores) {
            if (s.checked() >= needed) {
                compared = true;
                if (s.fits() && (best == null || (long) s.same() * best.checked() > (long) best.same() * s.checked())) best = s;
            } else if (s.checked() >= SOME && s.fits()) {
                promising = true;
            }
        }
        if (best != null) return best.map();
        if (compared && !promising) return newMap();
        if (!timeUp) return null;
        // Nothing around you is on any map: a world seen before keeps its map.
        String noted = mapOf(fingerprint);
        if (noted != null) return noted;
        // A dimension seen for the first time belongs to the normal world; a dimension that is known with another spawn point does not.
        String dimension = fingerprint.substring(0, fingerprint.indexOf('|') + 1);
        return known.keySet().stream().anyMatch(print -> print.startsWith(dimension)) ? newMap() : server;
    }
}
