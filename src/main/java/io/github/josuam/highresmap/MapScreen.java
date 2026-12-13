package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.core.Region;
import io.github.josuam.highresmap.core.WebExport;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The overview map in the game: shows where you have been. Drag with the left mouse button to move, scroll to zoom, drag with
 * the right mouse button to select a rectangle and render it as a high-resolution image.
 */
public final class MapScreen extends Screen {
    private static final int BUTTON_HEIGHT = 20;
    private static final int ROW_HEIGHT = 24;

    /** Centre and zoom (screen pixels per block) are kept when the screen is opened again. */
    private static double centerX = Double.NaN, centerZ, zoom = 1.0;
    /** Dimension the centre belongs to (nether coordinates are an eighth of overworld coordinates). */
    private static String centerDimension = "";

    /** Heights of the bars; they depend on how many rows the buttons need. */
    private int barHeight = 50, topHeight = 26;
    private boolean draggingMap, draggingSelection;
    private List<int[]> regions = List.of();
    private String listedLayer = "";
    private List<String> layers = List.of();
    private long lastListing;
    private int confirmDelete = -1;
    private EditBox nameBox;
    private Button webButton, renderButton, resolutionButton, clearButton, cancelButton, saveButton;

    /** Sets the selection rectangle from outside (for automated tests). */
    public static void setSelection(int x1, int z1, int x2, int z2) {
        Settings.selection = new int[] {x1, z1, x2, z2};
        Settings.save();
    }

    public MapScreen() { super(Component.translatable("high_resolution_map_picture.title")); }

    @Override
    protected void init() {
        Minecraft mc = Minecraft.getInstance();
        if (Double.isNaN(centerX) && mc.player != null) {
            centerX = mc.player.getX();
            centerZ = mc.player.getZ();
        }
        String current = Names.dimensionOf(HighResMapClient.currentLayer());
        if (!centerDimension.equals(current) && HighResMapClient.pickedLayer == null) {
            if (!centerDimension.isEmpty() && mc.player != null) { centerX = mc.player.getX(); centerZ = mc.player.getZ(); }
            centerDimension = current;
        }
        initTop();
        // Buttons are sized by their text and wrap into a second row when the window is narrow.
        Component[] labels = {
            Component.translatable("high_resolution_map_picture.button.render"),
            Component.translatable("high_resolution_map_picture.button.resolution", Settings.RESOLUTIONS[Settings.RESOLUTIONS.length - 1]),
            Component.translatable("high_resolution_map_picture.button.settings"),
            Component.translatable("high_resolution_map_picture.button.visible_area"),
            Component.translatable("high_resolution_map_picture.button.clear"),
            Component.translatable("high_resolution_map_picture.button.folder"),
            Component.translatable("high_resolution_map_picture.button.cancel"),
            Component.translatable("high_resolution_map_picture.button.web")};
        int[] widths = new int[labels.length], columns = new int[labels.length], rows = new int[labels.length];
        int x = 6, row = 0;
        for (int i = 0; i < labels.length; i++) {
            widths[i] = font.width(labels[i]) + 16;
            if (x + widths[i] > width - 6 && x > 6) { row++; x = 6; }
            columns[i] = x;
            rows[i] = row;
            x += widths[i] + 4;
        }
        barHeight = 26 + (row + 1) * ROW_HEIGHT;
        int top = height - barHeight + 26;
        renderButton = addButton(labels[0], columns[0], top + rows[0] * ROW_HEIGHT, widths[0], b -> startRender());
        resolutionButton = addButton(Component.empty(), columns[1], top + rows[1] * ROW_HEIGHT, widths[1], b -> nextResolution());
        addButton(labels[2], columns[2], top + rows[2] * ROW_HEIGHT, widths[2], b -> Minecraft.getInstance().setScreenAndShow(new SettingsScreen(this)));
        addButton(labels[3], columns[3], top + rows[3] * ROW_HEIGHT, widths[3], b -> selectVisibleArea());
        clearButton = addButton(labels[4], columns[4], top + rows[4] * ROW_HEIGHT, widths[4], b -> { Settings.selection = null; Settings.save(); });
        addButton(labels[5], columns[5], top + rows[5] * ROW_HEIGHT, widths[5], b -> HighResMapClient.openExportFolder());
        cancelButton = addButton(labels[6], columns[6], top + rows[6] * ROW_HEIGHT, widths[6], b -> HighResMapClient.renderCancelled = true);
        webButton = addButton(labels[7], columns[7], top + rows[7] * ROW_HEIGHT, widths[7], b -> HighResMapClient.startWebUpdate());
        updateResolutionLabel();
    }

