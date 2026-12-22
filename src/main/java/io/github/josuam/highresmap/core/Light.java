package io.github.josuam.highresmap.core;

/**
 * Die Beleuchtung der Karte, allein aus den Höhen der Säulen; die Sonne steht im Westnordwesten. Alle Zahlen stehen hier,
 * damit die Webkarte dasselbe rechnen kann (Beschreibung: {@code docs/insel-minecraft-karte.md}, „Beleuchtung“).
 * Ein Objekt rechnet immer nur für einen Faden: {@link #at} stellt es auf einen Block, dann liefern {@link #light} und
 * {@link #shade} die Werte für jeden Punkt darin.
 */
public final class Light {
    /** Höhe an einer Blockstelle; {@code Short.MIN_VALUE}: unbekannt. */
    public interface Heights {
        int at(int x, int z);
    }

    /** Abstand der acht Vergleichspunkte für das Gelände ringsum. */
    public static final int RING = 6;
    /** Weitester Schlagschatten in Blöcken. */
    public static final int MAX_REACH = 48;
    private static final float SUN_X = 0.8f, SUN_Z = 0.6f;
    private static final int[][] AROUND = {{-1, -1}, {0, -1}, {1, -1}, {-1, 0}, {1, 0}, {-1, 1}, {0, 1}, {1, 1}};

    private final Heights heights;
    /** Für Kartenbilder liegen die Höhen als Feld vor: direkt gelesen, ohne Umweg (millionenfacher Zugriff je Kachel). */
    private final short[] grid;
    private final int side, margin;
    /** Höchster Wert im Feld: weiter weg kann nichts mehr Schatten werfen, was darunter bleibt. */
    private final int highest;
    /** Versatz der Schattenproben je Schritt, für die Lagen 0,25, 0,5 und 0,75 im Block. */
    private final int[][] stepX, stepZ;
    /** Feldabstände der acht Vergleichspunkte und der acht direkten Nachbarn. */
    private final int[] ring = new int[8], around = new int[8];
    private final int reach;
    private final float rise, darkest;
    private int h0, west, east, north, south;
    private float base = 1, s00, s10, s01, s11;
    private boolean water;

    /** {@code strength} und {@code length}: die Schatten-Regler (Prozent, wie bei {@link ImageRenderer.Request}). */
    public Light(Heights heights, int strength, int length) {
        this(heights, null, 0, 0, strength, length);
    }

    /**
     * Über einem Höhenfeld der Breite {@code side}; die Blockstelle 0/0 liegt {@code margin} Felder innen. Außerhalb ist
     * alles unbekannt.
     */
    public Light(short[] grid, int side, int margin, int strength, int length) {
        this(null, grid, side, margin, strength, length);
    }

    private Light(Heights heights, short[] grid, int side, int margin, int strength, int length) {
        this.heights = heights;
        this.grid = grid;
        this.side = side;
        this.margin = margin;
        int top = grid == null ? Integer.MAX_VALUE / 2 : Short.MIN_VALUE;
        if (grid != null) for (short h : grid) if (h > top) top = h;
        this.highest = top;
        this.reach = reach(length);
        this.rise = 70f / Math.max(10, length); // Höhengewinn je Block Abstand; 100 % entspricht etwa 45 Grad
        this.darkest = 0.65f * Math.max(0, Math.min(100, strength)) / 100f;
        for (int k = 0; k < 8; k++) {
            around[k] = AROUND[k][1] * side + AROUND[k][0];
            ring[k] = around[k] * RING;
        }
        stepX = new int[3][reach + 1];
        stepZ = new int[3][reach + 1];
        for (int at = 0; at < 3; at++) {
            for (int t = 1; t <= reach; t++) {
                stepX[at][t] = (int) Math.floor(0.25f * (at + 1) - SUN_X * t);
                stepZ[at][t] = (int) Math.floor(0.25f * (at + 1) - SUN_Z * t);
            }
        }
    }

    public static int reach(int length) {
        return Math.max(3, Math.min(MAX_REACH, Math.round(20f * length / 100f)));
    }

    /** Wie viele Blöcke über den eigenen Rand hinaus die Höhen gebraucht werden. */
    public static int margin(int length) {
        return Math.max(RING, reach(length)) + 1;
    }

