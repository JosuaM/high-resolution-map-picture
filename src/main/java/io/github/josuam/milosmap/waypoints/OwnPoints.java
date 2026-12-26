package io.github.josuam.milosmap.waypoints;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Eigene Wegpunkte und Todespunkte ohne Kartenserver: eine Datei je Server im Ordner seiner Karte. Sie bleiben auf diesem
 * Rechner. Ohne Spielklassen, damit der Selbsttest sie prüfen kann.
 */
public final class OwnPoints {
    public static final String FILE = "own-points.json";
    /** So viele Todespunkte bleiben, die neuesten. */
    public static final int DEATHS = 5;

    /** Ein Punkt. {@code dimension}: {@code overworld}, {@code nether} oder {@code end}. */
    public record Own(String name, String dimension, int x, int y, int z, boolean death) {}

    private record Saved(List<Own> points) {}

    private final Path file;
    private final List<Own> points = new ArrayList<>();
    private int revision;

    public OwnPoints(Path file) {
        this.file = file;
        try {
            if (Files.isRegularFile(file)) {
                Saved saved = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Saved.class);
                if (saved != null && saved.points() != null) {
                    saved.points().stream().filter(p -> p != null && p.name() != null && p.dimension() != null).forEach(points::add);
                }
            }
        } catch (IOException | JsonParseException e) {
            // Unlesbar: beiseitelegen, damit das nächste Speichern nichts davon überschreibt.
            try {
                Files.move(file, file.resolveSibling(FILE + ".broken"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // bleibt liegen
            }
        }
    }

    public List<Own> all() { return List.copyOf(points); }

    public int revision() { return revision; }

    public List<Own> in(String dimension) {
        return points.stream().filter(p -> p.dimension().equals(dimension)).toList();
    }

    /** Ein neuer Wegpunkt; ohne Namen heißt er „{@code prefix} N“ mit der nächsten freien Zahl. */
    public Own add(String name, String prefix, String dimension, int x, int y, int z) throws IOException {
        String title = name;
        for (int n = 1; title == null || title.isBlank(); n++) {
            String free = prefix + " " + n;
            if (points.stream().noneMatch(p -> p.name().equals(free))) title = free;
        }
        Own own = new Own(title, dimension, x, y, z, false);
        points.add(own);
        save();
        return own;
    }

    public void died(String name, String dimension, int x, int y, int z) throws IOException {
        points.add(new Own(name, dimension, x, y, z, true));
        while (points.stream().filter(Own::death).count() > DEATHS) points.remove(points.stream().filter(Own::death).findFirst().orElseThrow());
        save();
    }

    public boolean remove(Own own) throws IOException {
        if (!points.remove(own)) return false;
        save();
        return true;
    }

    private void save() throws IOException {
        revision++;
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(FILE + ".tmp");
        Files.writeString(temp, new Gson().toJson(new Saved(points)), StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
