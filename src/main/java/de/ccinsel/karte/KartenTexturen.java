package de.ccinsel.karte;

import com.mojang.blaze3d.platform.NativeImage;
import de.ccinsel.karte.kern.Region;
import de.ccinsel.karte.kern.Speicher;
import de.ccinsel.karte.kern.Uebersicht;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * Die Bilder der Übersichtskarte: je Kartenstück eine Textur (ein Pixel pro Block, oder gröber beim Herauszoomen).
 * Berechnet wird im Hintergrund, hochgeladen im Spiel-Thread. Es bleiben höchstens {@link #MAX} Texturen im Speicher.
 */
final class KartenTexturen {
    private static final int MAX = 96;

    private record Schluessel(String dim, int rx, int rz, int lod) {}

    private static final class Eintrag {
        Identifier id;
        DynamicTexture textur;
        int version = -1;
        boolean laedt;
        boolean leer;
        long benutzt;
    }

    private static final Map<Schluessel, Eintrag> MAP = new HashMap<>();
    private static ExecutorService pool;
    private static long uhr;
    private static int generation;

    private KartenTexturen() {}

    private static synchronized ExecutorService pool() {
        if (pool == null) {
            pool = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "insel-karte-bilder");
                t.setDaemon(true);
                return t;
            });
        }
        return pool;
    }

    /** Alles freigeben (bei Weltwechsel). Muss im Spiel-Thread laufen oder wird dorthin verschoben. */
    static void verwerfen() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            generation++;
            for (Eintrag e : MAP.values()) freigeben(mc, e);
            MAP.clear();
        });
    }

    private static void freigeben(Minecraft mc, Eintrag e) {
        if (e.id != null) mc.getTextureManager().release(e.id);
        e.id = null;
        e.textur = null;
    }

    /** Liefert die Textur oder {@code null}, solange sie noch berechnet wird. Nur im Spiel-Thread aufrufen. */
    static Identifier holen(Speicher sp, String dim, int rx, int rz, int lod) {
        Schluessel k = new Schluessel(dim, rx, rz, lod);
        Eintrag e = MAP.computeIfAbsent(k, x -> new Eintrag());
        e.benutzt = ++uhr;
        int aktuell = sp.cacheVersion(dim, rx, rz);
        if (e.leer && aktuell >= 0) e.leer = false; // inzwischen gibt es das Kartenstück
        boolean veraltet = aktuell >= 0 && aktuell != e.version;
        if (!e.laedt && !e.leer && (e.id == null || veraltet)) {
            e.laedt = true;
            int gen = generation;
            Minecraft mc = Minecraft.getInstance();
            pool().submit(() -> {
                try {
                    Region r = sp.region(dim, rx, rz, false);
                    if (r == null) { mc.execute(() -> e.leer = true); return; }
                    int version = r.version;
                    int[] voll = Uebersicht.farben(r, sp.palette);
                    int[] bild = lod == 1 ? voll : Uebersicht.verkleinert(voll, lod);
                    int n = Region.B / lod;
                    mc.execute(() -> hochladen(mc, k, e, bild, n, version, gen));
                } catch (RuntimeException ex) {
                    KarteMod.LOG.warn("Kartenbild konnte nicht berechnet werden", ex);
                } finally {
                    mc.execute(() -> e.laedt = false);
                }
            });
        }
        trimmen(mc());
        return e.id;
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }

    private static void hochladen(Minecraft mc, Schluessel k, Eintrag e, int[] argb, int n, int version, int gen) {
        if (gen != generation) return;
        if (e.textur == null) {
            String name = "region/" + Speicher.ordnerName(k.dim()).toLowerCase(java.util.Locale.ROOT) + "_" + k.rx() + "_" + k.rz() + "_" + k.lod();
            e.id = Identifier.fromNamespaceAndPath("insel_karte", name);
            e.textur = new DynamicTexture(() -> "insel_karte " + name, n, n, false);
            mc.getTextureManager().register(e.id, e.textur);
        }
        NativeImage img = e.textur.getPixels();
        if (img == null) return;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int c = argb[y * n + x];
                // NativeImage erwartet ABGR.
                img.setPixelABGR(x, y, (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16));
            }
        }
        e.textur.upload();
        e.version = version;
    }

    private static void trimmen(Minecraft mc) {
        if (MAP.size() <= MAX) return;
        List<Map.Entry<Schluessel, Eintrag>> liste = new ArrayList<>(MAP.entrySet());
        liste.sort((a, b) -> Long.compare(a.getValue().benutzt, b.getValue().benutzt));
        int zuViel = MAP.size() - MAX;
        for (var eintrag : liste) {
            if (zuViel <= 0) break;
            if (eintrag.getValue().laedt) continue;
            freigeben(mc, eintrag.getValue());
            MAP.remove(eintrag.getKey());
            zuViel--;
        }
    }
}
