package io.github.josuam.highresmap.drawing;

import io.github.josuam.highresmap.feature.Cached;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.MapView;
import io.github.josuam.highresmap.feature.Requests;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.waypoints.Points;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Zeichnen auf der Karte: freie Striche, Linien und Rechtecke in Farben, für alle mit derselben Karte. Die Werkzeuge stehen
 * links unter der Ebenenwahl; ein Strich wird beim Loslassen gesendet. Löschen: eigene, das Team alle.
 */
public final class DrawingFeature implements Feature {
    private enum Tool { NONE, PEN, LINE, RECT, ERASER }

    /** Ein fertiger Strich: Blöcke {x, z}. */
    record Stroke(String id, String form, int color, int width, List<int[]> points, JsonObject object) {}

    private static final String HIDDEN = "drawingHidden";
    private static final String[] COLORS = {"#ff5555", "#ffaa00", "#ffff55", "#55ff55", "#55ffff", "#5599ff", "#ff55ff", "#ffffff"};
    private static final int BUTTON = 20, STEP = 22, LEFT = 6, TOP = 32, WIDTH = 2, MOST_POINTS = 600, REACH = 6;

    private boolean open, palette;
    private Tool tool = Tool.NONE;
    private int color;
    private MapView shownIn;
    /** Was gerade gezogen wird, in Blöcken. */
    private final List<double[]> current = new ArrayList<>();
    private boolean drawing, erasing;
    /** Gesendet, aber noch nicht vom Server bestätigt: bleibt sichtbar. */
    private final List<Stroke> pending = new ArrayList<>();
    private final Set<String> deleting = new HashSet<>();

    private static boolean allowed() {
        String role = Members.role();
        return "besitzer".equals(role) || "team".equals(role) || "mitglied".equals(role);
    }

    private static boolean hidden() {
        return "on".equals(Settings.option(HIDDEN, "off"));
    }

    /** Wer eine neue Karte öffnet, beginnt ohne Werkzeug. */
    private void look(MapView view) {
        if (view == shownIn) return;
        shownIn = view;
        open = palette = drawing = erasing = false;
        tool = Tool.NONE;
        current.clear();
    }

    // ----- Die Striche -------------------------------------------------------------------------------------------------------

