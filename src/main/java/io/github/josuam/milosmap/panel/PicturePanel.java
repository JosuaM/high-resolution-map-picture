package io.github.josuam.milosmap.panel;

import static io.github.josuam.milosmap.SidePanel.GAP;
import static io.github.josuam.milosmap.SidePanel.INNER;
import static io.github.josuam.milosmap.SidePanel.PAD;
import static io.github.josuam.milosmap.SidePanel.ROW;
import static io.github.josuam.milosmap.SidePanel.WIDTH;

import io.github.josuam.milosmap.GalleryScreen;
import io.github.josuam.milosmap.GuiStyle;
import io.github.josuam.milosmap.Guide;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.Icons;
import io.github.josuam.milosmap.Previews;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.SidePanel;
import io.github.josuam.milosmap.core.ImageRenderer;
import io.github.josuam.milosmap.core.MapStore;
import io.github.josuam.milosmap.core.Names;
import io.github.josuam.milosmap.core.XaeroImport;
import io.github.josuam.milosmap.share.XaeroUpload;
import io.github.josuam.milosmap.feature.PanelTab;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Zwei Dinge in einem Fenster: nach „Rausrendern“ aus dem Rechtsklick die Einstellungen des Bildes (mit Beispielen zur
 * Dauer), aus den Einstellungen nur die eigenen Bereiche.
 */
public final class PicturePanel extends PanelTab {
    private static final int WHITE = GuiStyle.WHITE, MUTED = GuiStyle.MUTED, BAD = GuiStyle.BAD;

    private SidePanel panel;
    /** The chosen area of the list (it shows its details). */
    private String chosenArea;
    private String newName = "", coords = "", coordsOfSelection = "", heightFrom = "", heightTo = "";
    private Component problem;
    /** Looking this up reads folders, so not on every rebuild: Xaero's maps once per visit. */
    private List<XaeroImport.XaeroMap> xaeroMaps;

    /** Gemessen auf einem Mac (M-Reihe): Bildpunkte je Sekunde, bis du selbst einmal gerendert hast. */
    private static final double MEASURED_RATE = 50_000_000;
    /** Seiten der Beispiele, in Blöcken. */
    private static final int[] EXAMPLES = {100, 500, 1000, 5000};
    private static boolean renderAsked;

    /** Beim nächsten Aufbau stehen die Einstellungen des Bildes da. */
    public static void askRender() { renderAsked = true; }

    public static void askAreas() { renderAsked = false; }

    public PicturePanel() {
        super("picture", "milos_map.panel.picture", "image");
    }

    @Override
    public boolean available() { return MilosMapClient.store() != null; }

    @Override
    public void tick(SidePanel panel) {
        if (fillCoords()) panel.rebuild();
    }

    @Override
    public void released(SidePanel panel) {
        Settings.save();
    }

    @Override
    public void leave(SidePanel panel) {
        // Der Name des Bildes und die Regler: nicht bei jedem Buchstaben auf die Platte.
        Settings.save();
        problem = null;
        xaeroMaps = null;
    }

    @Override
    public void build(SidePanel panel) {
        this.panel = panel;
        if (renderAsked && (Settings.selection != null || MilosMapClient.rendering)) renderSettings();
        else panel.note(SidePanel.text("milos_map.panel.hint"));
        panel.actionIcon("visible", "visible", "milos_map.button.visible_area", panel.screen()::selectVisibleArea, 0, 4);
        panel.actionIcon("clear", "clear", "milos_map.button.clear", () -> { Settings.selection = null; Settings.save(); }, 1, 4);
        panel.actionIcon("gallery", "gallery", "milos_map.button.gallery", () -> Minecraft.getInstance().setScreenAndShow(new GalleryScreen(panel.screen())), 2, 4);
        panel.actionIcon("folder", "folder", "milos_map.button.folder", MilosMapClient::openExportFolder, 3, 4);
        panel.gap(ROW + GAP + 4);
        panel.divider();
        panel.heading("milos_map.panel.areas");
        areas();
    }

