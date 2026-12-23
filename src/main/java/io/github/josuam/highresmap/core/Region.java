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
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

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
    /** {@code true} while there are changes that have not been written to disk yet. */
    public volatile boolean dirty;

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
            dirty = true;
            version++;
        }
        return changed;
    }

    public synchronized void write(Path target) throws IOException {
        // Reset first: changes made while writing set the flag again and are not lost.
        dirty = false;
        try {
            writeFile(target);
        } catch (IOException | RuntimeException e) {
            dirty = true;
            throw e;
        }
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
            if (in.readInt() != MAGIC) throw new IOException("Not a map file: " + source);
            int x = in.readInt();
            int z = in.readInt();
            if (x != rx || z != rz) throw new IOException("Wrong tile in " + source);
            Region r = new Region(rx, rz);
            for (int l = 0; l < LAYERS; l++) readShorts(in, r.paletteId[l]);
            for (int l = 0; l < LAYERS; l++) readShorts(in, r.height[l]);
            for (int l = 0; l < LAYERS; l++) readInts(in, r.tint[l]);
            return r;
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
