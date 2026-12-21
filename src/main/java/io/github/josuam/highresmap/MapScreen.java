package io.github.josuam.highresmap;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.highresmap.core.ChunkTimes;
import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.core.Region;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.component.ResolvableProfile;

/**
 * The overview map in the game: shows where you have been. Drag with the left mouse button to move, scroll to zoom, drag with
 * the right mouse button to select a rectangle and render it as a high-resolution image. Everything else is in the panel on
 * the left ({@link SidePanel}).
 */
public final class MapScreen extends CompatScreen {
    /** Height of the two lines below the map. */
    private static final int BAR = 24;
    private static final int PANEL = SidePanel.WIDTH;
    /** The numbers of the mouse buttons come from the game: since 26.3 the left one is 1, no longer 0. */
    private static final int LEFT = InputConstants.MOUSE_BUTTON_LEFT, MIDDLE = InputConstants.MOUSE_BUTTON_MIDDLE,
            RIGHT = InputConstants.MOUSE_BUTTON_RIGHT;

    /** Centre and zoom (screen pixels per block) are kept when the screen is opened again. */
    private static double centerX = Double.NaN, centerZ, zoom = 1.0;
    /** Dimension the centre belongs to (nether coordinates are an eighth of overworld coordinates). */
    private static String centerDimension = "";

    private boolean draggingMap, draggingSelection;
    private List<int[]> regions = List.of();
    /** Map tiles that hold shared-map data ("rx/rz"): only they get the website's overview image underneath. */
    private Set<String> sharedRegions = Set.of();
    private String listedLayer = "";
    private long lastListing;
    private int listedBuilds;
    private final SidePanel panel = new SidePanel(this);
    /** Who the heads of the other players belong to; their skin is looked up once. */
    private final Map<String, ResolvableProfile> profiles = new HashMap<>();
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

    /** What the panel shows, and where the map looks (for automated tests). */
    public String section() { return panel.section.name().toLowerCase(Locale.ROOT); }

    public static double[] center() { return new double[] {centerX, centerZ}; }

    public MapScreen() { this("menu"); }

    /** {@code section}: what the panel shows first ({@code menu}, {@code picture}, {@code areas}, {@code view}, {@code share}, {@code settings}). */
    public MapScreen(String section) {
        super(Component.translatable("high_resolution_map_picture.title"));
        panel.section = SidePanel.Section.valueOf(section.toUpperCase(Locale.ROOT));
    }

