package io.github.josuam.highresmap.core;


/**
 * Biome colours of grass, leaves and water. The map stores the colour of the biome of every column as it is; blending between
 * biomes happens here, when drawing. So a chunk whose neighbours had not arrived yet never leaves a visible square behind.
 */
public final class Tints {
    /** How many blocks to each side take part in the blending (the game blends over 2 by default). */
    public static final int RADIUS = 3;

    private Tints() {}

    /** Die Kachel zu einer Blockstelle, oder {@code null}. Eigene Schnittstelle: ohne Hilfsobjekte für jede Zahl. */
    public interface Tiles {
        Region at(int x, int z);
    }

    /**
     * Die Farbe dieser Säule und Schicht, gemittelt mit den Nachbarsäulen, die denselben Block zeigen.
     * {@code regions} nennt die Kachel einer Blockstelle. Liegt die ganze Umgebung in der eigenen Kachel, wird sie direkt
     * gelesen: diese Schleife läuft für jeden bunten Block eines Kartenbilds 49-mal.
     */
    public static int blended(Tiles regions, Region home, int x, int z, int layer) {
        int i = Region.index(x, z);
        int id = home.paletteId[layer][i], tint = home.tint[layer][i];
        if (tint == 0xFFFFFF) return tint; // nicht vom Biom gefärbt
        int r = 0, g = 0, b = 0, n = 0;
        int lx = x & (Region.SIZE - 1), lz = z & (Region.SIZE - 1);
        if (lx >= RADIUS && lz >= RADIUS && lx < Region.SIZE - RADIUS && lz < Region.SIZE - RADIUS
                && Math.floorDiv(x, Region.SIZE) == home.rx && Math.floorDiv(z, Region.SIZE) == home.rz) {
            short[] ids = home.paletteId[layer];
            int[] tints = home.tint[layer];
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                for (int j = i + dz * Region.SIZE - RADIUS, end = j + 2 * RADIUS; j <= end; j++) {
                    if (ids[j] != id) continue;
                    int t = tints[j];
                    r += (t >> 16) & 255;
                    g += (t >> 8) & 255;
                    b += t & 255;
                    n++;
                }
            }
        } else {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                    Region region = regions.at(x + dx, z + dz);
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
        }
        return n == 0 ? tint : ((r / n) << 16) | ((g / n) << 8) | (b / n);
    }
}
