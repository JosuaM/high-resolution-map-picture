package io.github.josuam.highresmap.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The palette of one world: which textures exist and how they are treated. Every map column only refers to this table with a
 * small id. The palette only ever grows (ids stay valid forever) and is stored as a text file.
 */
public final class Palette {
    /** The block covers everything below it (no need to look further down). */
    public static final int OPAQUE = 1;
    /** Water: gets darker and more opaque with depth. */
    public static final int WATER = 2;
    /** Leaves: the texture has holes but is drawn as a closed surface. */
    public static final int LEAVES = 4;

    /** One entry; {@code texture} is the file below {@code textures/} without extension, e.g. {@code minecraft/block/grass_block_top}. */
    public record Entry(String texture, int flags, int average, String blockName) {
        public boolean isOpaque() { return (flags & OPAQUE) != 0; }
        public boolean isWater() { return (flags & WATER) != 0; }
        public boolean isLeaves() { return (flags & LEAVES) != 0; }
    }

    private final Path file;
    /** Read without a lock (several drawing threads); written rarely, under the lock of {@link #idFor}. */
    private final List<Entry> entries = new CopyOnWriteArrayList<>();
    private final Map<String, Integer> ids = new HashMap<>();
    /** A line could not be written: the file no longer matches the ids and is written again as a whole, never appended to. */
    private boolean unsaved;
    /** Steigt, wenn ein vorhandener Eintrag anders aussieht: abgelegte Kartenbilder gelten dann nicht mehr. */
    private volatile int revision;

    public Palette(Path file) throws IOException {
        this.file = file;
        Path changed = revisionFile();
        if (Files.isRegularFile(changed)) {
            try {
                revision = Integer.parseInt(Files.readString(changed).trim());
            } catch (NumberFormatException damaged) {
                revision = (int) Files.getLastModifiedTime(changed).toMillis(); // irgendein neuer Wert genügt
            }
        }
        entries.add(null); // id 0 = empty
        if (Files.isRegularFile(file)) {
            // Brach das Schreiben mitten in einer Zeile ab, hinge die nächste an ihr fest und alle folgenden Nummern verrutschten:
            // dann wird die Datei beim nächsten Schreiben ganz neu geschrieben.
            unsaved = !endsWithLineBreak(file);
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] parts = line.split("\t", -1);
                if (parts.length < 4) { entries.add(null); continue; } // still occupy the id
                try {
                    Entry e = new Entry(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), parts[3]);
                    entries.add(e);
                    ids.put(key(e.texture, e.flags), entries.size() - 1);
                } catch (NumberFormatException ignored) {
                    // Skip a damaged line, but keep its id occupied so that all following ids stay correct.
                    entries.add(null);
                }
            }
        }
    }

    private static boolean endsWithLineBreak(Path file) throws IOException {
        try (var channel = java.nio.channels.FileChannel.open(file, StandardOpenOption.READ)) {
            if (channel.size() == 0) return true;
            var last = java.nio.ByteBuffer.allocate(1);
            channel.read(last, channel.size() - 1);
            return last.get(0) == '\n';
        }
    }

    private static String key(String texture, int flags) { return texture + "|" + flags; }

    /** Returns the id of the entry and creates it if needed. The id fits into 15 bits; 0 means the palette is full. */
    public synchronized int idFor(String texture, int flags, int average, String blockName) {
        Integer existing = ids.get(key(texture, flags));
        if (existing != null) { flush(); return existing; }
        if (entries.size() >= Short.MAX_VALUE) return 0;
        entries.add(new Entry(texture, flags, average, blockName));
        int id = entries.size() - 1;
        ids.put(key(texture, flags), id);
        if (unsaved) {
            flush();
            return id;
        }
        try {
            Files.createDirectories(file.getParent());
            String line = texture + "\t" + flags + "\t" + average + "\t" + blockName.replace('\t', ' ') + "\n";
            Files.writeString(file, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            unsaved = true;
        }
        return id;
    }

    /** Writes the palette if an earlier write failed; otherwise it does nothing. */
    public synchronized void flush() {
        if (!unsaved) return;
        try {
            writeAll();
        } catch (IOException e) {
            // Still not possible: the next call tries again.
        }
    }

    private void writeAll() throws IOException {
        StringBuilder lines = new StringBuilder();
        for (int i = 1; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (e != null) lines.append(e.texture).append('\t').append(e.flags).append('\t').append(e.average).append('\t').append(e.blockName.replace('\t', ' '));
            lines.append('\n');
        }
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, lines.toString(), StandardCharsets.UTF_8);
        Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        unsaved = false;
    }

    /**
     * Gives an existing id another picture (maps recorded by an older version of the mod showed plants from the side).
     * Rewrites the palette file.
     */
    public synchronized void replace(int id, String texture, int flags, int average) throws IOException {
        Entry old = get(id);
        if (old == null) return;
        ids.remove(key(old.texture, old.flags));
        entries.set(id, new Entry(texture, flags, average, old.blockName));
        ids.putIfAbsent(key(texture, flags), id);
        unsaved = true; // if this write fails, a later one repeats it
        writeAll();
        if (!old.texture.equals(texture) || old.flags != flags || old.average != average) {
            revision++;
            Files.writeString(revisionFile(), Integer.toString(revision));
        }
    }

    public int revision() { return revision; }

    private Path revisionFile() { return file.resolveSibling("palette.revision"); }

    public Entry get(int id) {
        return id > 0 && id < entries.size() ? entries.get(id) : null;
    }

    public int size() { return entries.size(); }
}
