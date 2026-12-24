package io.github.josuam.highresmap.share.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.Supplier;

/**
 * Decides which chunks have to go to the map although nothing in them changed while we were watching: somebody built there
 * without the mod. For every chunk that was loaded the game side reports a short hash of what is seen from above, together
 * with a packed picture of it ({@link Look}). The map server remembers the hash it last got completely, is asked in batches,
 * and names the chunks that differ; only those are sent. A chunk that was flown past keeps its picture here until the map
 * has it, however long that takes, also when it is unloaded long before. One question at a time, but the next one is asked
 * while the chunks of the last answers are still on their way. Knows nothing about Minecraft or the connection; one of these
 * per dimension. Game thread only.
 */
public final class Reconciler {
    /** A chunk is asked about once it has looked the same for this long: its live changes have gone out by then. */
    public static final long STABLE_MS = 3000;
    static final long ASK_EVERY_MS = 1200, ANSWER_MS = 30_000, BUSY_MS = 5000, TAKEN_MS = 30_000;
    static final int BATCH = 100;
    /** With nothing to ask about, the chunks are gone through again only after this long. */
    static final long LOOK_AGAIN_MS = 250;
    /** So few chunks are asked about at least, once there is room. */
    static final int SMALL_BATCH = 16;
    /** How many chunks are remembered at most (about a kilobyte each); beyond that the oldest unloaded ones are given up. */
    static final int LIMIT = 30_000;
    /** A picture older than this is not sent any more: the place has likely changed since. */
    public static final long MAX_AGE_MS = 24 * 3_600_000L;
    /** The map server takes no more chunks than this in one message and closes the connection for good otherwise. */
    static final int PER_MESSAGE = 128;

    private static final class Chunk {
        String hash;
        long since, notBefore;
        /** The hash the map server is known to have for this chunk, empty until it was asked. */
        String known = "";
        /** The picture of the chunk until the map has it, otherwise {@code null}. */
        byte[] look;
        long lookedAt;
        /** Columns of the picture that went out live since and must not be overwritten by it, or {@code null}. */
        long[] skip;
        boolean loaded = true;

        Chunk(String hash, long now) {
            this.hash = hash;
            since = now;
        }
    }

    /** A chunk that waits, as it is put aside between game starts. */
    public record Kept(long key, String hash, long lookedAt, byte[] look, long[] skip) {}

    private final Map<Long, Chunk> chunks = new LinkedHashMap<>();
    /** The open question: chunk to the hash it was asked with. */
    private final Map<Long, String> asked = new LinkedHashMap<>();
    /** The running upload: chunk to the hash it is sent with. */
    private final Map<Long, String> upload = new LinkedHashMap<>();
    private String dimension = "";
    private long askedAt, nextAt;
    /**
     * So many chunks may be on their way at once. The map server keeps a chunk for the one it asked for half a minute only:
     * who takes more than can be sent in that time makes others send the same, and what is near now waits behind what was
     * flown past long ago.
     */
    private int room = Integer.MAX_VALUE;
    /** How many of the chunks asked about last were missing on the map (0 to 1). */
    private double missing = 1;
    /** Whether the map server wants to know how old the picture of a chunk is. */
    private boolean ages;

    /** How many chunks may be on their way at once. */
    public void room(int chunks) {
        room = Math.max(SMALL_BATCH, chunks);
    }

    /** Whether the map server takes the age of a picture along with the question ({@code abgleichAlter} in its welcome). */
    public void ages(boolean on) {
        ages = on;
    }

    public static long key(int cx, int cz) {
        return (long) cx << 32 | cz & 0xFFFFFFFFL;
    }

    /**
     * What a loaded chunk looks like right now.
     *
     * @param look takes the picture of the chunk; only asked if the map may not have it yet and none is kept
     */
    public void seen(long key, String hash, long now, Supplier<byte[]> look) {
        Chunk chunk = chunks.get(key);
        if (chunk == null) {
            chunk = new Chunk(hash, now);
            chunks.put(key, chunk);
            trim(key);
        } else {
            if (!chunk.loaded) {
                // Anything may have happened while it was away: what was known before says nothing about it.
                chunk.loaded = true;
                chunk.known = "";
            }
            if (!chunk.hash.equals(hash)) {
                chunk.hash = hash;
                chunk.since = now;
                chunk.look = null;
                upload.remove(key);
            } else if (chunk.look != null) {
                chunk.lookedAt = now;
                chunk.skip = null;
            }
        }
        if (chunk.look == null && !hash.equals(chunk.known)) {
            chunk.look = look.get();
            chunk.lookedAt = now;
            chunk.skip = null;
        }
    }

    /** As above, with an empty picture (for the self test). */
    void seen(long key, String hash, long now) {
        seen(key, hash, now, () -> new byte[0]);
    }

    /** Whether this chunk is already being watched: loaded and reported. */
    public boolean watched(long key) {
        Chunk chunk = chunks.get(key);
        return chunk != null && chunk.loaded;
    }

