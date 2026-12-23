package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ChunkTimes;
import io.github.josuam.highresmap.core.Names;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * Your target area: which of its chunks have never been seen, how far the next one is, and markers for it in the world.
 */
public final class Guide {
    /** The chunks of the target area; {@code missing} is indexed {@code (cz - cz1) * wide + (cx - cx1)}. */
    record Coverage(Settings.Preset area, int cx1, int cz1, int wide, int high, BitSet missing, int count, int[] nearest, List<int[]> near,
            List<int[]> walls, List<int[]> posts) {
        int total() { return wide * high; }
        int percent() { return count == 0 ? 100 : Math.min(99, (int) (100L * (total() - count) / total())); }
        boolean isMissing(int cx, int cz) {
            int x = cx - cx1, z = cz - cz1;
            return x >= 0 && z >= 0 && x < wide && z < high && missing.get(z * wide + x);
        }
    }

    /** How far away (blocks) a marker is drawn at most; further gaps are shown in their direction. */
    private static final double MARKER_DISTANCE = 120;
    private static final int BLUE = 0xFF50B0FF;
    /** The next gaps stand out from the red walls behind them. */
    private static final int BRIGHT = 0xFFFFE040;
    private static final int WALL_FILL = 0x48FF2020, WALL_EDGE = 0xFFFF3030;
    /** How far around you the red walls reach, in chunks (4 km). */
    private static final int WALL_RANGE = 256;
    /** Longest piece of a wall in blocks, and how many pieces and posts are drawn (nearest first). */
    private static final int PIECE = 128, MAX_WALLS = 700, MAX_POSTS = 250;

    private static volatile Coverage coverage;
    private static volatile boolean working;
    private static int ticks;
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hrmp-coverage");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private Guide() {}

    static Coverage coverage() { return coverage; }

    public static void reset() { coverage = null; }

    static Settings.Preset targetArea() {
        if (Settings.target.isEmpty()) return null;
        String world = HighResMapClient.worldKey();
        synchronized (Settings.class) {
            for (Settings.Preset p : Settings.presets) if (p.name().equals(Settings.target) && p.in(world)) return p;
        }
        return null;
    }

    /** Whether the player is in the dimension of the area. */
    private static boolean here(Settings.Preset area) {
        return Names.dimensionOf(area.layer()).equals(Names.dimensionOf(HighResMapClient.currentLayer()));
    }

    static void tick(Minecraft mc) {
        Settings.Preset area = targetArea();
        if (area == null) { coverage = null; return; }
        if (ticks++ % 40 == 0 && !working) {
            ChunkTimes times = HighResMapClient.times();
            if (times == null) return;
            working = true;
            int px = mc.player.chunkPosition().x(), pz = mc.player.chunkPosition().z();
            WORKER.submit(() -> {
                try {
                    Coverage found = compute(times, area, px, pz);
                    if (HighResMapClient.times() == times) coverage = found; // nicht die Lücken der verlassenen Welt
                } catch (RuntimeException | OutOfMemoryError e) {
                    HighResMapClient.LOG.warn("Could not look for gaps", e);
                } finally {
                    working = false;
                }
            });
        }
        draw(mc);
    }

