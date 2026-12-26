package io.github.josuam.milosmap.waypoints;

import java.util.Locale;
import io.github.josuam.milosmap.minimap.MinimapRenderer;
import io.github.josuam.milosmap.Icons;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.feature.Cached;
import io.github.josuam.milosmap.feature.Text;
import io.github.josuam.milosmap.share.Members;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.phys.Vec3;

/**
 * Wegpunkte des aktiven Sets und Todespunkte an Ort und Stelle: eine kleine Raute mit Name und Entfernung, über der Welt
 * gezeichnet. Nur Anzeige, an den Server geht nichts.
 */
final class WorldMarkers {
    /** So viele Marken tragen höchstens eine Schrift (die nächsten); die übrigen sind nur die Raute. */
    private static final int LABELS = 12;

    private record Placed(Marks.Mark mark, float x, float y, double distance) {}

    private static final Cached<List<Marks.Mark>> SHOWN = new Cached<>();

    private WorldMarkers() {}

    private static List<Marks.Mark> shown(String dimension) {
        boolean waypoints = Waypoints.shown() && Waypoints.inWorld(), deaths = Settings.deathsInWorld;
        String active = Waypoints.activeSet();
        return SHOWN.get(() -> {
            List<Marks.Mark> marks = new ArrayList<>();
            if (waypoints) {
                for (Marks.Mark mark : Marks.in(dimension)) {
                    if (!mark.death() && (active == null || mark.set().isEmpty() || active.equals(mark.set()))) marks.add(mark);
                }
            }
            if (deaths) marks.addAll(Marks.deaths(dimension));
            return marks;
        }, dimension, waypoints, deaths, active, Marks.testing(), io.github.josuam.milosmap.ServerRules.revision(), Members.objects().revision(), Members.world(), Members.role(), OwnPointsFeature.revision(), OwnPointsFeature.points());
    }

    static void draw(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        String dimension = Waypoints.dimension();
        if (dimension == null) return;
        List<Marks.Mark> marks = shown(dimension);
        if (marks.isEmpty()) return;
        Camera camera = mc.gameRenderer.mainCamera();
        Vec3 eye = camera.position();
        var forward = camera.forwardVector();
        int width = g.guiWidth(), height = g.guiHeight();
        // Unter der Minimap bliebe von Marken und Schrift nur ein Rest am Rand zu sehen.
        int[] minimap = MinimapRenderer.covered(width, height);
        List<Placed> placed = new ArrayList<>();
        for (Marks.Mark mark : marks) {
            double y = mark.y() == null ? mc.player.getEyeY() : mark.y() + 1.2;
            Vec3 at = new Vec3(mark.x() + 0.5, y, mark.z() + 0.5);
            double dx = at.x - eye.x, dy = at.y - eye.y, dz = at.z - eye.z;
            if (dx * forward.x() + dy * forward.y() + dz * forward.z() < 0.2) continue; // hinter dir
            Vec3 screen = mc.gameRenderer.projectPointToScreen(at);
            float sx = (float) ((screen.x + 1) / 2 * width), sy = (float) ((1 - screen.y) / 2 * height);
            if (sx < -20 || sy < -20 || sx > width + 20 || sy > height + 20) continue;
            if (minimap != null && overlaps(minimap, new int[] {Math.round(sx) - 6, Math.round(sy) - 6, 12, 12})) continue;
            double away = mark.y() == null ? Math.hypot(mark.x() + 0.5 - mc.player.getX(), mark.z() + 0.5 - mc.player.getZ())
                    : mc.player.position().distanceTo(new Vec3(mark.x() + 0.5, mark.y(), mark.z() + 0.5));
            placed.add(new Placed(mark, sx, sy, away));
        }
        placed.sort(Comparator.comparingDouble(Placed::distance));
        // Schrift für die nächsten, und nur, wo sie keine nähere verdeckt.
        List<int[]> taken = new ArrayList<>();
        boolean[] labelled = new boolean[placed.size()];
        Font font = mc.font;
        for (int i = 0; i < placed.size() && taken.size() < LABELS; i++) {
            Placed p = placed.get(i);
            int w = Math.max(font.width(name(p.mark())), font.width(distance(p.distance()))) + 6;
            int[] box = {Math.round(p.x()) - w / 2, Math.round(p.y()) + 7, w, 20};
            if (minimap != null && overlaps(minimap, box) || taken.stream().anyMatch(other -> overlaps(other, box))) continue;
            taken.add(box);
            labelled[i] = true;
        }
        for (int i = placed.size() - 1; i >= 0; i--) marker(g, font, placed.get(i), labelled[i]);
    }

    /** Ob sich zwei Rechtecke {x, y, Breite, Höhe} überdecken. */
    private static boolean overlaps(int[] a, int[] b) {
        return a[0] < b[0] + b[2] && b[0] < a[0] + a[2] && a[1] < b[1] + b[3] && b[1] < a[1] + a[3];
    }

    private static String name(Marks.Mark mark) {
        return Text.plain(mark.name(), 24);
    }

    private static String distance(double blocks) {
        return blocks < 1000 ? Math.round(blocks) + " m" : String.format(Locale.ROOT, "%.1f km", blocks / 1000);
    }

    private static void marker(GuiGraphicsExtractor g, Font font, Placed p, boolean labelled) {
        g.pose().pushMatrix();
        g.pose().translate(p.x(), p.y());
        if (p.mark().death()) {
            g.fill(-6, -6, 6, 6, p.mark().color());
            g.fill(-5, -5, 5, 5, 0xE0202020);
            g.pose().scale(0.75f, 0.75f);
            Icons.draw(g, "grave", -6, -6);
        } else {
            g.pose().rotate((float) (Math.PI / 4));
            g.fill(-4, -4, 4, 4, 0xFF101010);
            g.fill(-3, -3, 3, 3, p.mark().color());
        }
        g.pose().popMatrix();
        if (!labelled) return;
        String name = name(p.mark()), away = distance(p.distance());
        int x = Math.round(p.x()), y = Math.round(p.y()) + 8;
        int w = Math.max(font.width(name), font.width(away)) + 6;
        g.fill(x - w / 2, y - 1, x - w / 2 + w, y + 19, 0x80101418);
        g.text(font, name, x - font.width(name) / 2, y + 1, 0xFFFFFFFF);
        g.text(font, away, x - font.width(away) / 2, y + 10, 0xFFB8C4D0);
    }
}
