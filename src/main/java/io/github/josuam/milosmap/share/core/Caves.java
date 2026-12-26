package io.github.josuam.milosmap.share.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * The shared cave map. Every 40 blocks of height are a "dimension" of their own on the map server ({@code overworld_ha}, …),
 * which keeps them for members only. A column in it holds up to three cave floors with their real height, the highest first;
 * from them any height is put together. The same values as the map server ({@code hoehlen.js}) and the website.
 */
public final class Caves {
    /** The bands, the topmost first: name, lowest and highest block of a floor in it. */
    private static final String[] NAMES = {"overworld_hd", "overworld_ha", "overworld_hb", "overworld_hc"};
    private static final int[] LOW = {60, 20, -20, -64}, HIGH = {99, 59, 19, -21};
    public static final int BANDS = NAMES.length;
    /** The heights the slider offers. */
    public static final int LOWEST = -60, HIGHEST = 99;
    /** A player this close to another band records that one too: the floors around are seen from both sides of the border. */
    private static final int BORDER = 6;

    private Caves() {}

    /** The band of a floor at height {@code y}, {@code -1} above the highest one. */
    public static int band(int y) {
        for (int i = 0; i < BANDS; i++) if (y >= LOW[i]) return y <= HIGH[i] ? i : -1;
        return BANDS - 1;
    }

    /** The bands a player records whose feet are at this height: the one of the floor, next to a border both. */
    public static List<Integer> around(int feet) {
        List<Integer> bands = new ArrayList<>(2);
        for (int y : new int[] {feet - 1 - BORDER, feet - 1 + BORDER}) {
            int band = band(y);
            if (band >= 0 && !bands.contains(band)) bands.add(band);
        }
        return bands;
    }

    public static int low(int band) { return LOW[band]; }

    public static int high(int band) { return HIGH[band]; }

    public static String dimension(int band) { return NAMES[band]; }

    public static boolean isCave(String dimension) {
        for (String name : NAMES) if (name.equals(dimension)) return true;
        return false;
    }

    /** The dimension whose areas and lock zones count for this one. */
    public static String surface(String dimension) {
        return isCave(dimension) ? "overworld" : dimension;
    }

    /**
     * One column seen from height {@code y}: of the bands (topmost first; three layers of {@code cells} columns each, {@code null}
     * where there is nothing) the highest floor at or below {@code y}, with what is see-through above it. The result has the three
     * layers of a surface column (2 = ground).
     */
    public static void compose(char[][] ids, short[][] heights, int[][] colours, int cells, int at, int y, IntPredicate opaque,
                               char[] id, short[] height, int[] colour) {
        for (int l = 0; l < 3; l++) { id[l] = 0; height[l] = 0; colour[l] = 0; }
        int through = 0;
        for (int b = 0; b < ids.length; b++) {
            if (ids[b] == null) continue;
            for (int l = 0; l < 3; l++) {
                int q = l * cells + at;
                char number = ids[b][q];
                if (number == 0 || heights[b][q] > y) continue;
                boolean ground = opaque.test(number);
                if (!ground && through == 2) continue;
                int to = ground ? 2 : through++;
                id[to] = number;
                height[to] = heights[b][q];
                colour[to] = colours[b][q];
                if (ground) return;
            }
        }
    }
}
