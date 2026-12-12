package io.github.josuam.highresmap.core;

import java.util.List;

/**
 * Draws a block model as seen from straight above, from its faces. Faces that point upwards are projected with their texture.
 * Models made only of upright faces (grass, flowers, crops, saplings) have nothing to project, so for them a small rosette is
 * built from the texture: the topmost pixel of every texture column, arranged around the centre.
 */
public final class TopView {
    /**
     * One face of the model. {@code pos}: four corners {x, y, z} in blocks (0 to 1); {@code uv}: their position in the
     * texture (0 to 1); {@code texture}: square ARGB pixels of side length {@code size}.
     */
    public record Face(float[][] pos, float[][] uv, int[] texture, int size, boolean tinted) {}

    /** The finished picture; {@code tinted}: most of its pixels come from faces that are coloured by the biome. */
    public record View(int[] argb, int size, boolean tinted, boolean rosette) {}

    private TopView() {}

    /** {@code null} if nothing of the model can be shown. */
    public static View draw(List<Face> faces) {
        int size = 16;
        for (Face f : faces) size = Math.max(size, Math.min(64, f.size()));
        int[] out = new int[size * size];
        float[] depth = new float[size * size];
        boolean[] tinted = new boolean[size * size];
        java.util.Arrays.fill(depth, -Float.MAX_VALUE);
        for (Face f : faces) {
            if (!pointsUp(f.pos())) continue;
            triangle(f, 0, 1, 2, out, depth, tinted, size);
            triangle(f, 0, 2, 3, out, depth, tinted, size);
        }
        int covered = 0, coloured = 0;
        for (int i = 0; i < out.length; i++) {
            if ((out[i] >>> 24) == 0) continue;
            covered++;
            if (tinted[i]) coloured++;
        }
        if (covered > 0) return new View(out, size, coloured * 2 > covered, false);
        return rosette(faces, size);
    }

    /** Whether the face can be seen from above (its normal has a part pointing up). */
    static boolean pointsUp(float[][] p) {
        float ax = p[1][0] - p[0][0], az = p[1][2] - p[0][2];
        float bx = p[2][0] - p[0][0], bz = p[2][2] - p[0][2];
        // y component of the normal (cross product of two edges); corners are listed counter-clockwise seen from outside.
        return az * bx - ax * bz > 1e-4f;
    }

    private static void triangle(Face f, int a, int b, int c, int[] out, float[] depth, boolean[] tinted, int size) {
        float[][] p = f.pos(), uv = f.uv();
        float ax = p[a][0] * size, az = p[a][2] * size, bx = p[b][0] * size, bz = p[b][2] * size, cx = p[c][0] * size, cz = p[c][2] * size;
        float area = (bx - ax) * (cz - az) - (cx - ax) * (bz - az);
        if (Math.abs(area) < 1e-6f) return;
        int x0 = Math.max(0, (int) Math.floor(Math.min(ax, Math.min(bx, cx)))), x1 = Math.min(size - 1, (int) Math.ceil(Math.max(ax, Math.max(bx, cx))));
        int z0 = Math.max(0, (int) Math.floor(Math.min(az, Math.min(bz, cz)))), z1 = Math.min(size - 1, (int) Math.ceil(Math.max(az, Math.max(bz, cz))));
        for (int z = z0; z <= z1; z++) {
            for (int x = x0; x <= x1; x++) {
                float px = x + 0.5f, pz = z + 0.5f;
                float wb = ((px - ax) * (cz - az) - (cx - ax) * (pz - az)) / area;
                float wc = ((bx - ax) * (pz - az) - (px - ax) * (bz - az)) / area;
                float wa = 1f - wb - wc;
                if (wa < -1e-4f || wb < -1e-4f || wc < -1e-4f) continue;
                float y = wa * p[a][1] + wb * p[b][1] + wc * p[c][1];
                int i = z * size + x;
                if (y < depth[i]) continue;
                float u = wa * uv[a][0] + wb * uv[b][0] + wc * uv[c][0];
                float v = wa * uv[a][1] + wb * uv[b][1] + wc * uv[c][1];
                int tx = Math.max(0, Math.min(f.size() - 1, (int) (u * f.size())));
                int ty = Math.max(0, Math.min(f.size() - 1, (int) (v * f.size())));
                int colour = f.texture()[ty * f.size() + tx];
                if ((colour >>> 24) < 16) continue; // a hole in the texture: what lies below stays visible
                out[i] = colour;
                depth[i] = y;
                tinted[i] = f.tinted();
            }
        }
    }

    /** A plant seen from above: round, the middle of the texture in the centre, the outer columns around it. */
    private static View rosette(List<Face> faces, int size) {
        if (faces.isEmpty()) return null;
        Face plant = faces.get(0);
        int n = plant.size();
        int[] out = new int[size * size];
        int covered = 0;
        float centre = size / 2f;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                float dx = x + 0.5f - centre, dz = z + 0.5f - centre;
                int hash = mix(x, z);
                double radius = Math.sqrt(dx * dx + dz * dz) + ((hash >>> 8) % 3 - 1) * 0.6;
                if (radius > size * 0.47) continue;
                int offset = (int) (Math.max(0, radius) * n / size);
                int column = (hash & 1) == 0 ? n / 2 + offset : n / 2 - 1 - offset;
                if (column < 0 || column >= n) continue;
                // The topmost pixel of the column (now and then one just below, so the plant does not look flat).
                int skip = (hash >>> 4) % 3;
                int colour = 0;
                for (int y = 0; y < n; y++) {
                    int c = plant.texture()[y * n + column];
                    if ((c >>> 24) < 128) continue;
                    colour = c;
                    if (skip-- == 0) break;
                }
                if (colour == 0) continue;
                out[z * size + x] = colour | 0xFF000000;
                covered++;
            }
        }
        return covered == 0 ? null : new View(out, size, plant.tinted(), true);
    }

    private static int mix(int x, int z) {
        int h = x * 374761393 + z * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (h ^ (h >>> 16)) & 0x7FFFFFFF;
    }
}
