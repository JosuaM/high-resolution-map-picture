package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.XaeroImport;
import io.github.josuam.highresmap.core.ChunkTimes;
import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Your areas and the coupling with your website: what feeds it, what you want to uncover, and how the upload went. */
public final class AreasScreen extends CompatScreen {
    private static final int ROW = 24;
    private final Screen parent;
    private int page, confirmDelete = -1;
    private int listTop, perPage, statusTop;
    /** Positions in {@link Settings#presets} of the areas of this world. */
    private List<Integer> shown = List.of();
    private EditBox nameBox, areaBox;
    private Button updateButton, openButton;
    /** Newest time any chunk of an area was seen, filled in the background. */
    private final Map<String, Long> newest = new ConcurrentHashMap<>();

    public AreasScreen(Screen parent) {
        super(Component.translatable("high_resolution_map_picture.areas.title"));
        this.parent = parent;
    }

    private static Component onOff(String key, boolean on) {
        return Component.translatable(key, Component.translatable(on ? "high_resolution_map_picture.areas.on" : "high_resolution_map_picture.areas.off"));
    }

    private Button button(Component label, int x, int y, int w, Button.OnPress action) {
        return addRenderableWidget(Button.builder(label, action).bounds(x, y, w, 20).build());
    }

    private int wide() { return Math.min(420, width - 30); }

    @Override
    protected void init() {
        int w = wide(), x = (width - w) / 2, y = 18, third = (w - 8) / 3;
        button(onOff("high_resolution_map_picture.areas.web", Settings.webEnabled), x, y, third, b -> {
            Settings.webEnabled = !Settings.webEnabled;
            Settings.save();
            rebuildWidgets();
        });
        button(onOff("high_resolution_map_picture.areas.live", Settings.webLive), x + third + 4, y, third, b -> {
            HighResMapClient.toggleLive();
            rebuildWidgets();
        });
        button(Component.translatable("high_resolution_map_picture.settings.done"), x + 2 * (third + 4), y, third, b -> onClose());
        y += ROW;
        if (Settings.webEnabled) {
            EditBox folder = new EditBox(font, x, y, w - 74, 20, Component.translatable("high_resolution_map_picture.areas.folder"));
            folder.setMaxLength(400);
            folder.setValue(Settings.webFolder);
            folder.setHint(Component.translatable("high_resolution_map_picture.areas.folder"));
            folder.setResponder(t -> { Settings.webFolder = t.strip(); Settings.save(); });
            addRenderableWidget(folder);
            button(Component.translatable("high_resolution_map_picture.button.folder"), x + w - 70, y, 70, b -> HighResMapClient.openFolder(Website.folder()));
            y += ROW;
            EditBox url = new EditBox(font, x, y, w - 74, 20, Component.translatable("high_resolution_map_picture.areas.url"));
            url.setMaxLength(300);
            url.setValue(Settings.webUrl);
            url.setHint(Component.translatable("high_resolution_map_picture.areas.url"));
            url.setResponder(t -> { Settings.webUrl = t.strip(); Settings.save(); });
            addRenderableWidget(url);
            openButton = button(Component.translatable("high_resolution_map_picture.areas.browser"), x + w - 70, y, 70, b -> openBrowser());
            y += ROW;
            updateButton = button(Component.translatable("high_resolution_map_picture.button.web"), x, y, w, b -> HighResMapClient.startWebUpdate());
            statusTop = y + 23;
            y += ROW + 22; // two lines of status
        }
        List<XaeroImport.XaeroMap> maps = HighResMapClient.xaeroMaps();
        int half = maps.isEmpty() ? w : (w - 4) / 2;
        button(Component.translatable("high_resolution_map_picture.xaero.button"), x, y, half, b -> HighResMapClient.startXaeroImport());
        if (!maps.isEmpty()) {
            Component chosen = Settings.xaeroMap.isEmpty() ? Component.translatable("high_resolution_map_picture.xaero.map_auto") : Component.literal(Settings.xaeroMap);
            button(Component.translatable("high_resolution_map_picture.xaero.map", chosen), x + half + 4, y, w - half - 4, b -> {
                int next = 0;
                for (int i = 0; i < maps.size(); i++) if (maps.get(i).name().equals(Settings.xaeroMap)) next = i + 1;
                Settings.xaeroMap = next < maps.size() ? maps.get(next).name() : "";
                Settings.save();
                rebuildWidgets();
            });
        }
        y += ROW;
        listTop = y;

        // New area: name and coordinates (filled from your selection on the map).
        int bottom = height - 26;
        nameBox = new EditBox(font, x, bottom, w / 3 - 4, 20, Component.translatable("high_resolution_map_picture.name"));
        nameBox.setMaxLength(40);
        nameBox.setHint(Component.translatable("high_resolution_map_picture.name"));
        nameBox.setValue(Settings.name);
        addRenderableWidget(nameBox);
        areaBox = new EditBox(font, x + w / 3, bottom, w - w / 3 - 74, 20, Component.translatable("high_resolution_map_picture.areas.coords"));
        areaBox.setMaxLength(60);
        areaBox.setHint(Component.translatable("high_resolution_map_picture.areas.coords"));
        int[] s = Settings.selection;
        if (s != null) areaBox.setValue(s[0] + " " + s[1] + " " + s[2] + " " + s[3]);
        addRenderableWidget(areaBox);
        button(Component.translatable("high_resolution_map_picture.areas.add"), x + w - 70, bottom, 70, b -> add());

        perPage = Math.max(1, (bottom - 4 - listTop) / ROW);
        String world = HighResMapClient.worldKey();
        shown = new ArrayList<>();
        for (int i = 0; i < Settings.presets.size(); i++) if (Settings.presets.get(i).in(world)) shown.add(i);
        int count = shown.size();
        page = Math.max(0, Math.min(page, (count - 1) / perPage));
        for (int n = 0; n < perPage && page * perPage + n < count; n++) row(shown.get(page * perPage + n), x, listTop + n * ROW, w);
        if (count > perPage) {
            button(Component.literal("▼"), x + w + 2, listTop, 12, b -> {
                page = (page + 1) % ((count + perPage - 1) / perPage);
                rebuildWidgets();
            });
        }
        lookForTimes();
    }

