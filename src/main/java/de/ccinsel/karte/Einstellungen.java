package de.ccinsel.karte;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

/** Die Einstellungen der Mod. Sie liegen in {@code config/insel-karte.properties} und bleiben zwischen den Starts erhalten. */
public final class Einstellungen {
    /** Die wählbaren Auflösungen (Pixel pro Block). */
    public static final int[] STUFEN = {2, 4, 8, 16, 32, 64, 128};

    public static volatile int pixelProBlock = 16;
    /** Stärke der Schatten in Prozent (0 = keine). */
    public static volatile int schattenStaerke = 40;
    /** Länge der Schatten in Prozent (100 = 45 Grad). */
    public static volatile int schattenLaenge = 100;

    private Einstellungen() {}

    private static Path datei() { return FabricLoader.getInstance().getConfigDir().resolve("insel-karte.properties"); }

    public static void laden() {
        Path d = datei();
        if (!Files.isRegularFile(d)) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(d)) {
            p.load(in);
        } catch (IOException e) {
            KarteMod.LOG.warn("Einstellungen konnten nicht gelesen werden", e);
            return;
        }
        pixelProBlock = naechsteStufe(zahl(p, "pixelProBlock", 16));
        schattenStaerke = Math.max(0, Math.min(100, zahl(p, "schattenStaerke", 40)));
        schattenLaenge = Math.max(10, Math.min(400, zahl(p, "schattenLaenge", 100)));
    }

    public static void speichern() {
        Properties p = new Properties();
        p.setProperty("pixelProBlock", Integer.toString(pixelProBlock));
        p.setProperty("schattenStaerke", Integer.toString(schattenStaerke));
        p.setProperty("schattenLaenge", Integer.toString(schattenLaenge));
        try {
            Files.createDirectories(datei().getParent());
            try (OutputStream out = Files.newOutputStream(datei())) {
                p.store(out, "Insel Karte");
            }
        } catch (IOException e) {
            KarteMod.LOG.warn("Einstellungen konnten nicht gespeichert werden", e);
        }
    }

    private static int zahl(Properties p, String name, int standard) {
        try {
            return Integer.parseInt(p.getProperty(name, Integer.toString(standard)).trim());
        } catch (NumberFormatException e) {
            return standard;
        }
    }

    static int naechsteStufe(int wert) {
        int best = STUFEN[0];
        for (int s : STUFEN) if (Math.abs(s - wert) < Math.abs(best - wert)) best = s;
        return best;
    }
}
