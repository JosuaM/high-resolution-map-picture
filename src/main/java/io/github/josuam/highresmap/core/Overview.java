package io.github.josuam.highresmap.core;

/** The overview map shown in the game: one pixel per block (or coarser), colours only, with simple relief. */
public final class Overview {
    /** Steigt, wenn sich die Farben der Übersicht ändern: abgelegte Bilder werden dann neu gezeichnet (und bis dahin noch gezeigt). */
    public static final int LOOK = 2;

    private Overview() {}

    /** Höhen der Nachbarkacheln für die Beleuchtung; {@code dx, dz} von -1 bis 1. {@code null}: keine Kachel. */
    public interface Neighbours {
        short[] heights(int dx, int dz);
    }

    /** Beleuchtung an: die Schatten-Regler und, für die volle Auflösung, die Höhen ringsum. */
    public record Shading(int strength, int length, Neighbours around) {}

    /** ARGB per block of the tile; unknown blocks are 0 (transparent). */
    public static int[] colors(Region region, Textures textures) {
        return colors(region, textures, 1, null);
    }

    public static int[] colors(Region region, Textures textures, int factor) {
        return colors(region, textures, factor, null);
    }

    /**
     * ARGB of the tile with {@code factor × factor} blocks per pixel, computed directly in the small resolution: a few
     * columns of every cell stand for the whole cell, and the biome colours are not blended (invisible at this scale).
     * That is many times faster than drawing every block and merging afterwards; zoomed far out it looks the same.
     * {@code shading}: mit {@link Light} beleuchtet; {@code null}: nur das einfache Relief.
     */
    public static int[] colors(Region region, Textures textures, int factor, Shading shading) {
        Palette palette = textures.palette();
        int f = Math.max(1, factor), n = Region.SIZE / f;
        int[] out = new int[n * n];
        boolean full = f == 1;
        short[] levels = shading == null || full ? null : new short[n * n];
        // Vier Säulen je Bildpunkt genügen bei 4 × 4 (und kosten nur ein Viertel); bei 16 × 16 sind es sechzehn.
        int stride = f == 4 ? 2 : Math.max(1, f / 4);
        for (int oz = 0; oz < n; oz++) {
            for (int ox = 0; ox < n; ox++) {
                if (full) {
                    int c = column(region, palette, textures, ox, oz, true, shading == null);
                    if (c != 0) out[oz * n + ox] = c;
                    continue;
                }
                int sumR = 0, sumG = 0, sumB = 0, count = 0, level = 0;
                for (int sz = 0; sz < f; sz += stride) {
                    for (int sx = 0; sx < f; sx += stride) {
                        int c = column(region, palette, textures, ox * f + sx, oz * f + sz, false, shading == null);
                        if (c == 0) continue;
                        sumR += (c >> 16) & 255;
                        sumG += (c >> 8) & 255;
                        sumB += c & 255;
                        if (levels != null) level += region.surfaceHeight((oz * f + sz) * Region.SIZE + ox * f + sx, palette);
                        count++;
                    }
                }
                if (count > 0) out[oz * n + ox] = 0xFF000000 | ((sumR / count) << 16) | ((sumG / count) << 8) | (sumB / count);
                // Im Kleinen zählen Höhen gedämpft, sonst wird aus jedem Hügel ein Gebirge.
                if (levels != null) levels[oz * n + ox] = count > 0 ? (short) Math.round(level / count / Math.sqrt(f)) : Short.MIN_VALUE;
            }
        }
        if (shading != null) light(region, palette, out, levels, n, shading);
        return out;
    }

