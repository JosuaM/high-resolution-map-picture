package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Region;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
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
    private static boolean hasSelection;
    private static int selX1, selZ1, selX2, selZ2;

    /** Height of the bar at the bottom; depends on how many rows the buttons need. */
    private int barHeight = 50;
    private boolean draggingMap, draggingSelection;
    private List<int[]> regions = List.of();
    private long lastListing;
    private Button renderButton, resolutionButton, clearButton, cancelButton;

    /** Sets the selection rectangle from outside (for automated tests). */
    public static void setSelection(int x1, int z1, int x2, int z2) {
        selX1 = x1; selZ1 = z1; selX2 = x2; selZ2 = z2;
        hasSelection = true;
    }

    public MapScreen() { super(Component.translatable("high_resolution_map_picture.title")); }

    @Override
    protected void init() {
        Minecraft mc = Minecraft.getInstance();
        if (Double.isNaN(centerX) && mc.player != null) {
            centerX = mc.player.getX();
            centerZ = mc.player.getZ();
        }
        // Buttons are sized by their text and wrap into a second row when the window is narrow.
        Component[] labels = {
            Component.translatable("high_resolution_map_picture.button.render"),
            Component.translatable("high_resolution_map_picture.button.resolution", Settings.RESOLUTIONS[Settings.RESOLUTIONS.length - 1]),
            Component.translatable("high_resolution_map_picture.button.settings"),
            Component.translatable("high_resolution_map_picture.button.visible_area"),
            Component.translatable("high_resolution_map_picture.button.clear"),
            Component.translatable("high_resolution_map_picture.button.folder"),
            Component.translatable("high_resolution_map_picture.button.cancel")};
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
        clearButton = addButton(labels[4], columns[4], top + rows[4] * ROW_HEIGHT, widths[4], b -> hasSelection = false);
        addButton(labels[5], columns[5], top + rows[5] * ROW_HEIGHT, widths[5], b -> HighResMapClient.openExportFolder());
        cancelButton = addButton(labels[6], columns[6], top + rows[6] * ROW_HEIGHT, widths[6], b -> HighResMapClient.renderCancelled = true);
        updateResolutionLabel();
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
        selX1 = (int) Math.floor(screenToBlockX(0));
        selZ1 = (int) Math.floor(screenToBlockZ(0));
        selX2 = (int) Math.floor(screenToBlockX(width)) - 1;
        selZ2 = (int) Math.floor(screenToBlockZ(height - barHeight)) - 1;
        hasSelection = true;
    }

    private ImageRenderer.Request request() {
        return new ImageRenderer.Request(selX1, selZ1, selX2, selZ2, Settings.pixelsPerBlock, Settings.shadowStrength, Settings.shadowLength);
    }

    private void startRender() {
        if (!hasSelection) return;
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
        if (now - lastListing > 2000) {
            MapStore store = HighResMapClient.store();
            if (store != null) regions = store.regions(HighResMapClient.dimension());
            lastListing = now;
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
        if (regions.isEmpty()) tick();
        String dimension = HighResMapClient.dimension();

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

        // Selection rectangle
        if (hasSelection) {
            int minX = Math.min(selX1, selX2), maxX = Math.max(selX1, selX2), minZ = Math.min(selZ1, selZ2), maxZ = Math.max(selZ1, selZ2);
            int sx0 = (int) Math.round(blockToScreenX(minX)), sx1 = (int) Math.round(blockToScreenX(maxX + 1));
            int sz0 = (int) Math.round(blockToScreenZ(minZ)), sz1 = (int) Math.round(blockToScreenZ(maxZ + 1));
            g.fill(sx0, sz0, sx1, sz1, 0x3340A0FF);
            g.outline(sx0, sz0, Math.max(1, sx1 - sx0), Math.max(1, sz1 - sz0), 0xFF40A0FF);
        }

        // Player
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            int px = (int) Math.round(blockToScreenX(mc.player.getX())), pz = (int) Math.round(blockToScreenZ(mc.player.getZ()));
            g.fill(px - 3, pz - 3, px + 4, pz + 4, 0xFF000000);
            g.fill(px - 2, pz - 2, px + 3, pz + 3, 0xFFFFFFFF);
        }
        g.disableScissor();

        // Bar at the bottom
        g.fill(0, mapHeight, width, height, 0xE0101820);
        g.fill(0, mapHeight, width, mapHeight + 1, 0xFF30404F);
        int blockX = (int) Math.floor(screenToBlockX(mx)), blockZ = (int) Math.floor(screenToBlockZ(my));
        String position = my < mapHeight ? "X " + blockX + "  Z " + blockZ : "";
        Component selectionText;
        if (hasSelection) {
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

        renderButton.active = hasSelection && !HighResMapClient.rendering;
        cancelButton.active = HighResMapClient.rendering;
        clearButton.active = hasSelection;
        super.extractRenderState(g, mx, my, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (super.mouseClicked(e, doubleClick)) return true;
        if (e.y() >= height - barHeight) return false;
        if (e.button() == 0 || e.button() == 2) { draggingMap = true; return true; } // left or middle button: move
        if (e.button() == 1) {
            draggingSelection = true;
            selX1 = selX2 = (int) Math.floor(screenToBlockX(e.x()));
            selZ1 = selZ2 = (int) Math.floor(screenToBlockZ(e.y()));
            hasSelection = true;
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
            selX2 = (int) Math.floor(screenToBlockX(e.x()));
            selZ2 = (int) Math.floor(screenToBlockZ(e.y()));
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean wasDragging = draggingMap || draggingSelection;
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
        if (HighResMapClient.openKey != null && KeyMappingHelper.isActiveAndMatches(HighResMapClient.openKey, e)) { onClose(); return true; }
        return super.keyPressed(e);
    }
}