    /** Wie lange das Rendern etwa dauert, für die gewählte Auflösung. */
    private void durations() {
        panel.heading("milos_map.panel.duration");
        for (int side : EXAMPLES) {
            ImageRenderer.Request r = new ImageRenderer.Request(0, 0, side - 1, side - 1, Settings.pixelsPerBlock, Settings.shadowStrength,
                    Settings.shadowLength, Settings.lightingOn());
            String time = ImageRenderer.check(r) != null ? SidePanel.text("milos_map.panel.duration_too_large")
                    : "≈ " + time(r.pixelWidth() * (double) r.pixelHeight() / rate());
            panel.note(side + " × " + side + " " + SidePanel.text("milos_map.panel.duration_blocks") + "  " + time, MUTED);
        }
    }

    public static double rate() {
        try {
            double own = Double.parseDouble(Settings.option("render.rate", "0"));
            if (own > 0 && Double.isFinite(own)) return own;
        } catch (NumberFormatException e) {
            // Unlesbar: der gemessene Wert.
        }
        return MEASURED_RATE;
    }

    private static String time(double seconds) {
        if (seconds < 90) return Math.max(1, Math.round(seconds)) + " s";
        if (seconds < 5400) return Math.round(seconds / 60) + " min";
        return String.format(Locale.ROOT, "%.1f h", seconds / 3600);
    }

    private void renderSettings() {
        panel.textBox("milos_map.name", Settings.name, 60, text -> Settings.name = text);
        stepper();
        panel.slider("shadow_strength", () -> SidePanel.text("milos_map.settings.shadow_strength", Settings.shadowStrength == 0 ? SidePanel.text("milos_map.settings.off") : Settings.shadowStrength + " %"),
                Settings.shadowStrength / 100.0, f -> { Settings.shadowStrength = (int) Math.round(f * 20) * 5; });
        panel.slider("shadow_length", () -> SidePanel.text("milos_map.settings.shadow_length", String.format(Locale.ROOT, "%.2f", Settings.shadowLength / 100.0) + "×"),
                (Settings.shadowLength - 10) / 390.0, f -> { Settings.shadowLength = 10 + (int) Math.round(f * 78) * 5; });
        panel.paragraph(this::selectionText, () -> MUTED, 3);
        panel.row("render", PAD, INNER, ROW, (g, left, top, w, hovered) -> {
            boolean on = MilosMapClient.rendering || Settings.selection != null;
            GuiStyle.button(g, left, top, w, ROW, hovered, on);
            panel.label(g, MilosMapClient.rendering ? "stop" : "render", SidePanel.text(MilosMapClient.rendering ? "milos_map.button.cancel" : "milos_map.button.render"),
                    left, top, w, on ? WHITE : 0xFF606060);
        }, at -> {
            if (MilosMapClient.rendering) MilosMapClient.renderCancelled = true;
            else if (Settings.selection != null) MilosMapClient.startRender(panel.screen().request());
        }, null);
        panel.gap(ROW + GAP);
        durations();
        panel.gap(4);
    }

    private String selectionText() {
        if (Settings.selection == null) return SidePanel.text("milos_map.panel.hint");
        ImageRenderer.Request a = panel.screen().request();
        String size = SidePanel.text("milos_map.panel.selection", a.blocksWide(), a.blocksHigh(), a.pixelWidth(), a.pixelHeight(),
                String.format(Locale.ROOT, "%.1f", a.pixelWidth() * (double) a.pixelHeight() / 1_000_000.0));
        return ImageRenderer.check(a) == null ? size : size + " " + SidePanel.text("milos_map.panel.selection_invalid");
    }

    private void stepper() {
        panel.row("resolution", PAD, INNER, ROW, (g, left, at, w, hovered) -> {
            GuiStyle.inset(g, left, at, w, ROW, hovered, false);
            panel.center(g, SidePanel.text("milos_map.panel.pixels", Settings.pixelsPerBlock), left, at + 6, w, WHITE);
        }, null, null);
        panel.icon("less", PAD, "less", "milos_map.panel.less", () -> resolution(-1));
        panel.icon("more", WIDTH - PAD - 20, "more", "milos_map.panel.more", () -> resolution(1));
        panel.gap(ROW + GAP);
    }

