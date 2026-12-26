package io.github.josuam.milosmap;

import net.minecraft.world.phys.Vec3;
import io.github.josuam.milosmap.share.Members;
import io.github.josuam.milosmap.core.Tracks;
import io.github.josuam.milosmap.daynight.DayNightFeature;
import io.github.josuam.milosmap.drawing.DrawingFeature;
import io.github.josuam.milosmap.search.MapSearch;
import io.github.josuam.milosmap.panel.PicturePanel;
import io.github.josuam.milosmap.waypoints.Points;
import net.minecraft.client.input.CharacterEvent;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.milosmap.core.ChunkTimes;
import io.github.josuam.milosmap.core.EdgeMarks;
import io.github.josuam.milosmap.core.ImageRenderer;
import io.github.josuam.milosmap.core.MapStore;
import io.github.josuam.milosmap.core.Names;
import io.github.josuam.milosmap.core.Region;
import io.github.josuam.milosmap.feature.Feature;
import io.github.josuam.milosmap.feature.Features;
import io.github.josuam.milosmap.feature.MapMenu;
import io.github.josuam.milosmap.feature.MapPoint;
import io.github.josuam.milosmap.feature.MapView;
import io.github.josuam.milosmap.feature.PanelTab;
import io.github.josuam.milosmap.inbox.InboxPanel;
import io.github.josuam.milosmap.panel.Tabs;
import io.github.josuam.milosmap.share.CaveWatcher;
import io.github.josuam.milosmap.share.ShareClient;
import io.github.josuam.milosmap.share.core.Caves;
import io.github.josuam.milosmap.share.core.Worlds;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import io.github.josuam.milosmap.radar.MobIcons;
import io.github.josuam.milosmap.radar.Radar;
import io.github.josuam.milosmap.radar.RadarSettings;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The overview map in the game, fullscreen. Drag with the left mouse button to move, scroll to zoom, drag with the right mouse
 * button to select a rectangle; a right click opens a small menu (rendering the rectangle starts there). Dimensions and
 * layers sit in the dropdown at the top left, the search field at the bottom left, coordinates and time at the top right.
 * The column at the right edge opens waypoints, tasks, drawing, mail and the admin tools; everything else is behind the
 * small button in the corner.
 */
public final class MapScreen extends CompatScreen implements MapView, MapSearch.Surface {
    /** The numbers of the mouse buttons come from the game: since 26.3 the left one is 1, no longer 0. */
    private static final int LEFT = InputConstants.MOUSE_BUTTON_LEFT, MIDDLE = InputConstants.MOUSE_BUTTON_MIDDLE,
            RIGHT = InputConstants.MOUSE_BUTTON_RIGHT;
    private static final int UI_TOP = 6, ICON = 20, ICON_GAP = 4, DROP_X = 6, DROP_W = 150, DROP_ROW = 18, DROP_ROWS = 8;
    /** Die Spalte rechts von unten nach oben; die Ecke darunter gehört dem kleinen Knopf für den Rest. */
    private static final List<String> RAIL = List.of("waypoints", "tasks", "draw", "inbox", "admin");
    private static final List<String> MORE = List.of("share", "settings", "help", "deaths", "gallery");
    /** Die unterste Stelle der Spalte liegt so viel höher als die Ecke. */
    private static final int RAIL_LIFT = 32;
    private static final int MENU_ROW = 16, DRAG_FROM = 4;
    /** Innerer Rand für projizierte Spieler; oben und unten bleiben samt Kopfgröße und Pfeil die Bedienzeilen frei. */
    private static final int EDGE = 28, EDGE_TOP = 48, EDGE_BOTTOM = 34;
    /** Randmarken, die näher beieinander lägen, werden eine: sonst überdecken sie sich. */
    private static final int EDGE_APART = 38;
    private static final int PLAYER_ONLINE = 0xFF5AD18A, PLAYER_AFK = 0xFFD9A23A;

    /** Centre and zoom (screen pixels per block) are kept when the screen is opened again; the zoom also over a restart. */
    private static double centerX = Double.NaN, centerZ, zoom = 1.0;
    private static boolean zoomLoaded;
    /** Dimension the centre belongs to (nether coordinates are an eighth of overworld coordinates). */
    private static String centerDimension = "";
    /** Welt, zu der die Kartenmitte gehört: in einer anderen geht die Karte bei dir auf. */
    private static String centerWorld = "";

    /** Die zuletzt gefundenen Kacheln: beim nächsten Öffnen ist die Karte schon im ersten Bild da, nicht erst nach dem Suchen. */
    private static String keptFor = "";
    private static List<int[]> keptRegions = List.of();
    private static Set<String> keptShared = Set.of();
    private static List<String> keptLayers = List.of();

    /** Wem die Karte folgt (Spielername), oder {@code null}. Ziehen an der Karte beendet das. */
    private String following;
    /** Die Köpfe des letzten Bildes: zum Anklicken und für den Namen unter der Maus. */
    private final List<Head> heads = new ArrayList<>();
    private String hoveredName;
    /** Linke Taste auf einem Kopf: erst beim Loslassen ohne Ziehen wird gefolgt. */
    private Head pressedHead;
    private double pressedX, pressedY;
    /** Beim ersten Aufbau nach dem Öffnen geht die Karte bei dir auf; ein Neuaufbau (Ebene, Fenster) rührt nichts an. */
    private boolean opened;
    /** Von außen gesetzte Ansicht (Spieltest): beim nächsten Öffnen nicht auf den Spieler springen. */
    private static boolean keepView;

    private record Head(String name, int x, int z, int reach) {}

    private boolean draggingMap, draggingSelection;
    private List<int[]> regions = List.of();
    /** Map tiles that hold shared-map data ("rx/rz"): only they get the website's overview image underneath. */
    private Set<String> sharedRegions = Set.of();
    private String listedLayer = "";
    private long lastListing;
    private int listedBuilds;
    /** A folder search for the tiles is already running in the background. */
    private boolean listingRunning;
    /** Die Ebenen mit Kacheln, aus derselben Suche: je Bild nachzusehen las in jedem Bild alle Ordner. */
    private List<String> recordedLayers = List.of();
    /** Die Randmarken des Bildes und die Namen unter der Maus, am Ende über allem gezeichnet. */
    private List<List<EdgeHit>> edgeGroups = List.of();
    private String edgeTooltip;
    private final SidePanel panel = new SidePanel(this, Tabs.create());
    private final MapSearch search = new MapSearch(this);
    /** Ob der Knopf in der Ecke seine Reihe zeigt. */
    private boolean moreOpen;
    /** Die Taste, die die Suche öffnete, soll nicht im Feld landen. */
    private boolean swallowChar;
    /** Where closing leads back to (Mod Menu); {@code null}: into the game. */
    private Screen parent;
    /** The menu of a right click while it is open, and where it stands. */
    private List<MapMenu.Entry> menu = List.of();
    private int menuX, menuY, menuW;
    /** Where the right button went down, and the selection it may replace; a short press opens the menu instead. */
    private double rightX, rightY;
    private int[] rightBefore;
    private boolean rightMoved;
    /** Das offene Menü gehört zu einem gerade gezogenen Rechteck. */
    private boolean menuOfDrag;
    /** Linke Taste auf der Karte, noch ohne zu ziehen: losgelassen wählt das die Auswahl ab. */
    private boolean plainClick;
    /** The part of the mod that took the mouse button. */
    private Feature held;
    /** Tiles whose chunk times are being read in the background. */
    private final Set<String> loadingTimes = new HashSet<>();
    /** Areas the map server takes blocks from, refreshed in {@link #tick}. */
    private Worlds.World liveWorld;
    private boolean layerOpen;
    private int layerScroll;

