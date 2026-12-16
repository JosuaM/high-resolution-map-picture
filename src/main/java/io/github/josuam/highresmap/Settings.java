package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.Worlds;
import io.github.josuam.highresmap.core.XaeroImport;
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

    /**
     * One of your areas: name, rectangle, resolution and layer of the map. {@code web}: it feeds your website. {@code world}:
     * the server or single-player world it belongs to; empty for all.
     */
    public record Preset(String name, int x1, int z1, int x2, int z2, int px, String layer, boolean web, String world) {
        public Preset(String name, int x1, int z1, int x2, int z2, int px, String layer) { this(name, x1, z1, x2, z2, px, layer, false, ""); }
        Preset withWeb(boolean on) { return new Preset(name, x1, z1, x2, z2, px, layer, on, world); }
        /** An area without a world is for all of them, except the lobbies and side worlds of a server. */
        boolean in(String current) { return world.isEmpty() ? !current.startsWith(Worlds.OTHER) : world.equals(current); }
    }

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
    /** Coupling with a website of your own: off = images only. */
    public static volatile boolean webEnabled;
    /** While on, changed places of the website areas are written right away, without the button. */
    public static volatile boolean webLive;
    /** Where the tiles for the website go; empty = {@code high-resolution-map-picture/web}. */
    public static volatile String webFolder = "";
    /** Address of your map website, only used to open it in the browser. */
    public static volatile String webUrl = "";
    /** Name of the Xaero map to import ("Main", …); empty = the one that fits best. Read by {@code XaeroImport}. */
    public static volatile String xaeroMap = "";
    /** Name of the area you want to uncover completely; empty = none. */
    public static volatile String target = "";
    /** The small status lines in the game. */
    public static volatile boolean hud = true;
    /** The map screen colours chunks by how long ago you saw them. */
    public static volatile boolean ageView;
    public static final List<Preset> presets = new ArrayList<>();

    private Settings() {}

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("high-resolution-map-picture.properties"); }

    public static synchronized void load() {
        read();
        takeImport();
    }

    private static void read() {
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
        webEnabled = Boolean.parseBoolean(p.getProperty("web.enabled"));
        webLive = Boolean.parseBoolean(p.getProperty("web.live"));
        webFolder = p.getProperty("web.folder", "");
        webUrl = p.getProperty("web.url", "");
        xaeroMap = p.getProperty(XaeroImport.MAP_SETTING, "");
        target = p.getProperty("target", "");
        hud = Boolean.parseBoolean(p.getProperty("hud", "true"));
        ageView = Boolean.parseBoolean(p.getProperty("ageView"));
        presets.clear();
        presets.addAll(presetsOf(p));
    }

    /**
     * Areas handed over from outside, for example by a setup script of your website: preset lines like in the settings file
     * in {@code high-resolution-map-picture.import.properties}. They are added (same name replaces), then the file is gone.
     * Writing the settings file itself would be lost while the game runs.
     */
    private static void takeImport() {
        Path file = file().resolveSibling("high-resolution-map-picture.import.properties");
        if (!Files.isRegularFile(file)) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
            Files.delete(file);
        } catch (IOException | IllegalArgumentException e) {
            HighResMapClient.LOG.warn("Could not import areas", e);
            return;
        }
        if (Boolean.parseBoolean(p.getProperty("web.enabled"))) webEnabled = true;
        for (Preset preset : presetsOf(p)) putPreset(preset);
        save();
    }

    private static List<Preset> presetsOf(Properties p) {
        List<Preset> result = new ArrayList<>();
        for (int i = 0; i < MAX_PRESETS; i++) {
            String key = "preset." + i + ".";
            int[] a = area(p.getProperty(key + "area"));
            if (a == null) continue;
            result.add(new Preset(p.getProperty(key + "name", ""), a[0], a[1], a[2], a[3],
                    nearestResolution(number(p, key + "px", DEFAULT_PIXELS_PER_BLOCK)), p.getProperty(key + "layer", "minecraft_overworld"),
                    Boolean.parseBoolean(p.getProperty(key + "web")), p.getProperty(key + "world", "")));
        }
        return result;
    }

    public static synchronized void save() {
        Properties p = new Properties();
        p.setProperty("version", Integer.toString(VERSION));
        p.setProperty(XaeroImport.MAP_SETTING, xaeroMap);
        p.setProperty("pixelsPerBlock", Integer.toString(pixelsPerBlock));
        p.setProperty("shadowStrength", Integer.toString(shadowStrength));
        p.setProperty("shadowLength", Integer.toString(shadowLength));
        p.setProperty("netherY", Integer.toString(netherY));
        p.setProperty("netherRoof", Boolean.toString(netherRoof));
        p.setProperty("name", name);
        p.setProperty("web.enabled", Boolean.toString(webEnabled));
        p.setProperty("web.live", Boolean.toString(webLive));
        p.setProperty("web.folder", webFolder);
        p.setProperty("web.url", webUrl);
        p.setProperty("target", target);
        p.setProperty("hud", Boolean.toString(hud));
        p.setProperty("ageView", Boolean.toString(ageView));
        int[] s = selection;
        if (s != null) p.setProperty("selection", s[0] + "," + s[1] + "," + s[2] + "," + s[3]);
        for (int i = 0; i < presets.size(); i++) {
            Preset preset = presets.get(i);
            String key = "preset." + i + ".";
            p.setProperty(key + "name", preset.name());
            p.setProperty(key + "area", preset.x1() + "," + preset.z1() + "," + preset.x2() + "," + preset.z2());
            p.setProperty(key + "px", Integer.toString(preset.px()));
            p.setProperty(key + "layer", preset.layer());
            p.setProperty(key + "web", Boolean.toString(preset.web()));
            p.setProperty(key + "world", preset.world());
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

    /** Adds the preset, or replaces the one with the same name in the same world. */
    public static synchronized void putPreset(Preset preset) {
        for (int i = 0; i < presets.size(); i++) {
            Preset old = presets.get(i);
            if (old.name().equalsIgnoreCase(preset.name()) && (old.in(preset.world()) || (preset.world().isEmpty() && !old.world().startsWith(Worlds.OTHER)))) {
                // Saving an area again keeps its website switch.
                presets.set(i, preset.withWeb(preset.web() || presets.get(i).web()));
                save();
                return;
            }
        }
        if (presets.size() < MAX_PRESETS) presets.add(preset);
        save();
    }

    public static synchronized void setPresetWeb(int index, boolean on) {
        if (index >= 0 && index < presets.size()) presets.set(index, presets.get(index).withWeb(on));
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