    private static Coverage compute(ChunkTimes times, Settings.Preset area, int px, int pz) {
        int cx1 = Math.floorDiv(Math.min(area.x1(), area.x2()), 16), cx2 = Math.floorDiv(Math.max(area.x1(), area.x2()), 16);
        int cz1 = Math.floorDiv(Math.min(area.z1(), area.z2()), 16), cz2 = Math.floorDiv(Math.max(area.z1(), area.z2()), 16);
        int wide = cx2 - cx1 + 1, high = cz2 - cz1 + 1;
        if ((long) wide * high > 4_000_000) return null; // more than 32 000 × 32 000 blocks
        BitSet missing = new BitSet(wide * high);
        int[] nearest = null;
        long best = Long.MAX_VALUE;
        List<int[]> near = new ArrayList<>();
        int side = ChunkTimes.SIDE;
        for (int rz = Math.floorDiv(cz1, side); rz <= Math.floorDiv(cz2, side); rz++) {
            for (int rx = Math.floorDiv(cx1, side); rx <= Math.floorDiv(cx2, side); rx++) {
                int[] seen = times.tile(area.layer(), rx, rz);
                for (int cz = Math.max(cz1, rz * side); cz <= Math.min(cz2, rz * side + side - 1); cz++) {
                    for (int cx = Math.max(cx1, rx * side); cx <= Math.min(cx2, rx * side + side - 1); cx++) {
                        if (seen[(cz - rz * side) * side + cx - rx * side] != 0) continue;
                        missing.set((cz - cz1) * wide + cx - cx1);
                        long d = (long) (cx - px) * (cx - px) + (long) (cz - pz) * (cz - pz);
                        if (d < best) { best = d; nearest = new int[] {cx, cz}; }
                        if (d <= 144 && near.size() < 48) near.add(new int[] {cx, cz});
                    }
                }
            }
        }
        return new Coverage(area, cx1, cz1, wide, high, missing, missing.cardinality(), nearest, near,
                walls(missing, cx1, cz1, wide, high, px, pz), posts(missing, cx1, cz1, wide, high, px, pz));
    }

    /**
     * The border between seen and unseen chunks around the player, as straight pieces {x1, z1, x2, z2} in blocks, nearest first.
     * The edge of the area counts too.
     */
    private static List<int[]> walls(BitSet missing, int cx1, int cz1, int wide, int high, int px, int pz) {
        List<int[]> result = new ArrayList<>();
        int fromX = Math.max(0, px - WALL_RANGE - cx1), toX = Math.min(wide, px + WALL_RANGE - cx1);
        int fromZ = Math.max(0, pz - WALL_RANGE - cz1), toZ = Math.min(high, pz + WALL_RANGE - cz1);
        int step = PIECE / 16;
        // Lines that run west to east (dz 0 or 1), then north to south.
        for (int alongX = 0; alongX < 2; alongX++) {
            boolean horizontal = alongX == 0;
            int outer1 = horizontal ? fromZ : fromX, outer2 = horizontal ? toZ : toX;
            int inner1 = horizontal ? fromX : fromZ, inner2 = horizontal ? toX : toZ;
            for (int o = outer1; o < outer2; o++) {
                for (int side = 0; side < 2; side++) {
                    int start = -1;
                    for (int i = inner1; i <= inner2; i++) {
                        int x = horizontal ? i : o, z = horizontal ? o : i;
                        int nx = horizontal ? x : x + side * 2 - 1, nz = horizontal ? z + side * 2 - 1 : z;
                        boolean edge = i < inner2 && missing.get(z * wide + x)
                                && !(nx >= 0 && nz >= 0 && nx < wide && nz < high && missing.get(nz * wide + nx));
                        if (start >= 0 && (!edge || i - start >= step)) {
                            int fixed = ((horizontal ? cz1 : cx1) + o + side) * 16, base = (horizontal ? cx1 : cz1) * 16;
                            result.add(horizontal ? new int[] {base + start * 16, fixed, base + i * 16, fixed}
                                    : new int[] {fixed, base + start * 16, fixed, base + i * 16});
                            start = -1;
                        }
                        if (edge && start < 0) start = i;
                    }
                }
            }
        }
        return nearest(result, px, pz, MAX_WALLS);
    }

    /** Single points inside the black parts, so that they look red all over and not only at their edge. */
    private static List<int[]> posts(BitSet missing, int cx1, int cz1, int wide, int high, int px, int pz) {
        List<int[]> result = new ArrayList<>();
        for (int cz = Math.floorDiv(pz - WALL_RANGE, 8) * 8; cz <= pz + WALL_RANGE; cz += 8) {
            for (int cx = Math.floorDiv(px - WALL_RANGE, 8) * 8; cx <= px + WALL_RANGE; cx += 8) {
                int x = cx - cx1, z = cz - cz1;
                if (x < 0 || z < 0 || x >= wide || z >= high || !missing.get(z * wide + x)) continue;
                result.add(new int[] {cx * 16 + 8, cz * 16 + 8, cx * 16 + 8, cz * 16 + 8});
            }
        }
        return nearest(result, px, pz, MAX_POSTS);
    }

