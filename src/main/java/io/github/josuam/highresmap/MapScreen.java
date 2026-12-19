package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ChunkTimes;
import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.core.Region;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The overview map in the game: shows where you have been. Drag with the left mouse button to move, scroll to zoom, drag with
 * the right mouse button to select a rectangle and render it as a high-resolution image.
 */
public final class MapScreen extends CompatScreen {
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
    private Button renderButton, resolutionButton, clearButton, cancelButton, saveButton, ageButton;
    /** Tiles whose chunk times are being read in the background. */
    private final java.util.Set<String> loadingTimes = new HashSet<>();

    /** Sets the selection rectangle from outside (for automated tests). */
    public static void setSelection(int x1, int z1, int x2, int z2) {
        Settings.selection = new int[] {x1, z1, x2, z2};
        Settings.save();
    }

    /** Looks at a place of the current dimension from outside (for automated tests). */
    public static void lookAt(double x, double z, double pixelsPerBlock) {
        centerX = x;
        centerZ = z;
        zoom = pixelsPerBlock;
        centerDimension = Names.dimensionOf(HighResMapClient.currentLayer());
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
            Component.translatable("high_resolution_map_picture.button.gallery"),
            Component.translatable("high_resolution_map_picture.button.areas"),
            Component.translatable("high_resolution_map_picture.button.age")};
        int[] widths = new int[labels.length], columns = new int[labels.length], rows = new int[labels.length];
        int x = 6, row = 0;
        for (int i = 0; i < labels.length; i++) {
            widths[i] = font.width(labels[i]) + 16;
            if (x + widths[i] > width - 6 && x > 6) { row++; x = 6; }
            columns[i] = x;
            rows[i] = row;
            x += widths[i] + 4;
        }
        barHeight = 37 + (row + 1) * ROW_HEIGHT;
        int top = height - barHeight + 37;
        renderButton = addButton(labels[0], columns[0], top + rows[0] * ROW_HEIGHT, widths[0], b -> startRender());
        resolutionButton = addButton(Component.empty(), columns[1], top + rows[1] * ROW_HEIGHT, widths[1], b -> nextResolution());
        addButton(labels[2], columns[2], top + rows[2] * ROW_HEIGHT, widths[2], b -> Minecraft.getInstance().setScreenAndShow(new SettingsScreen(this)));
        addButton(labels[3], columns[3], top + rows[3] * ROW_HEIGHT, widths[3], b -> selectVisibleArea());
        clearButton = addButton(labels[4], columns[4], top + rows[4] * ROW_HEIGHT, widths[4], b -> { Settings.selection = null; Settings.save(); });
        addButton(labels[5], columns[5], top + rows[5] * ROW_HEIGHT, widths[5], b -> HighResMapClient.openExportFolder());
        cancelButton = addButton(labels[6], columns[6], top + rows[6] * ROW_HEIGHT, widths[6], b -> HighResMapClient.renderCancelled = true);
        addButton(labels[7], columns[7], top + rows[7] * ROW_HEIGHT, widths[7], b -> Minecraft.getInstance().setScreenAndShow(new GalleryScreen(this)));
        addButton(labels[8], columns[8], top + rows[8] * ROW_HEIGHT, widths[8], b -> Minecraft.getInstance().setScreenAndShow(new AreasScreen(this)));
        ageButton = addButton(labels[9], columns[9], top + rows[9] * ROW_HEIGHT, widths[9], b -> { Settings.ageView = !Settings.ageView; Settings.save(); });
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
        String world = HighResMapClient.worldKey();
        if (Settings.presets.stream().anyMatch(p -> p.in(world))) {
            x = 6;
            y += ROW_HEIGHT;
            for (int i = 0; i < Settings.presets.size(); i++) {
                final int index = i;
                Settings.Preset preset = Settings.presets.get(i);
                if (!preset.in(world)) continue; // the areas of other servers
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
        Settings.putPreset(new Settings.Preset(name, s[0], s[1], s[2], s[3], Settings.pixelsPerBlock, HighResMapClient.viewedLayer(), HighResMapClient.worldKey()));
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
        lookAtShared();
        long now = System.currentTimeMillis();
        String layer = SharedMap.shown(HighResMapClient.viewedLayer());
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
    protected void drawScreen(GuiGraphicsExtractor g, int mouseXNow, int mouseYNow) {
        int mx = mouseXNow, my = mouseYNow;
        MapStore store = HighResMapClient.store();
        int mapHeight = height - barHeight;
        g.fill(0, 0, width, height, 0xFF0E1216);
        if (store == null) {
            g.centeredText(font, Component.translatable("high_resolution_map_picture.screen.no_world").getString(), width / 2, height / 2, 0xFFFFFFFF);
            return;
        }
        String viewed = HighResMapClient.viewedLayer();
        String dimension = SharedMap.shown(viewed);
        if (!dimension.equals(listedLayer)) tick();

        MapTextures.newFrame();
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
            Compat.blit(g, id, sx0, sz0, sx1 - sx0, sz1 - sz0, n, n);
        }

        drawPieces(g, store, dimension, left, right, topEdge, bottomEdge);
        if (Settings.ageView) drawAges(g, viewed, mapHeight);
        drawTarget(g, viewed, mapHeight);

        // Selection rectangle
        int[] sel = Settings.selection;
        if (sel != null) {
            int minX = Math.min(sel[0], sel[2]), maxX = Math.max(sel[0], sel[2]), minZ = Math.min(sel[1], sel[3]), maxZ = Math.max(sel[1], sel[3]);
            int sx0 = (int) Math.round(blockToScreenX(minX)), sx1 = (int) Math.round(blockToScreenX(maxX + 1));
            int sz0 = (int) Math.round(blockToScreenZ(minZ)), sz1 = (int) Math.round(blockToScreenZ(maxZ + 1));
            g.fill(sx0, sz0, sx1, sz1, 0x3340A0FF);
            g.outline(sx0, sz0, Math.max(1, sx1 - sx0), Math.max(1, sz1 - sz0), 0xFF40A0FF);
        }

        drawOthers(g, viewed);

        // Player
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && Names.dimensionOf(dimension).equals(Names.dimensionOf(HighResMapClient.currentLayer()))) {
            int px = (int) Math.round(blockToScreenX(mc.player.getX())), pz = (int) Math.round(blockToScreenZ(mc.player.getZ()));
            g.fill(px - 3, pz - 3, px + 4, pz + 4, 0xFF000000);
            g.fill(px - 2, pz - 2, px + 3, pz + 3, 0xFFFFFFFF);
        }
        g.disableScissor();
        g.fill(0, 0, width, topHeight, 0xC0101820);
        drawSharedState(g);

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
        String statusText = HighResMapClient.renderLine().getString();
        if (!statusText.isEmpty()) {
            int color = HighResMapClient.rendering ? 0xFFFFD060 : HighResMapClient.renderFailed ? 0xFFE0A0A0 : 0xFFA0D0A0;
            g.text(font, font.plainSubstrByWidth(statusText, width - 12), 6, mapHeight + 15, color);
        }
        // Third line: your target and what you point at.
        Component guide = Guide.line();
        String target = guide == null ? "" : guide.getString();
        String seen = "";
        ChunkTimes times = HighResMapClient.times();
        if (!position.isEmpty() && times != null) {
            int[] tile = times.loaded(dimension, Math.floorDiv(blockX, Region.SIZE), Math.floorDiv(blockZ, Region.SIZE));
            int at = tile == null ? 0 : tile[Math.floorMod(blockZ >> 4, ChunkTimes.SIDE) * ChunkTimes.SIDE + Math.floorMod(blockX >> 4, ChunkTimes.SIDE)];
            if (at != 0) seen = Component.translatable("high_resolution_map_picture.screen.seen", HighResMapClient.clock(at)).getString() + "  ";
        }
        String corner = seen + position;
        g.text(font, font.plainSubstrByWidth(target, Math.max(40, width - 24 - font.width(corner))), 6, mapHeight + 26, 0xFFFF9090);
        g.text(font, corner, width - 6 - font.width(corner), mapHeight + 26, 0xFFB0C0D0);

        renderButton.active = sel != null && !HighResMapClient.rendering;
        saveButton.active = sel != null && !Names.sanitize(Settings.name).isEmpty();
        ageButton.setMessage(Component.translatable(Settings.ageView ? "high_resolution_map_picture.button.age_on" : "high_resolution_map_picture.button.age"));
        cancelButton.active = HighResMapClient.rendering;
        clearButton.active = sel != null;
        drawWidgets(g);
    }

