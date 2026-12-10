package de.ccinsel.karte.kern;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Zeichnet einen Rechteck-Ausschnitt der gesammelten Karte als PNG von oben, mit den echten Block-Texturen, Höhenrelief,
 * Schatten und durchscheinendem Wasser. Jeder Block wird {@code px × px} Pixel groß.
 */
public final class Bildrenderer {
    /** Grenze des PNG-Formats für die Länge einer Seite (der Zähler ist 31 Bit). Darunter bestimmt nur der Arbeitsspeicher. */
    public static final long MAX_SEITE = Integer.MAX_VALUE - 16L;
    /** Wie weit (in Blöcken) höchstens nach Nordwesten nach Schattenwerfern gesucht wird. */
    private static final int SCHATTEN_REICHWEITE_MAX = 48;
    /** So viel Platz (Byte) haben die beiden Zeilenpuffer zusammen; große Bilder werden in schmalen Bändern gezeichnet. */
    static volatile long pufferBytes = 48L << 20;
    /** Arbeitsspeicher eines vollen Kartenstücks im Zeichner (Palette, Höhe, Farbton) plus Höhenfeld. */
    private static final long REGION_BYTES = 7L << 20;
    /** Breite eines Arbeitspakets in Blöcken. */
    private static final int PAKET = 32;

    /** Der Ausschnitt in Blockkoordinaten (beide Ecken eingeschlossen) und die Einstellungen. */
    /**
     * {@code schatten}: Stärke der Schatten in Prozent (0 = keine). {@code laenge}: wie weit sie reichen, in Prozent
     * (100 = Sonne im 45-Grad-Winkel, 200 = doppelt so lange Schatten, 50 = halb so lange).
     */
    public record Auftrag(int x1, int z1, int x2, int z2, int px, int schatten, int laenge) {
        public Auftrag(int x1, int z1, int x2, int z2, int px, int schatten) { this(x1, z1, x2, z2, px, schatten, 100); }

        public Auftrag {
            if (x1 > x2) { int t = x1; x1 = x2; x2 = t; }
            if (z1 > z2) { int t = z1; z1 = z2; z2 = t; }
            schatten = Math.max(0, Math.min(100, schatten));
            laenge = Math.max(10, Math.min(400, laenge));
        }
        public int breite() { return x2 - x1 + 1; }
        public int hoehe() { return z2 - z1 + 1; }
        public long pixelBreite() { return ((long) x2 - x1 + 1) * px; }
        public long pixelHoehe() { return ((long) z2 - z1 + 1) * px; }
    }

    public interface Fortschritt {
        void melden(double anteil);
        boolean abgebrochen();
    }

    public record Ergebnis(Path bild, Path info, int pixelBreite, int pixelHoehe, long bytes, long bekannteBloecke) {}

    private Bildrenderer() {}

    /**
     * Prüft den Auftrag und liefert einen deutschen Fehlertext, oder {@code null}, wenn er in Ordnung ist. Es gibt keine
     * feste Größengrenze: Gezeichnet wird streifenweise, nötig ist nur Platz für eine Reihe Kartenstücke und zwei Bildzeilen.
     */
    public static String pruefen(Auftrag a) {
        if (a.px() < 1 || a.px() > 128) return "Die Auflösung muss zwischen 1 und 128 Pixeln pro Block liegen.";
        if (a.pixelBreite() > MAX_SEITE / 4 || a.pixelHoehe() > MAX_SEITE) {
            return "Das Bild wäre " + a.pixelBreite() + " × " + a.pixelHoehe() + " Pixel groß und damit größer als das PNG-Format erlaubt. Wähle weniger Pixel pro Block.";
        }
        long frei = Runtime.getRuntime().maxMemory();
        long bedarf = speicherBedarf(a);
        if (bedarf > frei * 7 / 10) {
            return "Für " + a.pixelBreite() + " × " + a.pixelHoehe() + " Pixel fehlt Arbeitsspeicher (nötig etwa " + (bedarf >> 20) + " MB, Minecraft hat "
                    + (frei >> 20) + " MB). Gib Minecraft im Launcher mehr RAM oder wähle einen schmaleren Ausschnitt.";
        }
        return null;
    }

    /** Grober Bedarf an Arbeitsspeicher in Byte: eine Reihe Kartenstücke nebeneinander plus drei Bildzeilen plus die Puffer. */
    static long speicherBedarf(Auftrag a) {
        long regionen = (a.breite() + 2L * SCHATTEN_REICHWEITE_MAX) / Region.B + 2;
        return regionen * REGION_BYTES + a.pixelBreite() * 12L + Math.min(pufferBytes, a.pixelBreite() * 4L * a.px() * 2) + (24L << 20);
    }

