package io.github.josuam.highresmap.share.core;

/**
 * A block as the map knows it: the name of the block ({@code minecraft:stone}) and how it is treated from above (1 = opaque,
 * 2 = water, 4 = leaves). {@code color} (RGB) is the colour of the block on a map; the map shows it as a flat area until it has a
 * picture of the block. The mod never sends pictures: what a block looks like is decided by the map, so a resource pack
 * of one player cannot change the map for everybody.
 */
public record Tex(String name, int flags, int color) {
    public static final int OPAQUE = 1, WATER = 2, LEAVES = 4;

    /**
     * The name of a block in a state that looks different from above than the block usually does (a ripe crop, a turned stair):
     * {@code minecraft:wheat/v-1a2b3c4d}, the number made from the picture, so that every player gives the same look the same name.
     */
    public static String variant(String block, int picture) {
        return block + "/v-" + String.format("%08x", picture);
    }

    /** The name of the block itself, without the look: what is sent when the map has no picture of this look. */
    public static String plain(String name) {
        int at = name.length() - 11;
        return at > 0 && name.startsWith("/v-", at) && name.substring(at + 3).matches("[0-9a-f]{8}") ? name.substring(0, at) : name;
    }

    public String key() {
        return flags + ":" + name;
    }
}