    /** The chunk was unloaded or replaced. What the map may still lack stays; everything else is forgotten. */
    public void detach(long key) {
        Chunk chunk = chunks.get(key);
        if (chunk == null) return;
        chunk.loaded = false;
        if (!upload.containsKey(key) && (chunk.look == null || chunk.hash.equals(chunk.known))) {
            chunks.remove(key);
            asked.remove(key);
        }
    }

    public void detachAll() {
        for (long key : new ArrayList<>(chunks.keySet())) detach(key);
    }

    /** A column of this chunk goes out live: the kept picture of it is older and must not follow. */
    public void changed(long key, int column) {
        Chunk chunk = chunks.get(key);
        if (chunk == null || chunk.look == null) return;
        if (chunk.skip == null) chunk.skip = new long[4];
        chunk.skip[column >> 6] |= 1L << (column & 63);
    }

    /** The picture of a chunk the map server asked for, {@code null} if there is none (any more). */
    public byte[] look(long key) {
        Chunk chunk = chunks.get(key);
        return chunk == null || !upload.containsKey(key) ? null : chunk.look;
    }

    public long[] skip(long key) {
        Chunk chunk = chunks.get(key);
        return chunk == null ? null : chunk.skip;
    }

    /** Whether the map server asked for this chunk and it has not arrived yet. */
    public boolean wanted(long key) {
        return upload.containsKey(key);
    }

    /** The chunk cannot be sent after all: it is no longer on its way. */
    public void drop(long key) {
        upload.remove(key);
        Chunk chunk = chunks.get(key);
        if (chunk == null) return;
        chunk.look = null;
        if (!chunk.loaded) chunks.remove(key);
    }

    /** A new connection: what was asked or on its way is asked about again, the pictures stay. */
    public void reconnect() {
        asked.clear();
        upload.clear();
        askedAt = nextAt = 0;
        for (Chunk chunk : chunks.values()) {
            chunk.known = "";
            chunk.notBefore = 0;
        }
    }

    /** Everything is forgotten. */
    public void clear() {
        chunks.clear();
        asked.clear();
        upload.clear();
        askedAt = nextAt = 0;
    }

    /** What still waits, to put it aside. */
    public List<Kept> kept() {
        List<Kept> kept = new ArrayList<>();
        for (var entry : chunks.entrySet()) {
            Chunk chunk = entry.getValue();
            if (chunk.look != null && !chunk.hash.equals(chunk.known)) {
                kept.add(new Kept(entry.getKey(), chunk.hash, chunk.lookedAt, chunk.look, chunk.skip == null ? null : chunk.skip.clone()));
            }
        }
        return kept;
    }

    /** Takes back what was put aside; a chunk seen since counts instead. */
    public void restore(Kept kept) {
        if (chunks.containsKey(kept.key()) || chunks.size() >= LIMIT) return;
        Chunk chunk = new Chunk(kept.hash(), 0);
        chunk.look = kept.look();
        chunk.lookedAt = kept.lookedAt();
        chunk.skip = kept.skip();
        chunk.loaded = false;
        chunks.put(kept.key(), chunk);
    }

    /** How many chunks the map may still lack. */
    public int waiting() {
        int waiting = 0;
        for (Chunk chunk : chunks.values()) if (chunk.look != null && !chunk.hash.equals(chunk.known)) waiting++;
        return waiting;
    }

    /** Whether a question is open and its answer may still come. */
    public boolean awaiting(long now) {
        return !asked.isEmpty() && now - askedAt <= ANSWER_MS;
    }

    private void trim(long newest) {
        if (chunks.size() <= LIMIT) return;
        for (var it = chunks.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            if (entry.getKey() == newest || entry.getValue().loaded || upload.containsKey(entry.getKey())) continue;
            asked.remove(entry.getKey());
            it.remove();
            return;
        }
    }

    private record Due(long key, long distance) {}

