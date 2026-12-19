package io.github.josuam.highresmap.share.core;

/**
 * One column of the world seen from above, in three layers: the last one is the block that covers everything below, the two
 * before it are what you see through (water, glass, plants). A layer without a texture is empty.
 */
public record Column(Tex[] textures, short[] heights, int[] colors) {
    public static final int LAYERS = 3;

    public static Column empty() {
        return new Column(new Tex[LAYERS], new short[LAYERS], new int[LAYERS]);
    }
}