    private void row(int index, int x, int y, int w) {
        Settings.Preset p = Settings.presets.get(index);
        int right = x + w;
        button(Component.literal(confirmDelete == index ? "✖?" : "✖"), right - 22, y, 22, b -> {
            if (confirmDelete == index) { Settings.removePreset(index); confirmDelete = -1; } else confirmDelete = index;
            rebuildWidgets();
        });
        button(Component.translatable("high_resolution_map_picture.areas.view"), right - 76, y, 52, b -> view(p));
        button(mark("high_resolution_map_picture.areas.target", Settings.target.equals(p.name())), right - 124, y, 46, b -> {
            Settings.target = Settings.target.equals(p.name()) ? "" : p.name();
            Settings.save();
            Guide.reset();
            rebuildWidgets();
        });
        if (Settings.webEnabled) {
            button(mark("high_resolution_map_picture.areas.to_web", p.web()), right - 182, y, 56, b -> {
                Settings.setPresetWeb(index, !p.web());
                rebuildWidgets();
            });
        }
    }

    private static Component mark(String key, boolean on) {
        return Component.literal((on ? "✔ " : "☐ ") + Component.translatable(key).getString());
    }

    private void add() {
        String name = Names.sanitize(nameBox.getValue());
        String[] parts = areaBox.getValue().trim().split("[\\s,;]+");
        if (name.isEmpty() || parts.length != 4) return;
        try {
            int[] a = new int[4];
            for (int i = 0; i < 4; i++) a[i] = Math.max(-30_000_000, Math.min(30_000_000, Integer.parseInt(parts[i])));
            Settings.putPreset(new Settings.Preset(name, a[0], a[1], a[2], a[3], Settings.pixelsPerBlock, HighResMapClient.viewedLayer(), false,
                    HighResMapClient.worldKey()));
            rebuildWidgets();
        } catch (NumberFormatException e) {
            areaBox.setValue("");
        }
    }