    /** Name field, layers of the map and your presets along the top. */
    private void initTop() {
        layers = HighResMapClient.layers();
        int x = 6, y = 4;
        int boxWidth = Math.min(150, width / 3);
        nameBox = new EditBox(font, x, y, boxWidth, BUTTON_HEIGHT, Component.translatable("high_resolution_map_picture.name"));
        nameBox.setMaxLength(60);
        nameBox.setValue(Settings.name);
        nameBox.setHint(Component.translatable("high_resolution_map_picture.name"));
        // Saved with every key press, so closing the game never loses it.
        nameBox.setResponder(text -> { Settings.name = text; Settings.save(); });
        addRenderableWidget(nameBox);
        x += boxWidth + 4;
        Component save = Component.translatable("high_resolution_map_picture.button.save_preset");
        saveButton = addButton(save, x, y, font.width(save) + 16, b -> savePreset());
        x += font.width(save) + 16 + 10;

        if (layers.size() > 1) {
            for (String layer : layers) {
                Component label = Component.literal(Names.label(layer));
                int w = font.width(label) + 12;
                if (x + w > width - 6) { x = 6; y += ROW_HEIGHT; }
                Button button = addButton(label, x, y, w, b -> showLayer(layer));
                button.active = !layer.equals(HighResMapClient.viewedLayer());
                x += w + 2;
            }
        }
        if (!Settings.presets.isEmpty()) {
            x = 6;
            y += ROW_HEIGHT;
            for (int i = 0; i < Settings.presets.size(); i++) {
                final int index = i;
                Settings.Preset preset = Settings.presets.get(i);
                Component label = Component.literal(preset.name());
                Component remove = Component.literal(confirmDelete == i ? "✖?" : "✖");
                int w = font.width(label) + 12, rw = font.width(remove) + 8;
                if (x + w + rw > width - 6 && x > 6) { x = 6; y += ROW_HEIGHT; }
                addButton(label, x, y, w, b -> usePreset(preset));
                // The second click deletes, so one slip does not lose a preset.
                addButton(remove, x + w, y, rw, b -> {
                    if (confirmDelete == index) { Settings.removePreset(index); confirmDelete = -1; } else confirmDelete = index;
                    rebuildWidgets();
                });
                x += w + rw + 6;
            }
        }
        topHeight = y + BUTTON_HEIGHT + 4;
    }

    private void showLayer(String layer) {
        boolean netherView = Names.belowY(layer) != null || Names.isRoof(layer);
        if (netherView) { Settings.netherRoof = Names.isRoof(layer); Settings.save(); }
        String dimension = Names.dimensionOf(layer);
        if (!dimension.equals(centerDimension)) {
            // Keep looking at the same place of the world.
            double factor = dimension.equals("minecraft_the_nether") ? 0.125 : centerDimension.equals("minecraft_the_nether") ? 8 : 1;
            centerX *= factor;
            centerZ *= factor;
            centerDimension = dimension;
        }
        HighResMapClient.pickedLayer = layer.equals(HighResMapClient.currentLayer()) ? null : layer;
        lastListing = 0;
        rebuildWidgets();
    }

    private void savePreset() {
        int[] s = Settings.selection;
        String name = Names.sanitize(Settings.name);
        if (s == null || name.isEmpty()) return;
        Settings.putPreset(new Settings.Preset(name, s[0], s[1], s[2], s[3], Settings.pixelsPerBlock, HighResMapClient.viewedLayer()));
        confirmDelete = -1;
        rebuildWidgets();
    }

    private void usePreset(Settings.Preset preset) {
        Settings.name = preset.name();
        Settings.pixelsPerBlock = preset.px();
        Settings.selection = new int[] {preset.x1(), preset.z1(), preset.x2(), preset.z2()};
        Settings.save();
        confirmDelete = -1;
        showLayer(preset.layer());
        centerX = (preset.x1() + (double) preset.x2()) / 2;
        centerZ = (preset.z1() + (double) preset.z2()) / 2;
        centerDimension = Names.dimensionOf(preset.layer());
    }

    private Button addButton(Component label, int x, int y, int w, Button.OnPress action) {
        return addRenderableWidget(Button.builder(label, action).bounds(x, y, w, BUTTON_HEIGHT).build());
    }

    private void updateResolutionLabel() {
        resolutionButton.setMessage(Component.translatable("high_resolution_map_picture.button.resolution", Settings.pixelsPerBlock));
    }

    private void nextResolution() {
        int[] steps = Settings.RESOLUTIONS;
        int next = steps[0];
        for (int i = 0; i < steps.length; i++) {
            if (steps[i] == Settings.pixelsPerBlock) { next = steps[(i + 1) % steps.length]; break; }
        }
        Settings.pixelsPerBlock = next;
        Settings.save();
        updateResolutionLabel();
    }

