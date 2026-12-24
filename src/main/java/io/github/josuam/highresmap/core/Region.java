package io.github.josuam.highresmap.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;

/**
 * A map tile of 512 × 512 blocks. Each column (x, z) holds up to three layers from top to bottom: see-through things on top
 * (water, grass, glass) and, at the very bottom, the block that covers everything. A layer consists of a palette id
 * (0 = empty), a height and a tint (grass, water and leaves are coloured by biome).
 */
public final class Region {
    public static final int SIZE = 512;
    public static final int CELLS = SIZE * SIZE;
    public static final int LAYERS = 3;
    private static final int MAGIC = 0x48524D31; // "HRM1"

    public final int rx;
    public final int rz;
    public final short[][] paletteId = new short[LAYERS][CELLS];
    public final short[][] height = new short[LAYERS][CELLS];
    public final int[][] tint = new int[LAYERS][CELLS];
    /** Counter that increases on every change (the map view reloads its images when it changes). */
    public volatile int version;
    /** The {@link #version} that is on disk; it only moves on once the file is completely written. */
    private volatile int savedVersion;

    /** Seite eines Zählfelds in Blöcken: so fein weiß die Karte, wo sich etwas geändert hat. */
    static final int FIELD = 32;
    private static final int FIELDS = SIZE / FIELD;
    /** Zählt jede Änderung an irgendeiner Kachel: steht er still, muss die Karte nichts nachsehen. */
    private static final AtomicLong CHANGES = new AtomicLong();

    /**
     * Die Änderungszähler einer Kachel je {@link #FIELD} × {@link #FIELD} Blöcke. Sie gehören der Kachel im {@link MapStore},
     * nicht diesem Objekt: Wird die Kachel aus dem Speicher verdrängt und neu gelesen, zählen sie weiter.
     */
    static final class Track {
        private final int[] fields = new int[FIELDS * FIELDS];
        private volatile int total;

        private void hit(int i) {
            fields[(i >> 14) * FIELDS + ((i & (SIZE - 1)) >> 5)]++;
            total++;
        }

        /** Der ganze Inhalt kann ein anderer sein. */
        void replaced() {
            for (int i = 0; i < fields.length; i++) fields[i]++;
            total++;
            CHANGES.incrementAndGet();
        }

        /** Summe der Felder von/bis (Blöcke innerhalb der Kachel, einschließlich). */
        long sum(int x0, int z0, int x1, int z1) {
            long sum = total; // zuerst: damit ist alles zu sehen, was davor gezählt wurde
            if (x0 == 0 && z0 == 0 && x1 == SIZE - 1 && z1 == SIZE - 1) return sum;
            sum = 0;
            for (int z = z0 / FIELD; z <= z1 / FIELD; z++) for (int x = x0 / FIELD; x <= x1 / FIELD; x++) sum += fields[z * FIELDS + x];
            return sum;
        }
    }

    volatile Track track;

    /** Zählt jede Änderung an irgendeiner Kachel. */
    public static long changes() { return CHANGES.get(); }

    /** The file is there but does not hold this tile; reading it again would not help. */
    public static final class Damaged extends IOException {
        Damaged(String message, Throwable cause) { super(message, cause); }
    }

    public Region(int rx, int rz) {
        this.rx = rx;
        this.rz = rz;
    }

    public static int index(int x, int z) { return (z & (SIZE - 1)) * SIZE + (x & (SIZE - 1)); }

    public boolean isKnown(int i) { return paletteId[0][i] != 0 || paletteId[1][i] != 0 || paletteId[2][i] != 0; }

    /**
     * The height that counts for relief and shadows: the water surface for water (flat), otherwise the top of the lowest block
     * (plants on top do not count). {@link Short#MIN_VALUE} without data.
     */
    public int surfaceHeight(int i, Palette palette) {
        if (paletteId[0][i] != 0) {
            Palette.Entry top = palette.get(paletteId[0][i]);
            if (top != null && top.isWater()) return height[0][i];
        }
        for (int layer = LAYERS - 1; layer >= 0; layer--) if (paletteId[layer][i] != 0) return height[layer][i];
        return Short.MIN_VALUE;
    }

    /** Whether other blocks or heights would come into this column; the colour does not count. */
    public boolean blocksDiffer(int i, short[] ids, short[] heights) {
        for (int layer = 0; layer < LAYERS; layer++) {
            if (paletteId[layer][i] != ids[layer] || height[layer][i] != heights[layer]) return true;
        }
        return false;
    }

