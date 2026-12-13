package io.github.josuam.highresmap.core;

/** The overview map shown in the game: one pixel per block (or coarser), colours only, with simple relief. */
public final class Overview {
    private Overview() {}

    /** ARGB per block of the tile; unknown blocks are 0 (transparent). */
    public static int[] colors(Region region, Palette palette) {
        int[] out = new int[Region.CELLS];
        for (int z = 0; z < Region.SIZE; z++) {
            for (int x = 0; x < Region.SIZE; x++) {
                int i = z * Region.SIZE + x;
                if (!region.isKnown(i)) continue;
                float cr = 0, cg = 0, cb = 0, ca = 0;
                for (int layer = Region.LAYERS - 1; layer >= 0; layer--) {
                    int id = region.paletteId[layer][i];
                    if (id == 0) continue;
                    Palette.Entry entry = palette.get(id);
                    if (entry == null) continue;
                    int avg = entry.average();
                    int tint = Tints.blended((bx, bz) -> bx >= 0 && bz >= 0 && bx < Region.SIZE && bz < Region.SIZE ? region : null, region, x, z, layer);
                    float qr = ((avg >> 16) & 255) * ((tint >> 16) & 255) / 255f;
                    float qg = ((avg >> 8) & 255) * ((tint >> 8) & 255) / 255f;
                    float qb = (avg & 255) * (tint & 255) / 255f;
                    float alpha = 1f, darkness = 1f;
                    if (entry.isWater()) {
                        int depth = 6;
                        for (int below = layer + 1; below < Region.LAYERS; below++) {
                            if (region.paletteId[below][i] != 0) { depth = Math.max(1, region.height[layer][i] - region.height[below][i]); break; }
                        }
                        alpha = 0.55f + 0.37f * Math.min(depth, 16) / 16f;
                        darkness = (float) Math.max(0.40, Math.pow(0.94, depth));
                    } else if (!entry.isOpaque() && !entry.isLeaves()) {
                        alpha = 0.6f; // plants and glass only partly cover what is below
                    }
                    float rest = (1f - alpha) * darkness;
                    cr = qr * alpha + cr * rest;
                    cg = qg * alpha + cg * rest;
                    cb = qb * alpha + cb * rest;
                    ca = alpha + ca * (1f - alpha);
                }
                if (ca <= 0f) continue;
                cr /= ca; cg /= ca; cb /= ca;
                int h0 = region.surfaceHeight(i, palette);
                boolean flat = false;
                if (region.paletteId[0][i] != 0) { Palette.Entry top = palette.get(region.paletteId[0][i]); flat = top != null && top.isWater(); }
                float light = 1f;
                if (!flat && h0 != Short.MIN_VALUE) {
                    int hNorth = z > 0 ? region.surfaceHeight(i - Region.SIZE, palette) : h0;
                    int hWest = x > 0 ? region.surfaceHeight(i - 1, palette) : h0;
                    if (hNorth == Short.MIN_VALUE) hNorth = h0;
                    if (hWest == Short.MIN_VALUE) hWest = h0;
                    light += Math.max(-0.30f, Math.min(0.20f, ((h0 - hNorth) + (h0 - hWest)) * 0.055f));
                }
                out[i] = 0xFF000000 | (clamp(cr * light) << 16) | (clamp(cg * light) << 8) | clamp(cb * light);
            }
        }
        return out;
    }

    private static int clamp(float v) { return v < 0 ? 0 : Math.min(255, (int) (v + 0.5f)); }

    /** Merges {@code factor × factor} blocks into one pixel (only known blocks count). */
    public static int[] downscaled(int[] full, int factor) {
        int n = Region.SIZE / factor;
        int[] out = new int[n * n];
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int sumR = 0, sumG = 0, sumB = 0, count = 0;
                for (int dz = 0; dz < factor; dz++) {
                    for (int dx = 0; dx < factor; dx++) {
                        int p = full[(z * factor + dz) * Region.SIZE + x * factor + dx];
                        if ((p >>> 24) == 0) continue;
                        sumR += (p >> 16) & 255;
                        sumG += (p >> 8) & 255;
                        sumB += p & 255;
                        count++;
                    }
                }
                if (count > 0) out[z * n + x] = 0xFF000000 | ((sumR / count) << 16) | ((sumG / count) << 8) | (sumB / count);
            }
        }
        return out;
    }
}
