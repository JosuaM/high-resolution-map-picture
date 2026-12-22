package io.github.josuam.highresmap.share.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

/**
 * The player's own history on its way to the map server: coarse movement and own blocks, sent in bundles. Entries are
 * numbered per connection, so that one sent twice does not count twice. Game thread only.
 */
public final class Trail {
    /** A bundle holds at most this many entries and bytes, and more than this many are never kept. */
    private static final int ENTRIES = 200, BYTES = 15 * 1024, KEPT = 2000;

    private final Deque<JsonObject> waiting = new ArrayDeque<>();
    /** The number of the first waiting entry, and of the connection the numbers count for. */
    private int number = 1;
    private int connection;

    public int size() {
        return waiting.size();
    }

    public void add(JsonObject entry) {
        waiting.add(entry);
        if (waiting.size() > KEPT) {
            waiting.removeFirst();
            number++; // the map server sees the gap
        }
    }

    public void clear() {
        waiting.clear();
        number = 1;
        connection = 0;
    }

    /** A new connection starts a new part of the history: the numbering starts again. */
    public void connected(int connection) {
        if (connection == this.connection) return;
        this.connection = connection;
        number = 1;
    }

    /** The next bundle as an object request, or {@code null} if nothing waits. Nothing is removed yet. */
    public JsonObject bundle(boolean last) {
        if (waiting.isEmpty()) return null;
        JsonArray entries = new JsonArray();
        int bytes = 2;
        for (Iterator<JsonObject> it = waiting.iterator(); it.hasNext() && entries.size() < ENTRIES;) {
            JsonObject entry = it.next();
            int length = entry.toString().length() + 1;
            if (bytes + length > BYTES) break;
            bytes += length;
            entries.add(entry);
        }
        JsonObject data = new JsonObject();
        data.addProperty("folge", number);
        data.add("eintraege", entries);
        if (last) data.addProperty("ende", true);
        JsonObject request = new JsonObject();
        request.addProperty("aktion", "fortschreiben");
        request.addProperty("typ", "trace");
        request.add("daten", data);
        return request;
    }

    /** The map server has answered the bundle: its entries are done, unless the connection has changed since. */
    public void done(JsonObject bundle, int connection) {
        if (connection != this.connection) return;
        JsonObject data = bundle.getAsJsonObject("daten");
        int upTo = data.get("folge").getAsInt() + data.getAsJsonArray("eintraege").size();
        while (number < upTo && !waiting.isEmpty()) {
            waiting.removeFirst();
            number++;
        }
    }
}