    /** Ein außerhalb liegender Spieler: seine Stelle auf dem inneren Kartenrand und seine Richtung (Länge 1). */
    private record EdgeHit(SharedMap.Player player, double x, double z, double dx, double dz) {}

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
        centerDimension = Names.dimensionOf(MilosMapClient.currentLayer());
        centerWorld = MilosMapClient.worldKey();
        keepView = true;
        zoomLoaded = true;
    }

    private static void loadZoom() {
        if (zoomLoaded) return;
        zoomLoaded = true;
        try {
            double saved = Double.parseDouble(Settings.option("map.zoom", "1.0"));
            if (saved > 0 && Double.isFinite(saved)) zoom = withinZoom(saved);
        } catch (NumberFormatException e) {
            // Unlesbar: es bleibt beim Üblichen.
        }
    }

    /** As on the website: from the whole island (64 blocks per screen pixel) to 128 screen pixels per block, in the same steps. */
    private static double withinZoom(double zoom) {
        return Math.max(1 / 64.0 / windowScale(), Math.min(128.0 / windowScale(), zoom));
    }

    /** What the floating panel shows, or {@code none} (for automated tests). */
    public String section() { return panel.section() == null ? "none" : panel.section().id(); }

    /** Whether this place of the screen is covered by the floating window. */
    public boolean covered(double x, double y) { return panel.contains(x, y); }

    /** Centres a place in the part of the map that the floating window leaves free. */
    public void centerBeside(double blockX, double blockZ) {
        centerOn(blockX + (panel.section() == null ? 0 : (panel.width() + SidePanel.RAIL + 8) / 2.0 / zoom), blockZ);
    }

    /** The query of the search field (for automated tests). */
    public MapSearch search() { return search; }

    /** The tabs that can be opened, by id (for automated tests). */
    public List<String> tabs() { return panel.tabs().stream().map(PanelTab::id).toList(); }

    /** The entries of the open right-click menu (for automated tests). */
    public List<String> menu() { return menu.stream().map(MapMenu.Entry::id).toList(); }

    public static double[] center() { return new double[] {centerX, centerZ}; }

    public MapScreen() { this(""); }

    /** {@code section}: the id of the tab that is open first ({@code picture}, {@code share}, {@code settings}, …); everything else opens only the map. */
    public MapScreen(String section) {
        super(Component.translatable("milos_map.title"));
        first = section;
        loadZoom();
    }

    private String first;

    /** Where closing leads back to. */
    public void parent(Screen screen) { parent = screen; }

    /** Presses something in the panel or the menu by its id; {@code at}: where, from 0 (left) to 1 (right), for sliders. For the game test. */
    public boolean press(String id, double at) {
        for (MapMenu.Entry entry : menu) {
            if (!entry.id().equals(id)) continue;
            closeMenu();
            entry.action().run();
            return true;
        }
        if (id.equals("more")) {
            moreOpen = !moreOpen;
            return true;
        }
        if (id.startsWith("rail_")) return pressRail(id.substring(5));
        if (search.press(id)) return true;
        return panel.press(id, at);
    }

    @Override
    protected void init() {
        // Nach einer anderen Oberflächengröße gelten andere Grenzen.
        zoom = withinZoom(zoom);
        if (!opened) {
            opened = true;
            centerOnSelf();
        }
        if (regions.isEmpty() && keptFor.equals(listKey(SharedMap.shown(MilosMapClient.viewedLayer())))) {
            regions = keptRegions;
            sharedRegions = keptShared;
            recordedLayers = keptLayers;
        }
        closeMenu();
        boolean wantSearch = false;
        if (first != null) {
            wantSearch = first.equals("search");
            panel.select(first);
            first = null;
        }
        panel.build(height);
        EditBox field = search.build(font);
        // Gezeichnet wird es in drawScreen, damit ein offenes Fenster darüber liegt.
        addWidget(field);
        if (wantSearch || field.isFocused()) setFocused(field);
    }

    /** Jedes Öffnen zeigt dich in der Mitte; eine angesehene andere Dimension wird dabei verlassen. */
    private void centerOnSelf() {
        Minecraft mc = Minecraft.getInstance();
        boolean sameWorld = centerWorld.equals(MilosMapClient.worldKey());
        if (keepView && sameWorld) { keepView = false; return; }
        keepView = false;
        centerWorld = MilosMapClient.worldKey();
        String current = Names.dimensionOf(MilosMapClient.currentLayer());
        if (!Names.dimensionOf(MilosMapClient.viewedLayer()).equals(current)) MilosMapClient.pickLayer(null);
        centerDimension = current;
        if (mc.player != null) {
            centerX = mc.player.getX();
            centerZ = mc.player.getZ();
        } else if (!sameWorld) centerX = Double.NaN;
    }

    @Override
    public void rebuild() {
        rebuildWidgets();
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(parent);
    }

    // ----- What the parts of the mod see of the map ----------------------------------------------------------------------

    @Override
    public int width() { return width; }

    @Override
    public int height() { return height; }

    @Override
    public double zoom() { return zoom; }
    public double centerX() { return centerX; }
    public double centerZ() { return centerZ; }

    @Override
    public double screenX(double blockX) { return blockToScreenX(blockX); }

    @Override
    public double screenZ(double blockZ) { return blockToScreenZ(blockZ); }

    @Override
    public double blockX(double screenX) { return screenToBlockX(screenX); }

    @Override
    public double blockZ(double screenZ) { return screenToBlockZ(screenZ); }

    @Override
    public String layer() { return MilosMapClient.viewedLayer(); }

    @Override
    public String serverDimension() { return SharedMap.positionDimension(MilosMapClient.viewedLayer()); }

    @Override
    public void centerOn(double blockX, double blockZ) {
        centerX = blockX;
        centerZ = blockZ;
    }

    @Override
    public void open(String tab) {
        if (tab.equals("search")) {
            focusSearch();
            return;
        }
        panel.show(tab);
    }

    @Override
    public void closePanel() {
        if (panel.section() != null) panel.close();
    }

    @Override
    public Screen screen() { return this; }

    @Override
    public int[] middle() { return new int[] {(int) Math.floor(centerX), (int) Math.floor(centerZ)}; }

    @Override
    public void jumpTo(String dimension, int x, int z) {
        if (!dimension.equals(Points.dimensionOf(MilosMapClient.viewedLayer()))) {
            showLayer(layerFor(dimension, MilosMapClient.layers(recordedLayers)));
        }
        following = null;
        centerBeside(x, z);
    }

    private void focusSearch() {
        if (panel.section() != null) panel.close();
        if (search.field() != null) setFocused(search.field());
    }

    @Override
    public int[] rail(String id) {
        int slot = 0;
        for (String item : RAIL) {
            if (!railAvailable(item)) continue;
            if (item.equals(id)) return new int[] {width - SidePanel.RAIL + 2, height - 6 - ICON - RAIL_LIFT - slot * (ICON + ICON_GAP)};
            slot++;
        }
        return null;
    }

    private boolean railAvailable(String id) {
        if (id.equals("draw")) return Settings.enabled && MilosMapClient.store() != null && Members.member();
        return panel.tabs().stream().anyMatch(t -> t.id().equals(id));
    }

    @Override
    public Font font() { return font; }

    void add(EditBox box) {
        addRenderableWidget(box);
    }

    void showLayer(String layer) {
        String dimension = Names.dimensionOf(layer);
        if (!dimension.equals(centerDimension)) {
            // Keep looking at the same place of the world.
            double factor = dimension.equals("minecraft_the_nether") ? 0.125 : centerDimension.equals("minecraft_the_nether") ? 8 : 1;
            centerX *= factor;
            centerZ *= factor;
            centerDimension = dimension;
            // Die Kacheln der alten Dimension liegen hier woanders.
            regions = List.of();
            sharedRegions = Set.of();
        }
        MilosMapClient.pickedLayer = layer.equals(MilosMapClient.currentLayer()) ? null : layer;
        // Unter der Erde beginnt der Regler auf deiner Höhe.
        Minecraft mc = Minecraft.getInstance();
        if (Names.isCave(layer) && CaveWatcher.underground(mc)) SharedMap.caveY(mc.player.getBlockY() + SharedMap.ABOVE_FEET);
        lastListing = 0;
        rebuildWidgets();
    }

    /** Jumps to one of your areas and selects it. */
    public void usePreset(Settings.Preset preset) {
        Settings.name = preset.name();
        Settings.pixelsPerBlock = preset.px();
        Settings.selection = new int[] {preset.x1(), preset.z1(), preset.x2(), preset.z2()};
        Settings.save();
        showLayer(preset.layer());
        centerX = (preset.x1() + (double) preset.x2()) / 2;
        centerZ = (preset.z1() + (double) preset.z2()) / 2;
        centerDimension = Names.dimensionOf(preset.layer());
    }

    /** Jumps to a live area of the map server. Its coordinates already belong to the dimension the server names. */
    public void useLiveArea(Worlds.Area area) {
        String layer = layerFor(area.dimension(), MilosMapClient.layers(recordedLayers));
        showLayer(layer);
        centerX = (area.x1() + (double) area.x2()) / 2;
        centerZ = (area.z1() + (double) area.z2()) / 2;
        centerDimension = Names.dimensionOf(layer);
        double wide = Math.abs(area.x2() - area.x1()) + 1, high = Math.abs(area.z2() - area.z1()) + 1;
        double fit = Math.min(Math.max(20, width - 80) / wide, Math.max(20, height - 80) / high);
        zoom = withinZoom(fit);
    }

    /** The layer on which a dimension of the server is shown. Without a recorded Nether the roof still exists as a view for the shared map. */
    private static String layerFor(String dimension, List<String> layers) {
        String wanted = switch (dimension) {
            case "nether" -> "minecraft_the_nether";
            case "end" -> "minecraft_the_end";
            default -> "minecraft_overworld";
        };
        String viewed = MilosMapClient.viewedLayer();
        if (Names.dimensionOf(viewed).equals(wanted)) return viewed;
        String fallback = null;
        for (String layer : layers) {
            if (!Names.dimensionOf(layer).equals(wanted)) continue;
            if (fallback == null) fallback = layer;
            if (wanted.equals("minecraft_the_nether") && Names.isRoof(layer)) return layer;
            if (!wanted.equals("minecraft_the_nether") && Names.belowY(layer) == null) return layer;
        }
        if (fallback != null) return fallback;
        return switch (wanted) {
            case "minecraft_the_nether" -> "minecraft_the_nether_roof";
            case "minecraft_the_end" -> "minecraft_the_end";
            default -> "minecraft_overworld";
        };
    }

    public void selectVisibleArea() {
        setSelection((int) Math.floor(screenToBlockX(0)), (int) Math.floor(screenToBlockZ(0)),
                (int) Math.floor(screenToBlockX(width)) - 1, (int) Math.floor(screenToBlockZ(height)) - 1);
    }

    public ImageRenderer.Request request() {
        int[] s = Settings.selection;
        return new ImageRenderer.Request(s[0], s[1], s[2], s[3], Settings.pixelsPerBlock, Settings.shadowStrength, Settings.shadowLength,
                Settings.lightingOn());
    }

    private double middleX() { return width / 2.0; }

    private double middleZ() { return height / 2.0; }

    // Die Verschiebung der Karte liegt auf ganzen Bildschirmpunkten. Gerechnet wird ab einem ganzen Oberflächenpunkt, damit
    // Kacheln, Marker und Gebiete gleich runden; den Rest (unter einem Oberflächenpunkt) verschiebt {@link #shiftWorld} alles
    // gemeinsam. So rückt beim Schieben nichts gegeneinander, und jeder Block sieht immer gleich aus.

    private static double windowScale() { return Minecraft.getInstance().getWindow().getGuiScale(); }

    /** Lage des Blocks 0 in Oberflächenpunkten, auf ganze Bildschirmpunkte gerundet. */
    private double origin(double middle, double center) {
        double scale = windowScale();
        return Math.round((middle - center * zoom) * scale) / scale;
    }

    private double blockToScreenX(double b) { return Math.floor(origin(middleX(), centerX)) + b * zoom; }

    private double blockToScreenZ(double b) { return Math.floor(origin(middleZ(), centerZ)) + b * zoom; }

    private double screenToBlockX(double s) { return (s - origin(middleX(), centerX)) / zoom; }

    private double screenToBlockZ(double s) { return (s - origin(middleZ(), centerZ)) / zoom; }

    private float shiftX() { double o = origin(middleX(), centerX); return (float) (o - Math.floor(o)); }

    private float shiftZ() { double o = origin(middleZ(), centerZ); return (float) (o - Math.floor(o)); }

    /** Ab hier liegt alles auf der Karte; endet mit {@code popMatrix}. */
    private void shiftWorld(GuiGraphicsExtractor g) {
        g.pose().pushMatrix();
        g.pose().translate(shiftX(), shiftZ());
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void tick() {
        lookAtShared();
        panel.tick();
        search.tick();
        // A tab may appear or go while the map is open (a right that was given or taken).
        if (panel.section() != null && !panel.section().available()) panel.close();
        liveWorld = ShareClient.currentMapWorld();
        listTiles();
    }

    /** Sucht die Kacheln der gezeigten Ebene, alle zwei Sekunden und nach jeder Änderung gleich. */
    private void listTiles() {
        long now = System.currentTimeMillis();
        String layer = SharedMap.shown(MilosMapClient.viewedLayer());
        if ((now - lastListing > 2000 || listedBuilds != SharedMap.builds() || !layer.equals(listedLayer)) && !listingRunning) {
            listedBuilds = SharedMap.builds();
            lastListing = now;
            listedLayer = layer;
            MapStore store = MilosMapClient.store();
            if (store != null) {
                // The folder search reads the disk and no longer belongs on the game thread: it stuttered the open map.
                listingRunning = true;
                String own = MilosMapClient.viewedLayer();
                // Der Schlüssel gleich jetzt: nach einem Weltwechsel während der Suche gehörte er sonst zur neuen Welt.
                String key = listKey(layer);
                Guide.WORKER.submit(() -> {
                    try {
                        List<int[]> list = store.regions(layer);
                        Set<String> shared = new HashSet<>();
                        if (layer.endsWith(MapStore.SHARED)) {
                            for (int[] r : store.regions(MapStore.sharedLayer(own))) shared.add(r[0] + "/" + r[1]);
                        }
                        List<String> recorded = store.layers();
                        Minecraft.getInstance().execute(() -> {
                            listingRunning = false;
                            recordedLayers = recorded;
                            // Inzwischen eine andere Ebene gewählt: deren Suche folgt gleich.
                            if (layer.equals(SharedMap.shown(MilosMapClient.viewedLayer()))) {
                                regions = list;
                                sharedRegions = shared;
                            }
                            keptFor = key;
                            keptRegions = list;
                            keptShared = shared;
                            keptLayers = recorded;
                        });
                    } catch (RuntimeException e) {
                        // Ein beim Lesen geänderter Ordner: die nächste Suche beginnt neu, statt nie mehr.
                        MilosMapClient.LOG.warn("Could not list the map tiles", e);
                        Minecraft.getInstance().execute(() -> listingRunning = false);
                    }
                });
            }
        }
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseXNow, int mouseYNow) {
        int mx = mouseXNow, my = mouseYNow;
        MapStore store = MilosMapClient.store();
        g.fill(0, 0, width, height, 0xFF0E1216);
        if (store == null) {
            // Without a world (from Mod Menu) there is only the window: sharing, settings and help.
            String words = Minecraft.getInstance().level == null ? title.getString() : text("milos_map.screen.no_world");
            int free = panel.section() == null ? width : width - panel.width() - SidePanel.RAIL - 16;
            if (font.width(words) < free) g.centeredText(font, words, free / 2, height / 2, 0xFFFFFFFF);
            panel.draw(g, mx, my);
            search.setVisible(false);
            drawWidgets(g);
            drawRail(g, mx, my);
            return;
        }
        String viewed = MilosMapClient.viewedLayer();
        String dimension = SharedMap.shown(viewed);
        if (!dimension.equals(listedLayer)) listTiles();
        followPlayer(viewed);

        long started = System.nanoTime();
        int blank = 0, coarse = 0;
        MapTextures.newFrame();
        MapTextures.pump(1_000_000L);
        double pixels = zoom * Minecraft.getInstance().getWindow().getGuiScale();
        g.enableScissor(0, 0, width, height);
        int lod = tileLod(pixels);
        double left = screenToBlockX(0), right = screenToBlockX(width);
        double topEdge = screenToBlockZ(0), bottomEdge = screenToBlockZ(height);
        List<int[]> shown = new ArrayList<>();
        for (int[] r : regions) {
            double x0 = r[0] * (double) Region.SIZE, z0 = r[1] * (double) Region.SIZE;
            if (x0 <= right && x0 + Region.SIZE >= left && z0 <= bottomEdge && z0 + Region.SIZE >= topEdge) shown.add(r);
        }
        double viewX = (left + right) / 2, viewZ = (topEdge + bottomEdge) / 2;
        shown.sort((a, b) -> {
            double da = distance((a[0] + 0.5) * Region.SIZE - viewX, (a[1] + 0.5) * Region.SIZE - viewZ);
            double db = distance((b[0] + 0.5) * Region.SIZE - viewX, (b[1] + 0.5) * Region.SIZE - viewZ);
            return Double.compare(da, db);
        });
        shiftWorld(g);
        beginWorld(g);
        drawWebOverviews(g, dimension, shown, left, right, topEdge, bottomEdge);
        for (int[] r : shown) {
            int x0 = r[0] * Region.SIZE - anchorX, z0 = r[1] * Region.SIZE - anchorZ, size = Region.SIZE;
            MapTextures.Tex tex = MapTextures.get(store, dimension, r[0], r[1], lod);
            // The website's overview image underneath: no bare gray square while the tile itself is still being built.
            Identifier over = sharedRegions.contains(r[0] + "/" + r[1])
                    ? MapTextures.overview(dimension, r[0], r[1], pixels <= 2 || tex == null) : null;
            if (over != null) Compat.blit(g, over, x0, z0, size, size, MapTextures.OVERVIEW, MapTextures.OVERVIEW);
            if (tex == null) {
                coarse++;
                if (over == null) blank++;
                if (over == null) g.fill(x0, z0, x0 + size, z0 + size, 0xFF1A2128);
                continue;
            }
            Compat.blit(g, tex.id(), x0, z0, size, size, tex.size(), tex.size());
            // Nur ein gröberes Ersatzbild da: das Bild der Webseite ist schärfer und kommt darüber, bis die Kachel fertig ist.
            if (over != null && lod < 4 && tex.size() < MapTextures.OVERVIEW) {
                Compat.blit(g, over, x0, z0, size, size, MapTextures.OVERVIEW, MapTextures.OVERVIEW);
            }
        }

        coarse += drawPieces(g, store, dimension, left, right, topEdge, bottomEdge, pixels);
        BiomeLayer.drawBorders(g, dimension, left, right, topEdge, bottomEdge, anchorX, anchorZ, zoom);
        g.pose().popMatrix();
        BiomeLayer.fetch(dimension, left, right, topEdge, bottomEdge);
        // Beide rechnen ab dem linken Rand; im verschobenen Kartenbild liegt der um den Rest weiter rechts.
        double fromX = left + shiftX() / zoom, fromZ = topEdge + shiftZ() / zoom;
        BiomeLayer.drawFineBorders(g, dimension, fromX, right, fromZ, bottomEdge, zoom);
        BiomeLayer.drawNames(g, font, dimension, fromX, right, fromZ, bottomEdge, zoom);
        if (Settings.ageView) drawAges(g, viewed);
        drawTarget(g, viewed);
        drawLiveAreas(g, dimension);

        // Selection rectangle
        int[] sel = Settings.selection;
        if (sel != null) {
            int minX = Math.min(sel[0], sel[2]), maxX = Math.max(sel[0], sel[2]), minZ = Math.min(sel[1], sel[3]), maxZ = Math.max(sel[1], sel[3]);
            int sx0 = (int) Math.round(blockToScreenX(minX)), sx1 = (int) Math.round(blockToScreenX(maxX + 1));
            int sz0 = (int) Math.round(blockToScreenZ(minZ)), sz1 = (int) Math.round(blockToScreenZ(maxZ + 1));
            g.fill(sx0, sz0, sx1, sz1, 0x3340A0FF);
            g.outline(sx0, sz0, Math.max(1, sx1 - sx0), Math.max(1, sz1 - sz0), 0xFF40A0FF);
        }

        Features.each(feature -> feature.draw(g, this, mx, my));
        edgeTooltip = null;
        heads.clear();
        hoveredName = null;
        String creature = drawCreatures(g, viewed, mx, my);
        drawOthers(g, viewed);

        // You, with your own head
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && Names.dimensionOf(dimension).equals(Names.dimensionOf(MilosMapClient.currentLayer()))) {
            int px = (int) Math.round(blockToScreenX(mc.player.getX())), pz = (int) Math.round(blockToScreenZ(mc.player.getZ()));
            rim(g, px, pz, 0xFFFFFFFF);
            PlayerFaceExtractor.extractRenderState(g, mc.player.getSkin(), px - 3, pz - 3, 6);
            heads.add(new Head(mc.getUser().getName(), px, pz, 6));
        }
        drawSelectionClose(g, mx, my);
        g.pose().popMatrix();
        for (Head head : heads) if (Math.abs(mx - head.x()) <= head.reach() && Math.abs(my - head.z()) <= head.reach()) hoveredName = head.name();
        if (hoveredName != null && !panel.contains(mx, my)) drawName(g, hoveredName);
        else if (creature != null && !panel.contains(mx, my)) GuiStyle.tooltip(g, font, creature, mx + 8, my + 8, width, height);
        g.disableScissor();
        if (!panel.contains(mx, my)) findEdgeTooltip(mx, my);

        boolean wide = panel.section() != null && panel.section().wide();
        search.setVisible(!wide);
        if (!wide) {
            drawBottomLine(g, mx, my, viewed, sel);
            drawInfo(g, mx, my);
            drawLayerDropdown(g, mx, my);
            search.drawBox(g, mx, my);
            drawWidget(g, search.field());
        }
        panel.draw(g, mx, my);
        drawWidgets(g);
        if (!wide) Features.each(feature -> feature.drawOver(g, this, mx, my));
        if (!wide) search.drawList(g, font, mx, my);
        drawRail(g, mx, my);
        drawMenu(g, mx, my);
        if (edgeTooltip != null) GuiStyle.tooltip(g, font, edgeTooltip, mx + 8, my + 8, width, height);
        Messung.karte(System.nanoTime() - started, blank, coarse);
    }

    /** Status und Hinweis neben dem Suchfeld; die Mini-Zeile darüber. */
    private void drawBottomLine(GuiGraphicsExtractor g, int mx, int my, String viewed, int[] sel) {
        String statusText = MilosMapClient.renderLine().getString();
        Component guide = Guide.line();
        String first = !statusText.isEmpty() ? statusText : guide != null ? guide.getString()
                : sel == null ? Component.translatable("milos_map.screen.hint").getString() : "";
        int color = !statusText.isEmpty() ? MilosMapClient.rendering ? 0xFFFFD060 : MilosMapClient.renderFailed ? 0xFFE0A0A0 : 0xFFA0D0A0
                : guide != null ? 0xFFFF9090 : 0xFFB0C0D0;
        if (following != null) {
            String words = font.plainSubstrByWidth(Component.translatable("milos_map.screen.following", following).getString(), width - 16);
            int w = font.width(words) + 10, x = (width - w) / 2;
            g.fill(x, 30, x + w, 44, 0xC0000000);
            g.text(font, words, x + 5, 33, 0xFF80E090);
        }
        int from = MapSearch.LEFT + MapSearch.WIDTH + 4, room = width - from - SidePanel.RAIL - 8;
        first = font.plainSubstrByWidth(first, Math.max(20, room));
        int y = height - 17;
        // Eine eigene Zeile: Mini bleibt an, andere Meldungen kommen und gehen.
        if (Settings.mini) {
            String mini = font.plainSubstrByWidth(text("milos_map.screen.mini"), Math.max(20, room));
            g.fill(from, y - 16, from + 8 + font.width(mini), y - 4, 0xB0000000);
            g.outline(from, y - 16, font.width(mini) + 8, 12, 0x60505050);
            g.text(font, mini, from + 4, y - 14, 0xFFFFD060);
        }
        if (!first.isEmpty()) {
            int w = font.width(first) + 8;
            g.fill(from, y - 2, from + w, y + 10, 0xB0000000);
            g.outline(from, y - 2, w, 12, 0x60505050);
            g.text(font, first, from + 4, y, color);
        }
    }

    /** Oben rechts nur kurz: Koordinaten (unter der Maus, sonst deine), Tag oder Nacht und die Uhrzeit. */
    private void drawInfo(GuiGraphicsExtractor g, int mx, int my) {
        Minecraft mc = Minecraft.getInstance();
        boolean onMap = !panel.contains(mx, my) && !search.contains(mx, my);
        int blockX = (int) Math.floor(screenToBlockX(mx)), blockZ = (int) Math.floor(screenToBlockZ(my));
        if ((mx <= 0 && my <= 0 || !onMap) && mc.player != null) {
            blockX = mc.player.getBlockX();
            blockZ = mc.player.getBlockZ();
        }
        String words = "X " + blockX + "  Z " + blockZ;
        ChunkTimes times = MilosMapClient.times();
        String viewed = MilosMapClient.viewedLayer();
        if (onMap && times != null && Settings.seenShown()) {
            // When you saw it is known for your own layer only, never for "with the shared map on top".
            int[] tile = loadedTimes(times, viewed, Math.floorDiv(blockX, Region.SIZE), Math.floorDiv(blockZ, Region.SIZE));
            int at = tile == null ? 0 : tile[Math.floorMod(blockZ >> 4, ChunkTimes.SIDE) * ChunkTimes.SIDE + Math.floorMod(blockX >> 4, ChunkTimes.SIDE)];
            if (at != 0) words = Component.translatable("milos_map.screen.seen", MilosMapClient.clock(at)).getString() + "  " + words;
        }
        Long ticks = DayNightFeature.ticks(this);
        String time = ticks == null ? "" : text(DayNightFeature.night(ticks) ? "milosmap_daynight.short.night" : "milosmap_daynight.short.day") + " " + DayNightFeature.clock(ticks);
        int w = font.width(words) + 10 + (time.isEmpty() ? 0 : font.width(time) + 22);
        int x = width - w - 6;
        g.fill(x, UI_TOP, x + w, UI_TOP + 16, 0x90101010);
        g.outline(x, UI_TOP, w, 16, 0x80808080);
        g.text(font, words, x + 5, UI_TOP + 4, GuiStyle.WHITE);
        if (time.isEmpty()) return;
        int at = x + 10 + font.width(words);
        Icons.draw(g, DayNightFeature.night(ticks) ? "night" : "sun", at, UI_TOP + 2);
        g.text(font, time, at + 14, UI_TOP + 4, GuiStyle.WHITE);
    }

    /** Kartenstücke, die noch nicht gebaut sind: das Übersichtsbild der Webseite steht schon da. */
    private void drawWebOverviews(GuiGraphicsExtractor g, String dimension, List<int[]> built, double left, double right, double top, double bottom) {
        if (!SharedMap.active() || !dimension.endsWith(MapStore.SHARED)) return;
        int fromX = Math.floorDiv((int) Math.floor(left), Region.SIZE), toX = Math.floorDiv((int) Math.floor(right), Region.SIZE);
        int fromZ = Math.floorDiv((int) Math.floor(top), Region.SIZE), toZ = Math.floorDiv((int) Math.floor(bottom), Region.SIZE);
        if ((long) (toX - fromX + 1) * (toZ - fromZ + 1) > SharedMap.MOST_OVERVIEWS_IN_VIEW) return;
        Set<Long> have = new HashSet<>();
        for (int[] r : built) have.add((long) r[0] << 32 | r[1] & 0xFFFFFFFFL);
        for (int rz = fromZ; rz <= toZ; rz++) {
            for (int rx = fromX; rx <= toX; rx++) {
                if (have.contains((long) rx << 32 | rz & 0xFFFFFFFFL) || SharedMap.overview(dimension, rx, rz) == null) continue;
                Identifier over = MapTextures.overview(dimension, rx, rz, true);
                if (over != null) Compat.blit(g, over, rx * Region.SIZE - anchorX, rz * Region.SIZE - anchorZ, Region.SIZE, Region.SIZE,
                        MapTextures.OVERVIEW, MapTextures.OVERVIEW);
            }
        }
    }

    /** Tells the shared map what is on screen: only that is fetched from the server, and only while this screen is open. */
    private void lookAtShared() {
        if (!SharedMap.active() || width == 0) return;
        SharedMap.look(MilosMapClient.viewedLayer(),
                Math.floorDiv((int) Math.floor(screenToBlockX(0)), Region.SIZE), Math.floorDiv((int) Math.floor(screenToBlockX(width)), Region.SIZE),
                Math.floorDiv((int) Math.floor(screenToBlockZ(0)), Region.SIZE), Math.floorDiv((int) Math.floor(screenToBlockZ(height)), Region.SIZE));
    }

    /**
     * Zoomed in close: the blocks with their textures, relief and shadows, as on the website and in exported pictures.
     * The resolution follows the screen pixels per block up to 128, so high-resolution resource packs stay sharp.
     * Liefert, wie viele sichtbare Stücke noch fehlen.
     */
    private int drawPieces(GuiGraphicsExtractor g, MapStore store, String layer, double left, double right, double topEdge, double bottomEdge, double pixels) {
        if (pixels < 1.5) return 0;
        int px = MapBridge.detailPx(pixels), side = MapTextures.pieceBlocks(px);
        int x1 = Math.floorDiv((int) Math.floor(left), side), x2 = Math.floorDiv((int) Math.floor(right), side);
        int z1 = Math.floorDiv((int) Math.floor(topEdge), side), z2 = Math.floorDiv((int) Math.floor(bottomEdge), side);
        // Far out the one-pixel tiles are the right picture already; thousands of small textures would only cost the game.
        if ((long) (x2 - x1 + 1) * (z2 - z1 + 1) > 1024) return 0;
        List<int[]> pieces = new ArrayList<>();
        for (int bz = z1; bz <= z2; bz++) for (int bx = x1; bx <= x2; bx++) pieces.add(new int[] {bx, bz});
        double viewX = (left + right) / 2 / side, viewZ = (topEdge + bottomEdge) / 2 / side;
        pieces.sort((a, b) -> {
            double da = distance(a[0] + 0.5 - viewX, a[1] + 0.5 - viewZ);
            double db = distance(b[0] + 0.5 - viewX, b[1] + 0.5 - viewZ);
            return Double.compare(da, db);
        });
        int missing = 0;
        for (int[] piece : pieces) {
            int bx = piece[0], bz = piece[1];
            Identifier id = MapTextures.detail(store, layer, bx, bz, px);
            if (id == null) {
                missing++;
                continue;
            }
            Compat.blit(g, id, bx * side - anchorX, bz * side - anchorZ, side, side, side * px, side * px);
        }
        return missing;
    }

    /** Ganzer Block, auf den sich die Kacheln beim Zeichnen beziehen. */
    private int anchorX, anchorZ;

    /**
     * Ab hier wird in Blöcken gezeichnet, relativ zum Anker. Die Kacheln behalten so beim Bewegen und Zoomen ihre Lage
     * zueinander; einzeln auf ganze Bildpunkte gerundet rückten sie gegeneinander.
     */
    private void beginWorld(GuiGraphicsExtractor g) {
        anchorX = (int) Math.floor(centerX);
        anchorZ = (int) Math.floor(centerZ);
        g.pose().pushMatrix();
        g.pose().translate((float) blockToScreenX(anchorX), (float) blockToScreenZ(anchorZ));
        g.pose().scale((float) zoom, (float) zoom);
    }

    /** Ein Bildpunkt einer Kachel darf höchstens so viele Bildschirmpunkte breit sein; darüber sieht die Karte grob aus. */
    private static final double COARSEST = 1.5;

    /**
     * Blöcke je Bildpunkt einer Kachel (1, 2, 4, 8 oder 16) bei {@code pixels} Bildschirmpunkten je Block. Gemessen am
     * Bildschirm, nicht an der Oberflächengröße des Spiels: sonst ist das Bild bei großer Oberfläche viel gröber als nötig.
     */
    static int tileLod(double pixels) {
        int lod = 1;
        while (lod < 16 && pixels * lod * 2 <= COARSEST) lod <<= 1;
        return lod;
    }

    private static double distance(double dx, double dz) {
        return dx * dx + dz * dz;
    }

    private static String listKey(String layer) {
        return MilosMapClient.worldKey() + "|" + layer;
    }

    /** So viele Bildpunkte an scharfen Stücken liegen bei geschlossener Karte höchstens bereit. */
    private static final long WARM_PIXELS = 16L << 20;

    /**
     * Die Stücke, die die Karte beim Öffnen rund um dich zeigen würde, beim zuletzt genutzten Zoom. Nah herangezoomt
     * nicht: dort sind es große Bilder, deren Hochladen beim Spielen ruckeln könnte, und wenige, die schnell gezeichnet sind.
     */
    static void warmPieces(MapStore store, String layer, double x, double z) {
        loadZoom();
        var window = Minecraft.getInstance().getWindow();
        double pixels = zoom * window.getGuiScale();
        if (pixels < 1.5) return;
        int px = MapBridge.detailPx(pixels), side = MapTextures.pieceBlocks(px);
        if (px > 16) return;
        double halfWidth = window.getGuiScaledWidth() / zoom / 2, halfHeight = window.getGuiScaledHeight() / zoom / 2;
        int x1 = Math.floorDiv((int) Math.floor(x - halfWidth), side), x2 = Math.floorDiv((int) Math.floor(x + halfWidth), side);
        int z1 = Math.floorDiv((int) Math.floor(z - halfHeight), side), z2 = Math.floorDiv((int) Math.floor(z + halfHeight), side);
        // Nicht mehr, als neben den Kacheln Platz hat: sonst zeichnet das Vorbereiten im Kreis, was gleich wieder weichen muss.
        long most = Math.min(200, WARM_PIXELS / ((long) side * px * side * px));
        while ((long) (x2 - x1 + 1) * (z2 - z1 + 1) > most) {
            if (x2 - x1 > z2 - z1) { x1++; x2--; } else { z1++; z2--; }
        }
        for (int bz = z1; bz <= z2; bz++) for (int bx = x1; bx <= x2; bx++) MapTextures.warmPiece(store, layer, bx, bz, px);
    }

    /** The areas the server takes blocks from: a green frame and, when there is room, their name. */
    private void drawLiveAreas(GuiGraphicsExtractor g, String layer) {
        Worlds.World world = liveWorld;
        if (world == null) return;
        for (Worlds.Area area : world.areas()) {
            if (!areaOnLayer(area, layer) || nested(area, world.areas())) continue;
            int sx0 = (int) Math.round(blockToScreenX(Math.min(area.x1(), area.x2())));
            int sx1 = (int) Math.round(blockToScreenX(Math.max(area.x1(), area.x2()) + 1));
            int sz0 = (int) Math.round(blockToScreenZ(Math.min(area.z1(), area.z2())));
            int sz1 = (int) Math.round(blockToScreenZ(Math.max(area.z1(), area.z2()) + 1));
            g.outline(sx0, sz0, Math.max(1, sx1 - sx0), Math.max(1, sz1 - sz0), 0xFF40E090);
            if (!area.name().isEmpty() && sx1 - sx0 > font.width(area.name()) + 8 && sz1 - sz0 > 14) {
                int w = font.width(area.name()) + 6;
                // Liegt die Ecke außerhalb des Bildes, rückt der Name an den sichtbaren Rand: eine einzelne grüne Linie erklärt sich so selbst.
                int x = Math.max(sx0 + 2, Math.min(sx1 - w - 2, 4)), y = Math.max(sz0 + 2, Math.min(sz1 - 13, 34));
                g.fill(x, y, x + w, y + 11, 0xC0000000);
                g.text(font, area.name(), x + 3, y + 2, 0xFF80E090);
            }
        }
    }

    /**
     * Ein Gebiet, das ganz in einem gleichnamigen derselben Dimension liegt (etwa mit eigener Höhe von der Verwaltungsseite),
     * zählt wie bisher, bekommt aber keinen eigenen Rahmen: sonst stünde derselbe Name zweimal ineinander da.
     */
    private static boolean nested(Worlds.Area area, List<Worlds.Area> all) {
        for (Worlds.Area other : all) {
            if (other == area || !other.dimension().equals(area.dimension()) || !baseName(other).equals(baseName(area))) continue;
            boolean inside = Math.min(other.x1(), other.x2()) <= Math.min(area.x1(), area.x2()) && Math.max(other.x1(), other.x2()) >= Math.max(area.x1(), area.x2())
                    && Math.min(other.z1(), other.z2()) <= Math.min(area.z1(), area.z2()) && Math.max(other.z1(), other.z2()) >= Math.max(area.z1(), area.z2());
            if (inside && (surface(other) > surface(area) || other.yMin() == null && area.yMin() != null)) return true;
        }
        return false;
    }

    private static String baseName(Worlds.Area area) {
        return area.name().replaceAll("\\s*\\(?Nether\\)?$", "").trim();
    }

    private static long surface(Worlds.Area a) {
        return (long) (Math.abs(a.x2() - a.x1()) + 1) * (Math.abs(a.z2() - a.z1()) + 1);
    }

    private static boolean areaOnLayer(Worlds.Area area, String layer) {
        String dimension = Names.dimensionOf(layer);
        return switch (area.dimension()) {
            case "nether" -> dimension.equals("minecraft_the_nether");
            case "end" -> dimension.equals("minecraft_the_end");
            default -> dimension.equals("minecraft_overworld");
        };
    }

    /** Kreaturen um dich, nur auf deiner Ebene und nah genug herangezoomt; gibt den Namen unter der Maus zurück. */
    private String drawCreatures(GuiGraphicsExtractor g, String layer, int mouseX, int mouseY) {
        if (!RadarSettings.onMap() || zoom < 0.5 || !Names.dimensionOf(layer).equals(Names.dimensionOf(MilosMapClient.currentLayer()))) return null;
        int size = RadarSettings.size();
        String under = null;
        for (Radar.Spot spot : Radar.around()) {
            int x = (int) Math.round(blockToScreenX(spot.x())), z = (int) Math.round(blockToScreenZ(spot.z()));
            if (x < 0 || x > width || z < 0 || z > height) continue;
            g.pose().pushMatrix();
            g.pose().translate(x, z);
            MobIcons.draw(g, spot, size);
            g.pose().popMatrix();
            if (Math.abs(mouseX - x) <= 3 && Math.abs(mouseY - z) <= 3) under = spot.entity().getDisplayName().getString();
        }
        return under;
    }

    /**
     * Die anderen Spieler der Karte: sichtbar wie bisher mit Kopf und Name; außerhalb des Ausschnitts als kleine,
     * gruppierbare Randmarke. Die Liste kommt schon rechtegeprüft vom Kartenserver, die Randlogik erweitert keine Sichtbarkeit.
     */
    private void drawOthers(GuiGraphicsExtractor g, String layer) {
        edgeGroups = List.of();
        Minecraft mc = Minecraft.getInstance();
        // The name the map server gives the dimension, with the world prefix if the world has one.
        String dimension = SharedMap.positionDimension(layer), me = mc.getUser().getName();
        List<SharedMap.Player> shared = SharedMap.players();
        if (dimension == null || shared.isEmpty() || ServerRules.blocked(ServerRules.Block.PLAYERS)) return;
        List<SharedMap.Player> all = new ArrayList<>(shared);
        all.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        List<EdgeHit> outside = new ArrayList<>();
        Map<String, Vec3> near = MapBridge.inSight(dimension);
        for (SharedMap.Player other : all) {
            if (!other.dimension().equals(dimension) || other.name().equalsIgnoreCase(me)) continue;
            // In Sichtweite zählt, was der Client selbst sieht; sonst wird zwischen den Meldungen gerechnet.
            Vec3 seen = near.get(other.name().toLowerCase(Locale.ROOT));
            Tracks.Point at = seen != null ? new Tracks.Point(seen.x, seen.z) : SharedMap.position(other);
            double bx = blockToScreenX(at.x()), bz = blockToScreenZ(at.z());
            int x = (int) Math.round(bx), z = (int) Math.round(bz);
            if (x >= 0 && x <= width && z >= 0 && z <= height) {
                drawVisiblePlayer(g, other, x, z);
                continue;
            }
            EdgeHit hit = edgeHit(other, bx, bz);
            if (hit != null) outside.add(hit);
        }
        edgeGroups = EdgeMarks.group(outside, EdgeHit::x, EdgeHit::z, EDGE_APART);
        g.pose().pushMatrix();
        g.pose().translate(-shiftX(), -shiftZ());
        for (List<EdgeHit> group : edgeGroups) drawEdgeGroup(g, group);
        g.pose().popMatrix();
    }

    /** Spieler im sichtbaren Ausschnitt: ein kleiner Kopf an der echten Position; der Name erscheint erst unter der Maus. */
    private void drawVisiblePlayer(GuiGraphicsExtractor g, SharedMap.Player other, int x, int z) {
        rim(g, x, z, other.afk() ? PLAYER_AFK : PLAYER_ONLINE);
        MapBridge.head(g, other.name(), x - 3, z - 3, 6);
        heads.add(new Head(other.name(), x, z, 6));
    }

    /** Ein dünner Rahmen um einen 6 großen Kopf: je ein halber Punkt Farbe und Schwarz. */
    private static void rim(GuiGraphicsExtractor g, int x, int z, int color) {
        g.pose().pushMatrix();
        g.pose().translate(x, z);
        g.pose().scale(0.5f, 0.5f);
        g.fill(-8, -8, 8, 8, 0xFF000000);
        g.fill(-7, -7, 7, 7, color);
        g.pose().popMatrix();
    }

    private void drawName(GuiGraphicsExtractor g, String name) {
        for (Head head : heads) {
            if (!head.name().equals(name)) continue;
            int w = font.width(name);
            g.fill(head.x() - w / 2 - 2, head.z() + 7, head.x() + w / 2 + 2, head.z() + 17, 0xC0000000);
            g.centeredText(font, name, head.x(), head.z() + 8, 0xFFFFFFFF);
            return;
        }
    }

    // ----- Jemandem folgen ----------------------------------------------------------------------------------------------

    /** Hält die verfolgte Person in der Mitte, solange sie in der gezeigten Dimension ist. */
    private void followPlayer(String viewed) {
        if (following == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && following.equalsIgnoreCase(mc.getUser().getName())) {
            if (Names.dimensionOf(viewed).equals(Names.dimensionOf(MilosMapClient.currentLayer()))) centerOn(mc.player.getX(), mc.player.getZ());
            return;
        }
        String dimension = SharedMap.positionDimension(viewed);
        if (dimension == null) return;
        for (SharedMap.Player other : SharedMap.players()) {
            if (!other.name().equalsIgnoreCase(following) || !other.dimension().equals(dimension)) continue;
            Vec3 seen = MapBridge.inSight(dimension).get(other.name().toLowerCase(Locale.ROOT));
            Tracks.Point at = seen != null ? new Tracks.Point(seen.x, seen.z) : SharedMap.position(other);
            centerOn(at.x(), at.z());
        }
    }

    private void follow(String name) {
        following = name.equalsIgnoreCase(following) ? null : name;
    }

    /** Wen die Karte unter diesem Punkt zeigt: ein Kopf oder eine Randmarke. */
    private Head headAt(double x, double y) {
        for (int i = heads.size() - 1; i >= 0; i--) {
            Head head = heads.get(i);
            if (Math.abs(x - head.x()) <= head.reach() && Math.abs(y - head.z()) <= head.reach()) return head;
        }
        for (List<EdgeHit> group : edgeGroups) {
            EdgeHit first = group.get(0);
            int reach = edgeBox(group.size()) / 2 + 2;
            int gx = (int) Math.round(first.x()), gz = (int) Math.round(first.z());
            if (Math.abs(x - gx) <= reach && Math.abs(y - gz) <= reach) return new Head(first.player().name(), gx, gz, reach);
        }
        return null;
    }

    /** Erster Schnitt des Strahls Kartenmitte → Spieler mit dem freien inneren Bildrand. */
    private EdgeHit edgeHit(SharedMap.Player player, double x, double z) {
        int right = panel.section() == null ? EDGE + 8 : panel.width() + SidePanel.RAIL + 24;
        double minX = EDGE, maxX = width - right, minY = EDGE_TOP, maxY = height - EDGE_BOTTOM;
        if (maxX <= minX + 30) { minX = EDGE; maxX = width - EDGE; }
        if (maxY <= minY + 30) { minY = EDGE_TOP; maxY = height - EDGE_BOTTOM; }
        double[] at = EdgeMarks.place(x, z, width / 2.0, height / 2.0, minX, maxX, minY, maxY);
        double dx = x - width / 2.0, dz = z - height / 2.0, length = Math.hypot(dx, dz);
        return at == null || length == 0 ? null : new EdgeHit(player, at[0], at[1], dx / length, dz / length);
    }

    private static int edgeBox(int count) {
        return count == 1 ? 10 : 18;
    }

    /** Eine kompakte Randmarke: bis zu drei Köpfe, Mengenabzeichen und ein Pfeil in Richtung der Spieler. */
    private void drawEdgeGroup(GuiGraphicsExtractor g, List<EdgeHit> group) {
        EdgeHit first = group.get(0);
        int x = (int) Math.round(first.x()), z = (int) Math.round(first.z()), count = group.size();
        boolean afk = true;
        double dx = 0, dz = 0;
        for (EdgeHit hit : group) {
            afk &= hit.player().afk();
            dx += hit.dx();
            dz += hit.dz();
        }
        if (Math.hypot(dx, dz) < 0.01) {
            dx = first.dx();
            dz = first.dz();
        }
        int color = afk ? PLAYER_AFK : PLAYER_ONLINE;
        int box = edgeBox(count);
        g.fill(x - box / 2 - 1, z - box / 2 - 1, x + box / 2 + 1, z + box / 2 + 1, 0xE0000000);
        g.fill(x - box / 2, z - box / 2, x + box / 2, z + box / 2, color);
        if (count == 1) {
            MapBridge.head(g, first.player().name(), x - 4, z - 4, 8);
        } else {
            int[][] places = {{-7, -3, 7}, {-3, -5, 7}, {1, -7, 7}};
            int shown = Math.min(3, count);
            for (int i = 0; i < shown; i++) {
                MapBridge.head(g, group.get(i).player().name(), x + places[i][0], z + places[i][1], places[i][2]);
            }
            String number = count > 99 ? "99+" : String.valueOf(count);
            int nw = font.width(number) + 3;
            g.fill(x + box / 2 - nw, z + box / 2 - 8, x + box / 2 + 1, z + box / 2 + 1, 0xE0000000);
            g.text(font, number, x + box / 2 - nw + 2, z + box / 2 - 7, 0xFFFFFFFF);
        }

        double length = Math.hypot(dx, dz);
        int ax = clamp((int) Math.round(x + dx / length * 12), 5, width - 5);
        int az = clamp((int) Math.round(z + dz / length * 12), 7, height - 4);
        // Die Kartenrichtung: Norden ist oben, nicht die Blickrichtung des eigenen Spielers.
        String arrow = Guide.arrow(Math.toDegrees(Math.atan2(dx, -dz)));
        int aw = font.width(arrow);
        g.fill(ax - aw / 2 - 2, az - 2, ax + aw / 2 + 2, az + 8, 0xD0000000);
        g.centeredText(font, arrow, ax, az, color);
    }

    private void findEdgeTooltip(int mouseX, int mouseY) {
        for (List<EdgeHit> group : edgeGroups) {
            EdgeHit first = group.get(0);
            int reach = edgeBox(group.size()) / 2 + 4;
            if (Math.abs(mouseX - Math.round(first.x())) > reach || Math.abs(mouseY - Math.round(first.z())) > reach) continue;
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < Math.min(3, group.size()); i++) {
                if (i > 0) names.append(", ");
                names.append(group.get(i).player().name());
            }
            if (group.size() > 3) names.append(" +").append(group.size() - 3);
            edgeTooltip = names.toString();
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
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
    private void drawTarget(GuiGraphicsExtractor g, String layer) {
        Guide.Coverage c = Guide.coverage();
        if (c == null || !c.area().layer().equals(layer)) return;
        int left = Math.max(c.cx1(), (int) Math.floor(screenToBlockX(0)) >> 4), right = Math.min(c.cx1() + c.wide() - 1, (int) Math.floor(screenToBlockX(width)) >> 4);
        int top = Math.max(c.cz1(), (int) Math.floor(screenToBlockZ(0)) >> 4), bottom = Math.min(c.cz1() + c.high() - 1, (int) Math.floor(screenToBlockZ(height)) >> 4);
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
    private void drawAges(GuiGraphicsExtractor g, String layer) {
        ChunkTimes times = MilosMapClient.times();
        if (times == null) return;
        long now = System.currentTimeMillis() / 1000;
        for (int[] r : regions) {
            double x0 = r[0] * (double) Region.SIZE, z0 = r[1] * (double) Region.SIZE;
            if (x0 > screenToBlockX(width) || x0 + Region.SIZE < screenToBlockX(0) || z0 > screenToBlockZ(height) || z0 + Region.SIZE < screenToBlockZ(0)) continue;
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

    // ----- Die Spalte rechts und die Ebenenwahl ------------------------------------------------------------------------------

    /** Die Plätze der Reihe neben dem Knopf in der Ecke, nach links. */
    private List<String> moreItems() {
        List<String> items = new ArrayList<>();
        for (String id : MORE) {
            if (id.equals("gallery") ? MilosMapClient.store() != null : panel.tabs().stream().anyMatch(t -> t.id().equals(id))) items.add(id);
        }
        return items;
    }

    private int[] corner() {
        return new int[] {width - SidePanel.RAIL + 2, height - 6 - ICON};
    }

    private PanelTab tab(String id) {
        return panel.tabs().stream().filter(t -> t.id().equals(id)).findFirst().orElse(null);
    }

    private void drawRail(GuiGraphicsExtractor g, int mx, int my) {
        String tip = null;
        for (String id : RAIL) {
            int[] at = rail(id);
            PanelTab tab = tab(id);
            if (at == null || tab == null) continue;
            boolean over = inside(mx, my, at[0], at[1], ICON, ICON);
            GuiStyle.iconButton(g, at[0], at[1], tab.symbol(), over, panel.shows(tab));
            tab.decorate(g, at[0], at[1]);
            if (over) tip = text(tab.titleKey());
        }
        int[] corner = corner();
        boolean over = inside(mx, my, corner[0], corner[1], ICON, ICON);
        // Dezent: erst unter der Maus ein richtiger Knopf.
        if (over || moreOpen) GuiStyle.iconButton(g, corner[0], corner[1], "dots", over, moreOpen);
        else {
            g.fill(corner[0], corner[1], corner[0] + ICON, corner[1] + ICON, 0x60101010);
            Icons.draw(g, "dots", corner[0] + 4, corner[1] + 4);
        }
        PanelTab share = tab("share");
        if (share != null && !moreOpen) share.decorate(g, corner[0], corner[1]);
        if (moreOpen) {
            List<String> items = moreItems();
            for (int i = 0; i < items.size(); i++) {
                int x = corner[0] - (i + 1) * (ICON + ICON_GAP);
                boolean hover = inside(mx, my, x, corner[1], ICON, ICON);
                PanelTab tab = tab(items.get(i));
                GuiStyle.iconButton(g, x, corner[1], tab == null ? "gallery" : tab.symbol(), hover, tab != null && panel.shows(tab));
                if (tab != null) tab.decorate(g, x, corner[1]);
                if (hover) tip = tab == null ? text("milos_map.button.gallery") : text(tab.titleKey());
            }
        }
        if (tip != null) GuiStyle.tooltip(g, font, tip, mx - font.width(tip) - 12, my - 6, width, height);
    }

    private boolean pressRail(String id) {
        moreOpen = false;
        if (id.equals("gallery")) {
            if (MilosMapClient.store() == null) return false;
            Minecraft.getInstance().setScreenAndShow(new GalleryScreen(this));
            return true;
        }
        PanelTab tab = tab(id);
        if (tab == null) return false;
        DrawingFeature.closeTools();
        panel.show(panel.shows(tab) ? "" : id);
        return true;
    }

    private boolean clickRail(double x, double y) {
        for (String id : RAIL) {
            int[] at = rail(id);
            if (at == null || id.equals("draw") || !inside(x, y, at[0], at[1], ICON, ICON)) continue;
            GuiStyle.clickSound();
            moreOpen = false;
            pressRail(id);
            return true;
        }
        int[] corner = corner();
        if (inside(x, y, corner[0], corner[1], ICON, ICON)) {
            GuiStyle.clickSound();
            moreOpen = !moreOpen;
            return true;
        }
        if (moreOpen) {
            List<String> items = moreItems();
            for (int i = 0; i < items.size(); i++) {
                if (!inside(x, y, corner[0] - (i + 1) * (ICON + ICON_GAP), corner[1], ICON, ICON)) continue;
                GuiStyle.clickSound();
                moreOpen = false;
                pressRail(items.get(i));
                return true;
            }
            moreOpen = false;
        }
        return false;
    }

    /** Layers of your own map, plus the dimensions for which the server has live areas even if you have not been there yet. */
    private List<String> dropdownLayers() {
        List<String> own = MilosMapClient.layers(recordedLayers);
        List<String> layers = new ArrayList<>(own);
        Worlds.World world = liveWorld;
        if (world != null) {
            for (Worlds.Area area : world.areas()) {
                String layer = layerFor(area.dimension(), own);
                if (!layers.contains(layer)) layers.add(layer);
            }
        }
        return layers;
    }

    private void drawLayerDropdown(GuiGraphicsExtractor g, int mx, int my) {
        int wide = DROP_W;
        boolean active = layerOpen || inside(mx, my, DROP_X, UI_TOP, wide, ICON);
        // Halb durchsichtig, deckend unter der Maus und offen.
        g.fill(DROP_X, UI_TOP, DROP_X + wide, UI_TOP + ICON, active ? 0xF4101010 : 0x90101010);
        g.outline(DROP_X, UI_TOP, wide, ICON, active ? 0xFFA0A0A0 : 0x80808080);
        String shown = font.plainSubstrByWidth(layerName(MilosMapClient.viewedLayer()), wide - 26);
        g.text(font, shown, DROP_X + 7, UI_TOP + 6, GuiStyle.WHITE);
        g.text(font, layerOpen ? "▴" : "▾", DROP_X + wide - 13, UI_TOP + 6, GuiStyle.WHITE);
        if (!layerOpen) {
            drawCaveSlider(g, mx, my);
            return;
        }
        List<String> layers = dropdownLayers();
        layerScroll = Math.max(0, Math.min(layerScroll, Math.max(0, layers.size() - DROP_ROWS)));
        int rows = Math.min(DROP_ROWS, layers.size());
        int top = UI_TOP + ICON + 2;
        GuiStyle.panel(g, DROP_X, top, wide, rows * DROP_ROW + 2);
        for (int i = 0; i < rows; i++) {
            int index = layerScroll + i;
            String layer = layers.get(index);
            int rowY = top + 1 + i * DROP_ROW;
            boolean rowHover = inside(mx, my, DROP_X + 1, rowY, wide - 2, DROP_ROW);
            boolean chosen = layer.equals(MilosMapClient.viewedLayer());
            if (rowHover || chosen) g.fill(DROP_X + 1, rowY, DROP_X + wide - 1, rowY + DROP_ROW, chosen ? 0xFF203040 : 0xFF252525);
            String name = layer.equals(MilosMapClient.currentLayer()) ? layerName(layer) + " " + text("milos_map.screen.current") : layerName(layer);
            g.text(font, font.plainSubstrByWidth(name, wide - 14), DROP_X + 7, rowY + 5, chosen ? GuiStyle.ACCENT : GuiStyle.WHITE);
        }
        if (layers.size() > DROP_ROWS) {
            int trackTop = top + 2, trackHeight = rows * DROP_ROW - 2;
            int knobHeight = Math.max(10, trackHeight * DROP_ROWS / layers.size());
            int knobY = trackTop + (trackHeight - knobHeight) * layerScroll / Math.max(1, layers.size() - DROP_ROWS);
            g.fill(DROP_X + wide - 5, trackTop, DROP_X + wide - 3, trackTop + trackHeight, 0xFF303030);
            g.fill(DROP_X + wide - 5, knobY, DROP_X + wide - 3, knobY + knobHeight, 0xFFA0A0A0);
        }
    }

    // ----- The height of the cave map, below the dropdown ------------------------------------------------------------------

    private static final int SLIDER_TOP = UI_TOP + ICON + 2, SLIDER_PAD = 6;
    private boolean draggingCave;

    private boolean caveShown() {
        return Names.isCave(MilosMapClient.viewedLayer());
    }

    private void drawCaveSlider(GuiGraphicsExtractor g, int mx, int my) {
        if (!caveShown()) return;
        boolean active = draggingCave || inside(mx, my, DROP_X, SLIDER_TOP, DROP_W, ICON);
        g.fill(DROP_X, SLIDER_TOP, DROP_X + DROP_W, SLIDER_TOP + ICON, active ? 0xF4101010 : 0x90101010);
        g.outline(DROP_X, SLIDER_TOP, DROP_W, ICON, active ? 0xFFA0A0A0 : 0x80808080);
        int height = SharedMap.caveY(), track = DROP_W - 2 * SLIDER_PAD;
        int knob = DROP_X + SLIDER_PAD + (height - Caves.LOWEST) * track / (Caves.HIGHEST - Caves.LOWEST);
        g.fill(DROP_X + SLIDER_PAD, SLIDER_TOP + ICON - 6, DROP_X + SLIDER_PAD + track, SLIDER_TOP + ICON - 4, 0xFF505050);
        g.fill(knob - 2, SLIDER_TOP + ICON - 9, knob + 2, SLIDER_TOP + ICON - 2, GuiStyle.WHITE);
        g.text(font, "Y " + height, DROP_X + 7, SLIDER_TOP + 4, GuiStyle.WHITE);
    }

    private void dragCave(double x) {
        double part = (x - DROP_X - SLIDER_PAD) / (DROP_W - 2 * SLIDER_PAD);
        SharedMap.caveY((int) Math.round(Caves.LOWEST + part * (Caves.HIGHEST - Caves.LOWEST)));
    }

    private boolean clickCaveSlider(double x, double y) {
        if (layerOpen || !caveShown() || MilosMapClient.store() == null || panel.section() != null && panel.section().wide()) return false;
        if (!inside(x, y, DROP_X, SLIDER_TOP, DROP_W, ICON)) return false;
        draggingCave = true;
        dragCave(x);
        return true;
    }

    private static String layerName(String layer) {
        if (Names.isCave(layer)) return text("milos_map.screen.cave");
        return Names.isRoof(layer) && Names.dimensionOf(layer).equals("minecraft_the_nether") ? text("milos_map.screen.nether_roof") : Names.label(layer);
    }

    private static boolean inside(double x, double y, int left, int top, int width, int height) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }

    private static String text(String key) {
        return Component.translatable(key).getString();
    }

    /** The layer dropdown. Returns whether the click belongs to it. */
    private boolean clickDropdown(double x, double y) {
        if (MilosMapClient.store() == null || panel.section() != null && panel.section().wide()) return false;
        int wide = DROP_W;
        if (inside(x, y, DROP_X, UI_TOP, wide, ICON)) {
            GuiStyle.clickSound();
            layerOpen = !layerOpen;
            layerScroll = 0;
            return true;
        }
        if (layerOpen) {
            List<String> layers = dropdownLayers();
            int top = UI_TOP + ICON + 2;
            int rows = Math.min(DROP_ROWS, layers.size());
            if (inside(x, y, DROP_X, top, wide, rows * DROP_ROW + 2)) {
                int index = layerScroll + (int) ((y - top - 1) / DROP_ROW);
                if (index >= 0 && index < layers.size()) {
                    GuiStyle.clickSound();
                    showLayer(layers.get(index));
                }
                layerOpen = false;
                return true;
            }
            // Like the menus of the game: one click elsewhere only closes the open dropdown.
            layerOpen = false;
            return true;
        }
        return false;
    }

    // ----- Auswahl abwählen ---------------------------------------------------------------------------------------------

    private static final int CLOSE = 14;

    /** Der Knopf zum Abwählen an der rechten oberen Ecke der Auswahl, immer im Bild; {@code null} ohne sichtbare Auswahl. */
    private int[] selectionClose() {
        int[] sel = Settings.selection;
        if (sel == null) return null;
        double left = blockToScreenX(Math.min(sel[0], sel[2])), right = blockToScreenX(Math.max(sel[0], sel[2]) + 1);
        double top = blockToScreenZ(Math.min(sel[1], sel[3])), bottom = blockToScreenZ(Math.max(sel[1], sel[3]) + 1);
        if (right < 0 || left > width || bottom < 0 || top > height) return null;
        return new int[] {clamp((int) Math.round(right) + 2, 2, width - SidePanel.RAIL - CLOSE - 4),
                clamp((int) Math.round(top) - CLOSE - 2, UI_TOP + ICON + 2, height - CLOSE - 2 - MapSearch.BOX - 8)};
    }

    private void drawSelectionClose(GuiGraphicsExtractor g, int mx, int my) {
        int[] at = selectionClose();
        if (at == null) return;
        boolean over = inside(mx, my, at[0], at[1], CLOSE, CLOSE);
        g.fill(at[0], at[1], at[0] + CLOSE, at[1] + CLOSE, over ? 0xF4101010 : 0xC0101010);
        g.outline(at[0], at[1], CLOSE, CLOSE, over ? 0xFFFFFFFF : 0xFF40A0FF);
        Icons.draw(g, "clear", at[0] + 1, at[1] + 1);
    }

    private static void clearSelection() {
        Settings.selection = null;
        Settings.save();
    }

    private boolean inSelection(double x, double y) {
        int[] sel = Settings.selection;
        if (sel == null) return false;
        int blockX = (int) Math.floor(screenToBlockX(x)), blockZ = (int) Math.floor(screenToBlockZ(y));
        return blockX >= Math.min(sel[0], sel[2]) && blockX <= Math.max(sel[0], sel[2])
                && blockZ >= Math.min(sel[1], sel[3]) && blockZ <= Math.max(sel[1], sel[3]);
    }

    // ----- The menu of a right click ----------------------------------------------------------------------------------------

    /** Opens the menu at this place of the screen. After dragging a rectangle only the parts of the mod add to it. */
    public void openMenu(double mouseX, double mouseY, boolean dragged) {
        menuOfDrag = dragged;
        int blockX = (int) Math.floor(screenToBlockX(mouseX)), blockZ = (int) Math.floor(screenToBlockZ(mouseY));
        MapPoint point = new MapPoint(blockX, blockZ, (int) mouseX, (int) mouseY, MilosMapClient.viewedLayer(),
                dragged || inSelection(mouseX, mouseY) ? Settings.selection : null, dragged);
        MapMenu entries = new MapMenu();
        Features.each(feature -> feature.menu(entries, point, this));
        if (MilosMapClient.rendering) {
            entries.add("render_cancel", Component.translatable("milos_map.button.cancel"), () -> MilosMapClient.renderCancelled = true);
        } else if (point.selection() != null) {
            entries.add("render", Component.translatable("milos_map.menu.render"), () -> {
                PicturePanel.askRender();
                open("picture");
            });
        }
        if (point.selection() != null) {
            entries.add("selection_clear", Component.translatable("milos_map.button.clear"), MapScreen::clearSelection);
        }
        if (!dragged) {
            entries.add("copy", Component.translatable("milos_map.menu.copy"),
                    () -> Minecraft.getInstance().keyboardHandler.setClipboard(point.blockX() + " " + point.blockZ()));
            io.github.josuam.milosmap.waypoints.OwnPointsFeature.addMenu(entries, point, this);
        }
        if (!dragged && Members.member()) {
            entries.add("share", Component.translatable("milos_map.menu.share"), () -> {
                InboxPanel.compose(Component.translatable("milos_map.menu.share_text", String.valueOf(point.blockX()),
                        String.valueOf(point.blockZ()), Names.dimensionLabel(point.layer())).getString());
                open("inbox");
            });
        }
        menu = entries.entries();
        if (menu.isEmpty()) return;
        menuW = 80;
        for (MapMenu.Entry e : menu) menuW = Math.max(menuW, font.width(e.label()) + 14);
        int h = menu.size() * MENU_ROW + 2;
        menuX = clamp((int) mouseX, 2, Math.max(2, width - menuW - 2));
        menuY = clamp((int) mouseY, 2, Math.max(2, height - h - 2));
    }

    private void closeMenu() {
        menu = List.of();
    }

    private void drawMenu(GuiGraphicsExtractor g, int mx, int my) {
        if (menu.isEmpty()) return;
        GuiStyle.panel(g, menuX, menuY, menuW, menu.size() * MENU_ROW + 2);
        for (int i = 0; i < menu.size(); i++) {
            MapMenu.Entry e = menu.get(i);
            int top = menuY + 1 + i * MENU_ROW;
            if (inside(mx, my, menuX + 1, top, menuW - 2, MENU_ROW)) g.fill(menuX + 2, top, menuX + menuW - 2, top + MENU_ROW, 0xFF2A3440);
            if (e.danger() && (i == 0 || !menu.get(i - 1).danger())) g.fill(menuX + 4, top, menuX + menuW - 4, top + 1, 0xFF505050);
            g.text(font, e.label(), menuX + 7, top + 4, e.danger() ? 0xFFFF8080 : GuiStyle.WHITE);
        }
    }

    /** A click while the menu is open: on an entry it does it, elsewhere it only closes. */
    private void clickMenu(double x, double y) {
        int index = inside(x, y, menuX, menuY + 1, menuW, menu.size() * MENU_ROW) ? (int) ((y - menuY - 1) / MENU_ROW) : -1;
        MapMenu.Entry entry = index >= 0 && index < menu.size() ? menu.get(index) : null;
        closeMenu();
        if (entry == null) {
            // Neben das Menü eines gerade gezogenen Rechtecks geklickt: die Auswahl geht mit weg.
            if (menuOfDrag && !inSelection(x, y)) clearSelection();
            return;
        }
        GuiStyle.clickSound();
        MilosMapClient.LOG.info("Map menu: {}", entry.id());
        entry.action().run();
    }

    // ----- Mouse and keys ---------------------------------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (!menu.isEmpty()) {
            boolean left = e.button() == LEFT;
            if (left) clickMenu(e.x(), e.y());
            else closeMenu();
            if (left) return true;
        }
        // The menu comes first: whatever else is laid over the screen (another mod, for example) must not swallow its clicks.
        if (e.button() == LEFT && clickRail(e.x(), e.y())) {
            setFocused(null);
            return true;
        }
        if (e.button() == LEFT && (clickDropdown(e.x(), e.y()) || clickCaveSlider(e.x(), e.y()))) {
            setFocused(null);
            return true;
        }
        if (search.contains(e.x(), e.y())) {
            if (e.button() != LEFT) return true;
            if (!search.click(e.x(), e.y())) setFocused(search.field());
            return true;
        }
        boolean inPanel = panel.contains(e.x(), e.y());
        if (e.button() == LEFT && inPanel && panel.click(e.x(), e.y())) {
            if (!(getFocused() instanceof EditBox box && box.isMouseOver(e.x(), e.y()))) setFocused(null);
            return true;
        }
        int[] close = selectionClose();
        if (e.button() == LEFT && !inPanel && close != null && inside(e.x(), e.y(), close[0], close[1], CLOSE, CLOSE)) {
            GuiStyle.clickSound();
            clearSelection();
            return true;
        }
        if (super.mouseClicked(e, doubleClick)) return true;
        setFocused(null); // a click elsewhere leaves a text field
        if (inPanel) return true;
        if (MilosMapClient.store() == null) return false;
        if (e.button() == LEFT && (pressedHead = headAt(e.x(), e.y())) != null) {
            pressedX = e.x();
            pressedY = e.y();
            draggingMap = true;
            return true;
        }
        for (Feature feature : Features.all()) {
            if (Settings.enabled && feature.mousePressed(this, e)) {
                held = feature;
                return true;
            }
        }
        if (e.button() == LEFT || e.button() == MIDDLE) {
            draggingMap = true;
            plainClick = e.button() == LEFT;
            pressedX = e.x();
            pressedY = e.y();
            return true;
        }
        if (e.button() == RIGHT) {
            draggingSelection = true;
            rightMoved = false;
            rightX = e.x();
            rightY = e.y();
            rightBefore = Settings.selection;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (e.button() == LEFT && draggingCave) {
            dragCave(e.x());
            return true;
        }
        if (e.button() == LEFT && panel.drag(e.x())) return true;
        if (held != null) {
            held.mouseDragged(this, e);
            return true;
        }
        if (draggingMap && (e.button() == LEFT || e.button() == MIDDLE)) {
            // Auf einem Kopf zählt eine zitternde Hand noch als Klick.
            if (pressedHead != null && Math.abs(e.x() - pressedX) < DRAG_FROM && Math.abs(e.y() - pressedY) < DRAG_FROM) return true;
            pressedHead = null;
            if (Math.abs(e.x() - pressedX) >= DRAG_FROM || Math.abs(e.y() - pressedY) >= DRAG_FROM) plainClick = false;
            following = null;
            centerX -= dx / zoom;
            centerZ -= dy / zoom;
            return true;
        }
        if (draggingSelection && e.button() == RIGHT) {
            // A shaking hand is still a click; only from here on it is a rectangle.
            following = null;
            if (!rightMoved && Math.abs(e.x() - rightX) < DRAG_FROM && Math.abs(e.y() - rightY) < DRAG_FROM) return true;
            rightMoved = true;
            Settings.selection = new int[] {(int) Math.floor(screenToBlockX(rightX)), (int) Math.floor(screenToBlockZ(rightY)),
                    (int) Math.floor(screenToBlockX(e.x())), (int) Math.floor(screenToBlockZ(e.y()))};
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if (draggingCave && e.button() == LEFT) {
            draggingCave = false;
            return true;
        }
        if (held != null) {
            held.mouseReleased(this, e);
            held = null;
            return true;
        }
        boolean wasDragging = panel.release() || draggingMap || draggingSelection;
        // Die andere Taste losgelassen, während rechts noch gezogen wird: das Rechteck geht weiter.
        boolean selecting = draggingSelection && e.button() != RIGHT;
        if (draggingSelection && !selecting) {
            if (rightMoved) {
                Settings.save();
                openMenu(e.x(), e.y(), true);
            } else {
                Settings.selection = rightBefore;
                openMenu(rightX, rightY, false);
            }
        }
        if (pressedHead != null && e.button() == LEFT) {
            GuiStyle.clickSound();
            follow(pressedHead.name());
        }
        if (plainClick && e.button() == LEFT && !inSelection(e.x(), e.y()) && Settings.selection != null) clearSelection();
        plainClick = false;
        pressedHead = null;
        draggingMap = false;
        draggingSelection = selecting;
        return wasDragging || super.mouseReleased(e);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (scrollY == 0) return super.mouseScrolled(x, y, scrollX, scrollY);
        closeMenu();
        if (layerOpen) {
            int top = UI_TOP + ICON + 2;
            int rowsHeight = Math.min(DROP_ROWS, dropdownLayers().size()) * DROP_ROW + 2;
            if (inside(x, y, DROP_X, top, DROP_W, rowsHeight)) {
                int most = Math.max(0, dropdownLayers().size() - DROP_ROWS);
                layerScroll = Math.max(0, Math.min(most, layerScroll - (int) scrollY));
                return true;
            }
        }
        if (panel.contains(x, y)) { panel.scroll(scrollY); return true; }
        if (search.contains(x, y)) return true;
        zoomAt(x, y, Math.pow(1.32, scrollY));
        return true;
    }

    /** Die Fingergeste des Touchpads: {@code factor} über 1 holt näher heran, um die Stelle unter der Maus. */
    public void pinch(float factor) {
        if (!(factor > 0) || Float.isInfinite(factor)) return;
        var mc = Minecraft.getInstance();
        double x = mc.mouseHandler.getScaledXPos(mc.getWindow()), y = mc.mouseHandler.getScaledYPos(mc.getWindow());
        if (panel.contains(x, y) || search.contains(x, y)) return;
        closeMenu();
        zoomAt(x, y, factor);
    }

    private void zoomAt(double x, double y, double factor) {
        double before = zoom;
        zoom = withinZoom(zoom * factor);
        // The block under the mouse stays under the mouse.
        double blockX = centerX + (x - middleX()) / before, blockZ = centerZ + (y - middleZ()) / before;
        centerX = blockX - (x - middleX()) / zoom;
        centerZ = blockZ - (y - middleZ()) / zoom;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        if (swallowChar) {
            swallowChar = false;
            return true;
        }
        return super.charTyped(e);
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        swallowChar = false;
        EditBox field = search.field();
        if (field != null && getFocused() == field) {
            if (e.key() == InputConstants.KEY_RETURN || e.key() == InputConstants.KEY_NUMPADENTER) {
                search.enter();
                return true;
            }
            if (e.key() == InputConstants.KEY_ESCAPE) {
                search.clear();
                setFocused(null);
                return true;
            }
        }
        if (!(getFocused() instanceof EditBox) && MilosMapClient.searchKey != null && MilosMapClient.searchKey.matches(e)) {
            focusSearch();
            swallowChar = true;
            return true;
        }
        if (!(getFocused() instanceof EditBox)) {
            for (Feature feature : Features.all()) if (Settings.enabled && feature.keyPressed(this, e)) return true;
        }
        if (!(getFocused() instanceof EditBox) && e.key() == InputConstants.KEY_ESCAPE) {
            if (!menu.isEmpty()) {
                closeMenu();
                if (menuOfDrag) clearSelection();
                return true;
            }
            if (layerOpen) { layerOpen = false; return true; }
            if (moreOpen) { moreOpen = false; return true; }
            if (panel.section() != null) { panel.close(); return true; }
            if (Settings.selection != null) { clearSelection(); return true; }
        }
        if (!(getFocused() instanceof EditBox) && MilosMapClient.openKey != null && MilosMapClient.openKey.matches(e)) { onClose(); return true; }
        return super.keyPressed(e);
    }

    @Override
    public void removed() {
        panel.leave();
        Settings.setOption("map.zoom", Double.toString(zoom));
        MapTextures.closeView();
        super.removed();
    }
}