    static Stroke stroke(JsonObject object) {
        try {
            JsonObject data = object.getAsJsonObject("daten");
            List<int[]> points = new ArrayList<>();
            for (JsonElement e : data.getAsJsonArray("punkte")) {
                JsonArray p = e.getAsJsonArray();
                points.add(new int[] {p.get(0).getAsInt(), p.get(1).getAsInt()});
            }
            String colour = data.get("farbe").getAsString();
            int argb = colour.matches("#[0-9a-fA-F]{6}") ? 0xFF000000 | Integer.parseInt(colour.substring(1), 16) : 0xFFFFFFFF;
            return points.isEmpty() ? null : new Stroke(object.get("id").getAsString(), data.get("form").getAsString(), argb,
                    Math.max(1, Math.min(6, data.get("breite").getAsInt())), points, object);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean here(JsonObject object, String dimension) {
        JsonElement world = object.get("welt"), own = object.get("dimension");
        if (own == null || own.isJsonNull() || !own.getAsString().equals(dimension)) return false;
        return world == null || world.isJsonNull() || Objects.equals(world.getAsInt(), Members.world());
    }

    private List<Stroke> strokes(MapView view) {
        String dimension = Points.dimensionOf(view.layer());
        List<Stroke> list = new ArrayList<>();
        if (dimension == null || !allowed()) return list;
        for (Stroke stroke : saved.get(() -> read(dimension), Members.objects().revision(), dimension, Members.world())) {
            if (!deleting.contains(stroke.id)) list.add(stroke);
        }
        for (Stroke stroke : pending) if (here(stroke.object, dimension)) list.add(stroke);
        return list;
    }

    private final Cached<List<Stroke>> saved = new Cached<>();

    private List<Stroke> read(String dimension) {
        List<Stroke> list = new ArrayList<>();
        for (JsonObject object : Members.objects().of("drawing")) {
            if (!here(object, dimension)) continue;
            Stroke stroke = stroke(object);
            if (stroke != null) list.add(stroke);
        }
        return list;
    }

    /** Ob etwas von diesen Punkten im Bild liegen kann. */
    private static boolean visible(MapView view, List<int[]> points) {
        int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
        for (int[] p : points) {
            left = Math.min(left, p[0]);
            right = Math.max(right, p[0]);
            top = Math.min(top, p[1]);
            bottom = Math.max(bottom, p[1]);
        }
        return view.screenX(right + 1) >= 0 && view.screenX(left) <= view.width() && view.screenZ(bottom + 1) >= 0 && view.screenZ(top) <= view.height();
    }

    /** Die Ecken in Bildpunkten, bei Rechtecken rundherum. Punkte, die weniger als zwei Bildpunkte weiter liegen, braucht niemand. */
    private static List<double[]> corners(MapView view, String form, List<int[]> points) {
        List<int[]> blocks = points;
        if (form.equals("rechteck") && points.size() == 2) {
            int[] a = points.get(0), b = points.get(1);
            blocks = List.of(a, new int[] {b[0], a[1]}, b, new int[] {a[0], b[1]}, a);
        }
        List<double[]> screen = new ArrayList<>(blocks.size());
        double[] last = null;
        for (int i = 0; i < blocks.size(); i++) {
            int[] p = blocks.get(i);
            double x = view.screenX(p[0] + 0.5), y = view.screenZ(p[1] + 0.5);
            if (last != null && i < blocks.size() - 1 && Math.abs(x - last[0]) < 2 && Math.abs(y - last[1]) < 2) continue;
            screen.add(last = new double[] {x, y});
        }
        return screen;
    }

    private static void path(GuiGraphicsExtractor g, MapView view, List<double[]> path, int width, int color) {
        if (path.size() == 1) segment(g, view, path.get(0), path.get(0), width, color);
        for (int i = 1; i < path.size(); i++) segment(g, view, path.get(i - 1), path.get(i), width, color);
    }

    public static void segment(GuiGraphicsExtractor g, MapView view, double[] a, double[] b, int width, int color) {
        if (a[0] < 0 && b[0] < 0 || a[1] < 0 && b[1] < 0 || a[0] > view.width() && b[0] > view.width()
                || a[1] > view.height() && b[1] > view.height()) return;
        double dx = b[0] - a[0], dy = b[1] - a[1];
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate((float) a[0], (float) a[1]);
        pose.rotate((float) Math.atan2(dy, dx));
        int length = (int) Math.round(Math.hypot(dx, dy));
        g.fill(0, -width / 2, length + 1, -width / 2 + width, color);
        pose.popMatrix();
    }

    @Override
    public void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        look(view);
        if (hidden() && tool == Tool.NONE) return;
        for (Stroke s : strokes(view)) if (visible(view, s.points)) path(g, view, corners(view, s.form, s.points), s.width, s.color);
        if (drawing && !current.isEmpty()) path(g, view, corners(view, form(), blocks()), WIDTH, argb(color));
    }

    // ----- Die Werkzeuge -----------------------------------------------------------------------------------------------------

    private static int argb(int index) {
        return 0xFF000000 | Integer.parseInt(COLORS[index].substring(1), 16);
    }

    private static final String[] NAMES = {"close", "pen", "line", "rect", "eraser", "color", "hide"};

    private int buttons() {
        return open ? NAMES.length : 1;
    }

    /** Welcher Knopf unter dem Zeiger liegt, {@code -1} keiner. */
    private int button(double x, double y) {
        if (!allowed() || x < LEFT || x >= LEFT + BUTTON || y < TOP) return -1;
        int index = (int) ((y - TOP) / STEP);
        return index < buttons() && (y - TOP) % STEP < BUTTON ? index : -1;
    }

    private int swatch(double x, double y) {
        if (!palette) return -1;
        int top = TOP + 5 * STEP, from = LEFT + BUTTON + 4;
        if (y < top || y >= top + BUTTON || x < from) return -1;
        int index = (int) ((x - from) / 16);
        return index < COLORS.length && (x - from) % 16 < 14 ? index : -1;
    }

    @Override
    public void drawOver(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        look(view);
        if (!allowed()) return;
        int over = button(mouseX, mouseY);
        for (int i = 0; i < buttons(); i++) {
            int y = TOP + i * STEP;
            boolean chosen = open && i >= 1 && i <= 4 && tool.ordinal() == i;
            String symbol = !open ? "edit" : switch (i) {
                case 0 -> "clear";
                case 1 -> "edit";
                case 2 -> "line";
                case 3 -> "rect";
                case 4 -> "eraser";
                case 5 -> "";
                default -> hidden() ? "hide" : "view";
            };
            if (symbol.isEmpty()) {
                GuiStyle.button(g, LEFT, y, BUTTON, BUTTON, over == i || palette, true);
                g.fill(LEFT + 5, y + 5, LEFT + 15, y + 15, argb(color));
            } else GuiStyle.iconButton(g, LEFT, y, symbol, over == i, chosen);
        }
        if (palette) {
            for (int i = 0; i < COLORS.length; i++) {
                int x = LEFT + BUTTON + 4 + i * 16, y = TOP + 5 * STEP + 3;
                g.fill(x - 1, y - 1, x + 15, y + 15, i == color ? 0xFFFFFFFF : 0xFF000000);
                g.fill(x + 1, y + 1, x + 13, y + 13, argb(i));
            }
        }
        if (over >= 0 && !(palette && over == 5)) {
            String name = !open ? "start" : over == 6 ? hidden() ? "show" : "hide" : NAMES[over];
            GuiStyle.tooltip(g, view.font(), Component.translatable("hrmp_drawing." + name).getString(),
                    mouseX + 10, mouseY - 6, view.width(), view.height());
        }
    }

    private void press(int index) {
        if (!open) {
            open = true;
            tool = Tool.PEN;
            return;
        }
        boolean was = palette;
        palette = false;
        switch (index) {
            case 0 -> {
                open = false;
                tool = Tool.NONE;
            }
            case 1 -> tool = Tool.PEN;
            case 2 -> tool = Tool.LINE;
            case 3 -> tool = Tool.RECT;
            case 4 -> tool = Tool.ERASER;
            case 5 -> palette = !was;
            default -> Settings.setOption(HIDDEN, hidden() ? null : "on");
        }
    }

    // ----- Maus und Tasten ---------------------------------------------------------------------------------------------------

    @Override
    public boolean mousePressed(MapView view, MouseButtonEvent event) {
        look(view);
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
        int swatch = swatch(event.x(), event.y());
        if (swatch >= 0) {
            GuiStyle.clickSound();
            color = swatch;
            palette = false;
            if (tool == Tool.ERASER) tool = Tool.PEN;
            return true;
        }
        int button = button(event.x(), event.y());
        if (button >= 0) {
            GuiStyle.clickSound();
            press(button);
            return true;
        }
        if (tool == Tool.NONE || Points.dimensionOf(view.layer()) == null) return false;
        palette = false;
        if (tool == Tool.ERASER) {
            erasing = true;
            erase(view, event.x(), event.y());
        } else {
            drawing = true;
            current.clear();
            current.add(new double[] {view.blockX(event.x()), view.blockZ(event.y())});
        }
        return true;
    }

    @Override
    public void mouseDragged(MapView view, MouseButtonEvent event) {
        if (erasing) erase(view, event.x(), event.y());
        if (!drawing || current.isEmpty()) return;
        double[] to = {view.blockX(event.x()), view.blockZ(event.y())};
        double[] last = current.get(current.size() - 1);
        if (tool != Tool.PEN && current.size() > 1) current.set(current.size() - 1, to);
        else if (tool != Tool.PEN || Math.hypot(view.screenX(to[0]) - view.screenX(last[0]), view.screenZ(to[1]) - view.screenZ(last[1])) >= 2)
            current.add(to);
    }

    @Override
    public void mouseReleased(MapView view, MouseButtonEvent event) {
        erasing = false;
        if (!drawing) return;
        drawing = false;
        String dimension = Points.dimensionOf(view.layer());
        List<int[]> points = blocks();
        String form = form();
        current.clear();
        // Eine Linie oder ein Rechteck ohne Ausdehnung war nur ein Klick.
        if (dimension == null || points.isEmpty() || !form.equals("freihand") && points.size() != 2) return;
        send(dimension, form, points);
    }

    private String form() {
        return switch (tool) {
            case LINE -> "linie";
            case RECT -> "rechteck";
            default -> "freihand";
        };
    }

    /** Die gezogenen Stellen als Blöcke, ohne Wiederholungen und höchstens so viele, wie ein Strich tragen soll. */
    private List<int[]> blocks() {
        List<int[]> points = new ArrayList<>();
        int step = Math.max(1, (current.size() + MOST_POINTS - 1) / MOST_POINTS);
        for (int i = 0; i < current.size(); i++) {
            if (i % step != 0 && i != current.size() - 1) continue;
            int x = (int) Math.floor(current.get(i)[0]), z = (int) Math.floor(current.get(i)[1]);
            if (points.isEmpty() || points.get(points.size() - 1)[0] != x || points.get(points.size() - 1)[1] != z) points.add(new int[] {x, z});
        }
        return points;
    }

    private void send(String dimension, String form, List<int[]> points) {
        JsonObject data = new JsonObject();
        Integer world = Members.world();
        if (world != null) data.addProperty("welt", world);
        data.addProperty("dimension", dimension);
        data.addProperty("form", form);
        data.addProperty("farbe", COLORS[color].toLowerCase(Locale.ROOT));
        data.addProperty("breite", WIDTH);
        JsonArray list = new JsonArray();
        for (int[] p : points) {
            JsonArray pair = new JsonArray();
            pair.add(p[0]);
            pair.add(p[1]);
            list.add(pair);
        }
        data.add("punkte", list);
        JsonObject preview = new JsonObject();
        preview.addProperty("dimension", dimension);
        if (world != null) preview.addProperty("welt", world);
        Stroke waiting = new Stroke("", form, argb(color), WIDTH, points, preview);
        pending.add(waiting);
        JsonObject request = Requests.request("anlegen", "drawing");
        request.add("daten", data);
        Requests.send(request, answer -> pending.remove(waiting), problem -> {
            pending.remove(waiting);
            say(problem);
        });
    }

    private void erase(MapView view, double x, double y) {
        String role = Members.role();
        boolean team = "besitzer".equals(role) || "team".equals(role);
        String me = Minecraft.getInstance().getUser().getProfileId().toString().replace("-", "");
        for (Stroke s : strokes(view)) {
            if (s.id.isEmpty() || !team && !owner(s.object).equals(me) || !touches(corners(view, s.form, s.points), x, y)) continue;
            deleting.add(s.id);
            Requests.send(Requests.request("loeschen", "drawing", s.object), answer -> deleting.remove(s.id), problem -> {
                deleting.remove(s.id);
                say(problem);
            });
        }
    }

    private static String owner(JsonObject object) {
        try {
            return object.getAsJsonObject("erstelltVon").get("id").getAsString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static boolean touches(List<double[]> path, double x, double y) {
        for (int i = 0; i < path.size(); i++) {
            double[] a = path.get(i), b = path.get(Math.min(path.size() - 1, i + 1));
            double dx = b[0] - a[0], dy = b[1] - a[1], length = dx * dx + dy * dy;
            double t = length == 0 ? 0 : Math.max(0, Math.min(1, ((x - a[0]) * dx + (y - a[1]) * dy) / length));
            if (Math.hypot(x - a[0] - t * dx, y - a[1] - t * dy) <= REACH) return true;
        }
        return false;
    }

    private static void say(Component problem) {
        HighResMapClient.chat(HighResMapClient.prefixed(problem.copy().withStyle(net.minecraft.ChatFormatting.RED)));
    }

    @Override
    public boolean keyPressed(MapView view, KeyEvent event) {
        look(view);
        if (!open || event.key() != InputConstants.KEY_ESCAPE) return false;
        open = palette = drawing = erasing = false;
        tool = Tool.NONE;
        current.clear();
        return true;
    }

    @Override
    public void disconnected() {
        pending.clear();
        deleting.clear();
    }
}
