package de.ccinsel.karte.kern;

/** Die Übersichtskarte für die Anzeige im Spiel: ein Pixel pro Block (oder gröber), nur Farben, mit einfachem Relief. */
public final class Uebersicht {
    private Uebersicht() {}

    /** ARGB je Block des Kartenstücks; unbekannte Blöcke sind 0 (durchsichtig). */
    public static int[] farben(Region r, Palette p) {
        int[] aus = new int[Region.N];
        for (int z = 0; z < Region.B; z++) {
            for (int x = 0; x < Region.B; x++) {
                int i = z * Region.B + x;
                if (!r.bekannt(i)) continue;
                float cr = 0, cg = 0, cb = 0, ca = 0;
                for (int e = Region.EBENEN - 1; e >= 0; e--) {
                    int nr = r.pal[e][i];
                    if (nr == 0) continue;
                    Palette.Eintrag en = p.get(nr);
                    if (en == null) continue;
                    int m = en.mittel(), t = r.farbton[e][i];
                    float qr = ((m >> 16) & 255) * ((t >> 16) & 255) / 255f;
                    float qg = ((m >> 8) & 255) * ((t >> 8) & 255) / 255f;
                    float qb = (m & 255) * (t & 255) / 255f;
                    float al = 1f, dunkel = 1f;
                    if (en.wasser()) {
                        int tiefe = 6;
                        for (int u = e + 1; u < Region.EBENEN; u++) {
                            if (r.pal[u][i] != 0) { tiefe = Math.max(1, r.hoehe[e][i] - r.hoehe[u][i]); break; }
                        }
                        al = 0.55f + 0.37f * Math.min(tiefe, 16) / 16f;
                        dunkel = (float) Math.max(0.40, Math.pow(0.94, tiefe));
                    } else if (!en.undurchsichtig() && !en.blatt()) {
                        al = 0.6f; // Pflanzen und Glas decken nur teilweise
                    }
                    float rest = (1f - al) * dunkel;
                    cr = qr * al + cr * rest;
                    cg = qg * al + cg * rest;
                    cb = qb * al + cb * rest;
                    ca = al + ca * (1f - al);
                }
                if (ca <= 0f) continue;
                cr /= ca; cg /= ca; cb /= ca;
                int h0 = r.oberflaeche(i, p);
                boolean flach = false;
                if (r.pal[0][i] != 0) { Palette.Eintrag eo = p.get(r.pal[0][i]); flach = eo != null && eo.wasser(); }
                float f = 1f;
                if (!flach && h0 != Short.MIN_VALUE) {
                    int hn = z > 0 ? r.oberflaeche(i - Region.B, p) : h0;
                    int hw = x > 0 ? r.oberflaeche(i - 1, p) : h0;
                    if (hn == Short.MIN_VALUE) hn = h0;
                    if (hw == Short.MIN_VALUE) hw = h0;
                    f += Math.max(-0.30f, Math.min(0.20f, ((h0 - hn) + (h0 - hw)) * 0.055f));
                }
                aus[i] = 0xFF000000 | (k(cr * f) << 16) | (k(cg * f) << 8) | k(cb * f);
            }
        }
        return aus;
    }

    private static int k(float v) { return v < 0 ? 0 : Math.min(255, (int) (v + 0.5f)); }

    /** Fasst {@code faktor × faktor} Blöcke zu einem Pixel zusammen (nur bekannte Blöcke zählen). */
    public static int[] verkleinert(int[] voll, int faktor) {
        int n = Region.B / faktor;
        int[] aus = new int[n * n];
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int sr = 0, sg = 0, sb = 0, c = 0;
                for (int dz = 0; dz < faktor; dz++) {
                    for (int dx = 0; dx < faktor; dx++) {
                        int p = voll[(z * faktor + dz) * Region.B + x * faktor + dx];
                        if ((p >>> 24) == 0) continue;
                        sr += (p >> 16) & 255;
                        sg += (p >> 8) & 255;
                        sb += p & 255;
                        c++;
                    }
                }
                if (c > 0) aus[z * n + x] = 0xFF000000 | ((sr / c) << 16) | ((sg / c) << 8) | (sb / c);
            }
        }
        return aus;
    }
}
