package io.github.josuam.highresmap.share.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * What one chunk looked like from above, packed small (about a kilobyte): it is kept until the map has it, also long after
 * the chunk is unloaded again. The 256 columns are in the order {@code (x & 15) << 4 | (z & 15)}; a missing one is left out.
 */
public final class Look {
    public static final int COLUMNS = 256;

    private Look() {}

    /** @param columns {@link #COLUMNS} entries, {@code null} where there is nothing to send */
    public static byte[] pack(Column[] columns) {
        Map<Tex, Integer> numbers = new LinkedHashMap<>();
        for (Column column : columns) {
            if (column == null) continue;
            for (Tex t : column.textures()) if (t != null) numbers.putIfAbsent(t, numbers.size() + 1);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(1024);
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(bytes, deflater))) {
            out.writeShort(numbers.size());
            for (Tex t : numbers.keySet()) {
                out.writeUTF(t.name());
                out.writeInt(t.flags());
                out.writeInt(t.color());
            }
            for (Column column : columns) {
                out.writeBoolean(column != null);
                if (column == null) continue;
                for (int layer = 0; layer < Column.LAYERS; layer++) {
                    Tex t = column.textures()[layer];
                    out.writeShort(t == null ? 0 : numbers.get(t));
                    if (t == null) continue;
                    out.writeShort(column.heights()[layer]);
                    out.writeInt(column.colors()[layer]);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e); // memory only
        } finally {
            deflater.end();
        }
        return bytes.toByteArray();
    }

    /**
     * The columns of a packed chunk as background columns of the outbox.
     *
     * @param skip one bit per column to leave out, or {@code null}
     * @return nothing if the data is empty or damaged
     */
    public static List<Outbox.Item> unpack(byte[] look, long[] skip, String dimension, int cx, int cz, long noticedAt) {
        List<Outbox.Item> items = new ArrayList<>();
        if (look.length == 0) return items;
        try (DataInputStream in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(look)))) {
            Tex[] textures = new Tex[in.readUnsignedShort() + 1];
            for (int i = 1; i < textures.length; i++) {
                String name = in.readUTF();
                int flags = in.readInt(), color = in.readInt();
                textures[i] = new Tex(name, flags, color);
            }
            for (int i = 0; i < COLUMNS; i++) {
                if (!in.readBoolean()) continue;
                Column column = Column.empty();
                for (int layer = 0; layer < Column.LAYERS; layer++) {
                    int number = in.readUnsignedShort();
                    if (number == 0) continue;
                    column.textures()[layer] = textures[number];
                    column.heights()[layer] = in.readShort();
                    column.colors()[layer] = in.readInt();
                }
                if (skip != null && (skip[i >> 6] >>> (i & 63) & 1) != 0) continue;
                items.add(new Outbox.Item(dimension, cx << 4 | i >> 4, cz << 4 | i & 15, column, noticedAt, true));
            }
        } catch (IOException | RuntimeException e) {
            items.clear();
        }
        return items;
    }
}