    private void openBrowser() {
        try {
            URI uri = URI.create(Settings.webUrl);
            if ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) ConfirmLinkScreen.confirmLinkNow(this, uri);
        } catch (IllegalArgumentException e) {
            HighResMapClient.LOG.warn("Not a web address: {}", Settings.webUrl);
        }
    }

    /** Draws the area as it is in your map right now and opens it in the viewer. */
    private void view(Settings.Preset p) {
        MapStore store = HighResMapClient.store();
        if (store == null) return;
        int blocks = Math.max(Math.abs(p.x2() - p.x1()), Math.abs(p.z2() - p.z1())) + 1;
        var request = new ImageRenderer.Request(p.x1(), p.z1(), p.x2(), p.z2(), Math.max(1, Math.min(16, Previews.SIDE / blocks)),
                Settings.shadowStrength, Settings.shadowLength);
        Path target = HighResMapClient.exportFolder().resolve(".preview").resolve("current.png");
        Minecraft.getInstance().setScreenAndShow(GalleryScreen.current(this, p.name(), store, p.layer(), request, target));
    }

    private void lookForTimes() {
        ChunkTimes times = HighResMapClient.times();
        if (times == null) return;
        List<Settings.Preset> all = shown.stream().map(Settings.presets::get).toList();
        Guide.WORKER.submit(() -> {
            for (Settings.Preset p : all) {
                int cx1 = Math.min(p.x1(), p.x2()) >> 4, cx2 = Math.max(p.x1(), p.x2()) >> 4;
                int cz1 = Math.min(p.z1(), p.z2()) >> 4, cz2 = Math.max(p.z1(), p.z2()) >> 4;
                if ((long) (cx2 - cx1 + 1) * (cz2 - cz1 + 1) > 1_000_000) continue;
                long last = 0;
                for (int cz = cz1; cz <= cz2; cz++) {
                    for (int cx = cx1; cx <= cx2; cx++) last = Math.max(last, times.seconds(p.layer(), cx, cz));
                }
                newest.put(p.name(), last);
            }
        });
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseXNow, int mouseYNow) {
        int w = wide(), x = (width - w) / 2;
        g.fill(0, 0, width, height, 0xF00E1216);
        g.centeredText(font, title.getString(), width / 2, 6, 0xFFFFFFFF);
        if (Settings.webEnabled) {
            updateButton.active = !HighResMapClient.rendering && !Website.areas().isEmpty();
            openButton.active = Settings.webUrl.startsWith("http");
            String run = HighResMapClient.renderLine().getString();
            String upload = Website.line().getString();
            if (upload.isEmpty()) {
                upload = Component.translatable(Website.areas().isEmpty() ? "high_resolution_map_picture.msg.no_web_area"
                        : "high_resolution_map_picture.upload.none").getString();
            }
            g.text(font, font.plainSubstrByWidth(run, w), x, statusTop, 0xFFFFD060);
            g.text(font, font.plainSubstrByWidth(upload, w), x, statusTop + 10, Website.failed() ? 0xFFE0A0A0 : 0xFFB0D0F0);
        }
        drawWidgets(g);
        for (int n = 0; n < perPage && page * perPage + n < shown.size(); n++) {
            int index = shown.get(page * perPage + n);
            if (index >= Settings.presets.size()) break;
            Settings.Preset p = Settings.presets.get(index);
            int y = listTop + n * ROW, room = w - (Settings.webEnabled ? 188 : 130);
            g.text(font, font.plainSubstrByWidth(p.name() + "  (" + Website.dimension(p.layer()) + (p.sliced() ? ", Y " + p.yMin() + "…" + p.yMax() : "") + ")", room), x, y + 2, 0xFFFFFFFF);
            Long last = newest.get(p.name());
            String detail = last == null ? "X " + p.x1() + "…" + p.x2() + " Z " + p.z1() + "…" + p.z2()
                    : last == 0 ? Component.translatable("high_resolution_map_picture.areas.never").getString()
                    : Component.translatable("high_resolution_map_picture.screen.seen", Website.clock(last)).getString();
            g.text(font, font.plainSubstrByWidth(detail, room), x, y + 12, 0xFF9FB0C0);
        }
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