    private static List<int[]> nearest(List<int[]> pieces, int px, int pz, int limit) {
        double x = px * 16 + 8, z = pz * 16 + 8;
        pieces.sort(java.util.Comparator.comparingDouble(p -> Math.hypot((p[0] + p[2]) / 2.0 - x, (p[1] + p[3]) / 2.0 - z)));
        return List.copyOf(pieces.subList(0, Math.min(limit, pieces.size())));
    }

    private static double distance(Minecraft mc, int[] chunk) {
        return Math.hypot(chunk[0] * 16 + 8 - mc.player.getX(), chunk[1] * 16 + 8 - mc.player.getZ());
    }

    /** The line for the status display, or {@code null} without a target. */
    static Component line() {
        Coverage c = coverage;
        Minecraft mc = Minecraft.getInstance();
        if (c == null || mc.player == null) return null;
        if (c.count() == 0) return Component.translatable("high_resolution_map_picture.hud.target_done", c.area().name());
        if (!here(c.area()) || c.nearest() == null) return Component.translatable("high_resolution_map_picture.hud.target_elsewhere", c.area().name(), c.percent());
        double dx = c.nearest()[0] * 16 + 8 - mc.player.getX(), dz = c.nearest()[1] * 16 + 8 - mc.player.getZ();
        return Component.translatable("high_resolution_map_picture.hud.target", c.area().name(), c.percent(), Math.round(Math.hypot(dx, dz)),
                ahead(mc, dx, dz));
    }

    /** Sehr kurze Angabe für das Spiel selbst: Zielsymbol, Richtung und Entfernung; die Karte zeigt weiter die ausführliche Zeile. */
    static Component compactLine() {
        Coverage c = coverage;
        Minecraft mc = Minecraft.getInstance();
        if (c == null || mc.player == null) return null;
        if (c.count() == 0) return Component.translatable("high_resolution_map_picture.hud.target_done_compact");
        if (!here(c.area()) || c.nearest() == null) return Component.translatable("high_resolution_map_picture.hud.target_elsewhere_compact", c.percent());
        double dx = c.nearest()[0] * 16 + 8 - mc.player.getX(), dz = c.nearest()[1] * 16 + 8 - mc.player.getZ();
        return Component.translatable("high_resolution_map_picture.hud.target_compact", ahead(mc, dx, dz), Math.round(Math.hypot(dx, dz)));
    }

    /** Wo etwas liegt, bezogen auf die Blickrichtung. */
    private static String ahead(Minecraft mc, double dx, double dz) {
        return arrow(Math.toDegrees(Math.atan2(-dx, dz)) - mc.player.getYRot());
    }

    /** Einer von acht Pfeilen; 0 Grad zeigt nach oben, im Uhrzeigersinn. */
    static String arrow(double degrees) {
        String[] arrows = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
        return arrows[Math.floorMod((int) Math.round(degrees / 45), 8)];
    }

