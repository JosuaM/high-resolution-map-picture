package io.github.josuam.highresmap.minimap;

/**
 * Die Form der Minimap: ein Quadrat mit runden Ecken, von eckig ({@code roundness} 0) bis kreisrund (100). Ohne
 * Spielklassen, damit der Selbsttest sie prüfen kann. Punkte sind {x0, y0, x1, y1, …}.
 */
public final class Shape {
    private Shape() {}

    /**
     * Der Rand, um {@code inset} nach innen versetzt, mit {@code segments} Stücken je Ecke. Gleich viele Punkte bei jedem
     * Versatz, damit sich zwei Ränder zu einem Rahmen verbinden lassen.
     */
    public static float[] outline(float x, float y, float size, float radius, float inset, int segments) {
        float left = x + inset, top = y + inset, right = x + size - inset, bottom = y + size - inset;
        float r = Math.max(0, Math.min(radius, size / 2) - inset);
        float[] points = new float[4 * (segments + 1) * 2];
        // Ecken: oben links, unten links, unten rechts, oben rechts; Winkel fallend (y zeigt nach unten).
        float[][] corners = {{left + r, top + r, 270}, {left + r, bottom - r, 180}, {right - r, bottom - r, 90}, {right - r, top + r, 0}};
        int i = 0;
        for (float[] c : corners) {
            for (int s = 0; s <= segments; s++) {
                double angle = Math.toRadians(c[2] - 90.0 * s / segments);
                points[i++] = c[0] + (float) (r * Math.cos(angle));
                points[i++] = c[1] + (float) (r * Math.sin(angle));
            }
        }
        return points;
    }

    /** Ob der Punkt in der um {@code inset} verkleinerten Form liegt. */
    public static boolean inside(double px, double py, double x, double y, double size, double radius, double inset) {
        double half = size / 2 - inset, r = Math.max(0, Math.min(radius, size / 2) - inset);
        double dx = Math.abs(px - x - size / 2), dy = Math.abs(py - y - size / 2);
        if (dx > half || dy > half) return false;
        double cx = dx - (half - r), cy = dy - (half - r);
        return cx <= 0 || cy <= 0 || cx * cx + cy * cy <= r * r;
    }

    /** Die Stelle am Rand (um {@code inset} nach innen) in Richtung eines Punkts außerhalb: {x, y}. */
    public static double[] edge(double px, double py, double x, double y, double size, double radius, double inset) {
        double mx = x + size / 2, my = y + size / 2, low = 0, high = 1;
        for (int i = 0; i < 24; i++) {
            double mid = (low + high) / 2;
            if (inside(mx + (px - mx) * mid, my + (py - my) * mid, x, y, size, radius, inset)) low = mid;
            else high = mid;
        }
        return new double[] {mx + (px - mx) * low, my + (py - my) * low};
    }

    /** Die Fläche (konvex, {@code count} Punkte) auf ein Rechteck beschneiden. Ergibt höchstens vier Punkte mehr. */
    public static float[] clip(float[] points, float left, float top, float right, float bottom) {
        float[] result = half(points, 0, left, 1);
        result = half(result, 0, right, -1);
        result = half(result, 1, top, 1);
        return half(result, 1, bottom, -1);
    }

    /** Behält die Seite, auf der {@code sign * (Koordinate - at) >= 0} ist. */
    private static float[] half(float[] points, int axis, float at, int sign) {
        int n = points.length / 2;
        float[] out = new float[(n + 2) * 2];
        int count = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float a = sign * (points[2 * i + axis] - at), b = sign * (points[2 * j + axis] - at);
            if (a >= 0) {
                out[count++] = points[2 * i];
                out[count++] = points[2 * i + 1];
            }
            if (a >= 0 != b >= 0) {
                float t = a / (a - b);
                out[count++] = points[2 * i] + t * (points[2 * j] - points[2 * i]);
                out[count++] = points[2 * i + 1] + t * (points[2 * j + 1] - points[2 * i + 1]);
            }
        }
        float[] trimmed = new float[count];
        System.arraycopy(out, 0, trimmed, 0, count);
        return trimmed;
    }
}
