package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.WebExport;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Everything you chose: resolution, shadows, the image name, the selected area and your presets. It lives in
 * {@code config/high-resolution-map-picture.properties} and is written right after every change.
 */
public final class Settings {
    /** The selectable resolutions (pixels per block). */
    public static final int[] RESOLUTIONS = {1, 2, 4, 8, 16, 32, 64, 128};

    public static final int DEFAULT_PIXELS_PER_BLOCK = 128;
    public static final int DEFAULT_SHADOW_STRENGTH = 40;
    public static final int DEFAULT_SHADOW_LENGTH = 100;
    public static final int DEFAULT_NETHER_Y = 70;
    public static final int MAX_PRESETS = 16;
    /** Files written before this number carry the old default resolution (16), which is not a choice you made. */
    private static final int VERSION = 2;

    /** A saved quick choice: the name, the area, the resolution and the layer of the map. */
    public record Preset(String name, int x1, int z1, int x2, int z2, int px, String layer) {}

    public static volatile int pixelsPerBlock = DEFAULT_PIXELS_PER_BLOCK;
    /** Strength of the shadows in percent (0 = none). */
    public static volatile int shadowStrength = DEFAULT_SHADOW_STRENGTH;
    /** Length of the shadows in percent (100 = 45 degrees). */
    public static volatile int shadowLength = DEFAULT_SHADOW_LENGTH;
    /** Below a ceiling (Nether): the ground is recorded from this height downwards. */
    public static volatile int netherY = DEFAULT_NETHER_Y;
    /** Below a ceiling: show the roof instead of the ground below the height. */
    public static volatile boolean netherRoof;
    /** Name put in front of the image file name; may be empty. */
    public static volatile String name = "";
    /** The selected rectangle {x1, z1, x2, z2}, or {@code null}. */
    public static volatile int[] selection;
    public static final List<Preset> presets = new ArrayList<>();
    public static final int MAX_WEB_AREAS = 32;
    /** The areas that belong on the website, per world. */
    public static final List<WebArea> webAreas = new ArrayList<>();

    public record WebArea(String world, WebExport.Area area) {}

