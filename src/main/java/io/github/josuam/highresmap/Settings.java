package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.MapStore;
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
import java.util.Map;
import java.util.TreeMap;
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
     * One of your areas: name, rectangle, resolution and layer of the map. {@code world}:
     * the server or single-player world it belongs to; empty for all.
     */
    public record Preset(String name, int x1, int z1, int x2, int z2, int px, String layer, String world, Integer yMin, Integer yMax) {
        public Preset(String name, int x1, int z1, int x2, int z2, int px, String layer, String world) {
            this(name, x1, z1, x2, z2, px, layer, world, null, null);
        }
        public Preset(String name, int x1, int z1, int x2, int z2, int px, String layer) { this(name, x1, z1, x2, z2, px, layer, ""); }
        /** A cross-section: only the blocks from {@code yMin} to {@code yMax} count in this area (both {@code null}: the surface). */
        Preset withRange(Integer low, Integer high) { return new Preset(name, x1, z1, x2, z2, px, layer, world, low, high); }
        /** Whether this area shows a cross-section instead of the surface. */
        public boolean sliced() { return yMin != null && yMax != null; }
        /** An area without a world is for all of them, except the lobbies and side worlds of a server. */
        public boolean in(String current) { return world.isEmpty() ? !current.startsWith(Worlds.OTHER) : world.equals(current); }
    }

    public static volatile int pixelsPerBlock = DEFAULT_PIXELS_PER_BLOCK;
    /** Strength of the shadows in percent (0 = none). */
    public static volatile int shadowStrength = DEFAULT_SHADOW_STRENGTH;
    /** Length of the shadows in percent (100 = 45 degrees). */
    public static volatile int shadowLength = DEFAULT_SHADOW_LENGTH;
    /** Beleuchtung der Karte ({@code core/Light}); von Haus aus an. */
    public static volatile boolean lighting = true;

    /** Ob gerade beleuchtet gezeichnet wird: im Mini-Modus nie. */
    public static boolean lightingOn() { return lighting && !mini; }

    /** Kennzeichen für alles, was das Aussehen eines Kartenbilds bestimmt: ändert es sich, wird neu gezeichnet. */
    static int look() { return (lightingOn() ? 1_000_000 : 0) + shadowStrength * 1000 + shadowLength; }
    /** Below a ceiling (Nether): the ground is recorded from this height downwards. */
    public static volatile int netherY = DEFAULT_NETHER_Y;
    /** Lower height of the layer below a ceiling; 0 = down to the bottom. */
    public static volatile int netherFrom;
    /**
     * Height view where there is no ceiling: only the blocks from {@code sliceFrom} to {@code sliceTo}. Only for your own map in the
     * game; what is shared with the website does not change.
     */
    public static volatile boolean slice;
    public static volatile int sliceFrom = -64, sliceTo = 62;
    /** Name put in front of the image file name; may be empty. */
    public static volatile String name = "";
    /** The selected rectangle {x1, z1, x2, z2}, or {@code null}. */
    public static volatile int[] selection;
    /** Name of the Xaero map to import ("Main", …); empty = the one that fits best. Read by {@code XaeroImport}. */
    public static volatile String xaeroMap = "";
    /** Name of the area you want to uncover completely; empty = none. */
    public static volatile String target = "";
    /** The whole mod: off records nothing, shows nothing and sends nothing ({@code /map off}). */
    public static volatile boolean enabled = true;
    /** For weak computers ({@code /map mini}): no own recording, no shared map, no lighting. */
    public static volatile boolean mini;
    /** The server to join once right after the game has started; empty = none (the default). */
    public static volatile String autojoin = "";
    /** Choices of single parts of the mod, so that a new one needs no field here ({@link #setOption}). */
    private static final Map<String, String> options = new TreeMap<>();
    /** The small status lines in the game. */
    public static volatile boolean hud = true;
    /** The map in the game: records what you see and shows it. Off until you say yes; sharing works without it. */
    public static volatile boolean view;
    /** The network display of the settings panel. */
    public static volatile boolean network;
    /** The diagnostics display of the measuring values (scanning, textures, sharing) at the top left. */
    public static volatile boolean messung;
    /** The map screen colours chunks by how long ago you saw them. */
    public static volatile boolean ageView;
    /** Todespunkte auch im Spiel selbst markieren (an Ort und Stelle). */
    public static volatile boolean deathsInWorld = true;
    public static final List<Preset> presets = new ArrayList<>();

    private Settings() {}

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("high-resolution-map-picture.properties"); }

    public static synchronized void load() {
        // Whoever already has a map from an earlier version keeps it on.
        view = hasMaps();
        read();
        takeImport();
    }

    private static boolean hasMaps() {
        Path data = HighResMapClient.dataRoot();
        if (!Files.isDirectory(data)) return false;
        try (var folders = Files.list(data)) {
            return folders.map(p -> p.getFileName().toString()).anyMatch(n -> n.startsWith("server_") || n.startsWith("world_") || n.startsWith("other_"));
        } catch (IOException e) {
            return false;
        }
    }

    private static void read() {
        Path file = file();
        if (!Files.isRegularFile(file)) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            // IllegalArgumentException: eine kaputte Datei ließe sonst das Spiel beim Start abstürzen. Die nächste Änderung
            // überschreibt sie mit den Vorgaben, darum bleibt eine Kopie mit den eigenen Gebieten liegen.
            HighResMapClient.LOG.warn("Could not read settings", e);
            try {
                Files.copy(file, file.resolveSibling(file.getFileName() + ".unreadable"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException copy) {
                HighResMapClient.LOG.warn("Could not keep a copy of the settings", copy);
            }
            return;
        }
        pixelsPerBlock = number(p, "version", 1) < VERSION ? DEFAULT_PIXELS_PER_BLOCK : nearestResolution(number(p, "pixelsPerBlock", DEFAULT_PIXELS_PER_BLOCK));
        shadowStrength = Math.max(0, Math.min(100, number(p, "shadowStrength", DEFAULT_SHADOW_STRENGTH)));
        shadowLength = Math.max(10, Math.min(400, number(p, "shadowLength", DEFAULT_SHADOW_LENGTH)));
        netherY = Math.max(5, Math.min(127, number(p, "netherY", DEFAULT_NETHER_Y)));
        netherFrom = Math.max(0, Math.min(126, number(p, "netherFrom", 0)));
        slice = Boolean.parseBoolean(p.getProperty("slice"));
        sliceFrom = Math.max(-2048, Math.min(2047, number(p, "sliceFrom", -64)));
        sliceTo = Math.max(sliceFrom + 1, Math.min(2048, number(p, "sliceTo", 62)));
        name = p.getProperty("name", "");
        selection = area(p.getProperty("selection"));
        xaeroMap = p.getProperty(XaeroImport.MAP_SETTING, "");
        target = p.getProperty("target", "");
        enabled = Boolean.parseBoolean(p.getProperty("enabled", "true"));
        hud = Boolean.parseBoolean(p.getProperty("hud", "true"));
        view = Boolean.parseBoolean(p.getProperty("view", Boolean.toString(view)));
        network = Boolean.parseBoolean(p.getProperty("network"));
        messung = Boolean.parseBoolean(p.getProperty("messung"));
        ageView = Boolean.parseBoolean(p.getProperty("ageView"));
        deathsInWorld = Boolean.parseBoolean(p.getProperty("deathsInWorld", "true"));
        lighting = Boolean.parseBoolean(p.getProperty("lighting", "true"));
        mini = Boolean.parseBoolean(p.getProperty("mini"));
        autojoin = p.getProperty("autojoin", "").trim();
        options.clear();
        for (String key : p.stringPropertyNames()) if (key.startsWith("opt.")) options.put(key.substring(4), p.getProperty(key));
        presets.clear();
        presets.addAll(presetsOf(p));
    }

    /**
     * Areas handed over from outside, for example by a setup script: preset lines like in the settings file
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
        for (Preset preset : presetsOf(p)) putPreset(preset);
        save();
    }

    private static List<Preset> presetsOf(Properties p) {
        List<Preset> result = new ArrayList<>();
        for (int i = 0; i < MAX_PRESETS; i++) {
            String key = "preset." + i + ".";
            int[] a = area(p.getProperty(key + "area"));
            if (a == null) continue;
            int[] y = range(p.getProperty(key + "y"));
            result.add(new Preset(p.getProperty(key + "name", ""), a[0], a[1], a[2], a[3],
                    nearestResolution(number(p, key + "px", DEFAULT_PIXELS_PER_BLOCK)), p.getProperty(key + "layer", "minecraft_overworld"),
                    p.getProperty(key + "world", ""),
                    y == null ? null : y[0], y == null ? null : y[1]));
        }
        return result;
    }

    public static synchronized void save() {
        Properties p = new Properties();
        p.setProperty("version", Integer.toString(VERSION));
        p.setProperty("enabled", Boolean.toString(enabled));
        p.setProperty("view", Boolean.toString(view));
        p.setProperty("network", Boolean.toString(network));
        p.setProperty("messung", Boolean.toString(messung));
        p.setProperty(XaeroImport.MAP_SETTING, xaeroMap);
        p.setProperty("pixelsPerBlock", Integer.toString(pixelsPerBlock));
        p.setProperty("shadowStrength", Integer.toString(shadowStrength));
        p.setProperty("shadowLength", Integer.toString(shadowLength));
        p.setProperty("netherY", Integer.toString(netherY));
        p.setProperty("netherFrom", Integer.toString(netherFrom));
        p.setProperty("slice", Boolean.toString(slice));
        p.setProperty("sliceFrom", Integer.toString(sliceFrom));
        p.setProperty("sliceTo", Integer.toString(sliceTo));
        p.setProperty("name", name);
        p.setProperty("target", target);
        p.setProperty("hud", Boolean.toString(hud));
        p.setProperty("ageView", Boolean.toString(ageView));
        p.setProperty("deathsInWorld", Boolean.toString(deathsInWorld));
        p.setProperty("lighting", Boolean.toString(lighting));
        p.setProperty("mini", Boolean.toString(mini));
        p.setProperty("autojoin", autojoin);
        options.forEach((key, value) -> p.setProperty("opt." + key, value));
        int[] s = selection;
        if (s != null) p.setProperty("selection", s[0] + "," + s[1] + "," + s[2] + "," + s[3]);
        for (int i = 0; i < presets.size(); i++) {
            Preset preset = presets.get(i);
            String key = "preset." + i + ".";
            p.setProperty(key + "name", preset.name());
            p.setProperty(key + "area", preset.x1() + "," + preset.z1() + "," + preset.x2() + "," + preset.z2());
            p.setProperty(key + "px", Integer.toString(preset.px()));
            p.setProperty(key + "layer", preset.layer());
            p.setProperty(key + "world", preset.world());
            if (preset.sliced()) p.setProperty(key + "y", preset.yMin() + "," + preset.yMax());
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

    /** „Zuletzt gesehen“ unten auf der Karte: von Haus aus aus. */
    public static boolean seenShown() { return "on".equals(option("seen", "off")); }

    /** A choice of a part of the mod, saved with the rest; {@code fallback} while none was made. Use a key like {@code "tasks.pinned"}. */
    public static synchronized String option(String key, String fallback) {
        return options.getOrDefault(key, fallback);
    }

    /** {@code null} forgets the choice. */
    public static synchronized void setOption(String key, String value) {
        if (value == null) options.remove(key);
        else options.put(key, value);
        save();
    }

    /** Adds the preset, or replaces the one with the same name in the same world. {@code false}: no room for another one. */
    public static synchronized boolean putPreset(Preset preset) {
        for (int i = 0; i < presets.size(); i++) {
            Preset old = presets.get(i);
            if (old.name().equalsIgnoreCase(preset.name()) && (old.in(preset.world()) || (preset.world().isEmpty() && !old.world().startsWith(Worlds.OTHER)))) {
                // Saving an area again keeps its height range.
                Preset merged = preset;
                presets.set(i, merged.sliced() ? merged : merged.withRange(old.yMin(), old.yMax()));
                save();
                return true;
            }
        }
        if (presets.size() >= MAX_PRESETS) return false;
        presets.add(preset);
        save();
        return true;
    }

    /**
     * Gives the area a height range (a cross-section instead of the surface), or takes it away with {@code null}. Only the owner of
     * the map should do this, and only where the server's rules allow it. Returns whether the area exists.
     */
    public static synchronized boolean setPresetRange(String name, String world, Integer low, Integer high) {
        for (int i = 0; i < presets.size(); i++) {
            Preset p = presets.get(i);
            if (!p.name().equalsIgnoreCase(name) || !p.in(world)) continue;
            presets.set(i, p.withRange(low, high));
            save();
            return true;
        }
        return false;
    }

    /** The heights {low, high} of the cross-section that applies to this chunk in this layer, or {@code null}: the surface counts. */
    public static synchronized int[] slice(String world, String layer, int cx, int cz) {
        for (Preset p : presets) {
            if (!p.sliced() || layer.contains("nether") || !p.in(world) || !MapStore.folderName(p.layer()).equals(layer)) continue;
            if (cx >= Math.floorDiv(Math.min(p.x1(), p.x2()), 16) && cx <= Math.floorDiv(Math.max(p.x1(), p.x2()), 16)
                    && cz >= Math.floorDiv(Math.min(p.z1(), p.z2()), 16) && cz <= Math.floorDiv(Math.max(p.z1(), p.z2()), 16)) {
                return new int[] {p.yMin(), p.yMax()};
            }
        }
        return null;
    }

    public static synchronized void removePreset(int index) {
        if (index >= 0 && index < presets.size()) presets.remove(index);
        save();
    }

    /** Resolution, shadows and height; your name, selection and presets stay. */
    public static void resetToDefaults() {
        pixelsPerBlock = DEFAULT_PIXELS_PER_BLOCK;
        lighting = true;
        shadowStrength = DEFAULT_SHADOW_STRENGTH;
        shadowLength = DEFAULT_SHADOW_LENGTH;
        netherY = DEFAULT_NETHER_Y;
        netherFrom = 0;
        slice = false;
        save();
    }

    /** "62,176": the two heights of a cross-section, lower first; {@code null} if it is not that. */
    private static int[] range(String value) {
        if (value == null) return null;
        String[] parts = value.split(",");
        if (parts.length != 2) return null;
        try {
            int low = Integer.parseInt(parts[0].trim()), high = Integer.parseInt(parts[1].trim());
            return low <= high ? new int[] {low, high} : null;
        } catch (NumberFormatException e) {
            return null;
        }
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
