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
 * The panel on the left of the map. It always has the same size; only what is in it changes: the menu with its sections, or one
 * section with a way back. Flat rows with symbols instead of the large buttons of the game.
 */
final class SidePanel {
    enum Section { MENU, PICTURE, AREAS, VIEW, SHARE, SETTINGS }

    static final int WIDTH = 144;
    private static final int HEADER = 22, FOOTER = 22, ROW = 16, GAP = 2, PAD = 6, INNER = WIDTH - 2 * PAD, ENTRY = 20;
    private static final int WHITE = 0xFFFFFFFF, MUTED = 0xFF9FB0C0, ACCENT = 0xFF40A0FF, GOOD = 0xFF80E090, BAD = 0xFFE0A0A0;
    private static final int HOVER = 0x26FFFFFF, FIELD = 0x18FFFFFF, CHOSEN = 0x3340A0FF;

    @FunctionalInterface
    private interface Painter {
        void paint(GuiGraphicsExtractor g, int x, int y, int w, boolean hovered);
    }

    /** One thing in the panel. {@code press} gets where it was hit, from 0 (left) to 1 (right); sliders are also dragged. */
    private record Element(String id, int x, int y, int w, int h, Painter painter, DoubleConsumer press, boolean drag, String tip) {}

    private record Field(EditBox box, int y) {}

    private final MapScreen screen;
    private final Font font = Minecraft.getInstance().font;
    Section section = Section.MENU;
    /** The elements that scroll, and those that always stay (header and footer). */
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
    /** Looking these up reads folders, so not on every rebuild and tick: Xaero's maps once per visit, the layers once a second. */
    private List<XaeroImport.XaeroMap> xaeroMaps;
    private List<String> listedLayers = List.of();
    private int ticks;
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

    /** Builds what belongs to the current section; called whenever the screen is (re)built. */
    void build(int screenHeight) {
        height = screenHeight;
        content.clear();
        fixed.clear();
        fields.clear();
        dragged = null;
        y = 0;
        switch (section) {
            case MENU -> menu();
            case PICTURE -> picture();
            case AREAS -> areas();
            case VIEW -> view();
            case SHARE -> share();
            case SETTINGS -> settings();
        }
        if (section != Section.MENU) {
            fixed.add(icon("back", PAD - 2, 3, "back", "high_resolution_map_picture.panel.back", () -> show(Section.MENU)));
        }
        scroll = Math.max(0, Math.min(scroll, y - viewHeight()));
        placeFields();
    }

    private int viewHeight() {
        return height - HEADER - (section == Section.MENU ? FOOTER : 0);
    }

    private void menu() {
        heading("high_resolution_map_picture.panel.group_picture");
        entry("image", "high_resolution_map_picture.panel.picture", Section.PICTURE, null);
        entry("area", "high_resolution_map_picture.panel.areas", Section.AREAS, null);
        entry("view", "high_resolution_map_picture.panel.view", Section.VIEW, null);
        y += 2;
        divider();
        heading("high_resolution_map_picture.panel.group_live");
        entry("share", "high_resolution_map_picture.panel.share", Section.SHARE, () -> ShareClient.working() ? GOOD : ShareConfig.enabled ? 0xFFE0D0A0 : 0xFF506070);
        button("report", "alert", "high_resolution_map_picture.diagnostics.button",
                () -> Diagnostics.report(message -> { reportStatus = message; screen.rebuild(); }, true), null);
        if (reportStatus != null) {
            paragraph(reportStatus::getString, () -> reportStatus.getStyle().getColor() == null
                    ? WHITE : 0xFF000000 | reportStatus.getStyle().getColor().getValue(), 3);
        }
        fixed.add(icon("settings", WIDTH - PAD - 20, height - FOOTER + 2, "settings", "high_resolution_map_picture.panel.settings", () -> show(Section.SETTINGS)));
        fixed.add(icon("close", WIDTH - PAD - 42, height - FOOTER + 2, "clear", "high_resolution_map_picture.panel.close", screen::onClose));
    }

