package io.github.josuam.highresmap.waypoints;

/** Die 16 Farben, die Xaero und der Chat gemeinsam haben, in Xaeros Reihenfolge. */
public final class Colors {
    private static final int[] RGB = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
    private static final int YELLOW = 14;

    private Colors() {}

    /** Die nächste Farbnummer zu "#rrggbb"; ohne oder mit unbekannter Angabe Gelb. */
    public static int of(String color) {
        if (color == null || !color.matches("#[0-9a-fA-F]{6}")) return YELLOW;
        int wanted = Integer.parseInt(color.substring(1), 16), best = YELLOW;
        long nearest = Long.MAX_VALUE;
        for (int i = 0; i < RGB.length; i++) {
            long r = (wanted >> 16) - (RGB[i] >> 16), g = (wanted >> 8 & 255) - (RGB[i] >> 8 & 255), b = (wanted & 255) - (RGB[i] & 255);
            long away = r * r + g * g + b * b;
            if (away < nearest) {
                nearest = away;
                best = i;
            }
        }
        return best;
    }

    public static int rgb(int color) {
        return RGB[color >= 0 && color < RGB.length ? color : YELLOW];
    }
}
