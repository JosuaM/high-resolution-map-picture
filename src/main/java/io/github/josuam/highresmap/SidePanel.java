package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.core.Worlds;
import io.github.josuam.highresmap.core.XaeroImport;
import io.github.josuam.highresmap.share.Diagnostics;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.ShareConfig;
import io.github.josuam.highresmap.share.ShareScreen;
import io.github.josuam.highresmap.share.core.Line;
import io.github.josuam.highresmap.share.core.Maps;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * One floating Minecraft-style window of the map screen, opened by the icons at the top. Your own areas are part of
 * {@link Section#PICTURE}; the live areas of the server are part of {@link Section#SHARE}.
 */
final class SidePanel {
    enum Section { PICTURE, SHARE, SETTINGS }

    static final int WIDTH = 220;
    private static final int MARGIN = 8, TOP = 34, HEADER = 24, ROW = 20, GAP = 3, PAD = 7, INNER = WIDTH - 2 * PAD;
    private static final int WHITE = GuiStyle.WHITE, MUTED = GuiStyle.MUTED, GOOD = GuiStyle.GOOD, BAD = GuiStyle.BAD;

    @FunctionalInterface
    private interface Painter {
        void paint(GuiGraphicsExtractor g, int x, int y, int w, boolean hovered);
    }

    /** One thing in the panel. {@code press} gets where it was hit, from 0 (left) to 1 (right); sliders are also dragged. */
    private record Element(String id, int x, int y, int w, int h, Painter painter, DoubleConsumer press, boolean drag, String tip) {}

    private record Field(EditBox box, int y) {}

    private final MapScreen screen;
    private final Font font = Minecraft.getInstance().font;
    Section section;
    /** The elements that scroll, and those that always stay (the close cross of the window). */
    private final List<Element> content = new ArrayList<>(), fixed = new ArrayList<>();
    private final List<Field> fields = new ArrayList<>();
    private int y, scroll, height;
    private Element dragged;

    /** The chosen area of the list (it shows its details), and what waits for a second click. */
    private String chosenArea, confirm = "";
    /** Whether the list of maps to look at is open under its button. */
    private boolean mapPickOpen;
    private String newName = "", coords = "", coordsOfSelection = "", heightFrom = "", heightTo = "", line = "";
    private Component problem;
    private Component reportStatus;
    /** Looking this up reads folders, so not on every rebuild: Xaero's maps once per visit. */
    private List<XaeroImport.XaeroMap> xaeroMaps;
    /**
     * Heights on the sliders that do not apply yet: they do when the slider is let go (or the section is left), because every
     * pair of heights the map sees gets a layer of its own.
     */
    private Integer pendingFrom, pendingTo;

    SidePanel(MapScreen screen) {
        this.screen = screen;
    }

    // ----- Layout ----------------------------------------------------------------------------------------------------------

    void show(Section next) {
        leave();
        section = next;
        scroll = 0;
        confirm = "";
        mapPickOpen = false;
        problem = null;
        xaeroMaps = null;
        screen.rebuild();
    }

    /** What applies only now that the section is left or the map is closed. */
    void leave() {
        applyHeights();
    }

    private void applyHeights() {
        if (pendingFrom == null && pendingTo == null) return;
        if (ceiling()) {
            if (pendingTo != null) Settings.netherY = pendingTo;
            if (pendingFrom != null) Settings.netherFrom = Math.min(pendingFrom, Settings.netherY - 1);
        } else {
            if (pendingTo != null) Settings.sliceTo = pendingTo;
            if (pendingFrom != null) Settings.sliceFrom = Math.min(pendingFrom, Settings.sliceTo - 1);
            if (Settings.sliceTo <= Settings.sliceFrom) Settings.sliceTo = Settings.sliceFrom + 1;
        }
        pendingFrom = pendingTo = null;
        HighResMapClient.pickedLayer = null;
        Settings.save();
    }

    private static boolean ceiling() {
        var level = Minecraft.getInstance().level;
        return level != null && level.dimensionType().hasCeiling();
    }

    private int left() {
        return Math.max(4, screen.width - WIDTH - MARGIN);
    }

    private int x(int offset) {
        return left() + offset;
    }

    private int viewHeight() {
        return height - HEADER;
    }

    /** Builds what belongs to the current section; called whenever the screen is (re)built. */
    void build(int screenHeight) {
        height = Math.max(120, screenHeight - TOP - MARGIN);
        content.clear();
        fixed.clear();
        fields.clear();
        dragged = null;
        y = 0;
        if (section == null) return;
        switch (section) {
            case PICTURE -> picture();
            case SHARE -> share();
            case SETTINGS -> settings();
        }
        fixed.add(icon("panel_close", x(WIDTH - PAD - 20), TOP + 2, "clear", "high_resolution_map_picture.panel.close", () -> show(null)));
        scroll = Math.max(0, Math.min(scroll, y - viewHeight()));
        placeFields();
    }

    // ----- Picture and your own areas --------------------------------------------------------------------------------------

    private void picture() {
        textBox("high_resolution_map_picture.name", Settings.name, 60, text -> { Settings.name = text; Settings.save(); });
        stepper();
        slider("shadow_strength", () -> text("high_resolution_map_picture.settings.shadow_strength", Settings.shadowStrength == 0 ? text("high_resolution_map_picture.settings.off") : Settings.shadowStrength + " %"),
                Settings.shadowStrength / 100.0, f -> { Settings.shadowStrength = (int) Math.round(f * 20) * 5; Settings.save(); });
        slider("shadow_length", () -> text("high_resolution_map_picture.settings.shadow_length", String.format(Locale.ROOT, "%.2f", Settings.shadowLength / 100.0) + "×"),
                (Settings.shadowLength - 10) / 390.0, f -> { Settings.shadowLength = 10 + (int) Math.round(f * 78) * 5; Settings.save(); });
        paragraph(this::selectionText, () -> MUTED, 3);
        content.add(new Element("render", x(PAD), y, INNER, ROW, (g, left, top, w, hovered) -> {
            boolean on = HighResMapClient.rendering || Settings.selection != null;
            GuiStyle.button(g, left, top, w, ROW, hovered, on);
            label(g, HighResMapClient.rendering ? "stop" : "render", text(HighResMapClient.rendering ? "high_resolution_map_picture.button.cancel" : "high_resolution_map_picture.button.render"),
                    left, top, w, on ? WHITE : 0xFF606060);
        }, at -> {
            if (HighResMapClient.rendering) HighResMapClient.renderCancelled = true;
            else if (Settings.selection != null) HighResMapClient.startRender(screen.request());
        }, false, null));
        y += ROW + GAP;
        actionIcon("visible", "visible", "high_resolution_map_picture.button.visible_area", screen::selectVisibleArea, 0, 4);
        actionIcon("clear", "clear", "high_resolution_map_picture.button.clear", () -> { Settings.selection = null; Settings.save(); }, 1, 4);
        actionIcon("gallery", "gallery", "high_resolution_map_picture.button.gallery", () -> Minecraft.getInstance().setScreenAndShow(new GalleryScreen(screen)), 2, 4);
        actionIcon("folder", "folder", "high_resolution_map_picture.button.folder", HighResMapClient::openExportFolder, 3, 4);
        y += ROW + GAP + 4;
        divider();
        heading("high_resolution_map_picture.panel.areas");
        areas();
    }

    private String selectionText() {
        if (Settings.selection == null) return text("high_resolution_map_picture.screen.hint");
        ImageRenderer.Request a = screen.request();
        String size = text("high_resolution_map_picture.panel.selection", a.blocksWide(), a.blocksHigh(), a.pixelWidth(), a.pixelHeight(),
                String.format(Locale.ROOT, "%.1f", a.pixelWidth() * (double) a.pixelHeight() / 1_000_000.0));
        return ImageRenderer.check(a) == null ? size : size + " " + text("high_resolution_map_picture.panel.selection_invalid");
    }

    private void stepper() {
        int top = y;
        content.add(new Element("resolution", x(PAD), top, INNER, ROW, (g, left, at, w, hovered) -> {
            GuiStyle.inset(g, left, at, w, ROW, hovered, false);
            center(g, text("high_resolution_map_picture.panel.pixels", Settings.pixelsPerBlock), left, at + 6, w, WHITE);
        }, null, false, null));
        content.add(icon("less", x(PAD), top, "less", "high_resolution_map_picture.panel.less", () -> resolution(-1)));
        content.add(icon("more", x(WIDTH - PAD - 20), top, "more", "high_resolution_map_picture.panel.more", () -> resolution(1)));
        y += ROW + GAP;
    }

    private static void resolution(int step) {
        int[] all = Settings.RESOLUTIONS;
        int at = 0;
        for (int i = 0; i < all.length; i++) if (all[i] == Settings.pixelsPerBlock) at = i;
        Settings.pixelsPerBlock = all[Math.max(0, Math.min(all.length - 1, at + step))];
        Settings.save();
    }

    private void areas() {
        String world = HighResMapClient.worldKey();
        List<Settings.Preset> all;
        synchronized (Settings.class) {
            all = Settings.presets.stream().filter(p -> p.in(world)).toList();
        }
        if (all.isEmpty()) note(text("high_resolution_map_picture.panel.no_areas"));
        for (Settings.Preset p : all) area(p);
        y += 4;
        textBox("high_resolution_map_picture.panel.area_name", newName, 40, t -> newName = t);
        fillCoords();
        textBox("high_resolution_map_picture.areas.coords", coords, 60, t -> coords = t);
        button("save", "save", "high_resolution_map_picture.button.save_preset", this::savePreset, () -> !Names.sanitize(newName).isEmpty() && coords() != null);
        if (problem != null) {
            String words = problem.getString();
            paragraph(() -> words, () -> BAD, Math.max(1, wrap(words, INNER).size()));
        }
        y += 4;
        button("import", "import", "high_resolution_map_picture.xaero.button", HighResMapClient::startXaeroImport, null);
        if (xaeroMaps == null) xaeroMaps = HighResMapClient.xaeroMaps();
        List<XaeroImport.XaeroMap> maps = xaeroMaps;
        if (!maps.isEmpty()) {
            String chosen = Settings.xaeroMap.isEmpty() ? text("high_resolution_map_picture.xaero.map_auto") : Settings.xaeroMap;
            button("xaero_map", null, text("high_resolution_map_picture.xaero.map", chosen), () -> {
                int next = 0;
                for (int i = 0; i < maps.size(); i++) if (maps.get(i).name().equals(Settings.xaeroMap)) next = i + 1;
                Settings.xaeroMap = next < maps.size() ? maps.get(next).name() : "";
                Settings.save();
                screen.rebuild();
            });
        }
    }

    private void area(Settings.Preset p) {
        boolean open = p.name().equals(chosenArea);
        int top = y;
        content.add(new Element("area:" + p.name(), x(PAD), top, INNER - 44, ROW, (g, left, at, w, hovered) -> {
            GuiStyle.inset(g, left, at, w, ROW, hovered, open);
            g.text(font, font.plainSubstrByWidth(p.name(), w - 10), left + 6, at + 6, WHITE);
        }, at -> {
            chosenArea = p.name();
            heightFrom = p.sliced() ? p.yMin().toString() : "";
            heightTo = p.sliced() ? p.yMax().toString() : "";
            confirm = "";
            screen.usePreset(p);
        }, false, null));
        content.add(new Element("target:" + p.name(), x(WIDTH - PAD - 42), top, 20, ROW, (g, left, at, w, hovered) -> {
            boolean on = Settings.target.equals(p.name());
            GuiStyle.button(g, left, at, w, ROW, hovered || on, true);
            if (on) g.outline(left, at, w, ROW, 0xFFFFE040);
            Icons.draw(g, "target", left + 4, at + 4);
        }, at -> {
            Settings.target = Settings.target.equals(p.name()) ? "" : p.name();
            Settings.save();
            Guide.reset();
        }, false, "high_resolution_map_picture.areas.target"));
        String key = "delete:" + p.name();
        content.add(new Element(key, x(WIDTH - PAD - 20), top, 20, ROW, (g, left, at, w, hovered) -> {
            GuiStyle.button(g, left, at, w, ROW, hovered || confirm.equals(key), true);
            if (confirm.equals(key)) g.outline(left, at, w, ROW, 0xFFFF6060);
            Icons.draw(g, confirm.equals(key) ? "check" : "delete", left + 4, at + 4);
        }, at -> {
            // The second click deletes, so one slip does not lose an area.
            if (!confirm.equals(key)) { confirm = key; return; }
            confirm = "";
            problem = null;
            synchronized (Settings.class) {
                int index = Settings.presets.indexOf(p);
                if (index >= 0) Settings.removePreset(index);
            }
            screen.rebuild();
        }, false, confirm.equals(key) ? "high_resolution_map_picture.panel.delete_again" : "high_resolution_map_picture.panel.delete"));
        y += ROW + 2;
        if (!open) return;
        note(Names.label(p.layer()) + " · X " + p.x1() + "…" + p.x2() + " · Z " + p.z1() + "…" + p.z2());
        button("show_area", "view", "high_resolution_map_picture.areas.view", () -> look(p), null);
        if (p.layer().contains("nether")) return;
        // A cross-section between two heights instead of the surface (a base in a cave).
        int fieldsAt = y;
        int half = (INNER - 24) / 2;
        fields.add(new Field(box("high_resolution_map_picture.panel.from", heightFrom, 5, x(PAD), half, t -> heightFrom = t), fieldsAt));
        fields.add(new Field(box("high_resolution_map_picture.panel.to", heightTo, 5, x(PAD + half + 2), half, t -> heightTo = t), fieldsAt));
        content.add(icon("height", x(WIDTH - PAD - 20), fieldsAt, "check", "high_resolution_map_picture.panel.height_set", () -> height(p)));
        y += ROW + GAP;
        if (p.sliced()) {
            button("surface", "reset", "high_resolution_map_picture.panel.surface", () -> {
                Settings.setPresetRange(p.name(), HighResMapClient.worldKey(), null, null);
                heightFrom = heightTo = "";
                screen.rebuild();
            }, null);
        }
        y += 2;
    }

    private void height(Settings.Preset p) {
        try {
            int a = Math.max(-2048, Math.min(2048, Integer.parseInt(heightFrom.trim()))), b = Math.max(-2048, Math.min(2048, Integer.parseInt(heightTo.trim())));
            Settings.setPresetRange(p.name(), HighResMapClient.worldKey(), Math.min(a, b), Math.max(a, b));
            screen.rebuild();
        } catch (NumberFormatException e) {
            // Nothing sensible typed: the fields stay as they are.
        }
    }

    /** Draws the area as it is in your map right now and opens it in the viewer. */
    private void look(Settings.Preset p) {
        MapStore store = HighResMapClient.store();
        if (store == null) return;
        int blocks = Math.max(Math.abs(p.x2() - p.x1()), Math.abs(p.z2() - p.z1())) + 1;
        var request = new ImageRenderer.Request(p.x1(), p.z1(), p.x2(), p.z2(), Math.max(1, Math.min(16, Previews.SIDE / blocks)),
                Settings.shadowStrength, Settings.shadowLength, Settings.lightingOn());
        Path target = HighResMapClient.exportFolder().resolve(".preview").resolve("current.png");
        Minecraft.getInstance().setScreenAndShow(GalleryScreen.current(screen, p.name(), store, p.layer(), request, target));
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
        if (!Settings.putPreset(new Settings.Preset(name, a[0], a[1], a[2], a[3], Settings.pixelsPerBlock, HighResMapClient.viewedLayer(), HighResMapClient.worldKey()))) {
            problem = Component.translatable("high_resolution_map_picture.panel.areas_full", Settings.MAX_PRESETS);
            screen.rebuild();
            return;
        }
        problem = null;
        newName = "";
        chosenArea = name;
        screen.rebuild();
    }

    // ----- Live areas and sharing ------------------------------------------------------------------------------------------

    private void share() {
        paragraph(() -> (problem != null ? problem : ShareClient.status()).getString(), () -> problem != null ? BAD : ShareClient.working() ? GOOD : 0xFFE0D0A0, 5);
        Maps.Entry active = ShareClient.activeMap();
        if (active != null) note(text("high_resolution_map_picture.panel.map", active.name()));
        List<Maps.Entry> maps = ShareClient.maps();
        if (maps.size() > 1) {
            String pick = ShareConfig.mapPick;
            String chosen = pick.isEmpty() ? text("high_resolution_map_picture.panel.map_auto")
                    : maps.stream().filter(e -> e.id().equals(pick)).findFirst().map(Maps.Entry::name).orElse(pick);
            button("map_pick", null, text("high_resolution_map_picture.panel.map", chosen), () -> mapPickOpen = !mapPickOpen, null);
            if (mapPickOpen) {
                mapPickRow("", text("high_resolution_map_picture.panel.map_auto"), pick.isEmpty());
                for (Maps.Entry e : maps) mapPickRow(e.id(), e.name(), pick.equals(e.id()));
            }
        }
        toggle("map", "high_resolution_map_picture.panel.map_on", () -> Settings.view, () -> {
            HighResMapClient.setView(false, false);
            screen.onClose();
        }, "high_resolution_map_picture.panel.map_on_tip");
        if (Minecraft.getInstance().getCurrentServer() != null) {
            toggle("own_world", "high_resolution_map_picture.panel.own_world", () -> HighResMapClient.worldKey().startsWith(Worlds.OTHER), () -> {
                HighResMapClient.chooseWorld(!HighResMapClient.worldKey().startsWith(Worlds.OTHER));
                screen.onClose();
            }, "high_resolution_map_picture.panel.own_world_tip");
        }
        y += 2;
        divider();
        heading("high_resolution_map_picture.panel.server_areas");
        liveAreas();
        divider();
        Line saved = Line.parse(ShareConfig.line);
        EditBox field = box("high_resolution_map_picture.share.field", line, 512, x(PAD), INNER, t -> line = t);
        ShareScreen.hideKey(field);
        field.setHint(saved == null ? Component.translatable("high_resolution_map_picture.share.field.empty")
                : Component.translatable("high_resolution_map_picture.share.field.saved", saved.label()));
        fields.add(new Field(field, y));
        y += ROW + GAP;
        content.add(new Element("connect", x(PAD), y, INNER, ROW, (g, left, top, w, hovered) -> {
            GuiStyle.button(g, left, top, w, ROW, hovered, true);
            label(g, ShareConfig.enabled ? "clear" : "share", text(ShareConfig.enabled ? "high_resolution_map_picture.share.on" : "high_resolution_map_picture.share.off"), left, top, w, WHITE);
        }, at -> {
            problem = ShareClient.share(!ShareConfig.enabled, line.isBlank() ? null : line);
            if (problem == null && ShareConfig.enabled) line = "";
            screen.rebuild();
        }, false, null));
        y += ROW + GAP;
        halfToggle("position", "high_resolution_map_picture.panel.position", () -> ShareConfig.position, () -> ShareClient.showPosition(!ShareConfig.position), false);
        halfButton("tempo", null, text("high_resolution_map_picture.panel.tempo", text("high_resolution_map_picture.panel.tempo." + ShareConfig.tempo)), ShareClient::cycleTempo, null, true);
        y += ROW + GAP;
        note(text("high_resolution_map_picture.panel.share_hint"));
        confirmed("reset_share", "reset", "high_resolution_map_picture.panel.reset_share", () -> {
            line = "";
            HighResMapClient.reset();
        });
    }

    /** The areas the map server has given for this world. Clicking one centres the map on it. */
    private void liveAreas() {
        io.github.josuam.highresmap.share.core.Worlds.World world = ShareClient.currentMapWorld();
        if (world == null || world.areas().isEmpty()) {
            note(text("high_resolution_map_picture.panel.no_server_areas"));
            return;
        }
        for (io.github.josuam.highresmap.share.core.Worlds.Area area : world.areas()) {
            String name = (area.name().isEmpty() ? area.dimension() : area.name()) + " · " + area.dimension();
            content.add(new Element("live_area:" + area.name() + ":" + area.x1() + ":" + area.z1(), x(PAD), y, INNER, ROW, (g, left, top, w, hovered) -> {
                GuiStyle.inset(g, left, top, w, ROW, hovered, false);
                g.text(font, font.plainSubstrByWidth(name, w - 12), left + 6, top + 6, hovered ? WHITE : MUTED);
            }, at -> screen.useLiveArea(area), false, "high_resolution_map_picture.panel.live_area_tip"));
            y += ROW + 2;
        }
    }

    /** One row of the open map picker: "" is the automatic choice, a map id picks that map. */
    private void mapPickRow(String id, String name, boolean chosen) {
        content.add(new Element("map_pick_" + id, x(PAD + 8), y, INNER - 8, ROW, (g, left, top, w, hovered) -> {
            GuiStyle.inset(g, left, top, w, ROW, hovered, chosen);
            center(g, font.plainSubstrByWidth(name, w - 8), left, top + 6, w, chosen ? WHITE : MUTED);
        }, f -> {
            mapPickOpen = false;
            if (!ShareConfig.mapPick.equals(id)) {
                ShareClient.pickMap(id);
                screen.rebuild();
            }
        }, false, null));
        y += ROW + GAP;
    }

    // ----- Settings, including the height layers ----------------------------------------------------------------------------

    private void settings() {
        toggle("light", "high_resolution_map_picture.panel.light", () -> Settings.lighting, () -> { Settings.lighting = !Settings.lighting; Settings.save(); },
                "high_resolution_map_picture.panel.light_tip");
        toggle("hud", "high_resolution_map_picture.panel.hud", () -> Settings.hud, () -> { Settings.hud = !Settings.hud; Settings.save(); },
                "high_resolution_map_picture.panel.hud_tip");
        toggle("network", "high_resolution_map_picture.panel.network", () -> Settings.network, () -> { Settings.network = !Settings.network; Settings.save(); },
                "high_resolution_map_picture.panel.network_tip");
        toggle("messung", "high_resolution_map_picture.panel.messung", () -> Settings.messung, () -> { Settings.messung = !Settings.messung; Settings.save(); },
                "high_resolution_map_picture.panel.messung_tip");
        y += 4;
        divider();
        heading("high_resolution_map_picture.panel.layers");
        boolean ceiling = ceiling();
        // Where you are: the roof or what is below it; without a ceiling the surface or a slice between two heights.
        boolean lower = ceiling ? !Settings.netherRoof : Settings.slice;
        half("upper", x(PAD), ceiling ? "high_resolution_map_picture.panel.roof" : "high_resolution_map_picture.panel.surface_view",
                ceiling ? Settings.netherRoof : !Settings.slice, () -> choose(ceiling, false));
        half("lower", x(PAD + INNER / 2 + 1), ceiling ? "high_resolution_map_picture.panel.below" : "high_resolution_map_picture.panel.slice",
                lower, () -> choose(ceiling, true));
        y += ROW + GAP;
        if (lower) {
            var level = Minecraft.getInstance().level;
            int bottom = ceiling || level == null ? 0 : level.getMinY();
            int top = ceiling || level == null ? 127 : level.getMinY() + level.getHeight() - 1;
            heightSlider("nether_y", "high_resolution_map_picture.panel.height_to", () -> pendingTo != null ? pendingTo : ceiling ? Settings.netherY : Settings.sliceTo,
                    bottom + 5, top, v -> pendingTo = v);
            heightSlider("height_from", "high_resolution_map_picture.panel.height_from", () -> pendingFrom != null ? pendingFrom : ceiling ? Settings.netherFrom : Settings.sliceFrom,
                    bottom, top - 1, v -> pendingFrom = v);
        }
        toggle("age", "high_resolution_map_picture.panel.age", () -> Settings.ageView, () -> { Settings.ageView = !Settings.ageView; Settings.save(); });
        y += 4;
        divider();
        button("report", "alert", "high_resolution_map_picture.diagnostics.button",
                () -> Diagnostics.report(message -> { reportStatus = message; screen.rebuild(); }, true), null);
        if (reportStatus != null) {
            paragraph(reportStatus::getString, () -> reportStatus.getStyle().getColor() == null
                    ? WHITE : 0xFF000000 | reportStatus.getStyle().getColor().getValue(), 3);
        }
        button("defaults", "reset", "high_resolution_map_picture.panel.defaults", () -> {
            Settings.resetToDefaults();
            pendingFrom = pendingTo = null;
            screen.rebuild();
        }, null);
        confirmed("off", "power", "high_resolution_map_picture.panel.off", () -> {
            HighResMapClient.setEnabled(false);
            screen.onClose();
        });
    }

    private void choose(boolean ceiling, boolean lower) {
        if (ceiling) Settings.netherRoof = !lower;
        else Settings.slice = lower;
        Settings.save();
        HighResMapClient.pickedLayer = null;
        screen.rebuild();
    }

    /** One of two buttons next to each other, the chosen one marked. */
    private void half(String id, int x, String key, boolean chosen, Runnable action) {
        content.add(new Element(id, x, y, INNER / 2 - 1, ROW, (g, left, top, w, hovered) -> {
            GuiStyle.button(g, left, top, w, ROW, hovered || chosen, true);
            center(g, font.plainSubstrByWidth(text(key), w - 4), left, top + 6, w, chosen ? GuiStyle.ACCENT : WHITE);
        }, f -> action.run(), false, null));
    }

    private void heightSlider(String id, String key, IntSupplier shown, int least, int most, IntConsumer change) {
        int span = Math.max(1, most - least);
        slider(id, () -> text(key, shown.getAsInt()), (shown.getAsInt() - least) / (double) span, f -> change.accept(least + (int) Math.round(f * span)));
    }

    // ----- The building blocks ----------------------------------------------------------------------------------------------

    private void heading(String key) {
        content.add(new Element(key, x(PAD), y, INNER, 10, (g, left, top, w, hovered) -> g.text(font, text(key), left, top + 1, MUTED), null, false, null));
        y += 12;
    }

    /** A thin line between the groups. */
    private void divider() {
        content.add(new Element("divider", x(PAD), y + 1, INNER, 5, (g, left, top, w, hovered) -> g.fill(left, top + 2, left + w, top + 3, 0xFF707070), null, false, null));
        y += 7;
    }

    /** Text that does not change while it is shown: it takes only the room it needs. */
    private void note(String words) {
        paragraph(() -> words, () -> MUTED, Math.max(1, wrap(words, INNER).size()));
    }

    /** Text of up to {@code lines} lines that may change while the panel is open; the room for all of them is kept. */
    private void paragraph(Supplier<String> words, IntSupplier color, int lines) {
        content.add(new Element("text", x(PAD), y, INNER, lines * 10, (g, left, top, w, hovered) -> {
            List<String> rows = wrap(words.get(), w);
            for (int i = 0; i < Math.min(lines, rows.size()); i++) g.text(font, rows.get(i), left, top + 1 + i * 10, color.getAsInt());
        }, null, false, null));
        y += lines * 10 + GAP;
    }

    private void button(String id, String symbol, String key, Runnable action, BooleanSupplier active) {
        boolean translated = key.startsWith(HighResMapClient.MOD_ID + ".");
        content.add(new Element(id, x(PAD), y, INNER, ROW, (g, left, top, w, hovered) -> {
            boolean on = active == null || active.getAsBoolean();
            GuiStyle.button(g, left, top, w, ROW, hovered, on);
            label(g, symbol, translated ? text(key) : key, left, top, w, on ? WHITE : 0xFF606060);
        }, at -> { if (active == null || active.getAsBoolean()) action.run(); }, false, null));
        y += ROW + GAP;
    }

    private void button(String id, String symbol, String label, Runnable action) {
        button(id, symbol, label, action, null);
    }

    /** One half-width button; the caller advances {@code y} after a pair. */
    private void halfButton(String id, String symbol, String keyOrLabel, Runnable action, BooleanSupplier active, boolean right) {
        boolean translated = keyOrLabel.startsWith(HighResMapClient.MOD_ID + ".");
        int w = INNER / 2 - 2;
        int x = x(right ? PAD + INNER / 2 + 2 : PAD);
        int top = y;
        content.add(new Element(id, x, top, w, ROW, (g, left, at, ww, hovered) -> {
            boolean on = active == null || active.getAsBoolean();
            GuiStyle.button(g, left, at, ww, ROW, hovered, on);
            label(g, symbol, translated ? text(keyOrLabel) : keyOrLabel, left, at, ww, on ? WHITE : 0xFF606060);
        }, at -> { if (active == null || active.getAsBoolean()) action.run(); }, false, null));
    }

    /** One small square icon button in an evenly spread row. */
    private void actionIcon(String id, String symbol, String tip, Runnable action, int index, int count) {
        int step = count <= 1 ? 0 : (INNER - 20) / (count - 1);
        content.add(new Element(id, x(PAD + index * step), y, 20, ROW, (g, left, top, w, hovered) ->
                GuiStyle.iconButton(g, left, top, symbol, hovered, false), at -> action.run(), false, tip));
    }

    /** A button that asks for a second click before it does something you cannot take back with one. */
    private void confirmed(String id, String symbol, String key, Runnable action) {
        content.add(new Element(id, x(PAD), y, INNER, ROW, (g, left, top, w, hovered) -> {
            boolean asked = confirm.equals(id);
            GuiStyle.button(g, left, top, w, ROW, hovered || asked, true);
            if (asked) g.outline(left, top, w, ROW, 0xFFFF6060);
            label(g, symbol, text(asked ? "high_resolution_map_picture.panel.sure" : key), left, top, w, WHITE);
        }, at -> {
            if (!confirm.equals(id)) { confirm = id; return; }
            confirm = "";
            action.run();
        }, false, null));
        y += ROW + GAP;
    }

    private void toggle(String id, String key, BooleanSupplier on, Runnable action) {
        toggle(id, key, on, action, null);
    }

    private void toggle(String id, String key, BooleanSupplier on, Runnable action, String tip) {
        content.add(new Element(id, x(PAD), y, INNER, ROW, (g, left, top, w, hovered) -> {
            GuiStyle.button(g, left, top, w, ROW, hovered, true);
            g.text(font, font.plainSubstrByWidth(text(key), w - 38), left + 7, top + 6, WHITE);
            boolean is = on.getAsBoolean();
            int sx = left + w - 27;
            g.fill(sx, top + 6, sx + 18, top + 14, is ? 0xFF3FA43F : 0xFF303030);
            g.outline(sx, top + 6, 18, 8, 0xFF101010);
        }, at -> action.run(), false, tip));
        y += ROW + GAP;
    }

    /** One half-width toggle; the caller advances {@code y} after a pair. */
    private void halfToggle(String id, String key, BooleanSupplier on, Runnable action, boolean right) {
        int w = INNER / 2 - 2;
        int left = x(right ? PAD + INNER / 2 + 2 : PAD);
        content.add(new Element(id, left, y, w, ROW, (g, lx, top, ww, hovered) -> {
            GuiStyle.button(g, lx, top, ww, ROW, hovered, true);
            center(g, font.plainSubstrByWidth(text(key), ww - 28), lx, top + 6, ww, WHITE);
            boolean is = on.getAsBoolean();
            int sx = lx + ww - 22;
            g.fill(sx, top + 6, sx + 14, top + 14, is ? 0xFF3FA43F : 0xFF303030);
            g.outline(sx, top + 6, 14, 8, 0xFF101010);
        }, at -> action.run(), false, null));
    }

    private void slider(String id, Supplier<String> words, double start, DoubleConsumer change) {
        double[] value = {Math.max(0, Math.min(1, start))};
        content.add(new Element(id, x(PAD), y, INNER, ROW + 2, (g, left, top, w, hovered) -> {
            GuiStyle.inset(g, left, top, w, ROW + 2, hovered, false);
            g.text(font, font.plainSubstrByWidth(words.get(), w - 10), left + 6, top + 3, WHITE);
            g.fill(left + 6, top + 16, left + w - 6, top + 18, 0xFF303030);
            int knob = left + 6 + (int) Math.round(value[0] * (w - 12));
            g.fill(left + 6, top + 16, knob, top + 18, 0xFF707070);
            g.fill(knob - 2, top + 13, knob + 2, top + 21, WHITE);
            g.outline(knob - 2, top + 13, 4, 8, 0xFF303030);
        }, at -> {
            // The pointer counts on the track, which starts a little inside.
            value[0] = Math.max(0, Math.min(1, (at * INNER - 6) / (INNER - 12)));
            change.accept(value[0]);
        }, true, null));
        y += ROW + 2 + GAP;
    }

    private void textBox(String hintKey, String value, int most, Consumer<String> changed) {
        fields.add(new Field(box(hintKey, value, most, x(PAD), INNER, changed), y));
        y += ROW + GAP;
    }

    private EditBox box(String hintKey, String value, int most, int x, int w, Consumer<String> changed) {
        EditBox box = new EditBox(font, x, 0, w, ROW, Component.translatable(hintKey));
        box.setMaxLength(most);
        box.setValue(value);
        box.setHint(Component.translatable(hintKey));
        box.setResponder(changed);
        screen.add(box);
        return box;
    }

    private Element icon(String id, int x, int top, String symbol, String tip, Runnable action) {
        return new Element(id, x, top, 20, ROW, (g, left, ay, w, hovered) -> {
            GuiStyle.iconButton(g, left, ay, symbol, hovered, false);
        }, f -> action.run(), false, tip);
    }

    private void label(GuiGraphicsExtractor g, String symbol, String words, int x, int top, int w, int color) {
        if (symbol == null) {
            center(g, font.plainSubstrByWidth(words, w - 8), x, top + 6, w, color);
            return;
        }
        Icons.draw(g, symbol, x + 5, top + 4);
        g.text(font, font.plainSubstrByWidth(words, w - 28), x + 22, top + 6, color);
    }

    private void center(GuiGraphicsExtractor g, String words, int x, int top, int w, int color) {
        g.text(font, words, x + (w - font.width(words)) / 2, top, color);
    }

    private static String text(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private List<String> wrap(String words, int w) {
        List<String> rows = new ArrayList<>();
        if (words.isEmpty()) return rows;
        StringBuilder row = new StringBuilder();
        for (String word : words.split(" ")) {
            if (!row.isEmpty() && font.width(row + " " + word) > w) {
                rows.add(row.toString());
                row.setLength(0);
            }
            if (!row.isEmpty()) row.append(' ');
            row.append(word);
        }
        rows.add(row.toString());
        return rows;
    }

    // ----- Drawing and input ------------------------------------------------------------------------------------------------

    private void placeFields() {
        for (Field f : fields) {
            int top = TOP + HEADER + f.y() - scroll;
            f.box().setY(top);
            f.box().setVisible(section != null && top >= TOP + HEADER - 2 && top + ROW <= TOP + HEADER + viewHeight() + 2);
        }
    }

    void tick() {
        if (section == Section.PICTURE && fillCoords()) screen.rebuild();
    }

    /** The background and everything of the panel except the text fields, which the screen draws afterwards. */
    void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (section == null) return;
        int left = left();
        GuiStyle.panel(g, left, TOP, WIDTH, height);
        String title = text(switch (section) {
            case PICTURE -> "high_resolution_map_picture.panel.picture";
            case SHARE -> "high_resolution_map_picture.panel.share";
            case SETTINGS -> "high_resolution_map_picture.panel.settings";
        });
        g.text(font, title, left + PAD + 2, TOP + 7, WHITE);
        g.fill(left + PAD, TOP + HEADER - 3, left + WIDTH - PAD, TOP + HEADER - 2, 0xFF707070);
        String tip = null;
        int topBound = TOP + HEADER, bottom = TOP + HEADER + viewHeight();
        g.enableScissor(left + 1, topBound, left + WIDTH - 1, bottom);
        for (Element e : content) {
            int top = TOP + HEADER + e.y() - scroll;
            if (top + e.h() < topBound || top > bottom) continue;
            boolean hovered = inside(e, mouseX, mouseY, top) && mouseY >= topBound && mouseY < bottom;
            e.painter().paint(g, e.x(), top, e.w(), hovered);
            if (hovered && e.tip() != null) tip = e.tip();
        }
        g.disableScissor();
        for (Element e : fixed) {
            boolean hovered = inside(e, mouseX, mouseY, e.y());
            e.painter().paint(g, e.x(), e.y(), e.w(), hovered);
            if (hovered && e.tip() != null) tip = e.tip();
        }
        // More below: a slim Minecraft-style scrollbar says so.
        if (y > viewHeight()) {
            int trackTop = topBound + 2, trackHeight = viewHeight() - 4;
            int knobHeight = Math.max(12, trackHeight * viewHeight() / y);
            int knobY = trackTop + (trackHeight - knobHeight) * scroll / Math.max(1, y - viewHeight());
            int sx = left + WIDTH - 5;
            g.fill(sx, trackTop, sx + 2, trackTop + trackHeight, 0xFF303030);
            g.fill(sx, knobY, sx + 2, knobY + knobHeight, 0xFFA0A0A0);
        }
        if (tip != null) GuiStyle.tooltip(g, font, text(tip), mouseX + 8, mouseY - 16, screen.width, screen.height);
    }

    private static boolean inside(Element e, double mouseX, double mouseY, int top) {
        return mouseX >= e.x() && mouseX < e.x() + e.w() && mouseY >= top && mouseY < top + e.h();
    }

    /** Whether the mouse is inside the floating window (so the map must not move). */
    boolean contains(double mouseX, double mouseY) {
        return section != null && mouseX >= left() && mouseX < left() + WIDTH && mouseY >= TOP && mouseY < TOP + height;
    }

    /** A click in the panel. Later elements lie on top of earlier ones (the arrows on the resolution). */
    boolean click(double mouseX, double mouseY) {
        for (List<Element> list : List.of(fixed, content)) {
            boolean scrolls = list == content;
            for (int i = list.size() - 1; i >= 0; i--) {
                Element e = list.get(i);
                int top = scrolls ? TOP + HEADER + e.y() - scroll : e.y();
                if (e.press() == null || !inside(e, mouseX, mouseY, top)
                        || scrolls && (mouseY < TOP + HEADER || mouseY >= TOP + HEADER + viewHeight())) continue;
                if (e.drag()) dragged = e;
                // In the game log, so that "nothing happens when I click" can be looked up.
                HighResMapClient.LOG.info("Map menu: {}", e.id());
                AbstractWidget.playButtonClickSound(Minecraft.getInstance().getSoundManager());
                e.press().accept((mouseX - e.x()) / e.w());
                return true;
            }
        }
        return false;
    }

    boolean drag(double mouseX) {
        if (dragged == null) return false;
        dragged.press().accept((mouseX - dragged.x()) / dragged.w());
        return true;
    }

    boolean release() {
        boolean was = dragged != null;
        dragged = null;
        if (was) applyHeights();
        return was;
    }

    void scroll(double amount) {
        scroll = (int) Math.max(0, Math.min(Math.max(0, y - viewHeight()), scroll - amount * 24));
        placeFields();
    }

    /** Presses the element with this id (for the game test). */
    boolean press(String id, double at) {
        for (List<Element> list : List.of(fixed, content)) {
            for (Element e : list) {
                if (!e.id().equals(id) || e.press() == null) continue;
                e.press().accept(at);
                return true;
            }
        }
        return false;
    }
}