    private void entry(String symbol, String key, Section target, IntSupplier dot) {
        content.add(new Element(symbol, PAD, y, INNER, ENTRY, (g, x, top, w, hovered) -> {
            g.fill(x, top, x + w, top + ENTRY, hovered ? HOVER : FIELD);
            Icons.draw(g, symbol, x + 5, top + 4);
            g.text(font, text(key), x + 23, top + 6, WHITE);
            if (dot != null) g.fill(x + w - 21, top + 8, x + w - 17, top + 12, dot.getAsInt());
            Icons.draw(g, "more", x + w - 14, top + 4);
        }, at -> show(target), false, null));
        y += ENTRY + GAP;
    }

    private void picture() {
        textBox("high_resolution_map_picture.name", Settings.name, 60, text -> { Settings.name = text; Settings.save(); });
        stepper();
        slider("shadow_strength", () -> text("high_resolution_map_picture.settings.shadow_strength", Settings.shadowStrength == 0 ? text("high_resolution_map_picture.settings.off") : Settings.shadowStrength + " %"),
                Settings.shadowStrength / 100.0, f -> { Settings.shadowStrength = (int) Math.round(f * 20) * 5; Settings.save(); });
        slider("shadow_length", () -> text("high_resolution_map_picture.settings.shadow_length", String.format(Locale.ROOT, "%.2f", Settings.shadowLength / 100.0) + "×"),
                (Settings.shadowLength - 10) / 390.0, f -> { Settings.shadowLength = 10 + (int) Math.round(f * 78) * 5; Settings.save(); });
        paragraph(this::selectionText, () -> MUTED, 4);
        button("visible", "visible", "high_resolution_map_picture.button.visible_area", screen::selectVisibleArea, null);
        button("clear", "clear", "high_resolution_map_picture.button.clear", () -> { Settings.selection = null; Settings.save(); }, () -> Settings.selection != null);
        // One place for both: starting, and stopping what runs.
        content.add(new Element("render", PAD, y, INNER, ROW + 2, (g, x, top, w, hovered) -> {
            boolean on = HighResMapClient.rendering || Settings.selection != null;
            g.fill(x, top, x + w, top + ROW + 2, !on ? FIELD : hovered ? 0xFF2F86D8 : 0xFF2672BC);
            label(g, HighResMapClient.rendering ? "stop" : "render", text(HighResMapClient.rendering ? "high_resolution_map_picture.button.cancel" : "high_resolution_map_picture.button.render"),
                    x, top + 1, w, on ? WHITE : 0xFF66727E);
        }, at -> {
            if (HighResMapClient.rendering) HighResMapClient.renderCancelled = true;
            else if (Settings.selection != null) HighResMapClient.startRender(screen.request());
        }, false, null));
        y += ROW + 2 + GAP;
        button("gallery", "gallery", "high_resolution_map_picture.button.gallery", () -> Minecraft.getInstance().setScreenAndShow(new GalleryScreen(screen)), null);
        button("folder", "folder", "high_resolution_map_picture.button.folder", HighResMapClient::openExportFolder, null);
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
        content.add(new Element("resolution", PAD, top, INNER, ROW, (g, x, at, w, hovered) -> {
            g.fill(x, at, x + w, at + ROW, FIELD);
            center(g, text("high_resolution_map_picture.panel.pixels", Settings.pixelsPerBlock), x, at + 4, w, WHITE);
        }, null, false, null));
        content.add(icon("less", PAD, top, "less", "high_resolution_map_picture.panel.less", () -> resolution(-1)));
        content.add(icon("more", WIDTH - PAD - 20, top, "more", "high_resolution_map_picture.panel.more", () -> resolution(1)));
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
        content.add(new Element("area:" + p.name(), PAD, top, INNER - 42, ROW, (g, x, at, w, hovered) -> {
            g.fill(x, at, x + w, at + ROW, open ? CHOSEN : hovered ? HOVER : FIELD);
            if (open) g.fill(x, at, x + 2, at + ROW, ACCENT);
            g.text(font, font.plainSubstrByWidth(p.name(), w - 10), x + 6, at + 4, WHITE);
        }, at -> {
            chosenArea = p.name();
            heightFrom = p.sliced() ? p.yMin().toString() : "";
            heightTo = p.sliced() ? p.yMax().toString() : "";
            confirm = "";
            screen.usePreset(p);
        }, false, null));
        content.add(new Element("target:" + p.name(), WIDTH - PAD - 40, top, 19, ROW, (g, x, at, w, hovered) -> {
            boolean on = Settings.target.equals(p.name());
            g.fill(x, at, x + w, at + ROW, on ? 0xFFB02020 : hovered ? HOVER : FIELD);
            Icons.draw(g, "target", x + 3, at + 2);
        }, at -> {
            Settings.target = Settings.target.equals(p.name()) ? "" : p.name();
            Settings.save();
            Guide.reset();
        }, false, "high_resolution_map_picture.areas.target"));
        String key = "delete:" + p.name();
        content.add(new Element(key, WIDTH - PAD - 19, top, 19, ROW, (g, x, at, w, hovered) -> {
            g.fill(x, at, x + w, at + ROW, confirm.equals(key) ? 0xFFB02020 : hovered ? HOVER : FIELD);
            Icons.draw(g, confirm.equals(key) ? "check" : "delete", x + 3, at + 2);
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
        fields.add(new Field(box("high_resolution_map_picture.panel.from", heightFrom, 5, PAD, (INNER - 24) / 2, t -> heightFrom = t), fieldsAt));
        fields.add(new Field(box("high_resolution_map_picture.panel.to", heightTo, 5, PAD + (INNER - 24) / 2 + 2, (INNER - 24) / 2, t -> heightTo = t), fieldsAt));
        content.add(icon("height", WIDTH - PAD - 20, fieldsAt, "check", "high_resolution_map_picture.panel.height_set", () -> height(p)));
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
                Settings.shadowStrength, Settings.shadowLength);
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

    private void view() {
        boolean ceiling = ceiling();
        // Where you are: the roof or what is below it; without a ceiling the surface or a slice between two heights.
        boolean lower = ceiling ? !Settings.netherRoof : Settings.slice;
        half("upper", PAD, ceiling ? "high_resolution_map_picture.panel.roof" : "high_resolution_map_picture.panel.surface_view",
                ceiling ? Settings.netherRoof : !Settings.slice, () -> choose(ceiling, false));
        half("lower", PAD + INNER / 2 + 1, ceiling ? "high_resolution_map_picture.panel.below" : "high_resolution_map_picture.panel.slice",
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
        y += 4;
        heading("high_resolution_map_picture.panel.layers");
        listedLayers = HighResMapClient.layers();
        for (String layer : listedLayers) {
            content.add(new Element("layer:" + layer, PAD, y, INNER, ROW, (g, x, at, w, hovered) -> {
                boolean on = layer.equals(HighResMapClient.viewedLayer());
                g.fill(x, at, x + w, at + ROW, on ? CHOSEN : hovered ? HOVER : FIELD);
                if (on) g.fill(x, at, x + 2, at + ROW, ACCENT);
                g.text(font, font.plainSubstrByWidth(Names.label(layer), w - 10), x + 6, at + 4, WHITE);
            }, at -> screen.showLayer(layer), false, null));
            y += ROW + 2;
        }
        y += 4;
        toggle("age", "high_resolution_map_picture.panel.age", () -> Settings.ageView, () -> { Settings.ageView = !Settings.ageView; Settings.save(); });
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
        content.add(new Element(id, x, y, INNER / 2 - 1, ROW, (g, at, top, w, hovered) -> {
            g.fill(at, top, at + w, top + ROW, chosen ? CHOSEN : hovered ? HOVER : FIELD);
            if (chosen) g.fill(at, top + ROW - 2, at + w, top + ROW, ACCENT);
            center(g, font.plainSubstrByWidth(text(key), w - 4), at, top + 4, w, chosen ? WHITE : MUTED);
        }, f -> action.run(), false, null));
    }

    /** One row of the open map picker: "" is the automatic choice, a map id picks that map. */
    private void mapPickRow(String id, String name, boolean chosen) {
        content.add(new Element("map_pick_" + id, PAD + 8, y, INNER - 8, ROW, (g, x, top, w, hovered) -> {
            g.fill(x, top, x + w, top + ROW, chosen ? CHOSEN : hovered ? HOVER : FIELD);
            center(g, font.plainSubstrByWidth(name, w - 8), x, top + 4, w, chosen ? WHITE : MUTED);
        }, f -> {
            mapPickOpen = false;
            if (!ShareConfig.mapPick.equals(id)) {
                ShareClient.pickMap(id);
                screen.rebuild();
            }
        }, false, null));
        y += ROW + GAP;
    }

    private void heightSlider(String id, String key, IntSupplier shown, int least, int most, IntConsumer change) {
        int span = Math.max(1, most - least);
        slider(id, () -> text(key, shown.getAsInt()), (shown.getAsInt() - least) / (double) span, f -> change.accept(least + (int) Math.round(f * span)));
    }

    private void share() {
        paragraph(() -> (problem != null ? problem : ShareClient.status()).getString(), () -> problem != null ? BAD : ShareClient.working() ? GOOD : 0xFFE0D0A0, 6);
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
        Line saved = Line.parse(ShareConfig.line);
        EditBox field = box("high_resolution_map_picture.share.field", line, 512, PAD, INNER, t -> line = t);
        ShareScreen.hideKey(field);
        field.setHint(saved == null ? Component.translatable("high_resolution_map_picture.share.field.empty")
                : Component.translatable("high_resolution_map_picture.share.field.saved", saved.label()));
        fields.add(new Field(field, y));
        y += ROW + GAP;
        content.add(new Element("connect", PAD, y, INNER, ROW + 2, (g, x, top, w, hovered) -> {
            g.fill(x, top, x + w, top + ROW + 2, ShareConfig.enabled ? hovered ? HOVER : FIELD : hovered ? 0xFF2F86D8 : 0xFF2672BC);
            label(g, ShareConfig.enabled ? "clear" : "share", text(ShareConfig.enabled ? "high_resolution_map_picture.share.on" : "high_resolution_map_picture.share.off"), x, top + 1, w, WHITE);
        }, at -> {
            problem = ShareClient.share(!ShareConfig.enabled, line.isBlank() ? null : line);
            if (problem == null && ShareConfig.enabled) line = "";
            screen.rebuild();
        }, false, null));
        y += ROW + 2 + GAP;
        toggle("position", "high_resolution_map_picture.panel.position", () -> ShareConfig.position, () -> ShareClient.showPosition(!ShareConfig.position));
        button("tempo", null, text("high_resolution_map_picture.panel.tempo", text("high_resolution_map_picture.panel.tempo." + ShareConfig.tempo)), ShareClient::cycleTempo, null);
        note(text("high_resolution_map_picture.panel.share_hint"));
        confirmed("reset_share", "reset", "high_resolution_map_picture.panel.reset_share", () -> {
            line = "";
            HighResMapClient.reset();
        });
    }

    private void settings() {
        toggle("hud", "high_resolution_map_picture.panel.hud", () -> Settings.hud, () -> { Settings.hud = !Settings.hud; Settings.save(); },
                "high_resolution_map_picture.panel.hud_tip");
        toggle("network", "high_resolution_map_picture.panel.network", () -> Settings.network, () -> { Settings.network = !Settings.network; Settings.save(); },
                "high_resolution_map_picture.panel.network_tip");
        y += 6;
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

    // ----- The building blocks ---------------------------------------------------------------------------------------------

    private void heading(String key) {
        content.add(new Element(key, PAD, y, INNER, 10, (g, x, top, w, hovered) -> g.text(font, text(key), x, top + 1, MUTED), null, false, null));
        y += 12;
    }

    /** A thin line between the groups of the menu. */
    private void divider() {
        content.add(new Element("divider", PAD, y + 1, INNER, 5, (g, x, top, w, hovered) -> g.fill(x, top + 2, x + w, top + 3, 0xFF30404F), null, false, null));
        y += 7;
    }

    /** Text that does not change while it is shown: it takes only the room it needs. */
    private void note(String words) {
        paragraph(() -> words, () -> MUTED, Math.max(1, wrap(words, INNER).size()));
    }

    /** Text of up to {@code lines} lines that may change while the panel is open; the room for all of them is kept. */
    private void paragraph(Supplier<String> words, IntSupplier color, int lines) {
        content.add(new Element("text", PAD, y, INNER, lines * 10, (g, x, top, w, hovered) -> {
            List<String> rows = wrap(words.get(), w);
            for (int i = 0; i < Math.min(lines, rows.size()); i++) g.text(font, rows.get(i), x, top + 1 + i * 10, color.getAsInt());
        }, null, false, null));
        y += lines * 10 + GAP;
    }

    private void button(String id, String symbol, String key, Runnable action, BooleanSupplier active) {
        boolean translated = key.startsWith(HighResMapClient.MOD_ID + ".");
        content.add(new Element(id, PAD, y, INNER, ROW, (g, x, top, w, hovered) -> {
            boolean on = active == null || active.getAsBoolean();
            g.fill(x, top, x + w, top + ROW, on && hovered ? HOVER : FIELD);
            label(g, symbol, translated ? text(key) : key, x, top, w, on ? WHITE : 0xFF66727E);
        }, at -> { if (active == null || active.getAsBoolean()) action.run(); }, false, null));
        y += ROW + GAP;
    }

    private void button(String id, String symbol, String label, Runnable action) {
        button(id, symbol, label, action, null);
    }

    /** A button that asks for a second click before it does something you cannot take back with one. */
    private void confirmed(String id, String symbol, String key, Runnable action) {
        content.add(new Element(id, PAD, y, INNER, ROW, (g, x, top, w, hovered) -> {
            boolean asked = confirm.equals(id);
            g.fill(x, top, x + w, top + ROW, asked ? 0xFFB02020 : hovered ? HOVER : FIELD);
            label(g, symbol, text(asked ? "high_resolution_map_picture.panel.sure" : key), x, top, w, WHITE);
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
        content.add(new Element(id, PAD, y, INNER, ROW, (g, x, top, w, hovered) -> {
            g.fill(x, top, x + w, top + ROW, hovered ? HOVER : FIELD);
            g.text(font, font.plainSubstrByWidth(text(key), w - 34), x + 6, top + 4, WHITE);
            boolean is = on.getAsBoolean();
            int sx = x + w - 24;
            g.fill(sx, top + 4, sx + 18, top + 12, is ? 0xFF2672BC : 0xFF3A454F);
            g.fill(is ? sx + 11 : sx + 1, top + 5, is ? sx + 17 : sx + 7, top + 11, WHITE);
        }, at -> action.run(), false, tip));
        y += ROW + GAP;
    }

    private void slider(String id, Supplier<String> words, double start, DoubleConsumer change) {
        double[] value = {Math.max(0, Math.min(1, start))};
        content.add(new Element(id, PAD, y, INNER, ROW + 4, (g, x, top, w, hovered) -> {
            g.fill(x, top, x + w, top + ROW + 4, hovered ? HOVER : FIELD);
            g.text(font, font.plainSubstrByWidth(words.get(), w - 10), x + 6, top + 3, WHITE);
            g.fill(x + 6, top + 14, x + w - 6, top + 16, 0xFF3A454F);
            int knob = x + 6 + (int) Math.round(value[0] * (w - 12));
            g.fill(x + 6, top + 14, knob, top + 16, ACCENT);
            g.fill(knob - 2, top + 11, knob + 2, top + 19, WHITE);
        }, at -> {
            // The pointer counts on the track, which starts a little inside.
            value[0] = Math.max(0, Math.min(1, (at * INNER - 6) / (INNER - 12)));
            change.accept(value[0]);
        }, true, null));
        y += ROW + 4 + GAP;
    }

    private void textBox(String hintKey, String value, int most, Consumer<String> changed) {
        fields.add(new Field(box(hintKey, value, most, PAD, INNER, changed), y));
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
        return new Element(id, x, top, 20, ROW, (g, at, ay, w, hovered) -> {
            g.fill(at, ay, at + w, ay + ROW, hovered ? HOVER : 0);
            Icons.draw(g, symbol, at + 4, ay + 2);
        }, f -> action.run(), false, tip);
    }

    private void label(GuiGraphicsExtractor g, String symbol, String words, int x, int top, int w, int color) {
        if (symbol == null) {
            center(g, font.plainSubstrByWidth(words, w - 8), x, top + 4, w, color);
            return;
        }
        Icons.draw(g, symbol, x + 5, top + 2);
        g.text(font, font.plainSubstrByWidth(words, w - 26), x + 22, top + 4, color);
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

    // ----- Drawing and input -----------------------------------------------------------------------------------------------

    private void placeFields() {
        for (Field f : fields) {
            int top = HEADER + f.y() - scroll;
            f.box().setY(top);
            f.box().setVisible(top >= HEADER - 2 && top + ROW <= HEADER + viewHeight() + 2);
        }
    }

    void tick() {
        if (section == Section.AREAS && fillCoords()) screen.rebuild();
        // A new layer (first steps in another dimension) gets its row.
        // Not while a slider is held: rebuilding would let go of it.
        if (section == Section.VIEW && dragged == null && ++ticks % 20 == 0 && !listedLayers.equals(HighResMapClient.layers())) screen.rebuild();
    }

    /** The background and everything of the panel except the text fields, which the screen draws afterwards. */
    void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fill(0, 0, WIDTH, height, 0xF4101820);
        g.fill(WIDTH - 1, 0, WIDTH, height, 0xFF30404F);
        String title = text(switch (section) {
            case MENU -> "high_resolution_map_picture.panel.title";
            case PICTURE -> "high_resolution_map_picture.panel.picture";
            case AREAS -> "high_resolution_map_picture.panel.areas";
            case VIEW -> "high_resolution_map_picture.panel.view";
            case SHARE -> "high_resolution_map_picture.panel.share";
            case SETTINGS -> "high_resolution_map_picture.panel.settings";
        });
        g.text(font, title, section == Section.MENU ? PAD + 2 : PAD + 22, 7, WHITE);
        g.fill(PAD, HEADER - 3, WIDTH - PAD, HEADER - 2, 0xFF30404F);
        String tip = null;
        int bottom = HEADER + viewHeight();
        g.enableScissor(0, HEADER, WIDTH, bottom);
        for (Element e : content) {
            int top = HEADER + e.y() - scroll;
            if (top + e.h() < HEADER || top > bottom) continue;
            boolean hovered = inside(e, mouseX, mouseY, top) && mouseY >= HEADER && mouseY < bottom;
            e.painter().paint(g, e.x(), top, e.w(), hovered);
            if (hovered && e.tip() != null) tip = e.tip();
        }
        g.disableScissor();
        for (Element e : fixed) {
            boolean hovered = inside(e, mouseX, mouseY, e.y());
            e.painter().paint(g, e.x(), e.y(), e.w(), hovered);
            if (hovered && e.tip() != null) tip = e.tip();
        }
        // More below: a small shadow says so.
        if (y - scroll > viewHeight()) g.fill(0, bottom - 3, WIDTH - 1, bottom, 0x80000000);
        if (tip != null) {
            String words = text(tip);
            int w = font.width(words) + 8, x = Math.min(mouseX + 8, Math.max(2, WIDTH + 40 - w)), top = Math.max(2, mouseY - 14);
            g.fill(x, top, x + w, top + 12, 0xF0000000);
            g.text(font, words, x + 4, top + 2, WHITE);
        }
    }

    private static boolean inside(Element e, double mouseX, double mouseY, int top) {
        return mouseX >= e.x() && mouseX < e.x() + e.w() && mouseY >= top && mouseY < top + e.h();
    }

    /** A click in the panel. Later elements lie on top of earlier ones (the arrows on the resolution). */
    boolean click(double mouseX, double mouseY) {
        for (List<Element> list : List.of(fixed, content)) {
            boolean scrolls = list == content;
            for (int i = list.size() - 1; i >= 0; i--) {
                Element e = list.get(i);
                int top = scrolls ? HEADER + e.y() - scroll : e.y();
                if (e.press() == null || !inside(e, mouseX, mouseY, top) || scrolls && (mouseY < HEADER || mouseY >= HEADER + viewHeight())) continue;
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
