package io.github.josuam.highresmap.tasks;

import io.github.josuam.highresmap.inbox.Mail;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.feature.Text;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Aufgaben, Events und Todespunkte aus den Objekten der Karte. Ohne Minecraft, damit der Selbsttest sie prüfen kann. */
public final class Tasks {
    public static final String OPEN = "offen", TAKEN = "uebernommen", DONE = "erledigt";
    public static final int TITLE = 80, DESCRIPTION = 500;

    /** {@code amount}: Freitext der Webseite, etwa "128" oder "2 Stacks". */
    public record Item(String text, String amount, boolean done) {
        public String words() {
            return amount.isBlank() ? text : amount + (amount.chars().allMatch(Character::isDigit) ? "× " : " ") + text;
        }
    }

    /** Die Ids der Bilder einer Aufgabe. */
    public static List<String> pictures(Task task) {
        JsonObject data = task.object.getAsJsonObject("daten");
        List<String> ids = new ArrayList<>();
        if (data.has("bilder") && data.get("bilder").isJsonArray()) {
            for (JsonElement e : data.getAsJsonArray("bilder")) if (e.isJsonPrimitive()) ids.add(e.getAsString());
        }
        return ids;
    }

    /** Ein Material beim Bearbeiten: die Menge als Freitext, der Name, der Haken. */
    public static final class Draft {
        public String amount, text;
        public final boolean done;

        public Draft(String amount, String text, boolean done) {
            this.amount = amount;
            this.text = text;
            this.done = done;
        }
    }

    public static final int MATERIALS = 60, AMOUNT = 20, ITEM = 80;

    /** Die Materialliste aus den Entwürfen; Zeilen ohne Namen fallen weg. */
    public static JsonArray material(List<Draft> drafts) {
        JsonArray list = new JsonArray();
        for (Draft d : drafts) {
            if (d.text.isBlank() || list.size() >= MATERIALS) continue;
            JsonObject item = new JsonObject();
            item.addProperty("text", d.text.strip());
            item.addProperty("anzahl", d.amount.strip());
            item.addProperty("done", d.done);
            list.add(item);
        }
        return list;
    }

    /** {@code place}: {x, z} oder {@code null}. */
    public record Task(String id, String title, String description, String status, String claimer, String claimerId, String area, String event,
            List<Item> material, int[] place, String dimension, Integer world, String created, JsonObject object) {}

    public record Event(String id, String name, boolean active, Integer world, String started, JsonObject object) {}

    public record Death(String id, String name, String playerId, int x, int y, int z, String dimension, Integer world, String at, String event,
            JsonObject object) {}

    private Tasks() {}

    public static Task task(JsonObject object) {
        try {
            JsonObject data = object.getAsJsonObject("daten");
            List<Item> material = new ArrayList<>();
            if (data.has("material") && data.get("material").isJsonArray()) {
                for (JsonElement e : data.getAsJsonArray("material")) {
                    JsonObject m = e.getAsJsonObject();
                    material.add(new Item(Text.plain(string(m, "text"), 80), Text.plain(string(m, "anzahl"), 20),
                            m.has("done") && m.get("done").getAsBoolean()));
                }
            }
            JsonObject claimer = data.has("uebernommenVon") && data.get("uebernommenVon").isJsonObject() ? data.getAsJsonObject("uebernommenVon") : null;
            int[] place = null;
            if (object.has("ort") && object.get("ort").isJsonObject()) {
                JsonObject at = object.getAsJsonObject("ort");
                place = new int[] {at.get("x").getAsInt(), at.get("z").getAsInt()};
            }
            return new Task(string(object, "id"), Text.plain(string(data, "titel"), TITLE), Text.plain(string(data, "beschreibung"), 2000),
                    string(data, "status"), claimer == null ? "" : Text.plain(string(claimer, "name"), 32), claimer == null ? "" : key(string(claimer, "id")),
                    string(data, "bereich"), string(data, "event"), material, place, string(object, "dimension"), number(object, "welt"),
                    string(object, "erstelltAm"), object);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static Event event(JsonObject object) {
        try {
            JsonObject data = object.getAsJsonObject("daten");
            if (!data.has("name")) return null;
            return new Event(string(object, "id"), Text.plain(string(data, "name"), 60), "aktiv".equals(string(data, "zustand")),
                    number(object, "welt"), string(object, "erstelltAm"), object);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static Death death(JsonObject object) {
        try {
            JsonObject data = object.getAsJsonObject("daten"), player = data.getAsJsonObject("spieler");
            return new Death(string(object, "id"), Text.plain(string(player, "name"), 32), key(string(player, "id")), data.get("x").getAsInt(),
                    data.get("y").getAsInt(), data.get("z").getAsInt(), string(object, "dimension"), number(object, "welt"),
                    string(object, "erstelltAm"), string(data, "event"), object);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String key(String uuid) {
        return Mail.key(uuid);
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static Integer number(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsInt() : null;
    }

    /** Erst übernommene, dann offene, dann erledigte; darin die neuesten zuerst. */
    public static List<Task> list(List<JsonObject> objects, Integer world) {
        List<Task> list = new ArrayList<>();
        for (JsonObject object : objects) {
            Task task = task(object);
            if (task != null && (task.world == null || world == null || Objects.equals(task.world, world))) list.add(task);
        }
        list.sort(Comparator.<Task>comparingInt(t -> t.status.equals(TAKEN) ? 0 : t.status.equals(OPEN) ? 1 : 2)
                .thenComparing(Task::created, Comparator.reverseOrder()));
        return list;
    }

    /** Das laufende Event dieser Welt, das neueste; sonst {@code null}. */
    public static Event running(List<JsonObject> objects, Integer world) {
        Event found = null;
        for (JsonObject object : objects) {
            Event e = event(object);
            if (e == null || !e.active || !Objects.equals(e.world, world)) continue;
            if (found == null || e.started.compareTo(found.started) > 0) found = e;
        }
        return found;
    }

    /** Die Materialliste mit umgeschaltetem Haken, wie sie zum Server geht. */
    public static JsonArray toggled(Task task, int index) {
        JsonArray list = task.object.getAsJsonObject("daten").getAsJsonArray("material").deepCopy();
        JsonObject item = list.get(index).getAsJsonObject();
        item.addProperty("done", !(item.has("done") && item.get("done").getAsBoolean()));
        return list;
    }
}
