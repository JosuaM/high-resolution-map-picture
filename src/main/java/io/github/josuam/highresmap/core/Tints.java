package io.github.josuam.highresmap.core;

import java.util.function.BiFunction;

/**
 * Biome colours of grass, leaves and water. The map stores the colour of the biome of every column as it is; blending between
 * biomes happens here, when drawing. So a chunk whose neighbours had not arrived yet never leaves a visible square behind.
 */
public final class Tints {
    /** How many blocks to each side take part in the blending (the game blends over 2 by default). */
    public static final int RADIUS = 3;

    private Tints() {}

    /**
     * The colour of this column and layer, averaged with the columns around it that show the same block.
     * {@code regions} gives the tile of a block position, or {@code null} where nothing is loaded.
     */
    public static int blended(BiFunction<Integer, Integer, Region> regions, Region home, int x, int z, int layer) {
        int i = Region.index(x, z);
        int id = home.paletteId[layer][i], tint = home.tint[layer][i];
        if (tint == 0xFFFFFF) return tint; // not coloured by the biome
        int r = 0, g = 0, b = 0, n = 0;
        for (int dz = -RADIUS; dz <= RADIUS; dz++) {
            for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                Region region = regions.apply(x + dx, z + dz);
                if (region == null) continue;
                int j = Region.index(x + dx, z + dz);
                if (region.paletteId[layer][j] != id) continue;
                int t = region.tint[layer][j];
                r += (t >> 16) & 255;
                g += (t >> 8) & 255;
                b += t & 255;
                n++;
            }
        }
        return n == 0 ? tint : ((r / n) << 16) | ((g / n) << 8) | (b / n);
    }
}