    /** Tells the shared map what is on screen: only that is fetched from the server, and only while this screen is open. */
    private void lookAtShared() {
        if (!SharedMap.active() || width == 0) return;
        SharedMap.look(HighResMapClient.viewedLayer(),
                Math.floorDiv((int) Math.floor(screenToBlockX(0)), Region.SIZE), Math.floorDiv((int) Math.floor(screenToBlockX(width)), Region.SIZE),
                Math.floorDiv((int) Math.floor(screenToBlockZ(0)), Region.SIZE), Math.floorDiv((int) Math.floor(screenToBlockZ(height - barHeight)), Region.SIZE));
    }

    /** Zoomed in close: the blocks with their textures, relief and shadows, as on the website and in exported pictures. */
    private void drawPieces(GuiGraphicsExtractor g, MapStore store, String layer, double left, double right, double topEdge, double bottomEdge) {
        double pixels = zoom * Minecraft.getInstance().getWindow().getGuiScale();
        if (pixels < 6) return;
        int px = pixels >= 12 ? 16 : 8, side = MapTextures.PIECE;
        for (int bz = Math.floorDiv((int) Math.floor(topEdge), side); bz <= Math.floorDiv((int) Math.floor(bottomEdge), side); bz++) {
            for (int bx = Math.floorDiv((int) Math.floor(left), side); bx <= Math.floorDiv((int) Math.floor(right), side); bx++) {
                Identifier id = MapTextures.detail(store, layer, bx, bz, px);
                if (id == null) continue;
                int sx0 = (int) Math.round(blockToScreenX(bx * (double) side)), sx1 = (int) Math.round(blockToScreenX((bx + 1) * (double) side));
                int sz0 = (int) Math.round(blockToScreenZ(bz * (double) side)), sz1 = (int) Math.round(blockToScreenZ((bz + 1) * (double) side));
                Compat.blit(g, id, sx0, sz0, sx1 - sx0, sz1 - sz0, side * px, side * px);
            }
        }
    }

