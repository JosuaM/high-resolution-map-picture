package io.github.josuam.highresmap.trail;

import java.util.Objects;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Ein eigener oder gelesener Verlauf, ohne Minecraft: Einträge, Wege daraus und was aus einer Kiste bewegt wurde. */
public final class History {
    static final String MOVE = "bewegen", PLACED = "block_setzen", BROKEN = "block_entfernen", ACTION = "aktion", DEATH = "tod";
    /** Weiter auseinander wird kein Weg gezogen (Teleport, Portal), nach langer Pause nur noch kurze Stücke. */
    private static final double JUMP = 512, AFTER_PAUSE = 64;
    private static final long PAUSE_MS = 600_000;
    /** So lang darf der Zusatz eines Eintrags beim Kartenserver sein. */
    static final int DETAILS = 120;

    /** {@code world}: die Nummer der Welt beim Kartenserver, {@code null} beim Verlauf auf diesem PC. */
    public record Entry(String type, long time, boolean unsure, Integer world, String dimension, int x, int y, int z, String block,
            String details) {
        boolean placed() {
            return !dimension.isEmpty();
        }
    }

    /** Ein Stück Aufzeichnung beim Kartenserver (eine Verbindung). */
    public record Segment(String id, int rev, String player, long start, long end, int moves, int blocks, int actions, int gaps,
            JsonObject object) {}

    private History() {}

    static Segment segment(JsonObject object) {
        try {
            JsonObject data = object.getAsJsonObject("daten"), counts = data.getAsJsonObject("zaehler");
            return new Segment(object.get("id").getAsString(), object.get("rev").getAsInt(),
                    text(data.getAsJsonObject("spieler"), "name"), time(data, "startAm"), time(data, "endeAm"),
                    number(counts, "bewegen"), number(counts, "block"), number(counts, "aktion"), number(counts, "luecken"), object);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Ein Eintrag vom Kartenserver; {@code null}, wenn er nicht zu lesen ist. */
    static Entry entry(JsonObject e) {
        try {
            String type = e.get("typ").getAsString();
            long at = time(e, e.has("clientZeit") ? "clientZeit" : "zeit");
            boolean unsure = "unsicher".equals(text(e, "sicherheit"));
            Integer world = e.has("welt") && !e.get("welt").isJsonNull() ? e.get("welt").getAsInt() : null;
            // Verbinden, Schalter und Lücken haben keinen Ort.
            String dimension = e.has("x") ? text(e, "dimension") : "";
            return new Entry(type, at, unsure, world, dimension, number(e, "x"), number(e, "y"), number(e, "z"), text(e, "block"),
                    text(e, "details"));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String text(JsonObject o, String name) {
        return o.has(name) && !o.get(name).isJsonNull() ? o.get(name).getAsString() : "";
    }

    private static int number(JsonObject o, String name) {
        return o.has(name) && !o.get(name).isJsonNull() ? o.get(name).getAsInt() : 0;
    }

    private static long time(JsonObject o, String name) {
        String at = text(o, name);
        return at.isEmpty() ? 0 : Instant.parse(at).toEpochMilli();
    }

    /**
     * Die Wege aus den Bewegungspunkten, in ihrer Reihenfolge. Ein neuer beginnt bei anderer Welt oder Dimension, nach einem
     * Sprung und wo die Aufzeichnung eine Lücke hat oder der Standort aus war.
     */
    static List<List<Entry>> routes(List<Entry> entries) {
        List<List<Entry>> routes = new ArrayList<>();
        List<Entry> route = null;
        Entry last = null;
        for (Entry e : entries) {
            if (!e.type().equals(MOVE)) {
                if (e.type().equals("luecke") || e.type().equals("positionsmodus") || e.type().equals("verbinden")) last = null;
                continue;
            }
            if (!e.placed()) continue;
            double apart = last == null ? 0 : Math.hypot(e.x() - last.x(), e.z() - last.z());
            if (last == null || !last.dimension().equals(e.dimension()) || !Objects.equals(last.world(), e.world())
                    || apart > JUMP || apart > AFTER_PAUSE && e.time() - last.time() > PAUSE_MS) {
                route = new ArrayList<>();
                routes.add(route);
            }
            route.add(e);
            last = e;
        }
        return routes;
    }

    /**
     * Was der Spieler selbst zwischen Öffnen und Schließen einer Kiste bewegt hat: „-3 diamond“ herausgenommen, „+5 cobblestone“
     * hineingelegt. Gezählt wird nur, was auf beiden Seiten zusammenpasst; was andere in der Zeit taten, zählt nicht mit.
     * {@code null}, wenn nichts bewegt wurde.
     */
    static String moved(Map<String, Integer> boxBefore, Map<String, Integer> boxAfter, Map<String, Integer> ownBefore,
            Map<String, Integer> ownAfter) {
        TreeMap<String, Integer> items = new TreeMap<>();
        boxBefore.keySet().forEach(k -> items.put(k, 0));
        boxAfter.keySet().forEach(k -> items.put(k, 0));
        List<String> parts = new ArrayList<>();
        for (String item : items.keySet()) {
            int box = boxAfter.getOrDefault(item, 0) - boxBefore.getOrDefault(item, 0);
            int own = ownAfter.getOrDefault(item, 0) - ownBefore.getOrDefault(item, 0);
            int count = box < 0 ? -Math.min(-box, Math.max(0, own)) : Math.min(box, Math.max(0, -own));
            if (count != 0) parts.add((count > 0 ? "+" : "") + count + " " + item);
        }
        if (parts.isEmpty()) return null;
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            String next = (i == 0 ? "" : ", ") + parts.get(i);
            // Am Ende bleibt Platz für „, …“.
            if (words.length() + next.length() > DETAILS - 3) return words.append(", …").toString();
            words.append(next);
        }
        return words.toString();
    }
}