    /** Beleuchtet das fertige Bild. In voller Auflösung mit den Nachbarkacheln, sonst wird der Rand fortgesetzt. */
    private static void light(Region region, Palette palette, int[] out, short[] levels, int n, Shading shading) {
        int margin = Light.margin(shading.length()), side = n + 2 * margin;
        short[] grid = new short[side * side];
        if (levels == null) {
            short[][] tiles = new short[9][];
            tiles[4] = heights(region, palette);
            for (int i = 0; i < 9; i++) if (i != 4 && shading.around() != null) tiles[i] = shading.around().heights(i % 3 - 1, i / 3 - 1);
            for (int z = -margin; z < n + margin; z++) {
                for (int x = -margin; x < n + margin; x++) {
                    short[] tile = tiles[(Math.floorDiv(z, n) + 1) * 3 + Math.floorDiv(x, n) + 1];
                    grid[(z + margin) * side + x + margin] = tile == null ? Short.MIN_VALUE : tile[Math.floorMod(z, n) * n + Math.floorMod(x, n)];
                }
            }
        } else {
            for (int z = -margin; z < n + margin; z++) {
                for (int x = -margin; x < n + margin; x++) {
                    grid[(z + margin) * side + x + margin] = levels[Math.max(0, Math.min(n - 1, z)) * n + Math.max(0, Math.min(n - 1, x))];
                }
            }
        }
        Light light = new Light(grid, side, margin, shading.strength(), shading.length());
        int scale = Region.SIZE / n;
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int c = out[z * n + x], h = grid[(z + margin) * side + x + margin];
                if (c == 0 || h == Short.MIN_VALUE) continue;
                boolean water = water(region, palette, (z * scale + scale / 2) * Region.SIZE + x * scale + scale / 2);
                light.at(x, z, h, water, false);
                float l = light.light(0.5f, 0.5f, 0), s = light.shade(0.5f, 0.5f);
                out[z * n + x] = 0xFF000000 | (clamp(((c >> 16) & 255) * Light.red(l, s)) << 16)
                        | (clamp(((c >> 8) & 255) * Light.green(l, s)) << 8) | clamp((c & 255) * Light.blue(l, s));
            }
        }
    }

    /** Die Höhen aller Säulen einer Kachel, wie die Beleuchtung sie braucht. */
    public static short[] heights(Region region, Palette palette) {
        short[] out = new short[Region.CELLS];
        for (int i = 0; i < Region.CELLS; i++) out[i] = (short) region.surfaceHeight(i, palette);
        return out;
    }

    private static boolean water(Region region, Palette palette, int i) {
        Palette.Entry top = region.paletteId[0][i] == 0 ? null : palette.get(region.paletteId[0][i]);
        return top != null && top.isWater();
    }

    /**
     * The composited colour of one column; 0 where nothing is known. {@code blend}: average biome colours with the neighbours.
     * {@code relief}: das einfache Relief gleich mitrechnen (ohne Beleuchtung).
     */
    private static int column(Region region, Palette palette, Textures textures, int x, int z, boolean blend, boolean relief) {
        int i = z * Region.SIZE + x;
        if (!region.isKnown(i)) return 0;
        float cr = 0, cg = 0, cb = 0, ca = 0;
        for (int layer = Region.LAYERS - 1; layer >= 0; layer--) {
            int id = region.paletteId[layer][i];
            if (id == 0) continue;
            Palette.Entry entry = palette.get(id);
            if (entry == null) continue;
            int avg = textures.flat(id);
            // Blockstellen der Welt, damit die Mischung ihre Kachel erkennt; über den Rand hinaus wird nicht gemischt.
            int tint = blend ? Tints.blended((bx, bz) -> Math.floorDiv(bx, Region.SIZE) == region.rx && Math.floorDiv(bz, Region.SIZE) == region.rz ? region : null,
                    region, region.rx * Region.SIZE + x, region.rz * Region.SIZE + z, layer) : region.tint[layer][i];
            float qr = ((avg >> 16) & 255) * ((tint >> 16) & 255) / 255f;
            float qg = ((avg >> 8) & 255) * ((tint >> 8) & 255) / 255f;
            float qb = (avg & 255) * (tint & 255) / 255f;
            float alpha = (avg >>> 24) / 255f, darkness = 1f;
            if (entry.isWater()) {
                int depth = 6;
                for (int below = layer + 1; below < Region.LAYERS; below++) {
                    if (region.paletteId[below][i] != 0) { depth = Math.max(1, region.height[layer][i] - region.height[below][i]); break; }
                }
                alpha *= 0.55f + 0.37f * Math.min(depth, 16) / 16f;
                darkness = (float) Math.max(0.40, Math.pow(0.94, depth));
            }
            float rest = (1f - alpha) * darkness;
            cr = qr * alpha + cr * rest;
            cg = qg * alpha + cg * rest;
            cb = qb * alpha + cb * rest;
            ca = alpha + ca * (1f - alpha);
        }
        if (ca <= 0f) return 0;
        cr /= ca; cg /= ca; cb /= ca;
        int h0 = region.surfaceHeight(i, palette);
        boolean flat = false;
        if (region.paletteId[0][i] != 0) { Palette.Entry top = palette.get(region.paletteId[0][i]); flat = top != null && top.isWater(); }
        float light = 1f;
        if (relief && !flat && h0 != Short.MIN_VALUE) {
            int hNorth = z > 0 ? region.surfaceHeight(i - Region.SIZE, palette) : h0;
            int hWest = x > 0 ? region.surfaceHeight(i - 1, palette) : h0;
            if (hNorth == Short.MIN_VALUE) hNorth = h0;
            if (hWest == Short.MIN_VALUE) hWest = h0;
            light += Math.max(-0.30f, Math.min(0.20f, ((h0 - hNorth) + (h0 - hWest)) * 0.055f));
        }
        return 0xFF000000 | (clamp(cr * light) << 16) | (clamp(cg * light) << 8) | clamp(cb * light);
    }

    private static int clamp(float v) { return v < 0 ? 0 : Math.min(255, (int) (v + 0.5f)); }
}
