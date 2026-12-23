package io.github.josuam.highresmap.trail;

import com.google.gson.Gson;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Die Spur auf diesem PC: eine Zeile je Eintrag im Ordner der Welt. Sie verlässt den Rechner nie. Über {@link #MOST} Einträge
 * hinaus fallen die ältesten weg. Nur auf dem Spielthread benutzen; das Schreiben gibt {@link #save} zum Ausführen zurück.
 */
public final class LocalTrail {
    static final int MOST = 20_000;
    /** So viel darf die Datei über die Grenze wachsen, bevor sie neu geschrieben wird. */
    private static final int SLACK = 2_000;
    private static final Gson GSON = new Gson();

    private final Path file;
    private final List<History.Entry> entries = new ArrayList<>();
    private int saved, inFile, changes;
    private boolean rewrite;

    LocalTrail(Path file) {
        this.file = file;
        boolean torn = false;
        try {
            if (Files.exists(file)) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    try {
                        History.Entry e = GSON.fromJson(line, History.Entry.class);
                        if (e != null && e.type() != null && e.dimension() != null) entries.add(e);
                    } catch (RuntimeException ignored) {
                        // Eine abgerissene letzte Zeile: die Datei wird neu geschrieben, sonst hinge der nächste Eintrag an ihr.
                        torn = true;
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        inFile = entries.size();
        rewrite = torn || inFile > MOST;
        trim();
        saved = entries.size();
    }

    Path file() {
        return file;
    }

    /** Die Einträge, die ältesten zuerst. */
    List<History.Entry> entries() {
        return Collections.unmodifiableList(entries);
    }

    /** Wächst mit jeder Änderung. */
    int changes() {
        return changes;
    }

    void add(History.Entry entry) {
        entries.add(entry);
        changes++;
        // Nicht bei jedem Eintrag vorne wegschneiden.
        if (entries.size() > MOST + SLACK) {
            trim();
            rewrite = true;
        }
    }

    private void trim() {
        int over = entries.size() - MOST;
        if (over <= 0) return;
        entries.subList(0, over).clear();
        saved = Math.max(0, saved - over);
    }

    /** Was seit dem letzten Mal dazukam, zum Schreiben auf einem anderen Thread; {@code null}, wenn nichts ansteht. */
    Runnable save() {
        boolean all = rewrite || inFile + entries.size() - saved > MOST + SLACK;
        if (!all && saved == entries.size()) return null;
        if (all) trim();
        List<History.Entry> out = new ArrayList<>(all ? entries : entries.subList(saved, entries.size()));
        saved = entries.size();
        inFile = all ? out.size() : inFile + out.size();
        rewrite = false;
        return () -> write(out, all);
    }

    private void write(List<History.Entry> out, boolean all) {
        try {
            Files.createDirectories(file.getParent());
            Path target = all ? file.resolveSibling(file.getFileName() + ".part") : file;
            try (BufferedWriter writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    all ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND)) {
                for (History.Entry e : out) writer.write(GSON.toJson(e) + "\n");
            }
            if (all) Files.move(target, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Vergisst alles; das Löschen der Datei gibt es zum Ausführen zurück. */
    Runnable clear() {
        entries.clear();
        saved = inFile = 0;
        rewrite = false;
        changes++;
        return () -> {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    /** Alle Einträge als Tabelle (CSV). */
    static String csv(List<History.Entry> entries) {
        StringBuilder out = new StringBuilder("zeit,art,dimension,x,y,z,block,details,sicher\n");
        for (History.Entry e : entries) {
            out.append(Instant.ofEpochMilli(e.time()).truncatedTo(ChronoUnit.SECONDS)).append(',').append(e.type()).append(',')
                    .append(quoted(e.dimension())).append(',').append(e.x()).append(',').append(e.y()).append(',').append(e.z()).append(',')
                    .append(quoted(e.block())).append(',').append(quoted(e.details())).append(',').append(e.unsure() ? "nein" : "ja").append('\n');
        }
        return out.toString();
    }

    private static String quoted(String text) {
        if (text == null) return "";
        return text.matches("[^,\"\\n]*") ? text : "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