    /** Replaces one column. Returns {@code true} if anything changed. */
    public boolean set(int i, short[] ids, short[] heights, int[] tints) {
        boolean changed = false;
        for (int layer = 0; layer < LAYERS; layer++) {
            if (paletteId[layer][i] != ids[layer] || height[layer][i] != heights[layer] || tint[layer][i] != tints[layer]) {
                paletteId[layer][i] = ids[layer];
                height[layer][i] = heights[layer];
                tint[layer][i] = tints[layer];
                changed = true;
            }
        }
        if (changed) {
            version++;
            Track counted = track;
            if (counted != null) counted.hit(i);
            CHANGES.incrementAndGet();
        }
        return changed;
    }

    /** {@code true} while there are changes that are not completely written to disk yet. */
    public boolean dirty() { return version != savedVersion; }

    /** Writes the tile if something changed since; waits for a write that is already running. */
    public synchronized void save(Path target) throws IOException {
        if (dirty()) write(target);
    }

    public synchronized void write(Path target) throws IOException {
        // Der Stand vor dem Schreiben: Was währenddessen dazukommt, gilt weiter als ungesichert. Und bis die Datei ganz da ist,
        // bleibt die Kachel geändert: Sonst verdrängt sie jemand und liest die alte Datei, oder das Spiel endet mitten darin.
        int written = version;
        writeFile(target);
        savedVersion = written;
    }

    private void writeFile(Path target) throws IOException {
        Files.createDirectories(target.getParent());
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        // Leichte Verdichtung: geschrieben wird oft (Aufnahme, Gemeinschaftskarte), die Standardstufe brauchte je Kachel 110 ms.
        Deflater deflater = new Deflater(3);
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(Files.newOutputStream(temp), deflater), 1 << 16))) {
            out.writeInt(MAGIC);
            out.writeInt(rx);
            out.writeInt(rz);
            for (int l = 0; l < LAYERS; l++) writeShorts(out, paletteId[l]);
            for (int l = 0; l < LAYERS; l++) writeShorts(out, height[l]);
            for (int l = 0; l < LAYERS; l++) writeInts(out, tint[l]);
        } finally {
            deflater.end();
        }
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Schreibt das ganze Feld in einem Stück: Millionen Einzelaufrufe kosten im Spielthread sonst zig Millisekunden. */
    private static void writeShorts(DataOutputStream out, short[] values) throws IOException {
        byte[] bytes = new byte[values.length * 2];
        for (int i = 0; i < values.length; i++) {
            bytes[i * 2] = (byte) (values[i] >>> 8);
            bytes[i * 2 + 1] = (byte) values[i];
        }
        out.write(bytes);
    }

    private static void writeInts(DataOutputStream out, int[] values) throws IOException {
        byte[] bytes = new byte[values.length * 4];
        for (int i = 0; i < values.length; i++) {
            bytes[i * 4] = (byte) (values[i] >>> 24);
            bytes[i * 4 + 1] = (byte) (values[i] >>> 16);
            bytes[i * 4 + 2] = (byte) (values[i] >>> 8);
            bytes[i * 4 + 3] = (byte) values[i];
        }
        out.write(bytes);
    }

    public static Region read(Path source, int rx, int rz) throws IOException {
        // Große Eingangspuffer: ohne sie liest der Entpacker die Datei in Häppchen von 512 Bytes.
        Inflater inflater = new Inflater();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new InflaterInputStream(Files.newInputStream(source), inflater, 1 << 16), 1 << 16))) {
            if (in.readInt() != MAGIC) throw new Damaged("Not a map file: " + source, null);
            int x = in.readInt();
            int z = in.readInt();
            if (x != rx || z != rz) throw new Damaged("Wrong tile in " + source, null);
            Region r = new Region(rx, rz);
            for (int l = 0; l < LAYERS; l++) readShorts(in, r.paletteId[l]);
            for (int l = 0; l < LAYERS; l++) readShorts(in, r.height[l]);
            for (int l = 0; l < LAYERS; l++) readInts(in, r.tint[l]);
            return r;
        } catch (EOFException | ZipException e) {
            throw new Damaged("Cut off or damaged: " + source, e);
        } finally {
            inflater.end();
        }
    }

    /** Lesepuffer je Faden: sonst entsteht beim Lesen jeder Kachel noch einmal so viel Abfall wie die Kachel groß ist. */
    private static final ThreadLocal<byte[]> SCRATCH = ThreadLocal.withInitial(() -> new byte[SIZE * SIZE * 4]);

    private static void readShorts(DataInputStream in, short[] values) throws IOException {
        byte[] bytes = SCRATCH.get();
        in.readFully(bytes, 0, values.length * 2);
        ByteBuffer.wrap(bytes, 0, values.length * 2).asShortBuffer().get(values);
    }

    private static void readInts(DataInputStream in, int[] values) throws IOException {
        byte[] bytes = SCRATCH.get();
        in.readFully(bytes, 0, values.length * 4);
        ByteBuffer.wrap(bytes, 0, values.length * 4).asIntBuffer().get(values);
    }
}
