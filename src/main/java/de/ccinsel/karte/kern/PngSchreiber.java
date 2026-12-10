package de.ccinsel.karte.kern;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Schreibt ein PNG (RGBA, 8 Bit) Zeile für Zeile. Damit lassen sich sehr große Bilder erzeugen, ohne sie im Speicher
 * zu halten.
 */
public final class PngSchreiber implements AutoCloseable {
    private final OutputStream aus;
    private final DeflaterOutputStream deflate;
    private final IdatStrom idat;
    private final int breite;
    private final int hoehe;
    private int zeilen;
    private boolean zu;
    private final Deflater deflater = new Deflater(6);
    private final byte[] zeilenpuffer;

    public PngSchreiber(OutputStream aus, int breite, int hoehe) throws IOException {
        if (breite < 1 || hoehe < 1) throw new IOException("Bildgröße ungültig");
        this.aus = aus;
        this.breite = breite;
        this.hoehe = hoehe;
        aus.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        byte[] kopf = new byte[13];
        schreibeInt(kopf, 0, breite);
        schreibeInt(kopf, 4, hoehe);
        kopf[8] = 8; // Bittiefe
        kopf[9] = 6; // RGBA
        chunk(aus, "IHDR", kopf, kopf.length);
        idat = new IdatStrom(aus);
        deflate = new DeflaterOutputStream(idat, deflater, 1 << 16);
        zeilenpuffer = new byte[1 + breite * 4];
    }

    /** Eine Bildzeile aus {@code breite} ARGB-Werten (ab {@code ab}). */
    public void zeile(int[] argb, int ab) throws IOException {
        if (zeilen >= hoehe) throw new IOException("Zu viele Zeilen");
        zeilenpuffer[0] = 0; // Filter: keiner
        int o = 1;
        for (int x = 0; x < breite; x++) {
            int c = argb[ab + x];
            zeilenpuffer[o++] = (byte) (c >> 16);
            zeilenpuffer[o++] = (byte) (c >> 8);
            zeilenpuffer[o++] = (byte) c;
            zeilenpuffer[o++] = (byte) (c >>> 24);
        }
        deflate.write(zeilenpuffer, 0, zeilenpuffer.length);
        zeilen++;
    }

    @Override
    public void close() throws IOException {
        if (zu) return;
        zu = true;
        try {
            if (zeilen != hoehe) throw new IOException("Bild unvollständig: " + zeilen + " von " + hoehe + " Zeilen");
            deflate.finish();
            idat.abschliessen();
            chunk(aus, "IEND", new byte[0], 0);
            aus.flush();
        } finally {
            deflater.end(); // gibt den nativen Speicher frei
        }
    }

    private static void schreibeInt(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24);
        b[o + 1] = (byte) (v >>> 16);
        b[o + 2] = (byte) (v >>> 8);
        b[o + 3] = (byte) v;
    }

    private static void chunk(OutputStream aus, String typ, byte[] daten, int laenge) throws IOException {
        byte[] t = typ.getBytes(StandardCharsets.US_ASCII);
        byte[] l = new byte[4];
        schreibeInt(l, 0, laenge);
        aus.write(l);
        aus.write(t);
        aus.write(daten, 0, laenge);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(daten, 0, laenge);
        byte[] c = new byte[4];
        schreibeInt(c, 0, (int) crc.getValue());
        aus.write(c);
    }

    /** Verpackt den gepackten Strom in IDAT-Blöcke zu je höchstens 64 KB. */
    private static final class IdatStrom extends OutputStream {
        private final OutputStream aus;
        private final byte[] puffer = new byte[1 << 16];
        private int n;

        IdatStrom(OutputStream aus) { this.aus = aus; }

        @Override public void write(int b) throws IOException {
            if (n == puffer.length) leeren();
            puffer[n++] = (byte) b;
        }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                if (n == puffer.length) leeren();
                int k = Math.min(len, puffer.length - n);
                System.arraycopy(b, off, puffer, n, k);
                n += k;
                off += k;
                len -= k;
            }
        }

        private void leeren() throws IOException {
            if (n > 0) chunk(aus, "IDAT", puffer, n);
            n = 0;
        }

        void abschliessen() throws IOException { leeren(); }

        @Override public void close() { /* der äußere Strom bleibt offen, bis PngSchreiber.close() IEND geschrieben hat */ }
    }
}
