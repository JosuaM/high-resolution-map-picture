package io.github.josuam.milosmap.minimap;

import io.github.josuam.milosmap.MapScreen;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.Icons;
import io.github.josuam.milosmap.ServerRules;
import io.github.josuam.milosmap.radar.MobIcons;
import io.github.josuam.milosmap.radar.Radar;
import io.github.josuam.milosmap.radar.RadarSettings;
import io.github.josuam.milosmap.MapBridge;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.core.MapStore;
import io.github.josuam.milosmap.core.Region;
import io.github.josuam.milosmap.waypoints.Marks;
import io.github.josuam.milosmap.waypoints.Points;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.resources.Identifier;

/** Zeichnet die Minimap: die Kartenbilder der großen Karte, um dich herum, in der gewählten Form. */
public final class MinimapRenderer {
    private static final int BACKGROUND = 0xFF1A2128;
    private static final int RIM_DARK = 0xFF101010, RIM_LIGHT = 0xFFC6C6C6;

    private static boolean drawn;

    private MinimapRenderer() {}

    /** Die Fläche auf dem Schirm, ohne die Koordinaten darunter: {x, y, Seitenlänge}. */
    public static int[] area(int width, int height) {
        int size = Math.min(MinimapSettings.size(), Math.min(width, height) - 8);
        int extra = MinimapSettings.coords() ? 12 : 0;
        int x = 4 + (int) Math.round(MinimapSettings.x() * Math.max(0, width - size - 8));
        int y = 4 + (int) Math.round(MinimapSettings.y() * Math.max(0, height - size - extra - 8));
        // Oben rechts stehen die Wirkungssymbole des Spiels und auf Wunsch die Netzanzeige: darunter ausweichen.
        Minecraft mc = Minecraft.getInstance();
        if (x + size > width - 130) {
            int below = 0;
            if (mc.player != null && !mc.player.getActiveEffects().isEmpty() && mc.gui.screen() == null) below = 54;
            if (Settings.network) below = Math.max(below, 62);
            y = Math.max(y, Math.min(below, height - size - extra - 4));
        }
        return new int[] {x, y, size};
    }

    /** Ob es gerade etwas zu zeigen gibt. */
    static boolean available() {
        return Settings.enabled && Settings.view && MilosMapClient.store() != null && Minecraft.getInstance().player != null
                && !ServerRules.blocked(ServerRules.Block.MINIMAP);
    }

    /** Ob die Minimap gerade im Spiel steht. Die Debug-Anzeige (F3) braucht den Platz selbst. */
    static boolean visible() {
        return MinimapSettings.on() && available() && !Minecraft.getInstance().debugEntries.isOverlayVisible();
    }

    /** Was sie im Spiel verdeckt, samt den Koordinaten: {x, y, Breite, Höhe}, oder {@code null}. */
    public static int[] covered(int width, int height) {
        if (!visible()) return null;
        int[] area = area(width, height);
        return new int[] {area[0], area[1], area[2], area[2] + (MinimapSettings.coords() ? 13 : 0)};
    }

    /** Beim Verschwinden: die Kartenbilder freigeben. */
    static void hidden() {
        if (drawn && !(Minecraft.getInstance().gui.screen() instanceof MapScreen)) MapBridge.done();
        drawn = false;
    }

    static void draw(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        MapStore store = MilosMapClient.store();
        if (store == null || mc.player == null) return;
        drawn = true;
        MapBridge.frame();
        int[] area = area(g.guiWidth(), g.guiHeight());
        float x = area[0], y = area[1], size = area[2];
        float radius = size / 2 * MinimapSettings.roundness() / 100f;
        double guiScale = mc.getWindow().getGuiScale();
        double zoom = MinimapSettings.zoom();
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var here = mc.player.getPosition(partial);
        // Auf ganze Bildschirmpunkte: sonst flimmern die harten Bildpunkte beim Gehen.
        double centerX = Math.round(here.x * zoom * guiScale) / (zoom * guiScale);
        double centerZ = Math.round(here.z * zoom * guiScale) / (zoom * guiScale);
        View view = new View(x + size / 2, y + size / 2, centerX, centerZ, zoom);

        int segments = Math.max(1, Math.min(16, (int) Math.ceil(radius * guiScale / 6)));
        float[] shape = Shape.outline(x, y, size, radius, 0, segments);
        ScreenRectangle bounds = Geometry.bounds(x - 1, y - 1, size + 2, size + 2);
        String layer = MapBridge.layer();
        Geometry.fill(g, shape, BACKGROUND, bounds);
        tiles(g, store, layer, view, shape, bounds, size, zoom * guiScale);
        if (MinimapSettings.border()) border(g, x, y, size, radius, segments, (float) (1 / guiScale), bounds);
        marks(g, view, layer, x, y, size, radius);
        creatures(g, view, layer, x, y, size, radius);
        players(g, view, layer, x, y, size, radius);
        arrow(g, view, mc.player.getViewYRot(partial), here.x, here.z, bounds);
        if (MinimapSettings.coords()) coords(g, mc.font, x, y, size);
    }

