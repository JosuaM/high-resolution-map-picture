package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ChunkTimes;
import io.github.josuam.highresmap.core.Names;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * Your target area: which of its chunks have never been seen, how far the next one is, and markers for it in the world.
 */
final class Guide {
    /** The chunks of the target area; {@code missing} is indexed {@code (cz - cz1) * wide + (cx - cx1)}. */
    record Coverage(Settings.Preset area, int cx1, int cz1, int wide, int high, BitSet missing, int count, int[] nearest, List<int[]> near) {
        int total() { return wide * high; }
        int percent() { return count == 0 ? 100 : Math.min(99, (int) (100L * (total() - count) / total())); }
        boolean isMissing(int cx, int cz) {
            int x = cx - cx1, z = cz - cz1;
            return x >= 0 && z >= 0 && x < wide && z < high && missing.get(z * wide + x);
        }
    }

    /** How far away (blocks) a marker is drawn at most; further gaps are shown in their direction. */
    private static final double MARKER_DISTANCE = 120;
    private static final int RED = 0xFFFF5050, BLUE = 0xFF50B0FF;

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

    static void reset() { coverage = null; }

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
                    coverage = compute(times, area, px, pz);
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
        return new Coverage(area, cx1, cz1, wide, high, missing, missing.cardinality(), nearest, near);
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
        // Relative to where you look: 0 = ahead, clockwise.
        double turn = Math.toDegrees(Math.atan2(-dx, dz)) - mc.player.getYRot();
        String[] arrows = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
        String arrow = arrows[Math.floorMod((int) Math.round(turn / 45), 8)];
        return Component.translatable("high_resolution_map_picture.hud.target", c.area().name(), c.percent(), Math.round(Math.hypot(dx, dz)), arrow);
    }

    /** Markers in the world: the border of the area, the unseen chunks nearby and a beam towards the next one. */
    private static void draw(Minecraft mc) {
        Coverage c = coverage;
        if (c == null || c.count() == 0 || !here(c.area())) return;
        try {
            double px = mc.player.getX(), pz = mc.player.getZ(), y = mc.player.getY() - 1;
            double x1 = Math.min(c.area().x1(), c.area().x2()), x2 = Math.max(c.area().x1(), c.area().x2()) + 1;
            double z1 = Math.min(c.area().z1(), c.area().z2()), z2 = Math.max(c.area().z1(), c.area().z2()) + 1;
            border(px, pz, y, x1, z1, x2, z1);
            border(px, pz, y, x1, z2, x2, z2);
            border(px, pz, y, x1, z1, x1, z2);
            border(px, pz, y, x2, z1, x2, z2);
            for (int[] chunk : c.near()) {
                double ax = chunk[0] * 16 + 0.5, az = chunk[1] * 16 + 0.5, bx = ax + 15, bz = az + 15;
                line(ax, y, az, bx, y, az, RED);
                line(bx, y, az, bx, y, bz, RED);
                line(bx, y, bz, ax, y, bz, RED);
                line(ax, y, bz, ax, y, az, RED);
            }
            if (c.nearest() == null) return;
            double d = distance(mc, c.nearest());
            double f = d > MARKER_DISTANCE ? MARKER_DISTANCE / d : 1;
            double mx = px + (c.nearest()[0] * 16 + 8 - px) * f, mz = pz + (c.nearest()[1] * 16 + 8 - pz) * f;
            line(mx, y - 30, mz, mx, y + 60, mz, RED);
            String text = Component.translatable("high_resolution_map_picture.world.gap", Math.round(d)).getString();
            Gizmos.billboardText(text, new Vec3(mx, y + 6, mz), TextGizmo.Style.forColorAndCentered(RED).withScale((float) Math.max(0.5, d * f / 40))).setAlwaysOnTop();
        } catch (RuntimeException e) {
            HighResMapClient.LOG.debug("No markers this tick", e);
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
        Gizmos.line(new Vec3(x1, y1, z1), new Vec3(x2, y2, z2), color, 3f).setAlwaysOnTop();
    }
}
