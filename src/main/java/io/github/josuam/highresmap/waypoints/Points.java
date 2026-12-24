package io.github.josuam.highresmap.waypoints;

import java.util.Set;
import java.util.stream.Collectors;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Sets und Wegpunkte, wie der Kartenserver sie schickt, und die Anfragen, die sie ändern. Ohne Spielklassen, damit der
 * Selbsttest alles prüfen kann.
 */
public final class Points {
    public static final String OVERWORLD = "overworld", NETHER = "nether", END = "end";

    private Points() {}

    /** Ein Set. {@code visibility}: "oeffentlich", "geschuetzt" oder "teamintern". */
    public record Group(String id, String name, String visibility, int rev, Integer world, int order) {}

    /** Eine Stelle; {@code y} ist {@code null}, wenn keine Höhe bekannt ist. */
    public record Pos(int x, Integer y, int z) {}

    /** Ein Wegpunkt. {@code stored}: was gespeichert ist; gekoppelt ist das nur eine der beiden Seiten. */
    public record Point(String id, String group, String title, int rev, Integer world, Map<String, Pos> stored, boolean coupled, String color) {
        /** Die Stelle in dieser Dimension, gerechnet wie beim Portal; {@code null}, wenn es den Punkt dort nicht gibt. */
        public Pos at(String dimension) {
            Pos own = stored.get(dimension);
            if (own != null || !coupled) return own;
            if (NETHER.equals(dimension) && stored.get(OVERWORLD) instanceof Pos over) {
                return new Pos(Math.floorDiv(over.x(), 8), over.y(), Math.floorDiv(over.z(), 8));
            }
            if (OVERWORLD.equals(dimension) && stored.get(NETHER) instanceof Pos under) return new Pos(under.x() * 8, under.y(), under.z() * 8);
            return null;
        }

        /** Alle Seiten, die es gibt: gekoppelt Oberwelt und Nether, das Ende nur für sich. */
        public Map<String, Pos> all() {
            Map<String, Pos> sides = new LinkedHashMap<>();
            for (String dimension : List.of(OVERWORLD, NETHER, END)) if (at(dimension) instanceof Pos pos) sides.put(dimension, pos);
            return sides;
        }
    }

    // ----- Lesen -------------------------------------------------------------------------------------------------------------

    /** Die Sets dieser Welt, sortiert. {@code world} {@code null}: die Karte kennt keine Welten, dann alle. */
    public static List<Group> groups(List<JsonObject> objects, Integer world) {
        List<Group> groups = new ArrayList<>();
        for (JsonObject object : objects) {
            try {
                Integer own = number(object, "welt");
                if (world != null && own != null && !own.equals(world)) continue;
                JsonObject data = object.getAsJsonObject("daten");
                Integer order = number(data, "ordnung");
                groups.add(new Group(object.get("id").getAsString(), data.get("name").getAsString(), text(object, "sichtbarkeit", "geschuetzt"),
                        object.get("rev").getAsInt(), own, order == null ? 0 : order));
            } catch (RuntimeException e) {
                // Ein Set, das diese Mod nicht lesen kann.
            }
        }
        groups.sort(Comparator.comparingInt(Group::order).thenComparing(g -> g.name().toLowerCase(Locale.ROOT)));
        return groups;
    }