    /** Umrechnung von Blöcken in Oberflächen-Punkte. */
    private record View(float middleX, float middleY, double centerX, double centerZ, double zoom) {
        float x(double blockX) { return (float) (middleX + (blockX - centerX) * zoom); }
        float y(double blockZ) { return (float) (middleY + (blockZ - centerZ) * zoom); }
    }

    private static void tiles(GuiGraphicsExtractor g, MapStore store, String layer, View view, float[] shape, ScreenRectangle bounds,
            float size, double pixels) {
        double half = size / 2 / view.zoom();
        double left = view.centerX() - half, right = view.centerX() + half, top = view.centerZ() - half, bottom = view.centerZ() + half;
        int lod = MapBridge.tileLod(pixels);
        float side = (float) (Region.SIZE * view.zoom());
        for (int rz = Math.floorDiv((int) Math.floor(top), Region.SIZE); rz <= Math.floorDiv((int) Math.floor(bottom), Region.SIZE); rz++) {
            for (int rx = Math.floorDiv((int) Math.floor(left), Region.SIZE); rx <= Math.floorDiv((int) Math.floor(right), Region.SIZE); rx++) {
                float tx = view.x(rx * (double) Region.SIZE), ty = view.y(rz * (double) Region.SIZE);
                MapBridge.Tile tile = MapBridge.tile(store, layer, rx, rz, lod);
                Identifier over = MapBridge.overview(layer, rx, rz, pixels <= 2 || tile == null);
                if (over != null) Geometry.image(g, over, tx, ty, side, side, shape, bounds);
                if (tile == null) continue;
                Geometry.image(g, tile.id(), tx, ty, side, side, shape, bounds);
                if (over != null && lod < 4 && tile.size() < MapBridge.overviewSize()) Geometry.image(g, over, tx, ty, side, side, shape, bounds);
            }
        }
        if (pixels < 1.5) return;
        int px = MapBridge.detailPx(pixels), blocks = MapBridge.pieceBlocks(px);
        float piece = (float) (blocks * view.zoom());
        for (int bz = Math.floorDiv((int) Math.floor(top), blocks); bz <= Math.floorDiv((int) Math.floor(bottom), blocks); bz++) {
            for (int bx = Math.floorDiv((int) Math.floor(left), blocks); bx <= Math.floorDiv((int) Math.floor(right), blocks); bx++) {
                Identifier id = MapBridge.detail(store, layer, bx, bz, px);
                if (id != null) Geometry.image(g, id, view.x(bx * (double) blocks), view.y(bz * (double) blocks), piece, piece, shape, bounds);
            }
        }
    }

    /** Außen dunkel, mittig hell, innen dunkel, wie die Ränder des Spiels; außen ein weicher Bildschirmpunkt gegen Treppchen. */
    private static void border(GuiGraphicsExtractor g, float x, float y, float size, float radius, int segments, float pixel, ScreenRectangle bounds) {
        float t = MinimapSettings.thickness();
        float rim = Math.min(1, t / 3);
        float[] soft = Shape.outline(x, y, size, radius, -pixel, segments);
        float[] outer = Shape.outline(x, y, size, radius, 0, segments);
        float[] light = Shape.outline(x, y, size, radius, rim, segments);
        float[] inner = Shape.outline(x, y, size, radius, t - rim, segments);
        float[] edge = Shape.outline(x, y, size, radius, t, segments);
        Geometry.ring(g, soft, outer, 0x00101010, RIM_DARK, bounds);
        Geometry.ring(g, outer, light, RIM_DARK, RIM_DARK, bounds);
        if (t - 2 * rim > 0) Geometry.ring(g, light, inner, RIM_LIGHT, RIM_LIGHT, bounds);
        Geometry.ring(g, inner, edge, RIM_DARK, RIM_DARK, bounds);
    }