    private static void resolution(int step) {
        int[] all = Settings.RESOLUTIONS;
        int at = 0;
        for (int i = 0; i < all.length; i++) if (all[i] == Settings.pixelsPerBlock) at = i;
        Settings.pixelsPerBlock = all[Math.max(0, Math.min(all.length - 1, at + step))];
        Settings.save();
    }

    private void areas() {
        String world = MilosMapClient.worldKey();
        List<Settings.Preset> all;
        synchronized (Settings.class) {
            all = Settings.presets.stream().filter(p -> p.in(world)).toList();
        }
        if (all.isEmpty()) panel.note(SidePanel.text("milos_map.panel.no_areas"));
        for (Settings.Preset p : all) area(p);
        panel.gap(4);
        panel.textBox("milos_map.panel.area_name", newName, 40, t -> newName = t);
        fillCoords();
        panel.textBox("milos_map.areas.coords", coords, 60, t -> coords = t);
        panel.button("save", "save", "milos_map.button.save_preset", this::savePreset, () -> !Names.sanitize(newName).isEmpty() && coords() != null);
        if (problem != null) {
            String words = problem.getString();
            panel.paragraph(() -> words, () -> BAD, Math.max(1, panel.wrap(words, INNER).size()));
        }
        panel.gap(4);
        panel.button("import", "import", XaeroUpload.possible() ? "milos_map.xaero.sync" : "milos_map.xaero.button",
                MilosMapClient::startXaeroImport, null);
        if (xaeroMaps == null) xaeroMaps = MilosMapClient.xaeroMaps();
        List<XaeroImport.XaeroMap> maps = xaeroMaps;
        if (!maps.isEmpty()) {
            String chosen = Settings.xaeroMap.isEmpty() ? SidePanel.text("milos_map.xaero.map_auto") : Settings.xaeroMap;
            panel.button("xaero_map", null, SidePanel.text("milos_map.xaero.map", chosen), () -> {
                int next = 0;
                for (int i = 0; i < maps.size(); i++) if (maps.get(i).name().equals(Settings.xaeroMap)) next = i + 1;
                Settings.xaeroMap = next < maps.size() ? maps.get(next).name() : "";
                Settings.save();
                panel.screen().rebuild();
            });
        }
    }

    private void area(Settings.Preset p) {
        boolean open = p.name().equals(chosenArea);
        panel.row("area:" + p.name(), PAD, INNER - 44, ROW, (g, left, at, w, hovered) -> {
            GuiStyle.inset(g, left, at, w, ROW, hovered, open);
            g.text(panel.font(), panel.font().plainSubstrByWidth(p.name(), w - 10), left + 6, at + 6, WHITE);
        }, at -> {
            chosenArea = p.name();
            heightFrom = p.sliced() ? p.yMin().toString() : "";
            heightTo = p.sliced() ? p.yMax().toString() : "";
            panel.unask();
            panel.screen().usePreset(p);
        }, null);
        panel.row("target:" + p.name(), WIDTH - PAD - 42, 20, ROW, (g, left, at, w, hovered) -> {
            boolean on = Settings.target.equals(p.name());
            GuiStyle.button(g, left, at, w, ROW, hovered || on, true);
            if (on) g.outline(left, at, w, ROW, 0xFFFFE040);
            Icons.draw(g, "target", left + 4, at + 4);
        }, at -> {
            Settings.target = Settings.target.equals(p.name()) ? "" : p.name();
            Settings.save();
            Guide.reset();
        }, "milos_map.areas.target");
        String key = "delete:" + p.name();
        panel.row(key, WIDTH - PAD - 20, 20, ROW, (g, left, at, w, hovered) -> {
            GuiStyle.button(g, left, at, w, ROW, hovered || panel.asked(key), true);
            if (panel.asked(key)) g.outline(left, at, w, ROW, 0xFFFF6060);
            Icons.draw(g, panel.asked(key) ? "check" : "delete", left + 4, at + 4);
        }, at -> {
            // The second click deletes, so one slip does not lose an area.
            if (!panel.secondClick(key)) return;
            problem = null;
            synchronized (Settings.class) {
                int index = Settings.presets.indexOf(p);
                if (index >= 0) Settings.removePreset(index);
            }
            panel.rebuild();
        }, panel.asked(key) ? "milos_map.panel.delete_again" : "milos_map.panel.delete");
        panel.gap(ROW + 2);
        if (!open) return;
        panel.note(Names.label(p.layer()) + " · X " + p.x1() + "…" + p.x2() + " · Z " + p.z1() + "…" + p.z2());
        panel.button("show_area", "view", "milos_map.areas.view", () -> look(p), null);
        if (p.layer().contains("nether")) return;
        // A cross-section between two heights instead of the surface (a base in a cave).
        int half = (INNER - 24) / 2;
        panel.field(panel.box("milos_map.panel.from", heightFrom, 5, panel.x(PAD), half, t -> heightFrom = t));
        panel.field(panel.box("milos_map.panel.to", heightTo, 5, panel.x(PAD + half + 2), half, t -> heightTo = t));
        panel.icon("height", WIDTH - PAD - 20, "check", "milos_map.panel.height_set", () -> height(p));
        panel.gap(ROW + GAP);
        if (p.sliced()) {
            panel.button("surface", "reset", "milos_map.panel.surface", () -> {
                Settings.setPresetRange(p.name(), MilosMapClient.worldKey(), null, null);
                heightFrom = heightTo = "";
                panel.rebuild();
            }, null);
        }
        panel.gap(2);
    }

