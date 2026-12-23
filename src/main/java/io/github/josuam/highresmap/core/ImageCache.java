package io.github.josuam.highresmap.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Fertige Kartenbilder auf der Platte: beim Öffnen sind sie in wenigen Millisekunden da, ohne die Kachel neu zu lesen und zu
 * zeichnen. Ein Bild gilt nur, solange die Kacheldateien, aus denen es entstand, unverändert sind ({@link MapStore#fileStamp}).
 */
public final class ImageCache {
    private static final int MAGIC = 0x48494D31; // "HIM1"
    /** Steigt, wenn sich das Aussehen der Kartenbilder ändert: alte Bilder werden dann neu gezeichnet. */
    public static final int LOOK = 1;

    private ImageCache() {}

    /** Ein abgelegtes Bild und der Stand, für den es gezeichnet wurde. */
    public record Held(long stamp, int[] argb) {}

    /** Die Pixel (ARGB) eines abgelegten Bildes, oder {@code null}, wenn es fehlt, veraltet oder beschädigt ist. */
    public static int[] read(Path file, long stamp, int size) {
        Held held = load(file, stamp, size, false);
        return held == null ? null : held.argb();
    }

    /**
     * Das abgelegte Bild, auch wenn sein Stand veraltet ist: sofort etwas zum Zeigen, während neu gezeichnet wird.
     * {@code null}, wenn es fehlt, eine andere Größe oder ein anderes Aussehen hat oder beschädigt ist.
     */
    public static Held load(Path file, int size) {
        return load(file, 0, size, true);
    }

    private static Held load(Path file, long stamp, int size, boolean any) {
        if (!Files.isRegularFile(file)) return null;
        try (DataInputStream head = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 1 << 16))) {
            if (head.readInt() != MAGIC || head.readInt() != LOOK) return null;
            long of = head.readLong();
            if (!any && of != stamp || head.readInt() != size) return null;
            byte[] bytes = new byte[size * size * 4];
            try (DataInputStream in = new DataInputStream(new InflaterInputStream(head))) {
                in.readFully(bytes);
            }
            int[] out = new int[size * size];
            ByteBuffer.wrap(bytes).asIntBuffer().get(out);
            return new Held(of, out);
        } catch (IOException e) {
            return null; // wird neu gezeichnet und überschrieben
        }
    }

    public static void write(Path file, long stamp, int size, int[] argb) throws IOException {
        Files.createDirectories(file.getParent());
        // Zwei Fäden können dasselbe Bild schreiben: jeder in seine eigene Zwischendatei.
        Path temp = file.resolveSibling(file.getFileName() + "." + Thread.currentThread().threadId() + ".tmp");
        byte[] bytes = new byte[argb.length * 4];
        ByteBuffer.wrap(bytes).asIntBuffer().put(argb);
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (DataOutputStream head = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp), 1 << 16))) {
            head.writeInt(MAGIC);
            head.writeInt(LOOK);
            head.writeLong(stamp);
            head.writeInt(size);
            DeflaterOutputStream out = new DeflaterOutputStream(head, deflater, 1 << 16);
            out.write(bytes);
            out.finish();
        } finally {
            deflater.end();
        }
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
