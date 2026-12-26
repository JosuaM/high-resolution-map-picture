package io.github.josuam.milosmap.core;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    private static final Pattern CAVE = Pattern.compile("_hoehle(-?\\d{1,3})$");

    /** A level of the shared cave map. */
    public static String caveLayer(int height) { return "minecraft_overworld_hoehle" + height; }

    /** The height of a level of the shared cave map, {@code null} for every other layer. */
    public static Integer caveHeight(String layer) {
        Matcher m = CAVE.matcher(plain(layer));
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    /** A layer that only looks between two heights; {@code from == null}: everything below {@code to}. */
    public static String rangeLayer(String dimension, Integer from, int to) {
        return from == null ? belowLayer(dimension, to) : MapStore.folderName(dimension) + "_y" + from + "to" + to;
    }

    private static final Pattern HEIGHTS = Pattern.compile("_y(?:(-?\\d{1,5})to)?(-?\\d{1,5})$");

    /** The upper height of a layer with a height limit, or {@code null} for every other layer. */
    public static Integer belowY(String withMark) {
        Matcher m = HEIGHTS.matcher(plain(withMark));
        return m.find() ? Integer.valueOf(m.group(2)) : null;
    }

    /** The lower height of such a layer, or {@code null} if it goes down to the bottom. */
    public static Integer fromY(String withMark) {
        Matcher m = HEIGHTS.matcher(plain(withMark));
        return m.find() && m.group(1) != null ? Integer.valueOf(m.group(1)) : null;
    }

    /** The folder name of the dimension of a layer, without roof or height. */
    public static String dimensionOf(String layer) {
        String id = MapStore.folderName(plain(layer));
        if (isRoof(id)) return id.substring(0, id.length() - ROOF.length());
        if (caveHeight(id) != null) return id.substring(0, id.lastIndexOf("_hoehle"));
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
        if (caveHeight(layer) != null) return dimensionLabel(id) + "-cave" + caveHeight(layer);
        Integer y = belowY(id);
        if (y == null) return dimensionLabel(id);
        Integer from = fromY(id);
        return dimensionLabel(id) + "-y" + (from == null ? "" : from + "to") + y;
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