    /** Die Punkte dieser Sets, nach Namen sortiert. */
    public static List<Point> points(List<JsonObject> objects, List<Group> groups) {
        Set<String> ids = groups.stream().map(Group::id).collect(Collectors.toSet());
        List<Point> points = new ArrayList<>();
        for (JsonObject object : objects) {
            try {
                JsonObject data = object.getAsJsonObject("daten");
                String group = data.get("set").getAsString();
                if (!ids.contains(group)) continue;
                Map<String, Pos> stored = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> side : data.getAsJsonObject("positionen").entrySet()) {
                    JsonObject p = side.getValue().getAsJsonObject();
                    stored.put(side.getKey(), new Pos(p.get("x").getAsInt(), number(p, "y"), p.get("z").getAsInt()));
                }
                points.add(new Point(object.get("id").getAsString(), group, data.get("titel").getAsString(), object.get("rev").getAsInt(),
                        number(object, "welt"), stored, !"entkoppelt".equals(text(data, "kopplung", "gekoppelt")), text(data, "farbe", "")));
            } catch (RuntimeException e) {
                // Ein Punkt, den diese Mod nicht lesen kann.
            }
        }
        points.sort(Comparator.comparing(p -> p.title().toLowerCase(Locale.ROOT)));
        return points;
    }

    private static Integer number(JsonObject object, String field) {
        JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsInt() : null;
    }

    private static String text(JsonObject object, String field, String fallback) {
        JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : fallback;
    }

    // ----- Ändern ------------------------------------------------------------------------------------------------------------

    public static JsonObject createGroup(String name, String visibility, Integer world) {
        JsonObject data = new JsonObject();
        data.addProperty("name", name);
        data.addProperty("sichtbarkeit", visibility);
        if (world != null) data.addProperty("welt", world);
        return request("anlegen", "waypoint_set", null, null, data);
    }

    public static JsonObject createPoint(String group, String title, String dimension, Pos pos) {
        JsonObject data = new JsonObject();
        data.addProperty("set", group);
        data.addProperty("titel", title);
        data.add("positionen", positions(Map.of(dimension, pos)));
        data.addProperty("kopplung", "gekoppelt");
        return request("anlegen", "waypoint", null, null, data);
    }

    public static JsonObject change(String type, String id, int rev, JsonObject data) {
        return request("aendern", type, id, rev, data);
    }

    public static JsonObject delete(String type, String id, int rev) {
        return request("loeschen", type, id, rev, null);
    }

    /**
     * Die Felder, wenn der Punkt in dieser Dimension an eine neue Stelle kommt. Gekoppelt bleibt nur diese Seite
     * gespeichert (die andere wird gerechnet); entkoppelt ändert sich nur sie.
     */
    public static JsonObject moved(Point point, String dimension, Pos pos) {
        Map<String, Pos> sides = new LinkedHashMap<>();
        if (point.coupled() && !END.equals(dimension)) sides.put(dimension, pos);
        else {
            sides.putAll(point.stored());
            sides.put(dimension, pos);
        }
        JsonObject data = new JsonObject();
        data.add("positionen", positions(sides));
        data.addProperty("kopplung", point.coupled() ? "gekoppelt" : "entkoppelt");
        return data;
    }

    /** Oberwelt und Nether einzeln verschiebbar machen: beide Seiten werden so gespeichert, wie sie jetzt sind. */
    public static JsonObject decoupled(Point point) {
        JsonObject data = new JsonObject();
        data.add("positionen", positions(point.all()));
        data.addProperty("kopplung", "entkoppelt");
        return data;
    }

    /** Wieder koppeln: es zählt die Seite, auf der man gerade steht. */
    public static JsonObject coupled(Point point, String dimension) {
        String from = point.at(dimension) != null && !END.equals(dimension) ? dimension : point.at(OVERWORLD) != null ? OVERWORLD : NETHER;
        JsonObject data = new JsonObject();
        data.add("positionen", positions(Map.of(from, point.at(from))));
        data.addProperty("kopplung", "gekoppelt");
        return data;
    }

    private static JsonObject positions(Map<String, Pos> sides) {
        JsonObject all = new JsonObject();
        sides.forEach((dimension, pos) -> {
            JsonObject p = new JsonObject();
            p.addProperty("x", pos.x());
            if (pos.y() != null) p.addProperty("y", pos.y());
            p.addProperty("z", pos.z());
            all.add(dimension, p);
        });
        return all;
    }

    private static JsonObject request(String action, String type, String id, Integer rev, JsonObject data) {
        JsonObject request = new JsonObject();
        request.addProperty("aktion", action);
        request.addProperty("typ", type);
        if (id != null) request.addProperty("objektId", id);
        if (rev != null) request.addProperty("rev", rev);
        if (data != null) request.add("daten", data);
        return request;
    }

    /** Die Dimension des Kartenservers zu einer Ebene der Karte, {@code null} für andere Dimensionen. */
    public static String dimensionOf(String layer) {
        if (layer.startsWith("minecraft_overworld")) return OVERWORLD;
        if (layer.startsWith("minecraft_the_nether")) return NETHER;
        if (layer.startsWith("minecraft_the_end")) return END;
        return null;
    }
}
