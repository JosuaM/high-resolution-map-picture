package de.ccinsel.karte.kern;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;

/** Lädt die gespeicherten Block-Texturen und liefert sie in der gewünschten Größe (Pixel pro Block). */
public final class Texturen {
    private record Bild(int groesse, int[] argb) {}

    private final Speicher speicher;
    private static final Bild FEHLT = new Bild(0, new int[0]);

    /** Mehrere Bild-Threads lesen gleichzeitig; doppelt berechnete Einträge sind harmlos. */
    private final Map<String, Bild> roh = new ConcurrentHashMap<>();
    private final Map<Long, int[]> skaliert = new ConcurrentHashMap<>();

    public Texturen(Speicher speicher) { this.speicher = speicher; }

    /** Liest die Textur; bei animierten Streifen zählt das erste (quadratische) Bild. {@code null}, wenn es sie nicht gibt. */
    public static int[] lesenQuadratisch(Path datei, int[] groesseOut) throws IOException {
        BufferedImage bi = ImageIO.read(datei.toFile());
        if (bi == null) return null;
        int b = bi.getWidth();
        int h = Math.min(bi.getHeight(), b);
        int[] px = new int[b * h];
        bi.getRGB(0, 0, b, h, px, 0, b);
        // Nur quadratische Ausschnitte: bei breiteren als hohen Bildern (selten) das linke Quadrat.
        if (h < b) {
            int[] q = new int[h * h];
            for (int y = 0; y < h; y++) System.arraycopy(px, y * b, q, y * h, h);
            px = q;
            b = h;
        }
        groesseOut[0] = b;
        return px;
    }

    private Bild roh(String textur) {
        Bild b = roh.get(textur);
        if (b != null) return b == FEHLT ? null : b;
        try {
            Path datei = speicher.texturDatei(textur);
            if (Files.isRegularFile(datei)) {
                int[] g = new int[1];
                int[] px = lesenQuadratisch(datei, g);
                if (px != null) b = new Bild(g[0], px);
            }
        } catch (IOException ignoriert) {
            b = null;
        }
        roh.putIfAbsent(textur, b == null ? FEHLT : b);
        return b;
    }

    /** Die Textur eines Paletteneintrags als s × s Pixel (ARGB), bereit zum Übereinanderlegen. Nie {@code null}. */
    public int[] skaliert(int palNr, int s) {
        long k = ((long) palNr << 16) | s;
        int[] vorhanden = skaliert.get(k);
        if (vorhanden != null) return vorhanden;
        int[] neu = berechneSkaliert(palNr, s);
        int[] alt = skaliert.putIfAbsent(k, neu);
        return alt != null ? alt : neu;
    }

    private int[] berechneSkaliert(int palNr, int s) {
        Palette.Eintrag e = speicher.palette.get(palNr);
        int[] ergebnis = new int[s * s];
        if (e == null) return ergebnis;
        Bild b = roh(e.textur());
        int mittel = 0xFF000000 | e.mittel();
        if (b == null) {
            java.util.Arrays.fill(ergebnis, mittel);
        } else if (b.groesse == s) {
            System.arraycopy(b.argb, 0, ergebnis, 0, s * s);
        } else if (b.groesse < s) {
            // Vergrößern ohne Weichzeichnen: harte Pixel wie im Spiel.
            for (int y = 0; y < s; y++) {
                int sy = y * b.groesse / s;
                for (int x = 0; x < s; x++) ergebnis[y * s + x] = b.argb[sy * b.groesse + x * b.groesse / s];
            }
        } else {
            verkleinern(b, s, ergebnis);
        }
        // Löchrige Blätter oder immer deckende Blöcke: alles undurchsichtig machen.
        if (e.undurchsichtig() || e.blatt()) {
            int dunkel = abdunkeln(mittel, e.blatt() ? 0.62 : 1.0);
            for (int i = 0; i < ergebnis.length; i++) {
                int a = ergebnis[i] >>> 24;
                if (a < 255) ergebnis[i] = a < 40 ? dunkel : (ergebnis[i] | 0xFF000000);
            }
        }
        return ergebnis;
    }

    private static int abdunkeln(int argb, double f) {
        int r = (int) (((argb >> 16) & 255) * f), g = (int) (((argb >> 8) & 255) * f), b = (int) ((argb & 255) * f);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Verkleinern durch Mittelwert über die überdeckte Fläche (alphagewichtet). */
    private static void verkleinern(Bild b, int s, int[] aus) {
        int g = b.groesse;
        for (int y = 0; y < s; y++) {
            int y0 = y * g / s, y1 = Math.max(y0 + 1, (y + 1) * g / s);
            for (int x = 0; x < s; x++) {
                int x0 = x * g / s, x1 = Math.max(x0 + 1, (x + 1) * g / s);
                long sa = 0, sr = 0, sg = 0, sb = 0;
                int n = 0;
                for (int yy = y0; yy < y1; yy++) {
                    for (int xx = x0; xx < x1; xx++) {
                        int c = b.argb[yy * g + xx];
                        int a = c >>> 24;
                        sa += a;
                        sr += (long) ((c >> 16) & 255) * a;
                        sg += (long) ((c >> 8) & 255) * a;
                        sb += (long) (c & 255) * a;
                        n++;
                    }
                }
                if (sa == 0) { aus[y * s + x] = 0; continue; }
                int a = (int) (sa / n);
                aus[y * s + x] = (a << 24) | ((int) (sr / sa) << 16) | ((int) (sg / sa) << 8) | (int) (sb / sa);
            }
        }
    }

    /** Mittlere Farbe einer Textur (RGB, alphagewichtet), für die Übersichtskarte. */
    public static int mittelfarbe(int[] argb) {
        long sa = 0, sr = 0, sg = 0, sb = 0;
        for (int c : argb) {
            int a = c >>> 24;
            sa += a;
            sr += (long) ((c >> 16) & 255) * a;
            sg += (long) ((c >> 8) & 255) * a;
            sb += (long) (c & 255) * a;
        }
        if (sa == 0) return 0x808080;
        return ((int) (sr / sa) << 16) | ((int) (sg / sa) << 8) | (int) (sb / sa);
    }
}
