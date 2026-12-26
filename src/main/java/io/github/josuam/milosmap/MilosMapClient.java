package io.github.josuam.milosmap;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.milosmap.minimap.MinimapSettings;
import io.github.josuam.milosmap.share.CaveWatcher;
import io.github.josuam.milosmap.core.ChunkTimes;
import io.github.josuam.milosmap.core.ImageRenderer;
import io.github.josuam.milosmap.core.MapStore;
import io.github.josuam.milosmap.core.Names;
import io.github.josuam.milosmap.core.Region;
import io.github.josuam.milosmap.core.Worlds;
import io.github.josuam.milosmap.biome.Biomes;
import io.github.josuam.milosmap.core.XaeroImport;
import io.github.josuam.milosmap.share.XaeroUpload;
import io.github.josuam.milosmap.commands.Commands;
import io.github.josuam.milosmap.feature.Feature;
import io.github.josuam.milosmap.feature.Features;
import io.github.josuam.milosmap.share.Activity;
import io.github.josuam.milosmap.share.Diagnostics;
import io.github.josuam.milosmap.share.ShareClient;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Milo’s Map: remembers what you see from above while you play, shows it as an overview (key K) and renders selected
 * rectangles as high-resolution images. Changes of the surface can be shared live to a web map ({@code share}).
 */
