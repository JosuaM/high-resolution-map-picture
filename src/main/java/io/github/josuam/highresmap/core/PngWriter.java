package io.github.josuam.highresmap.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Writes a PNG (RGBA, 8 bit) row by row, so very large images can be produced without holding them in memory. */
public final class PngWriter implements AutoCloseable {
    private final OutputStream out;
    private final DeflaterOutputStream deflate;
    private final IdatStream idat;
    private final int width;
    private final int height;
    private int rows;
    private boolean closed;
    private final Deflater deflater = new Deflater(6);
    private final byte[] rowBuffer;
    /** The unfiltered bytes of the previous row (for the "up" filter). */
    private final byte[] previous;

    public PngWriter(OutputStream out, int width, int height) throws IOException {
        if (width < 1 || height < 1) throw new IOException("Invalid image size");
        this.out = out;
        this.width = width;
        this.height = height;
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        byte[] header = new byte[13];
        putInt(header, 0, width);
        putInt(header, 4, height);
        header[8] = 8; // bit depth
        header[9] = 6; // RGBA
        chunk(out, "IHDR", header, header.length);
        idat = new IdatStream(out);
        deflate = new DeflaterOutputStream(idat, deflater, 1 << 16);
        rowBuffer = new byte[1 + width * 4];
        previous = new byte[width * 4];
    }

    /** One image row of {@code width} ARGB values (starting at {@code offset}). */
    public void writeRow(int[] argb, int offset) throws IOException {
        if (rows >= height) throw new IOException("Too many rows");
        // Filter "up": only the difference to the row above is stored. Enlarged block textures repeat their rows, so this
        // keeps high-resolution images small even when a row is longer than the compressor can look back.
        rowBuffer[0] = 2;
        int o = 1;
        for (int x = 0; x < width; x++) {
            int c = argb[offset + x];
            o = up(o, (byte) (c >> 16));
            o = up(o, (byte) (c >> 8));
            o = up(o, (byte) c);
            o = up(o, (byte) (c >>> 24));
        }
        deflate.write(rowBuffer, 0, rowBuffer.length);
        rows++;
    }

    private int up(int o, byte value) {
        rowBuffer[o] = (byte) (value - previous[o - 1]);
        previous[o - 1] = value;
        return o + 1;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            if (rows != height) throw new IOException("Incomplete image: " + rows + " of " + height + " rows");
            deflate.finish();
            idat.finish();
            chunk(out, "IEND", new byte[0], 0);
            out.flush();
        } finally {
            deflater.end(); // frees the native memory
        }
    }

    private static void putInt(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24);
        b[o + 1] = (byte) (v >>> 16);
        b[o + 2] = (byte) (v >>> 8);
        b[o + 3] = (byte) v;
    }

    private static void chunk(OutputStream out, String type, byte[] data, int length) throws IOException {
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        byte[] l = new byte[4];
        putInt(l, 0, length);
        out.write(l);
        out.write(t);
        out.write(data, 0, length);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data, 0, length);
        byte[] c = new byte[4];
        putInt(c, 0, (int) crc.getValue());
        out.write(c);
    }

    /** Packs the compressed stream into IDAT chunks of at most 64 KB each. */
    private static final class IdatStream extends OutputStream {
        private final OutputStream out;
        private final byte[] buffer = new byte[1 << 16];
        private int n;

        IdatStream(OutputStream out) { this.out = out; }

        @Override public void write(int b) throws IOException {
            if (n == buffer.length) flushChunk();
            buffer[n++] = (byte) b;
        }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                if (n == buffer.length) flushChunk();
                int k = Math.min(len, buffer.length - n);
                System.arraycopy(b, off, buffer, n, k);
                n += k;
                off += k;
                len -= k;
            }
        }

        private void flushChunk() throws IOException {
            if (n > 0) chunk(out, "IDAT", buffer, n);
            n = 0;
        }

        void finish() throws IOException { flushChunk(); }

        @Override public void close() { /* the outer stream stays open until PngWriter.close() has written IEND */ }
    }
}