    private Settings() {}

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("high-resolution-map-picture.properties"); }

    public static synchronized void load() {
        Path file = file();
        if (!Files.isRegularFile(file)) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not read settings", e);
            return;
        }
        pixelsPerBlock = number(p, "version", 1) < VERSION ? DEFAULT_PIXELS_PER_BLOCK : nearestResolution(number(p, "pixelsPerBlock", DEFAULT_PIXELS_PER_BLOCK));
        shadowStrength = Math.max(0, Math.min(100, number(p, "shadowStrength", DEFAULT_SHADOW_STRENGTH)));
        shadowLength = Math.max(10, Math.min(400, number(p, "shadowLength", DEFAULT_SHADOW_LENGTH)));
        netherY = Math.max(5, Math.min(127, number(p, "netherY", DEFAULT_NETHER_Y)));
        netherRoof = Boolean.parseBoolean(p.getProperty("netherRoof"));
        name = p.getProperty("name", "");
        selection = area(p.getProperty("selection"));
        webAreas.clear();
        for (int i = 0; i < MAX_WEB_AREAS; i++) {
            String key = "web." + i + ".";
            int[] a = area(p.getProperty(key + "area"));
            if (a != null) webAreas.add(new WebArea(p.getProperty(key + "world", ""),
                    new WebExport.Area(a[0], a[1], a[2], a[3], p.getProperty(key + "layer", "minecraft_overworld"))));
        }
        presets.clear();
        for (int i = 0; i < MAX_PRESETS; i++) {
            String key = "preset." + i + ".";
            int[] a = area(p.getProperty(key + "area"));
            if (a == null) continue;
            presets.add(new Preset(p.getProperty(key + "name", ""), a[0], a[1], a[2], a[3],
                    nearestResolution(number(p, key + "px", DEFAULT_PIXELS_PER_BLOCK)), p.getProperty(key + "layer", "minecraft_overworld")));
        }
    }

    public static synchronized void save() {
        Properties p = new Properties();
        p.setProperty("version", Integer.toString(VERSION));
        p.setProperty("pixelsPerBlock", Integer.toString(pixelsPerBlock));
        p.setProperty("shadowStrength", Integer.toString(shadowStrength));
        p.setProperty("shadowLength", Integer.toString(shadowLength));
        p.setProperty("netherY", Integer.toString(netherY));
        p.setProperty("netherRoof", Boolean.toString(netherRoof));
        p.setProperty("name", name);
        int[] s = selection;
        if (s != null) p.setProperty("selection", s[0] + "," + s[1] + "," + s[2] + "," + s[3]);
        for (int i = 0; i < webAreas.size(); i++) {
            WebExport.Area a = webAreas.get(i).area();
            String key = "web." + i + ".";
            p.setProperty(key + "world", webAreas.get(i).world());
            p.setProperty(key + "area", a.x1() + "," + a.z1() + "," + a.x2() + "," + a.z2());
            p.setProperty(key + "layer", a.layer());
        }
        for (int i = 0; i < presets.size(); i++) {
            Preset preset = presets.get(i);
            String key = "preset." + i + ".";
            p.setProperty(key + "name", preset.name());
            p.setProperty(key + "area", preset.x1() + "," + preset.z1() + "," + preset.x2() + "," + preset.z2());
            p.setProperty(key + "px", Integer.toString(preset.px()));
            p.setProperty(key + "layer", preset.layer());
        }
        try {
            Path file = file();
            Files.createDirectories(file.getParent());
            // Written next to the file and moved over it, so a crash never leaves half a file behind.
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (OutputStream out = Files.newOutputStream(temp)) {
                p.store(out, "High Resolution Map Picture");
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not save settings", e);
        }
    }

    /** Remembers the rectangle for the website; areas that lie inside it are merged into it. */
    public static synchronized void addWebArea(String world, int[] s, String layer) {
        WebExport.Area added = new WebExport.Area(Math.min(s[0], s[2]), Math.min(s[1], s[3]), Math.max(s[0], s[2]), Math.max(s[1], s[3]), layer);
        for (WebArea w : webAreas) {
            if (w.world().equals(world) && covers(w.area(), added)) return;
        }
        webAreas.removeIf(w -> w.world().equals(world) && covers(added, w.area()));
        if (webAreas.size() < MAX_WEB_AREAS) webAreas.add(new WebArea(world, added));
        save();
    }

    private static boolean covers(WebExport.Area a, WebExport.Area b) {
        return a.layer().equals(b.layer()) && a.x1() <= b.x1() && a.z1() <= b.z1() && a.x2() >= b.x2() && a.z2() >= b.z2();
    }

    public static synchronized List<WebExport.Area> webAreas(String world) {
        return webAreas.stream().filter(w -> w.world().equals(world)).map(WebArea::area).toList();
    }

    public static synchronized void clearWebAreas(String world) {
        webAreas.removeIf(w -> w.world().equals(world));
        save();
    }

    /** Adds the preset, or replaces the one with the same name. */
    public static synchronized void putPreset(Preset preset) {
        for (int i = 0; i < presets.size(); i++) {
            if (presets.get(i).name().equalsIgnoreCase(preset.name())) {
                presets.set(i, preset);
                save();
                return;
            }
        }
        if (presets.size() < MAX_PRESETS) presets.add(preset);
        save();
    }

    public static synchronized void removePreset(int index) {
        if (index >= 0 && index < presets.size()) presets.remove(index);
        save();
    }

    /** Resolution, shadows and height; your name, selection and presets stay. */
    public static void resetToDefaults() {
        pixelsPerBlock = DEFAULT_PIXELS_PER_BLOCK;
        shadowStrength = DEFAULT_SHADOW_STRENGTH;
        shadowLength = DEFAULT_SHADOW_LENGTH;
        netherY = DEFAULT_NETHER_Y;
        save();
    }

    private static int[] area(String value) {
        if (value == null) return null;
        String[] parts = value.split(",");
        if (parts.length != 4) return null;
        try {
            return new int[] {Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim()), Integer.parseInt(parts[3].trim())};
        } catch (NumberFormatException e) {
            return null;
        }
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