    public static Ergebnis rendern(Speicher sp, String dim, Auftrag a, Path ziel, Fortschritt f) throws IOException {
        String fehler = pruefen(a);
        if (fehler != null) throw new IOException(fehler);
        final int s = a.px();
        final int w = a.breite();
        final int h = a.hoehe();
        final int pw = (int) a.pixelBreite();
        final int ph = (int) a.pixelHoehe();
        final Texturen tex = new Texturen(sp);
        // Ein Band ist so hoch, dass zwei Puffer zusammen in pufferBytes passen (mindestens eine Pixelzeile).
        final int band = (int) Math.max(1, Math.min(s, pufferBytes / 2 / (4L * pw)));
        final int arbeiter = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 3));
        final ExecutorService pool = Executors.newFixedThreadPool(arbeiter, daemon("insel-karte-zeichnen"));
        final ExecutorService schreiber = Executors.newSingleThreadExecutor(daemon("insel-karte-schreiben"));
        final ThreadLocal<Kratzer> kratzer = ThreadLocal.withInitial(() -> new Kratzer(s));
        final LongAdder bekannt = new LongAdder();
        final Karte karte = new Karte(sp, dim, pool, Math.floorDiv(a.x1() - SCHATTEN_REICHWEITE_MAX, Region.B), Math.floorDiv(a.x2(), Region.B));
        Files.createDirectories(ziel.getParent());
        Path temp = ziel.resolveSibling(ziel.getFileName() + ".tmp");
        try (OutputStream aus = Files.newOutputStream(temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
             PngSchreiber png = new PngSchreiber(new java.io.BufferedOutputStream(aus, 1 << 16), pw, ph)) {
            int[][][] puffer = {new int[band][pw], new int[band][pw]};
            @SuppressWarnings("unchecked")
            Future<Void>[] schreibt = new Future[2];
            int wechsel = 0;
            try {
                for (int bz = a.z1(); bz <= a.z2(); bz++) {
                    if (f != null && f.abgebrochen()) throw new IOException("Abgebrochen.");
                    karte.streifen(Math.floorDiv(bz, Region.B));
                    for (int py0 = 0; py0 < s; py0 += band) {
                        final int py1 = Math.min(s, py0 + band);
                        final int bz0 = bz, p0 = py0;
                        int b = wechsel++ & 1;
                        warten(schreibt[b]);
                        schreibt[b] = null;
                        final int[][] ziele = puffer[b];
                        List<Callable<Void>> pakete = new ArrayList<>();
                        for (int bxA = a.x1(); bxA <= a.x2(); bxA += PAKET) {
                            final int von = bxA, bis = (int) Math.min((long) a.x2(), (long) bxA + PAKET - 1);
                            pakete.add(() -> {
                                if (f != null && f.abgebrochen()) return null;
                                Kratzer k = kratzer.get();
                                for (int bx = von; bx <= bis; bx++) {
                                    Region reg = karte.voll(bx, bz0);
                                    if (block(sp.palette, tex, karte, reg, bx, bz0, s, p0, py1, a.schatten(), a.laenge(), k) && p0 == 0) bekannt.increment();
                                    int ox = (bx - a.x1()) * s;
                                    for (int py = p0; py < py1; py++) {
                                        int[] zeile = ziele[py - p0];
                                        int q0 = py * s;
                                        for (int px = 0; px < s; px++) {
                                            float al = k.pa[q0 + px];
                                            if (al <= 0.003f) {
                                                zeile[ox + px] = 0;
                                            } else {
                                                float r = k.pr[q0 + px] / al, g = k.pg[q0 + px] / al, bl = k.pb[q0 + px] / al;
                                                zeile[ox + px] = (Math.min(255, (int) (al * 255f + 0.5f)) << 24) | (klemmen(r) << 16) | (klemmen(g) << 8) | klemmen(bl);
                                            }
                                        }
                                    }
                                }
                                return null;
                            });
                        }
                        for (Future<Void> fu : pool.invokeAll(pakete)) warten(fu);
                        if (f != null && f.abgebrochen()) throw new IOException("Abgebrochen.");
                        final int zeilen = py1 - py0;
                        // Während der Schreiber dieses Band packt, zeichnen die Arbeiter schon das nächste.
                        schreibt[b] = schreiber.submit(() -> {
                            for (int r = 0; r < zeilen; r++) png.zeile(ziele[r], 0);
                            return null;
                        });
                        if (f != null) f.melden((bz - a.z1() + py1 / (double) s) / h);
                    }
                }
                for (int i = 0; i < 2; i++) warten(schreibt[i]);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Abgebrochen.");
            } finally {
                pool.shutdownNow();
                schreiber.shutdown();
                try { schreiber.awaitTermination(30, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        } catch (IOException | RuntimeException e) {
            try { Files.deleteIfExists(temp); } catch (IOException ignoriert) { /* nichts zu tun */ }
            throw e;
        }
        Files.move(temp, ziel, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Path info = ziel.resolveSibling(ziel.getFileName().toString().replaceAll("\\.png$", "") + ".json");
        String json = "{\n"
                + "  \"dimension\": \"" + dim.replace("\"", "") + "\",\n"
                + "  \"x1\": " + a.x1() + ", \"z1\": " + a.z1() + ", \"x2\": " + a.x2() + ", \"z2\": " + a.z2() + ",\n"
                + "  \"pixelProBlock\": " + s + ",\n"
                + "  \"breitePixel\": " + pw + ", \"hoehePixel\": " + ph + ",\n"
                + "  \"bloecke\": " + w + " ,\n"
                + "  \"erstellt\": \"" + OffsetDateTime.now() + "\"\n}\n";
        Files.writeString(info, json, StandardCharsets.UTF_8);
        return new Ergebnis(ziel, info, pw, ph, Files.size(ziel), bekannt.sum());
    }

    /** Wartet auf eine Aufgabe und reicht ihren Fehler als {@link IOException} weiter. */
    private static void warten(Future<Void> fu) throws IOException, InterruptedException {
        if (fu == null) return;
        try {
            fu.get();
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof IOException io) throw io;
            if (c instanceof OutOfMemoryError oom) throw oom;
            if (c instanceof RuntimeException re) throw re;
            throw new IOException(String.valueOf(c), c);
        }
    }

    /** Die Arbeiter laufen mit der niedrigsten Priorität, damit Spiel und Serververbindung nie hungern. */
    private static ThreadFactory daemon(String name) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + "-" + n.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        };
    }

    /** Arbeitsflächen eines Arbeiters für einen Block (s × s, vormultipliziert). */
    private static final class Kratzer {
        final float[] pr, pg, pb, pa;
        Kratzer(int s) { pr = new float[s * s]; pg = new float[s * s]; pb = new float[s * s]; pa = new float[s * s]; }
    }

    private static int klemmen(float v) { return v < 0 ? 0 : Math.min(255, (int) (v + 0.5f)); }

    /**
     * Die Kartenstücke, die der Zeichner gerade braucht: die ganze Reihe (512 Blöcke hoch) der aktuellen Zeile voll, dazu das
     * Höhenfeld der Reihe davor für Relief und Schatten im Nordwesten. Eine Reihe wird genau einmal von der Platte gelesen.
     */
    private static final class Karte {
        private final Speicher sp;
        private final String dim;
        private final ExecutorService pool;
        private final int rxVon, rxBis;
        private Map<Long, Region> voll = new HashMap<>();
        private final Map<Long, short[]> ober = new HashMap<>();
        private final java.util.Set<Integer> obenGeladen = new java.util.HashSet<>();
        private int aktuell = Integer.MIN_VALUE;

        Karte(Speicher sp, String dim, ExecutorService pool, int rxVon, int rxBis) {
            this.sp = sp; this.dim = dim; this.pool = pool; this.rxVon = rxVon; this.rxBis = rxBis;
        }

        private static long key(int rx, int rz) { return ((long) rx << 32) ^ (rz & 0xFFFFFFFFL); }

        /** Wechselt (falls nötig) zur Reihe {@code rz}. Nur vom Koordinator aufrufen, nie während die Arbeiter laufen. */
        void streifen(int rz) throws IOException, InterruptedException {
            if (rz == aktuell) return;
            aktuell = rz;
            voll = new HashMap<>();
            ober.keySet().removeIf(k -> (int) (long) k < rz - 1);
            obenGeladen.removeIf(r -> r < rz - 1);
            laden(rz, true);
            if (obenGeladen.add(rz - 1)) laden(rz - 1, false);
            obenGeladen.add(rz);
        }

        private void laden(int rz, boolean ganz) throws IOException, InterruptedException {
            List<Callable<Object[]>> aufgaben = new ArrayList<>();
            for (int rx = rxVon; rx <= rxBis; rx++) {
                final int x = rx;
                aufgaben.add(() -> {
                    Region r = sp.regionLesen(dim, x, rz);
                    return new Object[] {x, r, r == null ? null : hoehenfeld(r, sp.palette)};
                });
            }
            try {
                for (Future<Object[]> fu : pool.invokeAll(aufgaben)) {
                    Object[] e = fu.get();
                    long k = key((Integer) e[0], rz);
                    ober.put(k, (short[]) e[2]);
                    if (ganz && e[1] != null) voll.put(k, (Region) e[1]);
                }
            } catch (ExecutionException e) {
                if (e.getCause() instanceof OutOfMemoryError oom) throw oom;
                throw new IOException("Kartenstück nicht lesbar: " + e.getCause(), e.getCause());
            }
        }

        private static short[] hoehenfeld(Region r, Palette p) {
            short[] o = new short[Region.N];
            for (int i = 0; i < Region.N; i++) o[i] = (short) r.oberflaeche(i, p);
            return o;
        }

        Region voll(int x, int z) { return voll.get(key(Math.floorDiv(x, Region.B), Math.floorDiv(z, Region.B))); }

        int hoehe(int x, int z) {
            short[] o = ober.get(key(Math.floorDiv(x, Region.B), Math.floorDiv(z, Region.B)));
            return o == null ? Short.MIN_VALUE : o[Region.index(x, z)];
        }
    }

    /**
     * Berechnet die Pixelzeilen {@code py0} bis {@code py1 - 1} eines Blocks (s Pixel breit, vormultipliziert, in {@code k})
     * und gibt zurück, ob dort etwas bekannt war.
     */
    private static boolean block(Palette pal, Texturen tex, Karte zg, Region reg, int bx, int bz, int s, int py0, int py1, int schatten, int laenge, Kratzer k) {
        final float[] pr = k.pr, pg = k.pg, pb = k.pb, pa = k.pa;
        final int von = py0 * s, bis = py1 * s;
        java.util.Arrays.fill(pr, von, bis, 0f);
        java.util.Arrays.fill(pg, von, bis, 0f);
        java.util.Arrays.fill(pb, von, bis, 0f);
        java.util.Arrays.fill(pa, von, bis, 0f);
        if (reg == null) return false;
        int i = Region.index(bx, bz);
        if (!reg.bekannt(i)) return false;

        for (int e = Region.EBENEN - 1; e >= 0; e--) {
            int nr = reg.pal[e][i];
            if (nr == 0) continue;
            Palette.Eintrag en = pal.get(nr);
            if (en == null) continue;
            int[] t = tex.skaliert(nr, s);
            int tint = reg.farbton[e][i];
            float tr = ((tint >> 16) & 255) / 255f, tg = ((tint >> 8) & 255) / 255f, tb = (tint & 255) / 255f;
            float alphaFaktor = 1f;
            float dunkel = 1f;
            if (en.wasser()) {
                int tiefe = 6;
                for (int u = e + 1; u < Region.EBENEN; u++) {
                    if (reg.pal[u][i] != 0) { tiefe = Math.max(1, reg.hoehe[e][i] - reg.hoehe[u][i]); break; }
                }
                alphaFaktor = 0.55f + 0.37f * Math.min(tiefe, 16) / 16f;
                dunkel = (float) Math.max(0.40, Math.pow(0.94, tiefe));
            }
            for (int p = von; p < bis; p++) {
                int c = t[p];
                float al = (c >>> 24) / 255f * alphaFaktor;
                if (al <= 0f) continue;
                float r = ((c >> 16) & 255) * tr, g = ((c >> 8) & 255) * tg, b = (c & 255) * tb;
                float rest = 1f - al;
                if (dunkel != 1f) rest *= dunkel; // das Darunterliegende scheint dunkler durch
                pr[p] = r * al + pr[p] * rest;
                pg[p] = g * al + pg[p] * rest;
                pb[p] = b * al + pb[p] * rest;
                pa[p] = al + pa[p] * (1f - al);
            }
        }

        // Licht von Nordwesten: höhere Kanten werden heller, Mulden und Schatten dunkler.
        int h0 = zg.hoehe(bx, bz);
        if (h0 != Short.MIN_VALUE) {
            boolean flach = false;
            int oben = reg.pal[0][i];
            if (oben != 0) { Palette.Eintrag eo = pal.get(oben); flach = eo != null && eo.wasser(); }
            float faktor = 1f;
            if (!flach) {
                int hn = zg.hoehe(bx, bz - 1), hw = zg.hoehe(bx - 1, bz);
                if (hn == Short.MIN_VALUE) hn = h0;
                if (hw == Short.MIN_VALUE) hw = h0;
                float d = (h0 - hn) + (h0 - hw);
                faktor += Math.max(-0.30f, Math.min(0.20f, d * 0.055f));
            }
            if (schatten > 0) {
                float dunkelheit = 0.28f * schatten / 100f;
                // Ein höherer Nachbar im Nordwesten wirft Schatten, solange (Höhenunterschied × Länge) größer ist als sein Abstand.
                int reichweite = Math.max(2, Math.min(SCHATTEN_REICHWEITE_MAX, Math.round(16f * laenge / 100f)));
                float steigung = laenge / 100f;
                for (int q = 1; q <= reichweite; q++) {
                    int nh = zg.hoehe(bx - q, bz - q);
                    if (nh != Short.MIN_VALUE && (nh - h0) * steigung > q) { faktor *= 1f - dunkelheit; break; }
                }
            }
            if (faktor != 1f) {
                for (int p = von; p < bis; p++) { pr[p] *= faktor; pg[p] *= faktor; pb[p] *= faktor; }
            }
        }
        return true;
    }
}