    /** Markers in the world: the border of the area, the unseen chunks nearby and a beam towards the next one. */
    private static void draw(Minecraft mc) {
        Coverage c = coverage;
        if (c == null || c.count() == 0 || !here(c.area())) return;
        try {
            drawWalls(mc, c);
            // Die feinen Linien schweben knapp über dem Boden unter den Füßen. Lägen sie im obersten Block,
            // wären sie ohne Röntgenblick auch auf freiem ebenem Boden nie zu sehen.
            double px = mc.player.getX(), pz = mc.player.getZ(), y = mc.player.getY() + 0.05;
            double x1 = Math.min(c.area().x1(), c.area().x2()), x2 = Math.max(c.area().x1(), c.area().x2()) + 1;
            double z1 = Math.min(c.area().z1(), c.area().z2()), z2 = Math.max(c.area().z1(), c.area().z2()) + 1;
            border(px, pz, y, x1, z1, x2, z1);
            border(px, pz, y, x1, z2, x2, z2);
            border(px, pz, y, x1, z1, x1, z2);
            border(px, pz, y, x2, z1, x2, z2);
            for (int[] chunk : c.near()) {
                double ax = chunk[0] * 16 + 0.5, az = chunk[1] * 16 + 0.5, bx = ax + 15, bz = az + 15;
                line(ax, y, az, bx, y, az, BRIGHT);
                line(bx, y, az, bx, y, bz, BRIGHT);
                line(bx, y, bz, ax, y, bz, BRIGHT);
                line(ax, y, bz, ax, y, az, BRIGHT);
            }
            if (c.nearest() == null) return;
            double d = distance(mc, c.nearest());
            double f = d > MARKER_DISTANCE ? MARKER_DISTANCE / d : 1;
            double mx = px + (c.nearest()[0] * 16 + 8 - px) * f, mz = pz + (c.nearest()[1] * 16 + 8 - pz) * f;
            // Strahl und WeltText bleiben räumliche Markierungen: Blöcke vor ihnen verdecken sie ganz normal.
            Gizmos.line(new Vec3(mx, y - 30, mz), new Vec3(mx, y + 120, mz), BRIGHT, 8f);
            String text = Component.translatable("high_resolution_map_picture.world.gap", Math.round(d)).getString();
            Gizmos.billboardText(text, new Vec3(mx, y + 6, mz), TextGizmo.Style.forColorAndCentered(BRIGHT).withScale((float) Math.max(0.8, d * f / 30)));
        } catch (RuntimeException e) {
            HighResMapClient.LOG.debug("No markers this tick", e);
        }
    }

    /**
     * Die roten Wände stehen an ihrer echten Stelle und ohne Röntgenblick: Solide Blöcke davor verdecken sie,
     * bei freiem Blick und im Elytra-Flug bleiben sie groß. Sie werden nicht mehr künstlich an das Auge herangezogen:
     * Das ließe sie näher als echte Vordergrundblöcke erscheinen und würde die Tiefenprüfung wieder austricksen.
     * Was jenseits der Sichtweite liegt, zeigt die kompakte Richtungs- und Entfernungsangabe.
     */
    private static void drawWalls(Minecraft mc, Coverage c) {
        Vec3 eye = mc.gameRenderer.mainCamera().position();
        for (int[] w : c.walls()) {
            // Far walls are made taller, so that they stay visible on the horizon.
            double far = Math.hypot((w[0] + w[2]) / 2.0 - eye.x, (w[1] + w[3]) / 2.0 - eye.z);
            double low = Math.min(-64, eye.y - far * 0.12), top = Math.max(320, eye.y + far * 0.12);
            Vec3 a = new Vec3(w[0], low, w[1]), b = new Vec3(w[2], low, w[3]), d = new Vec3(w[2], top, w[3]), e = new Vec3(w[0], top, w[1]);
            Gizmos.rect(a, b, d, e, GizmoStyle.strokeAndFill(WALL_EDGE, 3f, WALL_FILL));
        }
        for (int[] p : c.posts()) {
            double far = Math.hypot(p[0] - eye.x, p[1] - eye.z);
            Vec3 a = new Vec3(p[0], Math.min(-64, eye.y - far * 0.12), p[1]), b = new Vec3(p[0], Math.max(320, eye.y + far * 0.12), p[1]);
            Gizmos.line(a, b, WALL_EDGE, 3f);
        }
    }

    /** One side of the area, cut to the surroundings of the player. */
    private static void border(double px, double pz, double y, double x1, double z1, double x2, double z2) {
        double r = 160;
        double ax = Math.max(px - r, Math.min(px + r, x1)), bx = Math.max(px - r, Math.min(px + r, x2));
        double az = Math.max(pz - r, Math.min(pz + r, z1)), bz = Math.max(pz - r, Math.min(pz + r, z2));
        boolean alongX = z1 == z2;
        if (alongX ? Math.abs(z1 - pz) > r || bx - ax < 1 : Math.abs(x1 - px) > r || bz - az < 1) return;
        line(ax, y, az, bx, y, bz, BLUE);
    }

    private static void line(double x1, double y1, double z1, double x2, double y2, double z2, int color) {
        Gizmos.line(new Vec3(x1, y1, z1), new Vec3(x2, y2, z2), color, 3f);
    }
}