    private void height(Settings.Preset p) {
        try {
            int a = Math.max(-2048, Math.min(2048, Integer.parseInt(heightFrom.trim()))), b = Math.max(-2048, Math.min(2048, Integer.parseInt(heightTo.trim())));
            Settings.setPresetRange(p.name(), MilosMapClient.worldKey(), Math.min(a, b), Math.max(a, b));
            panel.screen().rebuild();
        } catch (NumberFormatException e) {
            // Nothing sensible typed: the fields stay as they are.
        }
    }

    /** Draws the area as it is in your map right now and opens it in the viewer. */
    private void look(Settings.Preset p) {
        MapStore store = MilosMapClient.store();
        if (store == null) return;
        int blocks = Math.max(Math.abs(p.x2() - p.x1()), Math.abs(p.z2() - p.z1())) + 1;
        var request = new ImageRenderer.Request(p.x1(), p.z1(), p.x2(), p.z2(), Math.max(1, Math.min(16, Previews.SIDE / blocks)),
                Settings.shadowStrength, Settings.shadowLength, Settings.lightingOn());
        Path target = MilosMapClient.exportFolder().resolve(".preview").resolve("current.png");
        Minecraft.getInstance().setScreenAndShow(GalleryScreen.current(panel.screen(), p.name(), store, p.layer(), request, target));
    }

    /** A new rectangle on the map goes into the coordinate field; what you typed there stays otherwise. */
    private boolean fillCoords() {
        int[] s = Settings.selection;
        String now = s == null ? "" : s[0] + " " + s[1] + " " + s[2] + " " + s[3];
        if (now.equals(coordsOfSelection)) return false;
        coordsOfSelection = now;
        coords = now;
        return true;
    }

    private int[] coords() {
        String[] parts = coords.trim().split("[\\s,;]+");
        if (parts.length != 4) return null;
        try {
            int[] a = new int[4];
            for (int i = 0; i < 4; i++) a[i] = Math.max(-30_000_000, Math.min(30_000_000, Integer.parseInt(parts[i])));
            return a;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void savePreset() {
        String name = Names.sanitize(newName);
        int[] a = coords();
        if (name.isEmpty() || a == null) return;
        if (!Settings.putPreset(new Settings.Preset(name, a[0], a[1], a[2], a[3], Settings.pixelsPerBlock, MilosMapClient.viewedLayer(), MilosMapClient.worldKey()))) {
            problem = Component.translatable("milos_map.panel.areas_full", Settings.MAX_PRESETS);
            panel.screen().rebuild();
            return;
        }
        problem = null;
        newName = "";
        chosenArea = name;
        panel.screen().rebuild();
    }
}
