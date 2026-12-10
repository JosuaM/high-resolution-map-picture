package de.ccinsel.karte.kern;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Ein Kartenstück von 512 × 512 Blöcken. Je Spalte (x, z) stehen bis zu drei Ebenen von oben nach unten: oben liegende
 * durchsichtige Dinge (Wasser, Gras, Glas) und ganz unten der Block, der alles abdeckt. Eine Ebene besteht aus
 * Palettennummer (0 = leer), Höhe und Farbton (Gras, Wasser, Blätter nach Biom).
 */
public final class Region {
    public static final int B = 512;
    public static final int N = B * B;
    public static final int EBENEN = 3;
    private static final int MAGIE = 0x494B5231; // "IKR1"

    public final int rx;
    public final int rz;
    public final short[][] pal = new short[EBENEN][N];
    public final short[][] hoehe = new short[EBENEN][N];
    public final int[][] farbton = new int[EBENEN][N];
    /** Zähler, der bei jeder Änderung steigt (die Kartenansicht lädt daran ihre Bilder neu). */
    public volatile int version;
    public volatile boolean schmutzig;

    public Region(int rx, int rz) {
        this.rx = rx;
        this.rz = rz;
    }

    public static int index(int x, int z) { return (z & (B - 1)) * B + (x & (B - 1)); }

    public boolean bekannt(int i) { return pal[0][i] != 0 || pal[1][i] != 0 || pal[2][i] != 0; }

    /**
     * Die Höhe, die für Relief und Schatten zählt: bei Wasser die Wasserfläche (flach), sonst die Oberkante des untersten
     * Blocks (Pflanzen darauf zählen nicht mit). Ohne Daten {@link Short#MIN_VALUE}.
     */
    public int oberflaeche(int i, Palette p) {
        if (pal[0][i] != 0) {
            Palette.Eintrag oben = p.get(pal[0][i]);
            if (oben != null && oben.wasser()) return hoehe[0][i];
        }
        for (int e = EBENEN - 1; e >= 0; e--) if (pal[e][i] != 0) return hoehe[e][i];
        return Short.MIN_VALUE;
    }

    /** Setzt eine Spalte neu. Gibt {@code true} zurück, wenn sich etwas geändert hat. */
    public boolean setzen(int i, short[] p, short[] h, int[] f) {
        boolean geaendert = false;
        for (int e = 0; e < EBENEN; e++) {
            if (pal[e][i] != p[e] || hoehe[e][i] != h[e] || farbton[e][i] != f[e]) {
                pal[e][i] = p[e];
                hoehe[e][i] = h[e];
                farbton[e][i] = f[e];
                geaendert = true;
            }
        }
        if (geaendert) {
            schmutzig = true;
            version++;
        }
        return geaendert;
    }

    public synchronized void schreiben(Path ziel) throws IOException {
        // Zuerst zurücksetzen: Änderungen während des Schreibens setzen das Zeichen neu und gehen nicht verloren.
        schmutzig = false;
        try {
            schreibenIntern(ziel);
        } catch (IOException | RuntimeException e) {
            schmutzig = true;
            throw e;
        }
    }

    private void schreibenIntern(Path ziel) throws IOException {
        Files.createDirectories(ziel.getParent());
        Path temp = ziel.resolveSibling(ziel.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(Files.newOutputStream(temp)), 1 << 16))) {
            out.writeInt(MAGIE);
            out.writeInt(rx);
            out.writeInt(rz);
            for (int e = 0; e < EBENEN; e++) for (int i = 0; i < N; i++) out.writeShort(pal[e][i]);
            for (int e = 0; e < EBENEN; e++) for (int i = 0; i < N; i++) out.writeShort(hoehe[e][i]);
            for (int e = 0; e < EBENEN; e++) for (int i = 0; i < N; i++) out.writeInt(farbton[e][i]);
        }
        Files.move(temp, ziel, StandardCopyOption.REPLACE_EXISTING);
    }

    public static Region lesen(Path quelle, int rx, int rz) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(Files.newInputStream(quelle)), 1 << 16))) {
            if (in.readInt() != MAGIE) throw new IOException("Keine Karten-Datei: " + quelle);
            int x = in.readInt();
            int z = in.readInt();
            if (x != rx || z != rz) throw new IOException("Falsches Kartenstück in " + quelle);
            Region r = new Region(rx, rz);
            for (int e = 0; e < EBENEN; e++) for (int i = 0; i < N; i++) r.pal[e][i] = in.readShort();
            for (int e = 0; e < EBENEN; e++) for (int i = 0; i < N; i++) r.hoehe[e][i] = in.readShort();
            for (int e = 0; e < EBENEN; e++) for (int i = 0; i < N; i++) r.farbton[e][i] = in.readInt();
            return r;
        }
    }
}
