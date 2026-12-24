package io.github.josuam.highresmap.share.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Collections;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The objects of the map this player may see (waypoints, tasks, death points, lock zones and so on), as the map server sends
 * them. Held in memory only; after a reconnect only what changed since is asked for. Filled from the connection thread and
 * read by the game, so everything here is synchronized.
 */
public final class MapObjects {
    private final Map<String, JsonObject> all = new LinkedHashMap<>();
    /** The change number of the map server up to which everything is here, {@code -1} before the first load. */
    private long change = -1;
    private volatile int revision;

    /** Grows with every change, so a reader knows whether to look again. */
    public int revision() {
        return revision;
    }

    /** Whether everything has been loaded: only then does a missing object mean that it is gone. */
    public synchronized boolean complete() {
        return change >= 0;
    }

    public synchronized void clear() {
        all.clear();
        change = -1;
        revision++;
    }

    /** {@code objektNeu}: one object was created, changed or is gone. */
    public synchronized void event(JsonObject event) {
        String id = text(event, "objektId");
        if (id == null) return;
        if (event.has("geloescht")) all.remove(id);
        else if (event.has("objekt")) all.put(id, event.getAsJsonObject("objekt"));
        else if (event.has("anhang") && grow(id, event)) { /* ein Strich, der gerade gezogen wird, wächst */ }
        else return;
        revision++;
    }

    /** {@code anhang}: neue Punkte am Ende eines offenen Strichs. {@code false}: unbekannt oder schon enthalten. */
    private boolean grow(String id, JsonObject event) {
        JsonObject old = all.get(id);
        if (old == null || !event.has("rev") || old.has("rev") && old.get("rev").getAsInt() >= event.get("rev").getAsInt()) return false;
        JsonElement more = event.getAsJsonObject("anhang").get("punkte");
        if (more == null || !more.isJsonArray()) return false;
        JsonObject copy = old.deepCopy();
        JsonObject data = copy.getAsJsonObject("daten");
        if (data == null || !data.has("punkte")) return false;
        data.getAsJsonArray("punkte").addAll(more.getAsJsonArray());
        copy.add("rev", event.get("rev"));
        all.put(id, copy);
        return true;
    }

    /** The lock zones of the welcome: all there are. */
    public synchronized void zones(JsonArray zones) {
        all.values().removeIf(o -> "zone".equals(text(o, "typ")));
        for (JsonElement element : zones) put(element.getAsJsonObject());
        revision++;
    }

    /** What to ask for next: everything, or only what changed since. */
    public synchronized JsonObject request(Long after) {
        JsonObject request = new JsonObject();
        request.addProperty("aktion", "lesen");
        if (change >= 0) request.addProperty("ab", change);
        if (after != null) {
            JsonObject filter = new JsonObject();
            filter.addProperty("nach", after);
            request.add("filter", filter);
        }
        return request;
    }

    /**
     * Takes one page of the answer to {@link #request}. Returns where the next page starts, or {@code null} when done.
     *
     * @param first whether this is the answer to the first page
     */
    public synchronized Long page(JsonObject answer, boolean first) {
        if (!answer.has("ok") || !answer.get("ok").getAsBoolean()) return null;
        if (first && answer.has("neuLaden") && answer.get("neuLaden").getAsBoolean()) {
            // Die Sperrzonen bleiben: Die Begrüßung nannte alle, und bis zur letzten Seite darf nichts von dort hinausgehen.
            all.values().removeIf(o -> !"zone".equals(text(o, "typ")));
            change = -1;
        }
        for (JsonElement element : answer.getAsJsonArray("objekte")) put(element.getAsJsonObject());
        if (answer.has("geloescht")) {
            for (JsonElement element : answer.getAsJsonArray("geloescht")) all.remove(text(element.getAsJsonObject(), "objektId"));
        }
        revision++;
        if (answer.has("weiter")) return answer.get("weiter").getAsLong();
        change = answer.get("aenderung").getAsLong();
        return null;
    }

    private void put(JsonObject object) {
        String id = text(object, "id");
        if (id != null) all.put(id, object);
    }

    private final Map<String, List<JsonObject>> byType = new HashMap<>();
    private int byTypeAt = -1;

    /**
     * All objects of one kind ({@code "death"}, {@code "zone"} and so on). The map and the HUD ask in every frame: the list is
     * only put together again after a change, and it must not be changed by the caller.
     */
    public synchronized List<JsonObject> of(String type) {
        if (byTypeAt != revision) {
            byType.clear();
            byTypeAt = revision;
        }
        return byType.computeIfAbsent(type, wanted -> {
            List<JsonObject> list = new ArrayList<>();
            for (JsonObject object : all.values()) if (wanted.equals(text(object, "typ"))) list.add(object);
            return Collections.unmodifiableList(list);
        });
    }

    /**
     * The active lock zones of a world, rounded to whole chunks like the map server does it.
     *
     * @param world the number of the world on the map server, {@code null} if the map has none
     */
    public synchronized List<Worlds.Area> locked(Integer world) {
        List<Worlds.Area> zones = new ArrayList<>();
        for (JsonObject object : of("zone")) {
            try {
                JsonElement own = object.get("welt");
                if (world != null && own != null && !own.isJsonNull() && own.getAsInt() != world) continue;
                JsonObject data = object.getAsJsonObject("daten");
                if (!data.get("aktiv").getAsBoolean()) continue;
                int x1 = data.get("x1").getAsInt(), x2 = data.get("x2").getAsInt();
                int z1 = data.get("z1").getAsInt(), z2 = data.get("z2").getAsInt();
                zones.add(new Worlds.Area("", object.get("dimension").getAsString(), Math.min(x1, x2) >> 4 << 4, Math.min(z1, z2) >> 4 << 4,
                        Math.max(x1, x2) | 15, Math.max(z1, z2) | 15));
            } catch (RuntimeException e) {
                // A zone the mod cannot read: the map server drops what comes from there anyway.
            }
        }
        return zones;
    }

    private static String text(JsonObject object, String field) {
        JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }
}