    /** The next question for the map server, or {@code null} if there is nothing to ask right now. The chunks nearest to (cx, cz) come first. */
    public String ask(String dimension, long now, int cx, int cz) {
        if (!asked.isEmpty() && now - askedAt > ANSWER_MS) asked.clear();
        if (!asked.isEmpty() || now < nextAt) return null;
        int free = room - upload.size();
        if (free < Math.min(SMALL_BATCH, room)) return null;
        // Where most of it is on the map already, more can be asked about at once.
        int batch = Math.max(SMALL_BATCH, (int) Math.min(BATCH, free / Math.max(0.1, missing)));
        // The farthest of the chosen ones on top. Not all of them are sorted: there can be tens of thousands.
        PriorityQueue<Due> due = new PriorityQueue<>(Comparator.comparingLong(Due::distance).reversed());
        for (var it = chunks.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            Chunk chunk = entry.getValue();
            if (chunk.look == null || chunk.hash.equals(chunk.known)) continue;
            long key = entry.getKey();
            if (upload.containsKey(key)) continue;
            if (!chunk.loaded && now - chunk.lookedAt > MAX_AGE_MS) {
                it.remove();
                continue;
            }
            if (now - chunk.since < STABLE_MS || now < chunk.notBefore) continue;
            long dx = (int) (key >> 32) - cx, dz = (int) key - cz, distance = dx * dx + dz * dz;
            if (due.size() == batch) {
                if (distance >= due.peek().distance()) continue;
                due.poll();
            }
            due.add(new Due(key, distance));
        }
        JsonArray list = new JsonArray();
        for (Due next : due.stream().sorted(Comparator.comparingLong(Due::distance)).toList()) {
            Chunk chunk = chunks.get(next.key());
            JsonArray row = row(next.key(), chunk.hash, chunk.known);
            if (ages) row.add(Math.max(0, (now - chunk.lookedAt) / 1000));
            list.add(row);
            asked.put(next.key(), chunk.hash);
        }
        if (asked.isEmpty()) {
            nextAt = now + LOOK_AGAIN_MS;
            return null;
        }
        this.dimension = dimension;
        askedAt = now;
        return message("pruefen", list);
    }

    /** The map server's answer. Returns the chunks that have to be sent whole. */
    public List<Long> answer(JsonObject answer, long now) {
        List<Long> send = new ArrayList<>();
        if (asked.isEmpty()) return send;
        int questions = asked.size();
        nextAt = now + ASK_EVERY_MS;
        if (answer.has("spaeter")) {
            asked.clear();
            nextAt = now + BUSY_MS;
            return send;
        }
        List<Long> lacking = keys(answer, "fehlt");
        missing = Math.min(1, lacking.size() / (double) questions);
        for (long key : lacking) {
            String hash = asked.remove(key);
            Chunk chunk = chunks.get(key);
            // Looks different meanwhile: asked about again with the new look.
            if (hash == null || chunk == null || !chunk.hash.equals(hash)) continue;
            upload.put(key, hash);
            send.add(key);
        }
        for (long key : keys(answer, "warte")) {
            if (asked.remove(key) != null && chunks.get(key) != null) chunks.get(key).notBefore = now + TAKEN_MS;
        }
        for (var same : asked.entrySet()) settled(same.getKey(), same.getValue());
        asked.clear();
        return send;
    }

    public boolean uploading() {
        return !upload.isEmpty();
    }

    /** The map has the chunk like this: its picture is not needed any more. */
    private void settled(long key, String hash) {
        Chunk chunk = chunks.get(key);
        if (chunk == null) return;
        chunk.known = hash;
        if (!chunk.hash.equals(hash)) return;
        chunk.look = null;
        chunk.skip = null;
        if (!chunk.loaded) chunks.remove(key);
    }

    /** The chunks on their way, so the caller can tell which of them have arrived. */
    public List<Long> inFlight() {
        return new ArrayList<>(upload.keySet());
    }

    /**
     * These chunks have been taken by the map server completely. Returns what to tell it, {@code null} if none of them was on
     * its way. What does not fit into one message stays on its way and is reported with the next call.
     */
    public String finished(Collection<Long> keys) {
        JsonArray list = new JsonArray();
        for (long key : keys) {
            if (list.size() == PER_MESSAGE) break;
            String hash = upload.remove(key);
            if (hash == null) continue;
            list.add(row(key, hash, null));
            settled(key, hash);
        }
        return list.isEmpty() ? null : message("fertig", list);
    }

    /** Everything of the upload has been taken by the map server. Returns what to tell it. */
    public String finished() {
        return finished(inFlight());
    }

    /** The upload did not arrive as a whole: its chunks are asked about again later. */
    public void failed(long now) {
        for (long key : upload.keySet()) {
            Chunk chunk = chunks.get(key);
            if (chunk != null) chunk.notBefore = now + TAKEN_MS;
        }
        upload.clear();
    }

    private String message(String kind, JsonArray list) {
        JsonObject body = new JsonObject();
        body.addProperty("d", dimension);
        body.add("c", list);
        JsonObject message = new JsonObject();
        message.add(kind, body);
        return message.toString();
    }

    private static JsonArray row(long key, String hash, String known) {
        JsonArray row = new JsonArray();
        row.add((int) (key >> 32));
        row.add((int) key);
        row.add(hash);
        if (known != null) row.add(known);
        return row;
    }

    private static List<Long> keys(JsonObject answer, String field) {
        List<Long> keys = new ArrayList<>();
        JsonElement list = answer.get(field);
        if (list == null || !list.isJsonArray()) return keys;
        for (JsonElement entry : list.getAsJsonArray()) {
            if (!entry.isJsonArray() || entry.getAsJsonArray().size() != 2) continue;
            JsonArray at = entry.getAsJsonArray();
            keys.add(key(at.get(0).getAsInt(), at.get(1).getAsInt()));
        }
        return keys;
    }
}
