package io.github.josuam.milosmap.share.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * One message with changed columns, gzipped: {@code "S26L"}, length of the header (u32), header as JSON
 * {@code {"tex": [[number, flags, block name, colour]], "n": {dimension: columns}}}, then per dimension: all x (i32), all z (i32),
 * block numbers (3 × u16), heights (3 × i16), colours (3 × u32). Little-endian. The values are absolute.
 * A block the map has a number for travels as that number. Any other block gets a number of its own from {@link #OWN_FROM} on
 * and is introduced in {@code tex} by name, flags and map colour (never with a picture); the server gives it its final number.
 */
public final class Part {
    /** Numbers from here on belong to the blocks that are introduced in this part; the server gives them numbers of its own. */
    static final int OWN_FROM = 40000;
    static final int MAX_TEXTURES = 128;
    static final int MAX_COLUMNS = 4000;
    static final int MAX_DIMENSIONS = 4;

    private Part() {}

    /** How many of these columns, from the start, fit into one part. */
    public static int fits(List<Outbox.Item> items, Map<String, Integer> known) {
        Map<String, Tex> own = new LinkedHashMap<>();
        Set<String> dimensions = new HashSet<>();
        int n = 0;
        for (Outbox.Item item : items) {
            if (n == MAX_COLUMNS) break;
            // The map server takes at most four dimensions in one part.
            if (dimensions.add(item.dimension()) && dimensions.size() > MAX_DIMENSIONS) break;
            Map<String, Tex> more = new LinkedHashMap<>();
            for (Tex t : item.column().textures()) {
                if (t == null) continue;
                String name = sentAs(t, known);
                if (!known.containsKey(name) && !own.containsKey(name)) more.put(name, t);
            }
            if (own.size() + more.size() > MAX_TEXTURES) break;
            own.putAll(more);
            n++;
        }
        return n;
    }

    /** A look the map has no picture of goes as the block itself. */
    private static String sentAs(Tex t, Map<String, Integer> known) {
        return known.containsKey(t.name()) ? t.name() : Tex.plain(t.name());
    }

    /** @param known block name to the number the map already has for it */
    public static byte[] encode(List<Outbox.Item> items, Map<String, Integer> known) {
        return encode(items, known, false);
    }

    /**
     * @param old the columns come from an old map (Xaero): the map server takes them only for chunks nobody has seen. Such a
     *            part must carry whole chunks, the next one for the same chunk would be refused.
     */
    public static byte[] encode(List<Outbox.Item> items, Map<String, Integer> known, boolean old) {
        Map<String, List<Outbox.Item>> dimensions = new LinkedHashMap<>();
        for (Outbox.Item item : items) dimensions.computeIfAbsent(item.dimension(), d -> new ArrayList<>()).add(item);
        Map<String, Integer> own = new LinkedHashMap<>();
        JsonArray tex = new JsonArray();
        JsonObject counts = new JsonObject();
        ByteBuffer body = ByteBuffer.allocate(32 * items.size()).order(ByteOrder.LITTLE_ENDIAN);
        for (var dimension : dimensions.entrySet()) {
            List<Outbox.Item> list = dimension.getValue();
            counts.addProperty(dimension.getKey(), list.size());
            for (Outbox.Item item : list) body.putInt(item.x());
            for (Outbox.Item item : list) body.putInt(item.z());
            for (int layer = 0; layer < Column.LAYERS; layer++) {
                for (Outbox.Item item : list) {
                    Tex t = item.column().textures()[layer];
                    String name = t == null ? null : sentAs(t, known);
                    Integer number = t == null ? Integer.valueOf(0) : known.get(name);
                    if (number == null) {
                        number = own.get(name);
                        if (number == null) {
                            number = OWN_FROM + own.size();
                            own.put(name, number);
                            JsonArray entry = new JsonArray();
                            entry.add(number);
                            entry.add(t.flags());
                            entry.add(name);
                            entry.add(t.color() & 0xFFFFFF);
                            tex.add(entry);
                        }
                    }
                    body.putShort(number.shortValue());
                }
            }
            for (int layer = 0; layer < Column.LAYERS; layer++) {
                for (Outbox.Item item : list) body.putShort(item.column().heights()[layer]);
            }
            for (int layer = 0; layer < Column.LAYERS; layer++) {
                for (Outbox.Item item : list) body.putInt(item.column().colors()[layer] & 0xFFFFFF);
            }
        }
        JsonObject head = new JsonObject();
        head.add("tex", tex);
        head.add("n", counts);
        if (old) head.addProperty("alt", true);
        byte[] text = head.toString().getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write("S26L".getBytes(StandardCharsets.US_ASCII));
            gzip.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(text.length).array());
            gzip.write(text);
            gzip.write(body.array());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
