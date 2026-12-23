package io.github.josuam.highresmap.waypoints;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Was die Mod schon in Xaero eingetragen hat, je Karte und Welt. Daran erkennt sie, ob ein Punkt noch so dasteht, wie sie
 * ihn eingetragen hat (nur dann ändert sie ihn), und was gelöscht wurde (das kommt nicht wieder).
 */
public final class XaeroState {
    /** Eine Seite (Dimension) eines Punkts. {@code world} {@code null}: wird eingetragen, sobald man in der Dimension ist. */
    public static final class Side {
        public String world, set, name;
        public int x, z, color;
        public Integer y;

        Minimap.Mark mark() {
            return new Minimap.Mark(x, y, z, name, color);
        }
    }

    public static final class Entry {
        public String group;
        /** Nur für einzeln geholte Punkte: live nachziehen. */
        public boolean live;
        /** Mit dem ganzen Set geholt: folgt dessen Namen und dessen Live-Wahl. */
        public boolean follows;
        public Map<String, Side> sides = new LinkedHashMap<>();
    }

    // Nicht „final“: Gson setzt die Felder beim Laden, was Java bei finalen Feldern künftig verbietet.
    public static final class Scope {
        /** Geholte Sets und ob sie live nachgezogen werden. */
        public Map<String, Boolean> groups = new LinkedHashMap<>();
        public Map<String, Entry> points = new LinkedHashMap<>();
    }

    private Map<String, Scope> scopes = new LinkedHashMap<>();
    /** In dieses Set kam zuletzt ein einzelner Punkt. */
    public String lastSet;

    public Scope scope(String key) {
        return scopes.computeIfAbsent(key, k -> new Scope());
    }

    public boolean empty(String key) {
        Scope scope = scopes.get(key);
        return scope == null || scope.points.isEmpty() && scope.groups.isEmpty();
    }

    public static XaeroState load(Path file) {
        try {
            if (Files.exists(file)) {
                XaeroState state = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), XaeroState.class);
                if (state != null && state.scopes != null) return state;
            }
        } catch (IOException | RuntimeException e) {
            // Unlesbar: neu anfangen. Schlimmstenfalls steht ein Punkt nach dem nächsten Holen doppelt da.
        }
        return new XaeroState();
    }

    public void save(Path file) throws IOException {
        Path half = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(half, new Gson().toJson(this), StandardCharsets.UTF_8);
        Files.move(half, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