public final class MilosMapClient implements ClientModInitializer {
    public static final String MOD_ID = "milos_map";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);
    static KeyMapping openKey;
    /** Die Gruppe in der Tastenbelegung, für alle Tasten der Mod. */
    public static KeyMapping.Category keyCategory;
    /** Öffnet die Karte mit fokussiertem Suchfeld; von Haus aus J. */
    static KeyMapping searchKey;
    /** Set by a command: the map opens on the next tick with this section of the panel ({@code gallery}: the gallery). */
    private static String openRequested;
    /** Just switched on in the question screen: the map opens as soon as the world is recognised. */
    private static int openWhenReady;
    private static final int WAIT_FOR_MAP_TICKS = 200;

    /** One tick = 1/20 s; the map is saved in the background every 30 seconds. */
    private static final int SAVE_INTERVAL_TICKS = 600;
    private static final int MAX_TILES_IN_MEMORY = 24;

    private static volatile MapStore store;
    private static volatile ChunkScanner scanner;
    private static volatile ChunkTimes times;
    private static volatile Thread lastSaver;
    private static String worldKey = "";
    private static int ticks;
    /** The world whose map folder could not be opened last, and when: the error is logged and tried again only every 10 seconds. */
    private static String failedKey = "";
    private static long failedAt;
    private static final long RETRY_MILLIS = 10_000;

    // State of the running or last finished image job (shown in the map screen).
    public static volatile boolean rendering;
    static volatile double renderProgress;
    /** When the running job started (milliseconds), for the remaining time. */
    static volatile long renderStarted;
    public static volatile Component renderStatus = Component.empty();
    public static volatile boolean renderFailed;
    public static volatile Path lastExport;
    public static volatile boolean renderCancelled;
    @Override
    public void onInitializeClient() {
        // Zuerst: alles aus der Zeit als „High Resolution Map Picture“ an seinen neuen Platz.
        for (String problem : io.github.josuam.milosmap.core.Migration.run(FabricLoader.getInstance().getGameDir(), FabricLoader.getInstance().getConfigDir()))
            LOG.warn("Could not move old data: {}", problem);
        PaletteBuilder.warmUp();
        Settings.load();
        MapTextures.registerImageReaders();
        ShareClient.init();
        ServerRules.init();
        KeyMapping.Category category = keyCategory = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "map"));
        openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.milos_map.open", InputConstants.KEY_K, category));
        searchKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.milos_map.search", InputConstants.KEY_J, category));

        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (!prepare(Minecraft.getInstance(), level) || Settings.mini) return;
            scanner.chunkLoaded(chunk.getPos());
        });
        Biomes.init();
        ClientLifecycleEvents.CLIENT_STARTED.register(mc -> KeyMemory.restore(mc, openKey));
        ClientTickEvents.END_CLIENT_TICK.register(MilosMapClient::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> { leaveWorld(); WorldGuard.reset(); });
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (store != null) store.saveAll();
            if (times != null) times.save();
            Biomes.save();
            awaitPendingSave(); // die gerade verlassene Welt schreibt vielleicht noch
        }, "milosmap-save"));

        Compat.addHud(Identifier.fromNamespaceAndPath(MOD_ID, "status"), Hud::draw);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(Commands.map()));
        for (Feature feature : Features.all()) {
            try {
                feature.init();
            } catch (RuntimeException e) {
                Features.failed(feature, e);
            }
        }
    }

    public static MapStore store() { return store; }

    /** The map folder of exactly this level; {@code null} while the world behind the address is not recognised yet. */
    public static MapStore store(ClientLevel level) { return level != null && level == storeLevel.get() ? store : null; }

    private static java.lang.ref.WeakReference<ClientLevel> storeLevel = new java.lang.ref.WeakReference<>(null);

    public static ChunkTimes times() { return times; }

    public static String worldKey() { return worldKey; }

    /** {@code /map world main|own}: for when the mod took the lobby for your world, or your world for a lobby. */
    public static int chooseWorld(boolean own) {
        if (!WorldGuard.choose(own)) {
            chat(Component.translatable("milos_map.msg.only_on_servers"));
            return 0;
        }
        leaveWorld();
        chat(prefixed(Component.translatable(own ? "milos_map.msg.world_own" : "milos_map.msg.world_main")));
        return 1;
    }

    /** {@code /map on|off}: the whole mod. Off records nothing, shows nothing and sends nothing. */
    public static void setEnabled(boolean on) {
        Settings.enabled = on;
        Settings.save();
        if (!on) {
            renderCancelled = true;
            leaveWorld();
            WorldGuard.reset();
        }
        ShareClient.restart();
        chat(prefixed(Component.translatable(on ? "milos_map.msg.on" : "milos_map.msg.off")));
    }

    /** {@code /map reset}: forgets the connection and starts the mod afresh, as after joining the world. */
    public static void reset() {
        ShareClient.reset();
        ShareClient.forgetWorld();
        leaveWorld();
        WorldGuard.reset();
        Settings.enabled = true;
        Settings.save();
        Settings.load();
        chat(prefixed(Component.translatable("milos_map.msg.restarted")));
    }

    /**
     * {@code /map mini}: for weak computers. Off are your own map recording, getting tiles ready ahead, loading the shared map,
     * comparing the surroundings in the background and the lighting. Position, changed blocks and chat notices stay.
     */
    public static void setMini(boolean on) {
        if (Settings.mini == on) return;
        Settings.mini = on;
        Settings.save();
        MapTextures.discardAll();
    }

    /** Seconds the running job still needs, or -1 while that cannot be told yet. */
    static long remainingSeconds() {
        double done = renderProgress;
        long passed = System.currentTimeMillis() - renderStarted;
        if (!rendering || done < 0.02 || passed < 1500) return -1;
        return Math.max(1, Math.round(passed * (1 - done) / done / 1000));
    }

    static String duration(long seconds) {
        return seconds < 60 ? seconds + " s" : seconds < 3600 ? seconds / 60 + " min " + seconds % 60 + " s" : seconds / 3600 + " h " + seconds % 3600 / 60 + " min";
    }

    /** "Rendering: 40 % · about 2 min left" or the result of the last job. */
    public static Component renderLine() {
        if (!rendering) return renderStatus;
        long left = remainingSeconds();
        int percent = (int) (renderProgress * 100);
        return left < 0 ? Component.translatable("milos_map.status.rendering", percent)
                : Component.translatable("milos_map.status.rendering_eta", percent, duration(left));
    }

    /** How many chunks have been read so far (used by tests). */
    public static long scannedChunks() { return scanner == null ? 0 : scanner.scannedChunks(); }

    /** The layer of the map that belongs to where you are: the dimension, or below a ceiling the chosen roof or ground. */
    public static String currentLayer() {
        ChunkScanner s = scanner;
        if (s == null) return "minecraft_overworld";
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        // Die Dimension gleich von der Welt selbst: der Scanner zieht erst nach, sobald die Welt erkannt ist.
        String dim = level != null ? level.dimension().identifier().toString() : s.dimension();
        if (level != null && level.dimensionType().hasCeiling()) {
            boolean roof = mc.player != null && mc.player.getY() >= NETHER_ROOF_Y || ServerRules.caveBlocked(dim.equals("minecraft:the_nether"));
            return roof ? Names.roofLayer(dim) : netherLayer(dim);
        }
        return Settings.slice && !ServerRules.caveBlocked(false) ? sliceLayer(dim) : MapStore.folderName(dim);
    }

    /** Ab dieser Höhe steht man auf der Netherdecke (die oberste Bedrockschicht liegt bei 127). */
    static final int NETHER_ROOF_Y = 127;

    /** The layer below a ceiling with the chosen heights. */
    static String netherLayer(String dim) {
        int to = Settings.netherY, from = Math.min(Settings.netherFrom, to - 1);
        return Names.rangeLayer(dim, from <= 0 ? null : from, to);
    }

    /** The layer of the height view where there is no ceiling. */
    static String sliceLayer(String dim) {
        return Names.rangeLayer(dim, Settings.sliceFrom, Settings.sliceTo);
    }

    private static String lastDimension = "";

    /** The layer you picked in the map screen; {@code null} follows you. */
    static volatile String pickedLayer;

    public static String viewedLayer() {
        // Eine von Hand gewählte Höhlenansicht zählt nicht, solange der Server sie verbietet.
        return pickedLayer == null || ServerRules.blocked(ServerRules.Block.CAVE) ? currentLayer() : pickedLayer;
    }

    /**
     * Die Ebene um dich herum (Minimap, Vorbereitung): unter der Erde die gemeinsame Höhlenkarte auf deiner Höhe, sonst die, auf der
     * du stehst.
     */
    static String nearLayer() {
        if (MinimapSettings.on() && MinimapSettings.caves() && CaveWatcher.available() && SharedMap.active()) {
            Minecraft mc = Minecraft.getInstance();
            if (CaveWatcher.underground(mc)) {
                SharedMap.nearCaveY(mc.player.getBlockY() + SharedMap.ABOVE_FEET);
                return Names.CAVE_NEAR;
            }
        }
        return currentLayer();
    }

    /** Jede zeigbare Ebene dieser Welt; {@code recorded}: die mit Kacheln ({@link MapStore#layers}, liest die Platte). */
    static List<String> layers(List<String> recorded) {
        TreeSet<String> all = new TreeSet<>(recorded);
        all.removeIf(layer -> layer.startsWith("shared_")); // the shared map lies on top of the own layers, it is none of its own
        all.add(currentLayer());
        if (CaveWatcher.available() && Names.dimensionOf(currentLayer()).equals("minecraft_overworld")) {
            all.add(Names.CAVE);
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (scanner != null && level != null && level.dimensionType().hasCeiling()) {
            String dim = level.dimension().identifier().toString();
            all.add(Names.roofLayer(dim));
            all.add(netherLayer(dim));
        }
        return List.copyOf(all);
    }

    public static Path dataRoot() { return FabricLoader.getInstance().getGameDir().resolve("milos-map"); }

    public static Path exportFolder() { return dataRoot().resolve("exports"); }

    /** Switches the map in the game on or off; {@code open}: show it as soon as it is there. */
    public static void setView(boolean on, boolean open) {
        Settings.view = on;
        Settings.save();
        if (!on) {
            leaveWorld();
            WorldGuard.reset();
        }
        Minecraft mc = Minecraft.getInstance();
        if (open) {
            openWhenReady = WAIT_FOR_MAP_TICKS;
            mc.setScreenAndShow(null);
        }
        chat(prefixed(Component.translatable(on ? "milos_map.msg.view_on" : "milos_map.msg.view_off")));
    }

    /** Opens the map folder of the current world if needed. Returns {@code false} when no world is open. */
    private static boolean prepare(Minecraft mc, ClientLevel level) {
        if (!Settings.enabled || !Settings.view) return false;
        String address = worldKeyOf(mc);
        if (address.isEmpty()) return false;
        String key = WorldGuard.resolve(level, address);
        // Just entered a world behind this address and not recognised it yet: nothing of it may reach a map.
        if (key == null) return false;
        if (store == null || !key.equals(worldKey)) {
            // A folder that cannot be used is tried again only every few seconds (this runs on every tick and chunk).
            if (key.equals(failedKey) && System.currentTimeMillis() - failedAt < RETRY_MILLIS) return false;
            // In eine andere Welt gewechselt, ohne die Verbindung zu trennen: Die alte Karte wird nebenbei gesichert, das Spiel wartet
            // nie darauf. Solange noch geschrieben wird, bleibt die neue zu, sonst läse sie veraltete Dateien; was derweil geladen
            // wurde, holt die Aufnahme danach selbst nach.
            if (store != null) leaveWorld();
            if (saving()) return false;
            try {
                store = new MapStore(dataRoot().resolve(key), MAX_TILES_IN_MEMORY);
            } catch (IOException e) {
                LOG.error("Map folder is not usable", e);
                Diagnostics.note("MAP_STORAGE");
                // Nichts von der vorigen Welt behalten: sonst gälte ihre Karte weiter als in Benutzung (Import von außen).
                store = null;
                scanner = null;
                times = null;
                worldKey = "";
                lockMap(null);
                MapTextures.discardAll();
                failedKey = key;
                failedAt = System.currentTimeMillis();
                return false;
            }
            failedKey = "";
            worldKey = key;
            lockMap(store.root());
            times = new ChunkTimes(store);
            scanner = new ChunkScanner(store, times);
            MapTextures.discardAll();
        }
        scanner.dimensionChanged(level);
        storeLevel = new java.lang.ref.WeakReference<>(level);
        return true;
    }

    /** Folder name of the current world: server address or single-player world name, made safe for file systems. */
    private static String worldKeyOf(Minecraft mc) {
        ServerData server = mc.getCurrentServer();
        String raw;
        if (server != null && server.ip != null && !server.ip.isBlank()) {
            raw = "server_" + server.ip.toLowerCase(Locale.ROOT);
        } else if (mc.getSingleplayerServer() != null) {
            // The folder of the save is unique; two worlds may carry the same name.
            Path save = mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            raw = "world_" + save.getFileName();
        } else {
            return "";
        }
        return raw.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    private static void tick(Minecraft mc) {
        ServerRules.tick(mc);
        AutoJoin.tick(mc);
        Features.each(feature -> feature.tick(mc));
        Activity.tick(mc);
        KeyMemory.watch(openKey);
        while (openKey.consumeClick()) {
            if (mc.level != null && mc.gui.screen() == null) openMap("menu");
        }
        while (searchKey.consumeClick()) {
            if (mc.level != null && mc.gui.screen() == null) openMap("search");
        }
        // The chat closes itself after sending a command and would close a screen opened right away.
        if (openRequested != null) {
            String section = openRequested;
            openRequested = null;
            openMap(section);
        }
        if (openWhenReady > 0 && --openWhenReady >= 0 && store != null && mc.gui.screen() == null) {
            openWhenReady = 0;
            openMap("menu");
        }
        ClientLevel level = mc.level;
        // Ein Dimensionswechsel folgt wieder dir: sonst bliebe die vorher angesehene Ebene stehen.
        if (level != null && !level.dimension().identifier().toString().equals(lastDimension)) {
            lastDimension = level.dimension().identifier().toString();
            pickedLayer = null;
        }
        boolean shared = level != null && mc.player != null && Settings.enabled && Settings.view && !Settings.mini;
        Biomes.tick(Settings.mini ? null : level, Settings.enabled && level != null ? store(level) : null);
        SharedMap.tick(shared ? store : null, shared ? ShareClient.mapHere() : null, ShareClient.mapAbout());
        if (shared && !(mc.gui.screen() instanceof MapScreen)) {
            // The shared map keeps itself up to date around you while the map is closed: the line stays open, changes
            // arrive live, and the tiles around you are already built when the map opens. While the map is open it says
            // itself what it is looking at.
            int rx = Math.floorDiv((int) Math.floor(mc.player.getX()), Region.SIZE);
            int rz = Math.floorDiv((int) Math.floor(mc.player.getZ()), Region.SIZE);
            SharedMap.look(pickedLayer == null ? nearLayer() : viewedLayer(), rx - 1, rx + 1, rz - 1, rz + 1);
        }
        if (level == null || mc.player == null || !Settings.enabled || !Settings.view) return;
        WorldGuard.tick(mc, level);
        if (!prepare(mc, level)) return;
        XaeroTables.tick(mc, level, store);
        // Mini: die Karte bleibt offen zum Ansehen, aufgezeichnet und vorbereitet wird nichts.
        if (Settings.mini) return;
        scanner.tick(mc, level);
        if (++ticks % SAVE_INTERVAL_TICKS == 0) {
            MapStore s = store;
            ChunkTimes t = times;
            Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("milosmap-save").start(() -> { s.saveAll(); t.save(); });
        }
        MapTextures.pump(200_000L);
        if (ticks % 40 == 0) warmAround(mc);
        if (ticks % 5 == 0) MapTextures.prebuild(store, SharedMap.shown(pickedLayer == null ? nearLayer() : viewedLayer()));
        Guide.tick(mc);
    }

    /** Keeps the images of the map tiles around you ready, so the open map is fully drawn right away. Game thread. */
    private static void warmAround(Minecraft mc) {
        if (store == null || mc.player == null) return;
        String layer = SharedMap.shown(viewedLayer());
        int rx = Math.floorDiv((int) Math.floor(mc.player.getX()), Region.SIZE);
        int rz = Math.floorDiv((int) Math.floor(mc.player.getZ()), Region.SIZE);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) MapTextures.warm(store, layer, rx + dx, rz + dz, 1);
        }
        // Nur auf der Ebene, auf der du stehst: sonst gehören deine Koordinaten nicht zur gezeigten Karte.
        if (Names.dimensionOf(layer).equals(Names.dimensionOf(currentLayer()))) {
            MapScreen.warmPieces(store, layer, mc.player.getX(), mc.player.getZ());
        }
        MapTextures.warmTextures(store);
    }

    private static FileChannel mapLock;

    /** Tells an import from outside that this map is in use. {@code null}: no map is open any more. */
    private static void lockMap(Path world) {
        try {
            if (mapLock != null) mapLock.close();
            mapLock = null;
            if (world == null) return;
            mapLock = FileChannel.open(world.resolve(XaeroImport.LOCK), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            mapLock.tryLock();
        } catch (IOException | RuntimeException e) {
            LOG.warn("Could not mark the map as in use", e);
        }
    }

    /** Beim Beenden des Spiels: die Sicherung der zuletzt verlassenen Welt abwarten. */
    private static void awaitPendingSave() {
        Thread t = lastSaver;
        if (t == null) return;
        try { t.join(10_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Whether the map of the world that was left is still being written. */
    static boolean saving() {
        Thread t = lastSaver;
        return t != null && t.isAlive();
    }

    private static void leaveWorld() {
        MapStore s = store;
        ChunkTimes t = times;
        if (s != null) lastSaver = Thread.ofPlatform().name("milosmap-save").start(() -> { s.saveAll(); if (t != null) t.save(); });
        times = null;
        Guide.reset();
        store = null;
        scanner = null;
        worldKey = "";
        lockMap(null);
        pickedLayer = null;
        MapTextures.discardAll();
    }

    /** The layer you want to see; {@code null} follows you. */
    public static void pickLayer(String layer) {
        pickedLayer = layer;
    }

    /**
     * What Mod Menu opens: in a world the map screen (with the question first if the map is off), without one the same screen
     * with sharing, settings and help. {@code parent}: where closing it leads back to.
     */
    public static Screen homeScreen(Screen parent) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && Settings.enabled && !Settings.view) return new EnableScreen();
        MapScreen screen = new MapScreen(mc.level != null && store != null && Settings.enabled ? "menu" : "settings");
        screen.parent(parent);
        return screen;
    }

    /** Opens the map with this section of the panel on the next tick. */
    public static void requestMap(String section) {
        openRequested = section;
    }

    private static void openMap(String section) {
        Minecraft mc = Minecraft.getInstance();
        if (!Settings.enabled) {
            chat(prefixed(Component.translatable("milos_map.msg.is_off")));
            return;
        }
        if (mc.level != null && !Settings.view) {
            mc.setScreenAndShow(new EnableScreen());
            return;
        }
        if (ServerRules.blocked(ServerRules.Block.MAP)) {
            chat(prefixed(Component.translatable("milos_map.rules.no_map")));
            return;
        }
        if (store == null || mc.level == null) {
            chat(Component.translatable(WorldGuard.looking() ? "milos_map.msg.checking_world" : "milos_map.msg.no_world"));
            return;
        }
        mc.setScreenAndShow(section.equals("gallery") ? new GalleryScreen(null) : new MapScreen(section));
    }

    /** A time as "19.12. 14:05". */
    public static String clock(long seconds) {
        return DateTimeFormatter.ofPattern("dd.MM. HH:mm").format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()));
    }

    public static Component prefixed(Component text) {
        return Component.translatable("milos_map.msg.prefixed", text);
    }

    /** {@code /map connect <line>}: connects with the pasted line of a map server. */
    public static int shareCommand(String line) {
        Component problem = ShareClient.share(true, line);
        chat(prefixed(problem != null ? problem : Component.translatable("milos_map.msg.share_on")));
        return problem == null ? 1 : 0;
    }

    public static int positionCommand(boolean on) {
        ShareClient.showPosition(on);
        chat(prefixed(Component.translatable(on ? "milos_map.msg.position_on" : "milos_map.msg.position_off")));
        return 1;
    }

    public static void openExportFolder() { openFolder(exportFolder()); }

    public static void openFolder(Path folder) {
        try {
            Files.createDirectories(folder);
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String[] command = os.contains("win") ? new String[] {"explorer.exe", folder.toString()}
                    : os.contains("mac") ? new String[] {"open", folder.toString()}
                    : new String[] {"xdg-open", folder.toString()};
            new ProcessBuilder(command).start();
        } catch (IOException e) {
            chat(Component.translatable("milos_map.msg.folder_failed", String.valueOf(e.getMessage())));
        }
    }

    public static void chat(Component message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> { if (mc.player != null) mc.player.sendSystemMessage(message); });
    }

    private static Component describe(ImageRenderer.Problem problem) {
        return Component.translatable(problem.key(), problem.args());
    }

    private static long megabytes(long bytes) { return bytes / 1024 / 1024; }

    /** Where Xaero maps are looked for: with a launcher that keeps one folder per profile, in all of them. */
    private static Path xaeroProfiles() {
        Path game = FabricLoader.getInstance().getGameDir().toAbsolutePath();
        Path parent = game.getParent();
        return parent != null && parent.getFileName() != null && parent.getFileName().toString().matches("(?i)profiles|instances") ? parent : game;
    }

    /** Xaero's maps of the world that is open, to choose from. */
    public static List<XaeroImport.XaeroMap> xaeroMaps() {
        return store == null ? List.of() : XaeroImport.maps(xaeroProfiles(), store.root().getFileName().toString());
    }

    /** The button: fills what the map has never seen from the files of Xaero's World Map. */
    public static void startXaeroImport() {
        MapStore s = store;
        ChunkTimes t = times;
        if (s == null || t == null) { chat(Component.translatable("milos_map.msg.no_world")); return; }
        if (rendering) { chat(Component.translatable("milos_map.msg.already_rendering")); return; }
        if (worldKey.startsWith(Worlds.OTHER)) {
            renderStatus = Component.translatable("milos_map.xaero.other_world");
            renderFailed = true;
            chat(Component.translatable("milos_map.msg.prefixed", renderStatus));
            return;
        }
        if (!XaeroTables.ready(s)) {
            // Only now, because you asked for it: the import starts by itself as soon as this is done.
            XaeroTables.prepare(s, MilosMapClient::startXaeroImport);
            renderStatus = Component.translatable("milos_map.xaero.preparing");
            renderFailed = false;
            chat(Component.translatable("milos_map.msg.prefixed", renderStatus));
            return;
        }
        Path game = FabricLoader.getInstance().getGameDir().toAbsolutePath();
        Path profiles = xaeroProfiles();
        renderStarted = System.currentTimeMillis();
        rendering = true;
        renderCancelled = false;
        renderFailed = false;
        renderProgress = 0;
        renderStatus = Component.translatable("milos_map.status.starting");
        Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("milosmap-xaero").start(() -> {
            try {
                s.saveAll();
                XaeroImport.Result result = XaeroImport.run(game, profiles, s, t, new XaeroImport.Listener() {
                        @Override public void report(int done, int total, String text) {
                            renderProgress = total == 0 ? 0 : done / (double) total;
                            renderStatus = Component.translatable("milos_map.xaero.running", done, total);
                        }
                        // Also ends when you leave the world: after joining again the game has its own copy of the map.
                        @Override public boolean cancelled() { return renderCancelled || store != s; }
                });
                renderStatus = Component.translatable("milos_map.xaero.done", result.chunks());
                MapTextures.discardAll();
                // Verbunden: was aus Xaero stammt und auf der gemeinsamen Karte fehlt, geht auch dorthin.
                if (!renderCancelled && store == s) Minecraft.getInstance().execute(() -> XaeroUpload.start(s, profiles));
            } catch (Exception | OutOfMemoryError ex) {
                renderFailed = true;
                renderStatus = Component.translatable("milos_map.status.failed", String.valueOf(ex.getMessage()));
                LOG.warn("Xaero import failed", ex);
            } finally {
                rendering = false;
                chat(Component.translatable("milos_map.msg.prefixed", renderStatus));
            }
        });
    }

    /** Starts the image job in the background. The game reports the result in chat. */
    public static void startRender(ImageRenderer.Request request) {
        startRender(request, SharedMap.shown(viewedLayer()));
    }

    private static void startRender(ImageRenderer.Request request, String layer) {
        MapStore s = store;
        if (s == null) return;
        if (rendering) { chat(Component.translatable("milos_map.msg.already_rendering")); return; }
        ImageRenderer.Problem problem = ImageRenderer.check(request);
        if (problem != null) {
            Component text = describe(problem);
            chat(Component.translatable("milos_map.msg.prefixed", text));
            renderStatus = text;
            renderFailed = true;
            return;
        }
        String world = worldKey;
        String label = Settings.name;
        String name = Names.fileName(label, world, layer, request, LocalDateTime.now());
        Path target = exportFolder().resolve(name);
        rendering = true;
        renderCancelled = false;
        renderFailed = false;
        renderProgress = 0;
        renderStarted = System.currentTimeMillis();
        renderStatus = Component.translatable("milos_map.status.starting");
        Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("milosmap-image").start(() -> {
            try {
                s.saveAll();
                ImageRenderer.Result result = ImageRenderer.render(s, layer, request, target, new ImageRenderer.Progress() {
                    @Override public void report(double fraction) { renderProgress = fraction; }
                    @Override public boolean cancelled() { return renderCancelled; }
                }, label, world);
                Previews.write(s, layer, request, result.image());
                long took = System.currentTimeMillis() - renderStarted;
                // Für die Beispiele zur Dauer: so schnell ist dieser Rechner.
                if (took > 1500) Settings.setOption("render.rate", Long.toString(result.pixelWidth() * result.pixelHeight() * 1000L / took));
                lastExport = result.image();
                renderStatus = Component.translatable("milos_map.status.done", result.image().getFileName().toString(),
                        result.pixelWidth(), result.pixelHeight(), megabytes(result.bytes()));
                chat(Component.translatable("milos_map.msg.done", result.pixelWidth(), result.pixelHeight(),
                        megabytes(result.bytes()), result.image().getFileName().toString()));
            } catch (ImageRenderer.CancelledException ex) {
                renderFailed = true;
                renderStatus = Component.translatable("milos_map.status.cancelled");
            } catch (Exception | OutOfMemoryError ex) {
                Diagnostics.note("RENDER_FAILED");
                Component reason = ex instanceof OutOfMemoryError
                        ? Component.translatable("milos_map.problem.out_of_memory")
                        : Component.literal(String.valueOf(ex.getMessage()));
                renderFailed = true;
                renderStatus = Component.translatable("milos_map.status.failed", reason);
                chat(Component.translatable("milos_map.msg.failed", reason));
                LOG.warn("Image render failed", ex);
            } finally {
                rendering = false;
            }
        });
    }
}
