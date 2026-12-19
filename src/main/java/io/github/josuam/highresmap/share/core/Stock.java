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

/**
 * The chunks that were seen and are not on the map yet, in a file between game starts: one file per world of the map, per
 * dimension the entries of its {@link Reconciler}. An entry older than {@link Reconciler#MAX_AGE_MS} is not read back.
 */
public final class Stock {
    private static final int MAGIC = 0x53323653, VERSION = 1;
    private static final int MAX_LOOK = 64 * 1024;

    private Stock() {}

    /** Writes the file, or removes it if nothing waits. A file that is half written is never left behind. */
    public static synchronized void save(Path file, String world, Map<String, List<Reconciler.Kept>> chunks) throws IOException {
        if (chunks.values().stream().allMatch(List::isEmpty)) {
            Files.deleteIfExists(file);
            return;
        }
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try (OutputStream raw = Files.newOutputStream(temporary); DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(raw))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeUTF(world);
            out.writeInt(chunks.size());
            for (var dimension : chunks.entrySet()) {
                out.writeUTF(dimension.getKey());
                out.writeInt(dimension.getValue().size());
                for (Reconciler.Kept kept : dimension.getValue()) {
                    out.writeLong(kept.key());
                    out.writeUTF(kept.hash());
                    out.writeLong(kept.lookedAt());
                    out.writeBoolean(kept.skip() != null);
                    if (kept.skip() != null) for (long bits : kept.skip()) out.writeLong(bits);
                    out.writeInt(kept.look().length);
                    out.write(kept.look());
                }
            }
        }
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }

    /** What the file holds for this world; nothing if it is for another world or damaged. */
    public static Map<String, List<Reconciler.Kept>> load(Path file, String world, long now) {
        Map<String, List<Reconciler.Kept>> chunks = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) return chunks;
        try (InputStream raw = Files.newInputStream(file); DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(raw))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION || !in.readUTF().equals(world)) return chunks;
            for (int d = in.readInt(); d > 0 && d <= 3; d--) {
                String dimension = in.readUTF();
                int count = in.readInt();
                if (count < 0 || count > Reconciler.LIMIT) return new LinkedHashMap<>();
                List<Reconciler.Kept> list = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    long key = in.readLong();
                    String hash = in.readUTF();
                    long at = in.readLong();
                    long[] skip = null;
                    if (in.readBoolean()) skip = new long[] {in.readLong(), in.readLong(), in.readLong(), in.readLong()};
                    int length = in.readInt();
                    if (length < 0 || length > MAX_LOOK || !hash.matches("[0-9a-f]{16}")) return new LinkedHashMap<>();
                    byte[] look = in.readNBytes(length);
                    if (look.length != length) return new LinkedHashMap<>();
                    if (now - at <= Reconciler.MAX_AGE_MS && at <= now + 3_600_000L) list.add(new Reconciler.Kept(key, hash, at, look, skip));
                }
                chunks.put(dimension, list);
            }
        } catch (IOException | RuntimeException e) {
            chunks.clear();
        }
        return chunks;
    }
}
