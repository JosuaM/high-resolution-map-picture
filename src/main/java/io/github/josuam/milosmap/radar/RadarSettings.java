package io.github.josuam.milosmap.radar;

import io.github.josuam.milosmap.ServerRules;
import io.github.josuam.milosmap.Settings;

/** Was man an den Kreaturen auf Karte und Minimap einstellt, je Wert einzeln gespeichert. */
public final class RadarSettings {
    public enum Kind {
        MONSTERS(true, 0xFFE05050, ServerRules.Block.MONSTERS),
        ANIMALS(true, 0xFFE8E8E8, ServerRules.Block.ANIMALS),
        VILLAGERS(true, 0xFF50C8E0, ServerRules.Block.VILLAGERS),
        ITEMS(false, 0xFFFFD040, ServerRules.Block.ITEMS);

        private final boolean standard;
        public final int color;
        private final ServerRules.Block block;

        Kind(boolean standard, int color, ServerRules.Block block) {
            this.standard = standard;
            this.color = color;
            this.block = block;
        }

        public String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** Kopfgröße in Oberflächen-Punkten; ein Spielerkopf hat 6, Kreaturen sind immer kleiner. */
    public static final int SIZE_LEAST = 3, SIZE_MOST = 5;
    /** Höchster Höhenunterschied in Blöcken; 0: jeder. */
    public static final int[] HEIGHTS = {10, 20, 40, 0};

    private RadarSettings() {}

    private static boolean flag(String key, boolean fallback) {
        return !"off".equals(Settings.option("radar." + key, fallback ? "on" : "off"));
    }

    private static void set(String key, boolean value) {
        Settings.setOption("radar." + key, value ? "on" : "off");
    }

    private static int number(String key, int fallback) {
        try {
            return Integer.parseInt(Settings.option("radar." + key, Integer.toString(fallback)));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static boolean on() { return flag("on", true); }
    public static void on(boolean value) { set("on", value); }
    public static boolean onMap() { return flag("map", true); }
    public static void onMap(boolean value) { set("map", value); }
    public static boolean onMinimap() { return flag("minimap", true); }
    public static void onMinimap(boolean value) { set("minimap", value); }
    public static boolean heads() { return flag("heads", true); }
    public static void heads(boolean value) { set("heads", value); }
    public static boolean shows(Kind kind) { return flag(kind.key(), kind.standard); }
    public static void shows(Kind kind, boolean value) { set(kind.key(), value); }
    public static int size() { return Math.max(SIZE_LEAST, Math.min(SIZE_MOST, number("size", SIZE_MOST))); }
    public static void size(int value) { Settings.setOption("radar.size", Integer.toString(value)); }
    public static int height() { return Math.max(0, number("height", 20)); }
    public static void height(int value) { Settings.setOption("radar.height", Integer.toString(value)); }

    /** Ob der Server diese Art verbietet. */
    public static boolean forbidden(Kind kind) {
        return ServerRules.blocked(ServerRules.Block.RADAR) || ServerRules.blocked(kind.block);
    }
}
