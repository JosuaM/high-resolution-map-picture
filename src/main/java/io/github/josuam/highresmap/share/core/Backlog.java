package io.github.josuam.highresmap.share.core;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * What was seen but not yet sent when the game was closed, kept in a small file so the next start carries on where this one
 * stopped. It belongs to one world of the map. A column is not used any more {@link #MAX_AGE_MS} after it was seen: it is then
 * too old to tell the map what the world looks like, and another player may have changed the place since.
 */
public final class Backlog {
    public static final long MAX_AGE_MS = 30 * 60_000L;
    private static final int MAGIC = 0x53323651, VERSION = 3;
    private static final int MAX_COLUMNS = 100_000, MAX_TEXTURES = 5000;

    private Backlog() {}

    /** Writes the file, or removes it if nothing waits. A file that is half written is never left behind. */
    public static synchronized void save(Path file, String world, List<Outbox.Item> items, long now) throws IOException {
        if (items.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try (OutputStream raw = Files.newOutputStream(temporary); DataOutputStream out = new DataOutputStream(new GZIPOutputStream(raw))) {
            Map<String, Integer> numbers = new LinkedHashMap<>();
            List<Tex> textures = new ArrayList<>();
            for (Outbox.Item item : items) {
                for (Tex t : item.column().textures()) {
                    if (t != null && numbers.putIfAbsent(t.key(), textures.size()) == null) textures.add(t);
                }
            }
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeUTF(world);
            out.writeLong(now);
            out.writeInt(textures.size());
            for (Tex t : textures) {
                out.writeUTF(t.name());
                out.writeInt(t.flags());
                out.writeInt(t.color());
            }
            out.writeInt(items.size());
            for (Outbox.Item item : items) {
                out.writeUTF(item.dimension());
                out.writeInt(item.x());
                out.writeInt(item.z());
                out.writeLong(item.noticedAt());
                for (int layer = 0; layer < Column.LAYERS; layer++) {
                    Tex t = item.column().textures()[layer];
                    out.writeShort(t == null ? -1 : numbers.get(t.key()));
                    out.writeShort(item.column().heights()[layer]);
                    out.writeInt(item.column().colors()[layer]);
                }
            }
        }
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Up to mod 0.38.0 one file held what waited, whatever the world. It becomes the file of the world it belongs to;
     * once nothing in it can be used any more, it goes.
     */
    public static synchronized void takeOver(Path old, Path file, String world, long now) {
        if (!Files.isRegularFile(old)) return;
        try {
            if (!Files.exists(file) && !load(old, world, now).isEmpty()) Files.move(old, file);
            else if (now - Files.getLastModifiedTime(old).toMillis() > MAX_AGE_MS) Files.delete(old);
        } catch (IOException e) {
            // Stays where it is: the next connection tries again.
        }
    }

    /** What the file holds for this world, as background columns; nothing if it is for another world, too old or damaged. */
    public static List<Outbox.Item> load(Path file, String world, long now) {
        if (!Files.isRegularFile(file)) return List.of();
        try (InputStream raw = Files.newInputStream(file); DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) return List.of();
            String saved = in.readUTF();
            long at = in.readLong();
            if (!saved.equals(world) || now - at > MAX_AGE_MS || at > now + 3_600_000L) return List.of();
            int count = in.readInt();
            if (count < 0 || count > MAX_TEXTURES) return List.of();
            Tex[] textures = new Tex[count];
            for (int i = 0; i < count; i++) {
                String name = in.readUTF();
                int flags = in.readInt(), color = in.readInt();
                textures[i] = new Tex(name, flags, color);
            }
            int columns = in.readInt();
            if (columns < 0 || columns > MAX_COLUMNS) return List.of();
            List<Outbox.Item> items = new ArrayList<>(columns);
            for (int i = 0; i < columns; i++) {
                String dimension = in.readUTF();
                int x = in.readInt(), z = in.readInt();
                long noticed = in.readLong();
                Column column = Column.empty();
                for (int layer = 0; layer < Column.LAYERS; layer++) {
                    short number = in.readShort();
                    if (number >= count) return List.of();
                    column.textures()[layer] = number < 0 ? null : textures[number];
                    column.heights()[layer] = in.readShort();
                    column.colors()[layer] = in.readInt();
                }
                if (now - noticed <= MAX_AGE_MS) items.add(new Outbox.Item(dimension, x, z, column, noticed, true));
            }
            return items;
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }
}
