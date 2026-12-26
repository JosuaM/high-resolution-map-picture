package io.github.josuam.milosmap.share.core;

/**
 * The height levels of the shared cave map. Each level is a "dimension" of its own on the map server ({@code overworld_ha}, …),
 * which keeps it for members only. The same values as the map server ({@code hoehlen.js}) and the website.
 */
public final class Caves {
    public static final int[] LEVELS = {40, 0, -40};
    /** A level covers this many blocks below its height and one less above it. */
    public static final int HALF = 20;
    private static final String[] NAMES = {"overworld_ha", "overworld_hb", "overworld_hc"};

    private Caves() {}

    /** The level a player at height {@code y} is in, {@code -1} above the highest one. Below the lowest one it is the lowest. */
    public static int level(int y) {
        for (int i = 0; i < LEVELS.length; i++) if (y >= LEVELS[i] - HALF && y < LEVELS[i] + HALF) return i;
        return y < LEVELS[LEVELS.length - 1] ? LEVELS.length - 1 : -1;
    }

    public static int low(int level) { return LEVELS[level] - HALF; }

    public static int high(int level) { return LEVELS[level] + HALF - 1; }

    public static String dimension(int level) { return NAMES[level]; }

    /** The level that shows this height, {@code -1} if it is none. */
    public static int ofHeight(int height) {
        for (int i = 0; i < LEVELS.length; i++) if (LEVELS[i] == height) return i;
        return -1;
    }

    public static boolean isCave(String dimension) {
        for (String name : NAMES) if (name.equals(dimension)) return true;
        return false;
    }

    /** The dimension whose areas and lock zones count for this one. */
    public static String surface(String dimension) {
        return isCave(dimension) ? "overworld" : dimension;
    }
}
