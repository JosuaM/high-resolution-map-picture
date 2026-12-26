package io.github.josuam.milosmap.minimap;

import java.util.Locale;
import io.github.josuam.milosmap.Settings;

/** Alles, was man an der Minimap einstellt. Gespeichert wie die übrigen Wahlen der Mod, je Wert einzeln. */
public final class MinimapSettings {
    /** Wer außerhalb des Ausschnitts liegt: gar nicht, nur wenn sichtbar, oder auch als Randmarke. */
    public enum Marks { OFF, INSIDE, EDGE }

    /** Bildpunkte der Oberfläche je Block. */
    public static final double[] ZOOMS = {0.25, 0.375, 0.5, 0.75, 1, 1.5, 2, 3, 4, 6, 8};
    public static final int SIZE_LEAST = 48, SIZE_MOST = 256, THICK_MOST = 10;

    private static boolean loaded;
    private static boolean on = true, border = true, coords = true, rotate, grid, slime, biome, light, clock;
    private static boolean caves = true;
    private static int size = 100, roundness = 20, thickness = 3, zoom = 4;
    private static double x = 1, y = 0;
    private static Marks players = Marks.EDGE, points = Marks.EDGE;

    private MinimapSettings() {}

    private static void load() {
        if (loaded) return;
        loaded = true;
        on = !"off".equals(Settings.option("minimap.on", "on"));
        border = !"off".equals(Settings.option("minimap.border", "on"));
        coords = !"off".equals(Settings.option("minimap.coords", "on"));
        rotate = "on".equals(Settings.option("minimap.rotate", "off"));
        grid = "on".equals(Settings.option("minimap.grid", "off"));
        slime = "on".equals(Settings.option("minimap.slime", "off"));
        biome = "on".equals(Settings.option("minimap.biome", "off"));
        light = "on".equals(Settings.option("minimap.light", "off"));
        clock = "on".equals(Settings.option("minimap.clock", "off"));
        caves = !"off".equals(Settings.option("minimap.caves", "on"));
        size = number("minimap.size", size, SIZE_LEAST, SIZE_MOST);
        roundness = number("minimap.round", roundness, 0, 100);
        thickness = number("minimap.thickness", thickness, 1, THICK_MOST);
        zoom = number("minimap.zoom", zoom, 0, ZOOMS.length - 1);
        x = share("minimap.x", x);
        y = share("minimap.y", y);
        players = marks("minimap.players", players);
        points = marks("minimap.points", points);
    }

    private static int number(String key, int fallback, int least, int most) {
        try {
            return Math.max(least, Math.min(most, Integer.parseInt(Settings.option(key, Integer.toString(fallback)))));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double share(String key, double fallback) {
        try {
            double value = Double.parseDouble(Settings.option(key, Double.toString(fallback)));
            return Double.isFinite(value) ? Math.max(0, Math.min(1, value)) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Marks marks(String key, Marks fallback) {
        String value = Settings.option(key, "");
        for (Marks m : Marks.values()) if (m.name().equalsIgnoreCase(value)) return m;
        return fallback;
    }

    public static boolean on() { load(); return on; }
    public static boolean border() { load(); return border; }
    public static boolean coords() { load(); return coords; }
    public static int size() { load(); return size; }
    public static int roundness() { load(); return roundness; }
    public static int thickness() { load(); return thickness; }
    public static int zoomStep() { load(); return zoom; }
    public static double zoom() { load(); return ZOOMS[zoom]; }
    public static double x() { load(); return x; }
    public static double y() { load(); return y; }
    public static Marks players() { load(); return players; }
    public static Marks points() { load(); return points; }

    private static void keep(String key, String value) {
        if (!value.equals(Settings.option(key, null))) Settings.setOption(key, value);
    }

    public static boolean rotate() { load(); return rotate; }
    public static boolean grid() { load(); return grid; }
    public static boolean slime() { load(); return slime; }
    public static boolean biome() { load(); return biome; }
    public static boolean light() { load(); return light; }
    public static boolean clock() { load(); return clock; }
    /** Unter der Erde die Höhlenstufe der gemeinsamen Karte zeigen. */
    public static boolean caves() { load(); return caves; }
    public static void caves(boolean value) { load(); caves = value; keep("minimap.caves", value ? "on" : "off"); }
    public static void rotate(boolean value) { load(); rotate = value; keep("minimap.rotate", value ? "on" : "off"); }
    public static void grid(boolean value) { load(); grid = value; keep("minimap.grid", value ? "on" : "off"); }
    public static void slime(boolean value) { load(); slime = value; keep("minimap.slime", value ? "on" : "off"); }
    public static void biome(boolean value) { load(); biome = value; keep("minimap.biome", value ? "on" : "off"); }
    public static void light(boolean value) { load(); light = value; keep("minimap.light", value ? "on" : "off"); }
    public static void clock(boolean value) { load(); clock = value; keep("minimap.clock", value ? "on" : "off"); }

    public static void on(boolean value) { load(); on = value; keep("minimap.on", value ? "on" : "off"); }
    public static void border(boolean value) { load(); border = value; keep("minimap.border", value ? "on" : "off"); }
    public static void coords(boolean value) { load(); coords = value; keep("minimap.coords", value ? "on" : "off"); }
    public static void size(int value) { load(); size = Math.max(SIZE_LEAST, Math.min(SIZE_MOST, value)); keep("minimap.size", Integer.toString(size)); }
    public static void roundness(int value) { load(); roundness = Math.max(0, Math.min(100, value)); keep("minimap.round", Integer.toString(roundness)); }
    public static void thickness(int value) { load(); thickness = Math.max(1, Math.min(THICK_MOST, value)); keep("minimap.thickness", Integer.toString(thickness)); }
    public static void zoomStep(int value) { load(); zoom = Math.max(0, Math.min(ZOOMS.length - 1, value)); keep("minimap.zoom", Integer.toString(zoom)); }
    public static void players(Marks value) { load(); players = value; keep("minimap.players", value.name().toLowerCase(Locale.ROOT)); }
    public static void points(Marks value) { load(); points = value; keep("minimap.points", value.name().toLowerCase(Locale.ROOT)); }

    /** Die Lage, als Anteil des freien Platzes; beim Ziehen nur gemerkt, {@link #savePlace} schreibt sie. */
    public static void place(double newX, double newY) {
        load();
        x = Math.max(0, Math.min(1, newX));
        y = Math.max(0, Math.min(1, newY));
    }

    public static void savePlace() {
        load();
        keep("minimap.x", Double.toString(x));
        keep("minimap.y", Double.toString(y));
    }

    public static void reset() {
        load();
        on(true);
        border(true);
        coords(true);
        rotate(false);
        grid(false);
        slime(false);
        biome(false);
        light(false);
        clock(false);
        size(100);
        roundness(20);
        thickness(3);
        zoomStep(4);
        players(Marks.EDGE);
        points(Marks.EDGE);
        place(1, 0);
        savePlace();
    }
}