    /** The other players of the map who share where they are: their head and name. */
    private void drawOthers(GuiGraphicsExtractor g, String layer) {
        Minecraft mc = Minecraft.getInstance();
        String dimension = Names.dimensionLabel(layer), me = mc.getUser().getName();
        for (SharedMap.Player other : SharedMap.players()) {
            if (!other.dimension().equals(dimension) || other.name().equalsIgnoreCase(me)) continue;
            int x = (int) Math.round(blockToScreenX(other.x() + 0.5)), z = (int) Math.round(blockToScreenZ(other.z() + 0.5));
            if (x < -20 || x > width + 20 || z < -20 || z > height - barHeight + 20) continue;
            g.fill(x - 6, z - 6, x + 6, z + 6, 0xFF40E060);
            var info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(other.name());
            if (info != null) PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x - 5, z - 5, 10);
            else g.fill(x - 5, z - 5, x + 5, z + 5, 0xFF1E6B30);
            int w = font.width(other.name());
            g.fill(x - w / 2 - 2, z + 8, x + w / 2 + 2, z + 18, 0xC0101820);
            g.centeredText(font, other.name(), x, z + 9, 0xFFFFFFFF);
        }
    }

    /** One short line at the top right of the map: whether the shared map is live, loading or stuck. */
    private void drawSharedState(GuiGraphicsExtractor g) {
        if (!SharedMap.active()) return;
        String problem = SharedMap.problem();
        boolean far = (screenToBlockX(width) - screenToBlockX(0)) * (screenToBlockZ(height - barHeight) - screenToBlockZ(0)) > 40.0 * Region.SIZE * Region.SIZE;
        String key = problem != null ? problem
                : far ? "high_resolution_map_picture.shared.far"
                : SharedMap.live() ? "high_resolution_map_picture.shared.live" : "high_resolution_map_picture.shared.loading";
        String text = Component.translatable(key).getString();
        int w = font.width(text);
        g.fill(width - w - 10, topHeight + 2, width - 2, topHeight + 14, 0xC0101820);
        g.text(font, text, width - w - 6, topHeight + 4, problem != null ? 0xFFE0A0A0 : SharedMap.live() ? 0xFF80E090 : 0xFFD0D0D0);
    }

    private void outline(GuiGraphicsExtractor g, int x1, int z1, int x2, int z2, int color) {
        int sx0 = (int) Math.round(blockToScreenX(Math.min(x1, x2))), sx1 = (int) Math.round(blockToScreenX(Math.max(x1, x2) + 1));
        int sz0 = (int) Math.round(blockToScreenZ(Math.min(z1, z2))), sz1 = (int) Math.round(blockToScreenZ(Math.max(z1, z2) + 1));
        g.outline(sx0, sz0, Math.max(1, sx1 - sx0), Math.max(1, sz1 - sz0), color);
    }

    private void fillChunks(GuiGraphicsExtractor g, int cx1, int cx2, int cz, int color) {
        int sx0 = (int) Math.round(blockToScreenX(cx1 * 16.0)), sx1 = (int) Math.round(blockToScreenX((cx2 + 1) * 16.0));
        int sz0 = (int) Math.round(blockToScreenZ(cz * 16.0)), sz1 = (int) Math.round(blockToScreenZ((cz + 1) * 16.0));
        g.fill(sx0, sz0, Math.max(sx0 + 1, sx1), Math.max(sz0 + 1, sz1), color);
    }

    /** The area you want to uncover: its frame, and in red every chunk in it you have never seen. */
    private void drawTarget(GuiGraphicsExtractor g, String layer, int mapHeight) {
        Guide.Coverage c = Guide.coverage();
        if (c == null || !c.area().layer().equals(layer)) return;
        int left = Math.max(c.cx1(), (int) Math.floor(screenToBlockX(0)) >> 4), right = Math.min(c.cx1() + c.wide() - 1, (int) Math.floor(screenToBlockX(width)) >> 4);
        int top = Math.max(c.cz1(), (int) Math.floor(screenToBlockZ(0)) >> 4), bottom = Math.min(c.cz1() + c.high() - 1, (int) Math.floor(screenToBlockZ(mapHeight)) >> 4);
        // Zoomed far out, one row of the screen stands for several rows of chunks.
        int step = (int) Math.max(1, 1 / (zoom * 16));
        for (int cz = top; cz <= bottom; cz += step) {
            int from = Integer.MIN_VALUE;
            for (int cx = left; cx <= right + 1; cx++) {
                boolean missing = cx <= right && c.isMissing(cx, cz);
                if (missing && from == Integer.MIN_VALUE) from = cx;
                if (!missing && from != Integer.MIN_VALUE) {
                    fillChunks(g, from, cx - 1, cz, 0xB0E02020);
                    from = Integer.MIN_VALUE;
                }
            }
        }
        outline(g, c.area().x1(), c.area().z1(), c.area().x2(), c.area().z2(), 0xFFFFE040);
        if (c.nearest() != null) {
            // The next gap: a yellow frame that stays visible however far you zoom out.
            int x = (int) Math.round(blockToScreenX(c.nearest()[0] * 16 + 8)), z = (int) Math.round(blockToScreenZ(c.nearest()[1] * 16 + 8));
            int half = (int) Math.max(5, zoom * 8);
            g.outline(x - half, z - half, 2 * half, 2 * half, 0xFFFFE040);
            g.outline(x - half - 1, z - half - 1, 2 * half + 2, 2 * half + 2, 0xFFFFE040);
        }
    }

    /** Colours every seen chunk by how long ago that was. */
    private void drawAges(GuiGraphicsExtractor g, String layer, int mapHeight) {
        ChunkTimes times = HighResMapClient.times();
        if (times == null) return;
        long now = System.currentTimeMillis() / 1000;
        for (int[] r : regions) {
            double x0 = r[0] * (double) Region.SIZE, z0 = r[1] * (double) Region.SIZE;
            if (x0 > screenToBlockX(width) || x0 + Region.SIZE < screenToBlockX(0) || z0 > screenToBlockZ(mapHeight) || z0 + Region.SIZE < screenToBlockZ(0)) continue;
            int[] tile = times.loaded(layer, r[0], r[1]);
            if (tile == null) {
                if (loadingTimes.add(layer + " " + r[0] + " " + r[1])) Guide.WORKER.submit(() -> times.tile(layer, r[0], r[1]));
                continue;
            }
            for (int cz = 0; cz < ChunkTimes.SIDE; cz++) {
                int from = 0, color = 0;
                for (int cx = 0; cx <= ChunkTimes.SIDE; cx++) {
                    int at = cx < ChunkTimes.SIDE ? tile[cz * ChunkTimes.SIDE + cx] : 0;
                    long age = now - at;
                    int next = at == 0 ? 0 : age < 86_400 ? 0x6030D050 : age < 7 * 86_400 ? 0x60D0D030 : age < 30 * 86_400 ? 0x60E08030 : 0x60D03030;
                    if (next != color) {
                        if (color != 0) fillChunks(g, r[0] * ChunkTimes.SIDE + from, r[0] * ChunkTimes.SIDE + cx - 1, r[1] * ChunkTimes.SIDE + cz, color);
                        from = cx;
                        color = next;
                    }
                }
            }
        }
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
