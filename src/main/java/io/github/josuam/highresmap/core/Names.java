package io.github.josuam.highresmap.core;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Layers of a world and the file names of exported images.
 *
 * <p>A layer is one recorded surface: a dimension, or in a dimension with a ceiling (Nether) either the roof or the ground
 * below a height you choose. Its id is also the folder of its map tiles.
 *
 * <p>File name: {@code name__layer__x1_z1_x2_z2__px__time.png}, for example
 * {@code Spawn__nether-y70__x-40_z12_x90_z140__128px__2026-12-12_18.44.05.png}. The parts are separated by two underscores,
 * and a name can never contain two in a row, so {@code Spawn_Overworld} stays a name and is not read as a dimension.
 */
public final class Names {
    public static final String ROOF = "_roof";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss");

    private Names() {}

    public static String roofLayer(String dimension) { return MapStore.folderName(dimension) + ROOF; }

    public static String belowLayer(String dimension, int y) { return MapStore.folderName(dimension) + "_y" + y; }

    /** The layer without the mark "with the shared map on top": names and labels are the same either way. */
    private static String plain(String layer) {
        return layer.endsWith(MapStore.SHARED) ? layer.substring(0, layer.length() - MapStore.SHARED.length()) : layer;
    }

    public static boolean isRoof(String layer) { return plain(layer).endsWith(ROOF); }

    /** The height of a layer below a ceiling, or {@code null} for every other layer. */
    public static Integer belowY(String withMark) {
        String layer = plain(withMark);
        int at = layer.lastIndexOf("_y");
        if (at < 0 || !layer.substring(at + 2).matches("-?\\d{1,5}")) return null;
        return Integer.parseInt(layer.substring(at + 2));
    }

    /** The folder name of the dimension of a layer, without roof or height. */
    public static String dimensionOf(String layer) {
        String id = MapStore.folderName(plain(layer));
        if (isRoof(id)) return id.substring(0, id.length() - ROOF.length());
        return belowY(id) == null ? id : id.substring(0, id.lastIndexOf("_y"));
    }

    /** Short dimension name: {@code overworld}, {@code nether}, {@code end}, or the name of a modded dimension. */
    public static String dimensionLabel(String layer) {
        String d = dimensionOf(layer);
        return switch (d) {
            case "minecraft_overworld" -> "overworld";
            case "minecraft_the_nether" -> "nether";
            case "minecraft_the_end" -> "end";
            default -> (d.startsWith("minecraft_") ? d.substring("minecraft_".length()) : d).replace('_', '-');
        };
    }

    /** Label of a layer as used in file names and on buttons: {@code nether-roof}, {@code nether-y70}, {@code overworld}. */
    public static String label(String layer) {
        String id = MapStore.folderName(plain(layer));
        if (isRoof(id)) return dimensionLabel(id) + "-roof";
        Integer y = belowY(id);
        return dimensionLabel(id) + (y == null ? "" : "-y" + y);
    }

    /** A name as typed by the player, made safe for a file name. May be empty. */
    public static String sanitize(String name) {
        String s = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").replaceAll("_{2,}", "_");
        s = s.replaceAll("^[ ._]+|[ ._]+$", "");
        if (s.length() > 60) s = s.substring(0, 60).replaceAll("[ ._]+$", "");
        return s;
    }

    /** {@code name} may be empty; then the world (or server) stands in front. */
    public static String fileName(String name, String world, String layer, ImageRenderer.Request r, LocalDateTime time) {
        String first = sanitize(name);
        if (first.isEmpty()) first = sanitize(world);
        return first + "__" + label(layer) + "__x" + r.x1() + "_z" + r.z1() + "_x" + r.x2() + "_z" + r.z2() + "__" + r.px() + "px__"
                + TIME.format(time) + ".png";
    }

    /** A text as a JSON string including the quotes. */
    public static String json(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        return out.append('"').toString();
    }
}