    private void selectVisibleArea() {
        setSelection((int) Math.floor(screenToBlockX(0)), (int) Math.floor(screenToBlockZ(topHeight)),
                (int) Math.floor(screenToBlockX(width)) - 1, (int) Math.floor(screenToBlockZ(height - barHeight)) - 1);
    }

    private ImageRenderer.Request request() {
        int[] s = Settings.selection;
        return new ImageRenderer.Request(s[0], s[1], s[2], s[3], Settings.pixelsPerBlock, Settings.shadowStrength, Settings.shadowLength);
    }

    private void startRender() {
        if (Settings.selection == null) return;
        HighResMapClient.startRender(request());
    }

    private double blockToScreenX(double b) { return width / 2.0 + (b - centerX) * zoom; }

    private double blockToScreenZ(double b) { return (height - barHeight) / 2.0 + (b - centerZ) * zoom; }

    private double screenToBlockX(double s) { return centerX + (s - width / 2.0) / zoom; }

    private double screenToBlockZ(double s) { return centerZ + (s - (height - barHeight) / 2.0) / zoom; }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void tick() {
        long now = System.currentTimeMillis();
        String layer = HighResMapClient.viewedLayer();
        if (now - lastListing > 2000 || !layer.equals(listedLayer)) {
            MapStore store = HighResMapClient.store();
            if (store != null) regions = store.regions(layer);
            lastListing = now;
            listedLayer = layer;
            // A new layer (first steps in another dimension) gets its button.
            if (!HighResMapClient.layers().equals(layers)) rebuildWidgets();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        MapStore store = HighResMapClient.store();
        int mapHeight = height - barHeight;
        g.fill(0, 0, width, height, 0xFF0E1216);
        if (store == null) {
            g.centeredText(font, Component.translatable("high_resolution_map_picture.screen.no_world").getString(), width / 2, height / 2, 0xFFFFFFFF);
            return;
        }
        String dimension = HighResMapClient.viewedLayer();
        if (!dimension.equals(listedLayer)) tick();

        g.enableScissor(0, 0, width, mapHeight);
        int lod = zoom < 0.35 ? 4 : 1;
        int n = Region.SIZE / lod;
        double left = screenToBlockX(0), right = screenToBlockX(width);
        double topEdge = screenToBlockZ(0), bottomEdge = screenToBlockZ(mapHeight);
        for (int[] r : regions) {
            double x0 = r[0] * (double) Region.SIZE, z0 = r[1] * (double) Region.SIZE;
            if (x0 > right || x0 + Region.SIZE < left || z0 > bottomEdge || z0 + Region.SIZE < topEdge) continue;
            Identifier id = MapTextures.get(store, dimension, r[0], r[1], lod);
            int sx0 = (int) Math.round(blockToScreenX(x0)), sx1 = (int) Math.round(blockToScreenX(x0 + Region.SIZE));
            int sz0 = (int) Math.round(blockToScreenZ(z0)), sz1 = (int) Math.round(blockToScreenZ(z0 + Region.SIZE));
            if (id == null) {
                g.fill(sx0, sz0, sx1, sz1, 0xFF1A2128);
                continue;
            }
            g.blit(RenderPipelines.GUI_TEXTURED, id, sx0, sz0, 0f, 0f, sx1 - sx0, sz1 - sz0, n, n, n, n);
        }

        // The areas of the website maps
        for (var area : WebExport.AREAS) {
            if (!area.dimension().equals(WebExport.dimensionOf(dimension))) continue;
            int sx0 = (int) Math.round(blockToScreenX(area.x1())), sx1 = (int) Math.round(blockToScreenX(area.x2() + 1));
            int sz0 = (int) Math.round(blockToScreenZ(area.z1())), sz1 = (int) Math.round(blockToScreenZ(area.z2() + 1));
            g.outline(sx0, sz0, Math.max(1, sx1 - sx0), Math.max(1, sz1 - sz0), 0xFF50D080);
        }

        // Selection rectangle
        int[] sel = Settings.selection;
        if (sel != null) {
            int minX = Math.min(sel[0], sel[2]), maxX = Math.max(sel[0], sel[2]), minZ = Math.min(sel[1], sel[3]), maxZ = Math.max(sel[1], sel[3]);
            int sx0 = (int) Math.round(blockToScreenX(minX)), sx1 = (int) Math.round(blockToScreenX(maxX + 1));
            int sz0 = (int) Math.round(blockToScreenZ(minZ)), sz1 = (int) Math.round(blockToScreenZ(maxZ + 1));
            g.fill(sx0, sz0, sx1, sz1, 0x3340A0FF);
            g.outline(sx0, sz0, Math.max(1, sx1 - sx0), Math.max(1, sz1 - sz0), 0xFF40A0FF);
        }

        // Player
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && Names.dimensionOf(dimension).equals(Names.dimensionOf(HighResMapClient.currentLayer()))) {
            int px = (int) Math.round(blockToScreenX(mc.player.getX())), pz = (int) Math.round(blockToScreenZ(mc.player.getZ()));
            g.fill(px - 3, pz - 3, px + 4, pz + 4, 0xFF000000);
            g.fill(px - 2, pz - 2, px + 3, pz + 3, 0xFFFFFFFF);
        }
        g.disableScissor();
        g.fill(0, 0, width, topHeight, 0xC0101820);

        // Bar at the bottom
        g.fill(0, mapHeight, width, height, 0xE0101820);
        g.fill(0, mapHeight, width, mapHeight + 1, 0xFF30404F);
        int blockX = (int) Math.floor(screenToBlockX(mx)), blockZ = (int) Math.floor(screenToBlockZ(my));
        String position = my < mapHeight && my >= topHeight ? "X " + blockX + "  Z " + blockZ : "";
        Component selectionText;
        if (sel != null) {
            ImageRenderer.Request a = request();
            boolean invalid = ImageRenderer.check(a) != null;
            double megapixels = a.pixelWidth() * (double) a.pixelHeight() / 1_000_000.0;
            selectionText = Component.translatable(invalid ? "high_resolution_map_picture.screen.selection_invalid" : "high_resolution_map_picture.screen.selection",
                    a.x1(), a.x2(), a.z1(), a.z2(), a.blocksWide(), a.blocksHigh(), a.pixelWidth(), a.pixelHeight(), String.format(Locale.ROOT, "%.1f", megapixels));
        } else {
            selectionText = Component.translatable("high_resolution_map_picture.screen.hint");
        }
        g.text(font, selectionText.getString(), 6, mapHeight + 4, 0xFFFFFFFF);
        Component status = HighResMapClient.rendering
                ? Component.translatable("high_resolution_map_picture.status.rendering", (int) (HighResMapClient.renderProgress * 100))
                : HighResMapClient.renderStatus;
        String statusText = status.getString();
        if (!statusText.isEmpty()) {
            int color = HighResMapClient.rendering ? 0xFFFFD060 : HighResMapClient.renderFailed ? 0xFFE0A0A0 : 0xFFA0D0A0;
            g.text(font, font.plainSubstrByWidth(statusText, Math.max(40, width - 24 - font.width(position))), 6, mapHeight + 15, color);
        }
        g.text(font, position, width - 6 - font.width(position), mapHeight + 15, 0xFFB0C0D0);

        renderButton.active = sel != null && !HighResMapClient.rendering;
        saveButton.active = sel != null && !Names.sanitize(Settings.name).isEmpty();
        webButton.active = !HighResMapClient.rendering;
        cancelButton.active = HighResMapClient.rendering;
        clearButton.active = sel != null;
        super.extractRenderState(g, mx, my, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (super.mouseClicked(e, doubleClick)) return true;
        if (e.y() >= height - barHeight || e.y() < topHeight) return false;
        setFocused(null); // a click on the map leaves the name field
        if (e.button() == 0 || e.button() == 2) { draggingMap = true; return true; } // left or middle button: move
        if (e.button() == 1) {
            draggingSelection = true;
            int x = (int) Math.floor(screenToBlockX(e.x())), z = (int) Math.floor(screenToBlockZ(e.y()));
            Settings.selection = new int[] {x, z, x, z};
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (draggingMap && (e.button() == 0 || e.button() == 2)) {
            centerX -= dx / zoom;
            centerZ -= dy / zoom;
            return true;
        }
        if (draggingSelection && e.button() == 1) {
            int[] s = Settings.selection;
            if (s != null) Settings.selection = new int[] {s[0], s[1], (int) Math.floor(screenToBlockX(e.x())), (int) Math.floor(screenToBlockZ(e.y()))};
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean wasDragging = draggingMap || draggingSelection;
        if (draggingSelection) Settings.save();
        draggingMap = false;
        draggingSelection = false;
        return wasDragging || super.mouseReleased(e);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (y >= height - barHeight || scrollY == 0) return super.mouseScrolled(x, y, scrollX, scrollY);
        double before = zoom;
        zoom = Math.max(0.05, Math.min(48.0, zoom * Math.pow(1.25, scrollY)));
        // The block under the mouse stays under the mouse.
        double blockX = centerX + (x - width / 2.0) / before, blockZ = centerZ + (y - (height - barHeight) / 2.0) / before;
        centerX = blockX - (x - width / 2.0) / zoom;
        centerZ = blockZ - (y - (height - barHeight) / 2.0) / zoom;
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (!nameBox.isFocused() && HighResMapClient.openKey != null && KeyMappingHelper.isActiveAndMatches(HighResMapClient.openKey, e)) { onClose(); return true; }
        return super.keyPressed(e);
    }
}
