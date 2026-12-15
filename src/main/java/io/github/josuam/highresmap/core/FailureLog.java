package io.github.josuam.highresmap.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * The history of upload failures ({@code errors.txt}): one line per failure, {@code seconds TAB message}, newest first.
 * A broken line is skipped, never the whole file: otherwise the next entry would overwrite the good ones.
 */
public final class FailureLog {
    public record Entry(long time, String message) {}

    private FailureLog() {}

    /** The noted failures, newest first. A line that cannot be read is skipped; a file that cannot be read at all (disk error) counts as empty. */
    public static List<Entry> read(Path file) {
        try {
            return load(file);
        } catch (IOException e) {
            return new ArrayList<>();
        }
    }

    private static List<Entry> load(Path file) throws IOException {
        List<Entry> result = new ArrayList<>();
        if (!Files.isRegularFile(file)) return result;
        // Lenient decoding: wrong bytes become a replacement character in that one line, not an error for the whole file.
        for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\\R")) {
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            try {
                result.add(new Entry(Long.parseLong(line.substring(0, tab)), line.substring(tab + 1)));
            } catch (NumberFormatException e) {
                // broken line: skipped
            }
        }
        return result;
    }

    /**
     * Notes a failure once. Returns {@code true} when it is in the file afterwards (new or already there), {@code false} when the
     * file could not be written (the caller may try again).
     */
    public static boolean add(Path file, long time, String message, int limit) {
        List<Entry> all;
        try {
            all = new ArrayList<>(load(file));
        } catch (IOException e) {
            return false; // exists but cannot be read now: writing would throw the whole history away
        }
        for (Entry f : all) if (f.time() == time) return true;
        all.add(0, new Entry(time, message.replaceAll("[\\t\\r\\n]+", " ")));
        List<String> lines = all.stream().limit(limit).map(f -> f.time() + "\t" + f.message()).toList();
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, lines, StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
