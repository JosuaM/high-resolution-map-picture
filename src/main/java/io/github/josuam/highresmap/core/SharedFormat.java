package io.github.josuam.highresmap.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * The files of the shared map, as the website of the map reads them: the base tiles (256 × 256 blocks), the built-in tiles of
 * the map server that lie on top of them, and the changes that are not built in yet. Columns have the same three layers as
 * {@link Region} (0 = top, 2 = ground); a block is a number in the atlas of the website.
 */
public final class SharedFormat {
    public static final int SIDE = 256;
    public static final int CELLS = SIDE * SIDE;
    /** Numbers from here on are places in the block list; below them places in the atlas of the base map. */
    public static final int BLOCKS_FROM = 20000;
    /** Numbers from here on were named by the map server itself (a block its picture list does not know yet). */
    public static final int BLOCKS_TO = 40000;
    /** A part of the answer can never unpack to more than this. */
    private static final int MOST_BYTES = 16 << 20;

    private SharedFormat() {}

    /** A block the file names itself: {@code colour} is {@code #rrggbb} (or a picture, from older versions). */
    public record Named(int number, int flags, String colour, String name) {}

    /** Columns of a tile of 256 × 256 blocks: index = layer × CELLS + (z & 255) × 256 + (x & 255). */
    public record Tile(char[] id, short[] height, int[] colour) {
        public static Tile empty() {
            return new Tile(new char[3 * CELLS], new short[3 * CELLS], new int[3 * CELLS]);
        }

        public Tile copy() {
            return new Tile(id.clone(), height.clone(), colour.clone());
        }
    }

    /** Changed columns of one dimension ({@code id}, {@code height} and {@code colour} hold the three layers one after the other). */
    public record Changes(String dimension, int[] x, int[] z, char[] id, short[] height, int[] colour) {}

    public record Part(List<Named> named, List<Changes> changes) {}

    static byte[] unpack(byte[] data, int from, int length) throws IOException {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(data, from, length))) {
            byte[] all = in.readNBytes(MOST_BYTES + 1);
            if (all.length > MOST_BYTES) throw new IOException("too large");
            return all;
        }
    }

    private static ByteBuffer little(byte[] data) {
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** A base tile ({@code .bin}); {@code null} if it is not one. */
    public static Tile base(byte[] file) throws IOException {
        byte[] raw = unpack(file, 0, file.length);
        int n = 3 * CELLS;
        if (raw.length != 8 * n) return null;
        ByteBuffer b = little(raw);
        Tile t = Tile.empty();
        for (int i = 0; i < n; i++) t.id[i] = b.getChar(2 * i);
        for (int i = 0; i < n; i++) t.height[i] = b.getShort(2 * n + 2 * i);
        for (int i = 0; i < n; i++) t.colour[i] = b.getInt(4 * n + 4 * i);
        return t;
    }

    /** The check number of a column, the same calculation as on the map server. */
    public static int groundNumber(Tile t, int i) {
        int x = 0x811c9dc5;
        for (int layer = 0; layer < 3; layer++) {
            int id = t == null ? 0 : t.id[layer * CELLS + i];
            x = (x ^ id) * 0x01000193;
            x = (x ^ (id != 0 ? t.height[layer * CELLS + i] & 0xFFFF : 0)) * 0x01000193;
        }
        return x;
    }

    private static List<Named> named(JsonObject head) {
        List<Named> list = new ArrayList<>();
        for (JsonElement element : head.getAsJsonArray("tex")) {
            JsonArray t = element.getAsJsonArray();
            list.add(new Named(t.get(0).getAsInt(), t.get(1).getAsInt(), t.get(2).getAsString(), t.size() > 3 ? t.get(3).getAsString() : ""));
        }
        return list;
    }

    private static JsonObject head(byte[] raw, int length) {
        return JsonParser.parseString(new String(raw, 8, length, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    /**
     * Lays a built-in tile of the map server over the base tile {@code base} (may be {@code null}), into {@code out}. A column
     * only counts while the base map still looks there as it did when it was built in. Returns the blocks it names.
     */
    public static List<Named> built(Tile base, Tile out, byte[] file) throws IOException {
        List<Named> named = new ArrayList<>();
        try {
            ByteBuffer all = little(file);
            for (int o = 0; o < file.length; ) {
                int length = all.getInt(o);
                byte[] raw = unpack(file, o + 4, length);
                ByteBuffer b = little(raw);
                int headLength = b.getInt(4);
                JsonObject head = head(raw, headLength);
                named.addAll(named(head));
                int k = head.get("k").getAsInt(), q = 8 + headLength;
                for (int j = 0; j < k; j++) {
                    int i = b.getChar(q + 2 * j);
                    if (groundNumber(base, i) != b.getInt(q + 2 * k + 4 * j)) continue;
                    for (int layer = 0; layer < 3; layer++) {
                        out.id[layer * CELLS + i] = b.getChar(q + 6 * k + 2 * (layer * k + j));
                        out.height[layer * CELLS + i] = b.getShort(q + 12 * k + 2 * (layer * k + j));
                        out.colour[layer * CELLS + i] = b.getInt(q + 18 * k + 4 * (layer * k + j));
                    }
                }
                o += 4 + length;
            }
        } catch (RuntimeException e) {
            throw new IOException("Damaged tile", e);
        }
        return named;
    }

    /** A change as the map server passes it on to viewers (without the leading number): packed "S26L". */
    public static Part part(byte[] data, int from, int length) throws IOException {
        try {
            byte[] raw = unpack(data, from, length);
            ByteBuffer b = little(raw);
            int headLength = b.getInt(4);
            JsonObject head = head(raw, headLength);
            List<Changes> changes = new ArrayList<>();
            int o = 8 + headLength;
            for (Map.Entry<String, JsonElement> e : head.getAsJsonObject("n").entrySet()) {
                int k = e.getValue().getAsInt();
                if (k < 0 || k > raw.length / 32) throw new IOException("Damaged part");
                int[] x = new int[k], z = new int[k], colour = new int[3 * k];
                char[] id = new char[3 * k];
                short[] height = new short[3 * k];
                for (int j = 0; j < k; j++) {
                    x[j] = b.getInt(o + 4 * j);
                    z[j] = b.getInt(o + 4 * (k + j));
                }
                int numbers = o + 8 * k, heights = numbers + 6 * k, colours = heights + 6 * k;
                for (int j = 0; j < 3 * k; j++) {
                    id[j] = b.getChar(numbers + 2 * j);
                    height[j] = b.getShort(heights + 2 * j);
                    colour[j] = b.getInt(colours + 4 * j);
                }
                changes.add(new Changes(e.getKey(), x, z, id, height, colour));
                o = colours + 12 * k;
            }
            return new Part(named(head), changes);
        } catch (RuntimeException e) {
            throw new IOException("Damaged part", e);
        }
    }
}