    /** Wo eine Marke hinkommt; {@code null}: sie wird nicht gezeigt. */
    private static float[] spot(float sx, float sy, MinimapSettings.Marks mode, float x, float y, float size, float radius) {
        double inset = (MinimapSettings.border() ? MinimapSettings.thickness() : 0) + 1;
        if (mode == MinimapSettings.Marks.OFF) return null;
        if (Shape.inside(sx, sy, x, y, size, radius, inset)) return new float[] {sx, sy, 0};
        if (mode != MinimapSettings.Marks.EDGE) return null;
        double[] at = Shape.edge(sx, sy, x, y, size, radius, inset / 2);
        return new float[] {(float) at[0], (float) at[1], 1};
    }

    private static void at(GuiGraphicsExtractor g, float[] spot, Runnable draw) {
        g.pose().pushMatrix();
        g.pose().translate(spot[0], spot[1]);
        if (spot[2] == 1) g.pose().scale(0.8f, 0.8f);
        draw.run();
        g.pose().popMatrix();
    }

    private static void marks(GuiGraphicsExtractor g, View view, String layer, float x, float y, float size, float radius) {
        var mode = MinimapSettings.points();
        if (mode == MinimapSettings.Marks.OFF) return;
        for (Marks.Mark mark : Marks.in(Points.dimensionOf(layer))) {
            float[] spot = spot(view.x(mark.x() + 0.5), view.y(mark.z() + 0.5), mode, x, y, size, radius);
            if (spot == null) continue;
            at(g, spot, () -> {
                if (mark.death()) {
                    g.fill(-5, -5, 5, 5, mark.color());
                    g.fill(-4, -4, 4, 4, 0xFF202020);
                    g.pose().scale(0.6f, 0.6f);
                    Icons.draw(g, "grave", -6, -6);
                } else {
                    g.fill(-3, -3, 3, 3, 0xFF101010);
                    g.fill(-2, -2, 2, 2, mark.color());
                }
            });
        }
    }

    /** Kreaturen nur auf der Ebene, auf der du stehst, und nie als Randmarke. */
    private static void creatures(GuiGraphicsExtractor g, View view, String layer, float x, float y, float size, float radius) {
        if (!RadarSettings.onMinimap()) return;
        int head = RadarSettings.size();
        for (Radar.Spot creature : Radar.around()) {
            float[] spot = spot(view.x(creature.x()), view.y(creature.z()), MinimapSettings.Marks.INSIDE, x, y, size, radius);
            if (spot != null) at(g, spot, () -> MobIcons.draw(g, creature, head));
        }
    }

    private static void players(GuiGraphicsExtractor g, View view, String layer, float x, float y, float size, float radius) {
        var mode = MinimapSettings.players();
        if (mode == MinimapSettings.Marks.OFF) return;
        for (MapBridge.Other other : MapBridge.others(layer)) {
            float[] spot = spot(view.x(other.x()), view.y(other.z()), mode, x, y, size, radius);
            if (spot == null) continue;
            at(g, spot, () -> {
                g.fill(-5, -5, 5, 5, 0xFF000000);
                g.fill(-4, -4, 4, 4, other.afk() ? 0xFF808080 : 0xFF55FF55);
                MapBridge.head(g, other.name(), -3, -3, 6);
            });
        }
    }

    /** Du selbst: ein Pfeil in Blickrichtung (Norden ist oben). */
    private static void arrow(GuiGraphicsExtractor g, View view, float yaw, double blockX, double blockZ, ScreenRectangle bounds) {
        double angle = Math.toRadians(yaw);
        float dx = (float) -Math.sin(angle), dy = (float) Math.cos(angle);
        float x = view.x(blockX), y = view.y(blockZ);
        triangle(g, x, y, dx, dy, 6, 4.2f, 0xFF101010, bounds);
        triangle(g, x, y, dx, dy, 4.6f, 2.8f, 0xFFFFFFFF, bounds);
    }

    private static void triangle(GuiGraphicsExtractor g, float x, float y, float dx, float dy, float length, float wide, int color,
            ScreenRectangle bounds) {
        float backX = x - dx * length * 0.6f, backY = y - dy * length * 0.6f;
        Geometry.triangle(g, x + dx * length, y + dy * length, backX - dy * wide, backY + dx * wide, backX + dy * wide, backY - dx * wide,
                color, bounds);
    }

    private static void coords(GuiGraphicsExtractor g, Font font, float x, float y, float size) {
        var pos = Minecraft.getInstance().player.blockPosition();
        String words = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        int w = font.width(words) + 6;
        int left = Math.max(2, Math.min(g.guiWidth() - w - 2, Math.round(x + size / 2) - w / 2));
        int top = Math.round(y + size) + 2;
        if (top + 11 > g.guiHeight()) top = Math.round(y) - 12;
        g.fill(left, top, left + w, top + 11, 0xA0101820);
        g.text(font, words, left + 3, top + 2, 0xFFFFFFFF);
    }
}