    /** Presses something in the panel by its id; {@code at}: where, from 0 (left) to 1 (right), for sliders. For the game test. */
    public boolean press(String id, double at) {
        return panel.press(id, at);
    }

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
        panel.build(height);
    }

    void rebuild() {
        rebuildWidgets();
    }

    void add(EditBox box) {
        addRenderableWidget(box);
    }

    void showLayer(String layer) {
        boolean netherView = Names.dimensionOf(layer).equals("minecraft_the_nether") && (Names.belowY(layer) != null || Names.isRoof(layer));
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

    /** Jumps to one of your areas and selects it. */
    void usePreset(Settings.Preset preset) {
        Settings.name = preset.name();
        Settings.pixelsPerBlock = preset.px();
        Settings.selection = new int[] {preset.x1(), preset.z1(), preset.x2(), preset.z2()};
        Settings.save();
        showLayer(preset.layer());
        centerX = (preset.x1() + (double) preset.x2()) / 2;
        centerZ = (preset.z1() + (double) preset.z2()) / 2;
        centerDimension = Names.dimensionOf(preset.layer());
    }

    void selectVisibleArea() {
        setSelection((int) Math.floor(screenToBlockX(PANEL)), (int) Math.floor(screenToBlockZ(0)),
                (int) Math.floor(screenToBlockX(width)) - 1, (int) Math.floor(screenToBlockZ(height - BAR)) - 1);
    }

    ImageRenderer.Request request() {
        int[] s = Settings.selection;
        return new ImageRenderer.Request(s[0], s[1], s[2], s[3], Settings.pixelsPerBlock, Settings.shadowStrength, Settings.shadowLength);
    }

    /** The middle of the map, which lies right of the panel. */
    private double middleX() { return (PANEL + width) / 2.0; }

    private double middleZ() { return (height - BAR) / 2.0; }

    private double blockToScreenX(double b) { return middleX() + (b - centerX) * zoom; }

    private double blockToScreenZ(double b) { return middleZ() + (b - centerZ) * zoom; }

    private double screenToBlockX(double s) { return centerX + (s - middleX()) / zoom; }

    private double screenToBlockZ(double s) { return centerZ + (s - middleZ()) / zoom; }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void tick() {
        lookAtShared();
        panel.tick();
        long now = System.currentTimeMillis();
        String layer = SharedMap.shown(HighResMapClient.viewedLayer());
        if (now - lastListing > 2000 || listedBuilds != SharedMap.builds() || !layer.equals(listedLayer)) {
            listedBuilds = SharedMap.builds();
            MapStore store = HighResMapClient.store();
            if (store != null) {
                regions = store.regions(layer);
                sharedRegions = Set.of();
                if (layer.endsWith(MapStore.SHARED)) {
                    sharedRegions = new HashSet<>();
                    for (int[] r : store.regions(MapStore.sharedLayer(HighResMapClient.viewedLayer()))) sharedRegions.add(r[0] + "/" + r[1]);
                }
            }
            lastListing = now;
            listedLayer = layer;
        }
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseXNow, int mouseYNow) {
        int mx = mouseXNow, my = mouseYNow;
        MapStore store = HighResMapClient.store();
        int mapHeight = height - BAR;
        g.fill(0, 0, width, height, 0xFF0E1216);
        if (store == null) {
            g.centeredText(font, Component.translatable("high_resolution_map_picture.screen.no_world").getString(), (int) middleX(), height / 2, 0xFFFFFFFF);
            return;
        }
        String viewed = HighResMapClient.viewedLayer();
        String dimension = SharedMap.shown(viewed);
        if (!dimension.equals(listedLayer)) tick();

        MapTextures.newFrame();
        double pixels = zoom * Minecraft.getInstance().getWindow().getGuiScale();
        g.enableScissor(PANEL, 0, width, mapHeight);
        int lod = zoom >= 0.35 ? 1 : zoom >= 0.08 ? 4 : 16;
        int n = Region.SIZE / lod;
        double left = screenToBlockX(PANEL), right = screenToBlockX(width);
        double topEdge = screenToBlockZ(0), bottomEdge = screenToBlockZ(mapHeight);
        for (int[] r : regions) {
            double x0 = r[0] * (double) Region.SIZE, z0 = r[1] * (double) Region.SIZE;
            if (x0 > right || x0 + Region.SIZE < left || z0 > bottomEdge || z0 + Region.SIZE < topEdge) continue;
            Identifier id = MapTextures.get(store, dimension, r[0], r[1], lod);
            int sx0 = (int) Math.round(blockToScreenX(x0)), sx1 = (int) Math.round(blockToScreenX(x0 + Region.SIZE));
            int sz0 = (int) Math.round(blockToScreenZ(z0)), sz1 = (int) Math.round(blockToScreenZ(z0 + Region.SIZE));
            // The website's overview image underneath: no bare gray square while the tile itself is still being built.
            Identifier over = sharedRegions.contains(r[0] + "/" + r[1])
                    ? MapTextures.overview(dimension, r[0], r[1], pixels <= 2 || id == null) : null;
            if (over != null) Compat.blit(g, over, sx0, sz0, sx1 - sx0, sz1 - sz0, MapTextures.OVERVIEW, MapTextures.OVERVIEW);
            if (id == null) {
                if (over == null) g.fill(sx0, sz0, sx1, sz1, 0xFF1A2128);
                continue;
            }
            Compat.blit(g, id, sx0, sz0, sx1 - sx0, sz1 - sz0, n, n);
        }

        drawPieces(g, store, dimension, left, right, topEdge, bottomEdge, pixels);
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

        // You, with your own head
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && Names.dimensionOf(dimension).equals(Names.dimensionOf(HighResMapClient.currentLayer()))) {
            int px = (int) Math.round(blockToScreenX(mc.player.getX())), pz = (int) Math.round(blockToScreenZ(mc.player.getZ()));
            g.fill(px - 7, pz - 7, px + 7, pz + 7, 0xFF000000);
            g.fill(px - 6, pz - 6, px + 6, pz + 6, 0xFFFFFFFF);
            PlayerFaceExtractor.extractRenderState(g, mc.player.getSkin(), px - 5, pz - 5, 10);
        }
        g.disableScissor();
        drawSharedState(g);

        // Below the map: your target or the render progress, and what you point at.
        g.fill(PANEL, mapHeight, width, height, 0xE0101820);
        g.fill(PANEL, mapHeight, width, mapHeight + 1, 0xFF30404F);
        boolean onMap = mx >= PANEL && my < mapHeight;
        int blockX = (int) Math.floor(screenToBlockX(mx)), blockZ = (int) Math.floor(screenToBlockZ(my));
        String position = onMap ? "X " + blockX + "  Z " + blockZ : "";
        ChunkTimes times = HighResMapClient.times();
        if (onMap && times != null) {
            // When you saw it is known for your own layer only, never for "with the shared map on top".
            int[] tile = loadedTimes(times, viewed, Math.floorDiv(blockX, Region.SIZE), Math.floorDiv(blockZ, Region.SIZE));
            int at = tile == null ? 0 : tile[Math.floorMod(blockZ >> 4, ChunkTimes.SIDE) * ChunkTimes.SIDE + Math.floorMod(blockX >> 4, ChunkTimes.SIDE)];
            if (at != 0) position = Component.translatable("high_resolution_map_picture.screen.seen", HighResMapClient.clock(at)).getString() + "  " + position;
        }
        String statusText = HighResMapClient.renderLine().getString();
        Component guide = Guide.line();
        String first = !statusText.isEmpty() ? statusText : guide != null ? guide.getString()
                : sel == null ? Component.translatable("high_resolution_map_picture.screen.hint").getString() : "";
        int color = !statusText.isEmpty() ? HighResMapClient.rendering ? 0xFFFFD060 : HighResMapClient.renderFailed ? 0xFFE0A0A0 : 0xFFA0D0A0
                : guide != null ? 0xFFFF9090 : 0xFFB0C0D0;
        g.text(font, font.plainSubstrByWidth(first, width - PANEL - 12), PANEL + 6, mapHeight + 3, color);
        g.text(font, position, width - 6 - font.width(position), mapHeight + 13, 0xFFB0C0D0);

        panel.draw(g, mx, my);
        drawWidgets(g);
    }

    /** Tells the shared map what is on screen: only that is fetched from the server, and only while this screen is open. */
    private void lookAtShared() {
        if (!SharedMap.active() || width == 0) return;
        SharedMap.look(HighResMapClient.viewedLayer(),
                Math.floorDiv((int) Math.floor(screenToBlockX(PANEL)), Region.SIZE), Math.floorDiv((int) Math.floor(screenToBlockX(width)), Region.SIZE),
                Math.floorDiv((int) Math.floor(screenToBlockZ(0)), Region.SIZE), Math.floorDiv((int) Math.floor(screenToBlockZ(height - BAR)), Region.SIZE));
    }

    /**
     * Zoomed in close: the blocks with their textures, relief and shadows, as on the website and in exported pictures.
     * The shared map draws them much earlier (from about 1.5 screen pixels per block, like the website) and finer.
     */
    private void drawPieces(GuiGraphicsExtractor g, MapStore store, String layer, double left, double right, double topEdge, double bottomEdge, double pixels) {
        boolean shared = layer.endsWith(MapStore.SHARED);
        if (pixels < (shared ? 1.5 : 6)) return;
        int px = shared ? sharedPx(pixels) : pixels >= 12 ? 16 : 8, side = MapTextures.PIECE;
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

    /** Texture pixels per block for the detailed pieces of the shared map: enough for the screen, not more. */
    private static int sharedPx(double pixels) {
        return pixels >= 24 ? 32 : pixels >= 12 ? 16 : pixels >= 6 ? 8 : pixels >= 3 ? 4 : 2;
    }

    /** The other players of the map who share where they are: their head and name. */
    private void drawOthers(GuiGraphicsExtractor g, String layer) {
        Minecraft mc = Minecraft.getInstance();
        // The name the map server gives the dimension, with the world prefix if the world has one.
        String dimension = SharedMap.serverDimension(layer), me = mc.getUser().getName();
        for (SharedMap.Player other : SharedMap.players()) {
            if (dimension == null || !other.dimension().equals(dimension) || other.name().equalsIgnoreCase(me)) continue;
            int x = (int) Math.round(blockToScreenX(other.x() + 0.5)), z = (int) Math.round(blockToScreenZ(other.z() + 0.5));
            if (x < PANEL - 20 || x > width + 20 || z < -20 || z > height - BAR + 20) continue;
            g.fill(x - 7, z - 7, x + 7, z + 7, 0xFF000000);
            g.fill(x - 6, z - 6, x + 6, z + 6, 0xFF40E060);
            // Online on your server: the skin the game already has. Otherwise it is looked up by the name.
            var info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(other.name());
            if (info != null) PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x - 5, z - 5, 10);
            else PlayerFaceExtractor.extractRenderState(g, profiles.computeIfAbsent(other.name(), ResolvableProfile::createUnresolved), x - 5, z - 5, 10);
            int w = font.width(other.name());
            g.fill(x - w / 2 - 2, z + 9, x + w / 2 + 2, z + 19, 0xC0101820);
            g.centeredText(font, other.name(), x, z + 10, 0xFFFFFFFF);
        }
    }

    /** One short line at the top right of the map: whether the shared map is live, loading or stuck. */
    private void drawSharedState(GuiGraphicsExtractor g) {
        if (!SharedMap.active()) return;
        String problem = SharedMap.problem();
        boolean far = (screenToBlockX(width) - screenToBlockX(PANEL)) * (screenToBlockZ(height - BAR) - screenToBlockZ(0))
                > 0.8 * SharedMap.MOST_TILES_IN_VIEW * Region.SIZE * Region.SIZE;
        String key = problem != null ? problem
                : far ? "high_resolution_map_picture.shared.far"
                : SharedMap.live() ? "high_resolution_map_picture.shared.live" : "high_resolution_map_picture.shared.loading";
        String text = Component.translatable(key).getString();
        int w = font.width(text);
        g.fill(width - w - 10, 2, width - 2, 14, 0xC0101820);
        g.text(font, text, width - w - 6, 4, problem != null ? 0xFFE0A0A0 : SharedMap.live() ? 0xFF80E090 : 0xFFD0D0D0);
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

    /** The times of a tile if they are in memory; otherwise they are read in the background and there on a later frame. */
    private int[] loadedTimes(ChunkTimes times, String layer, int rx, int rz) {
        int[] tile = times.loaded(layer, rx, rz);
        if (tile == null && loadingTimes.add(layer + " " + rx + " " + rz)) Guide.WORKER.submit(() -> times.tile(layer, rx, rz));
        return tile;
    }

    /** Colours every seen chunk by how long ago that was. */
    private void drawAges(GuiGraphicsExtractor g, String layer, int mapHeight) {
        ChunkTimes times = HighResMapClient.times();
        if (times == null) return;
        long now = System.currentTimeMillis() / 1000;
        for (int[] r : regions) {
            double x0 = r[0] * (double) Region.SIZE, z0 = r[1] * (double) Region.SIZE;
            if (x0 > screenToBlockX(width) || x0 + Region.SIZE < screenToBlockX(0) || z0 > screenToBlockZ(mapHeight) || z0 + Region.SIZE < screenToBlockZ(0)) continue;
            int[] tile = loadedTimes(times, layer, r[0], r[1]);
            if (tile == null) continue;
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
        // The menu comes first: whatever else is laid over the screen (another mod, for example) must not swallow its clicks.
        if (e.x() < PANEL && e.button() == LEFT && panel.click(e.x(), e.y())) {
            if (!(getFocused() instanceof EditBox box && box.isMouseOver(e.x(), e.y()))) setFocused(null);
            return true;
        }
        if (super.mouseClicked(e, doubleClick)) return true;
        setFocused(null); // a click elsewhere leaves a text field
        if (e.x() < PANEL) return false;
        if (e.y() >= height - BAR) return false;
        if (e.button() == LEFT || e.button() == MIDDLE) { draggingMap = true; return true; }
        if (e.button() == RIGHT) {
            draggingSelection = true;
            int x = (int) Math.floor(screenToBlockX(e.x())), z = (int) Math.floor(screenToBlockZ(e.y()));
            Settings.selection = new int[] {x, z, x, z};
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (e.button() == LEFT && panel.drag(e.x())) return true;
        if (draggingMap && (e.button() == LEFT || e.button() == MIDDLE)) {
            centerX -= dx / zoom;
            centerZ -= dy / zoom;
            return true;
        }
        if (draggingSelection && e.button() == RIGHT) {
            int[] s = Settings.selection;
            if (s != null) Settings.selection = new int[] {s[0], s[1], (int) Math.floor(screenToBlockX(e.x())), (int) Math.floor(screenToBlockZ(e.y()))};
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean wasDragging = panel.release() || draggingMap || draggingSelection;
        if (draggingSelection) Settings.save();
        draggingMap = false;
        draggingSelection = false;
        return wasDragging || super.mouseReleased(e);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (scrollY == 0) return super.mouseScrolled(x, y, scrollX, scrollY);
        if (x < PANEL) { panel.scroll(scrollY); return true; }
        if (y >= height - BAR) return false;
        double before = zoom;
        // As on the website: from the whole island (64 blocks per screen pixel) to 128 screen pixels per block, in the same steps.
        double scale = Minecraft.getInstance().getWindow().getGuiScale();
        zoom = Math.max(1 / 64.0 / scale, Math.min(128.0 / scale, zoom * Math.pow(1.32, scrollY)));
        // The block under the mouse stays under the mouse.
        double blockX = centerX + (x - middleX()) / before, blockZ = centerZ + (y - middleZ()) / before;
        centerX = blockX - (x - middleX()) / zoom;
        centerZ = blockZ - (y - middleZ()) / zoom;
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (!(getFocused() instanceof EditBox) && HighResMapClient.openKey != null && HighResMapClient.openKey.matches(e)) { onClose(); return true; }
        return super.keyPressed(e);
    }

    @Override
    public void removed() {
        panel.leave();
        super.removed();
    }
}
