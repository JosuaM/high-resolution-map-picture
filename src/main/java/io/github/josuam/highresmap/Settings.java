package io.github.josuam.highresmap;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

/** The mod's settings. They live in {@code config/high-resolution-map-picture.properties} and persist between game starts. */
public final class Settings {
    /** The selectable resolutions (pixels per block). */
    public static final int[] RESOLUTIONS = {2, 4, 8, 16, 32, 64, 128};

    public static final int DEFAULT_PIXELS_PER_BLOCK = 16;
    public static final int DEFAULT_SHADOW_STRENGTH = 40;
    public static final int DEFAULT_SHADOW_LENGTH = 100;

    public static volatile int pixelsPerBlock = DEFAULT_PIXELS_PER_BLOCK;
    /** Strength of the shadows in percent (0 = none). */
    public static volatile int shadowStrength = DEFAULT_SHADOW_STRENGTH;
    /** Length of the shadows in percent (100 = 45 degrees). */
    public static volatile int shadowLength = DEFAULT_SHADOW_LENGTH;

    private Settings() {}

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("high-resolution-map-picture.properties"); }

    public static void load() {
        Path file = file();
        if (!Files.isRegularFile(file)) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not read settings", e);
            return;
        }
        pixelsPerBlock = nearestResolution(number(p, "pixelsPerBlock", DEFAULT_PIXELS_PER_BLOCK));
        shadowStrength = Math.max(0, Math.min(100, number(p, "shadowStrength", DEFAULT_SHADOW_STRENGTH)));
        shadowLength = Math.max(10, Math.min(400, number(p, "shadowLength", DEFAULT_SHADOW_LENGTH)));
    }

    public static void save() {
        Properties p = new Properties();
        p.setProperty("pixelsPerBlock", Integer.toString(pixelsPerBlock));
        p.setProperty("shadowStrength", Integer.toString(shadowStrength));
        p.setProperty("shadowLength", Integer.toString(shadowLength));
        try {
            Files.createDirectories(file().getParent());
            try (OutputStream out = Files.newOutputStream(file())) {
                p.store(out, "High Resolution Map Picture");
            }
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not save settings", e);
        }
    }

    public static void resetToDefaults() {
        pixelsPerBlock = DEFAULT_PIXELS_PER_BLOCK;
        shadowStrength = DEFAULT_SHADOW_STRENGTH;
        shadowLength = DEFAULT_SHADOW_LENGTH;
    }

    private static int number(Properties p, String name, int fallback) {
        String value = p.getProperty(name);
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static int nearestResolution(int value) {
        int best = RESOLUTIONS[0];
        for (int r : RESOLUTIONS) if (Math.abs(r - value) < Math.abs(best - value)) best = r;
        return best;
    }
}