    /**
     * Stellt auf den Block ein. {@code top}: Höhe der Säule; {@code water}: oben liegt Wasser (eben, nur Schlagschatten).
     * {@code soft}: vier Schattenproben für weiche Ränder, sonst eine (bei einem Bildpunkt je Block).
     */
    public void at(int x, int z, int top, boolean water, boolean soft) {
        this.h0 = top;
        this.water = water;
        west = known(x - 1, z);
        east = known(x + 1, z);
        north = known(x, z - 1);
        south = known(x, z + 1);
        base = 1;
        if (!water) {
            // Stufe nach Nordwesten: höher als die Nachbarn = heller.
            base += clamp((h0 - west + h0 - north) * 0.045f, -0.2f, 0.2f);
            // Gelände ringsum: Gruben und Höhlenböden dunkler, Kuppen und Baumkronen heller.
            // Enge: höhere direkte Nachbarn nehmen Himmelslicht.
            int sum = 0, tight = 0;
            int gx = x + margin, gz = z + margin;
            if (grid != null && gx >= RING && gz >= RING && gx < side - RING && gz < side - RING) {
                // Der Regelfall im Kartenbild: alle Stellen liegen im Feld.
                int i = gz * side + gx;
                for (int k = 0; k < 8; k++) {
                    int far = grid[i + ring[k]], near = grid[i + around[k]];
                    sum += far == Short.MIN_VALUE ? h0 : far;
                    if (near > h0) tight += Math.min(4, near - h0);
                }
            } else {
                for (int[] d : AROUND) {
                    sum += known(x + d[0] * RING, z + d[1] * RING);
                    tight += Math.min(4, Math.max(0, known(x + d[0], z + d[1]) - h0));
                }
            }
            base += clamp((h0 - sum / 8f) * 0.035f, -0.28f, 0.12f);
            base *= 1 - 0.35f * tight / 32f;
        }
        if (darkest <= 0) {
            s00 = s10 = s01 = s11 = 0;
        } else if (soft) {
            s00 = cast(x, z, 0, 0);
            s10 = cast(x, z, 2, 0);
            s01 = cast(x, z, 0, 2);
            s11 = cast(x, z, 2, 2);
        } else {
            s00 = s10 = s01 = s11 = cast(x, z, 1, 1);
        }
    }

    /**
     * Helligkeit am Punkt {@code u, v} (0 bis 1) des Blocks, ohne Schlagschatten. {@code rim}: Breite der Kantenstriche in
     * Blöcken, {@code 0}: keine Kanten (bei einem Bildpunkt je Block).
     */
    public float light(float u, float v, float rim) {
        if (water || rim <= 0) return base;
        float f = base;
        // Weicher Kontaktschatten am Fuß höherer Nachbarn, im Westen und Norden stärker (Sonnenseite).
        if (west > h0) f *= 1 - 0.30f * step(west) * square(1 - u / 0.6f);
        if (north > h0) f *= 1 - 0.30f * step(north) * square(1 - v / 0.6f);
        if (east > h0) f *= 1 - 0.18f * step(east) * square(1 - (1 - u) / 0.45f);
        if (south > h0) f *= 1 - 0.18f * step(south) * square(1 - (1 - v) / 0.45f);
        // Kanten erhöhter Blöcke: zur Sonne hell, abgewandt dunkel. So setzen sich Dächer und Baumkronen ab.
        if (h0 > west && u < rim || h0 > north && v < rim) f *= 1.14f;
        if (h0 > east && u > 1 - rim || h0 > south && v > 1 - rim) f *= 0.82f;
        return f;
    }

    /** Wie stark der Schlagschatten am Punkt {@code u, v} abdunkelt (0 = gar nicht). */
    public float shade(float u, float v) {
        float a = clamp((u - 0.25f) * 2, 0, 1), b = clamp((v - 0.25f) * 2, 0, 1);
        float top = s00 + (s10 - s00) * a, bottom = s01 + (s11 - s01) * a;
        return (top + (bottom - top) * b) * darkest * (water ? 0.6f : 1);
    }

    /** Die Anteile für Rot, Grün und Blau: Licht leicht warm, Schatten leicht bläulich. */
    public static float red(float light, float shade) { return (light + Math.max(0, light - 1) * 0.15f) * (1 - shade * 1.12f); }

    public static float green(float light, float shade) { return light * (1 - shade); }

    public static float blue(float light, float shade) { return (light - Math.max(0, light - 1) * 0.25f) * (1 - shade * 0.72f); }

    /** {@code u, v}: Lage der Probe im Block als Nummer (0, 1, 2 für 0,25, 0,5, 0,75). */
    private float cast(int x, int z, int u, int v) {
        float most = 0;
        for (int t = 1; t <= reach; t++) {
            float fade = 1 - 0.45f * t / reach, floor = h0 + t * rise;
            // Weiter draußen ist nichts Stärkeres mehr möglich.
            if (most >= fade || floor - 0.25f >= highest) break;
            int h = height(x + stepX[u][t], z + stepZ[v][t]);
            if (h == Short.MIN_VALUE) continue;
            float over = h - floor;
            if (over > 0) most = Math.max(most, Math.min(1, over + 0.25f) * fade);
        }
        return most;
    }

    private int height(int x, int z) {
        if (grid == null) return heights.at(x, z);
        int gx = x + margin, gz = z + margin;
        return gx < 0 || gz < 0 || gx >= side || gz >= side ? Short.MIN_VALUE : grid[gz * side + gx];
    }

    private int known(int x, int z) {
        int h = height(x, z);
        return h == Short.MIN_VALUE ? h0 : h;
    }

    private float step(int neighbour) { return Math.min(3, neighbour - h0) / 3f; }

    private static float square(float v) { return v <= 0 ? 0 : v * v; }

    private static float clamp(float v, float low, float high) { return v < low ? low : Math.min(high, v); }
}
