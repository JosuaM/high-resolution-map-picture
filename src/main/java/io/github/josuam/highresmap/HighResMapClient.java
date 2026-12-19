package io.github.josuam.highresmap;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import io.github.josuam.highresmap.core.ChunkTimes;
import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.core.Worlds;
import io.github.josuam.highresmap.core.XaeroImport;
import io.github.josuam.highresmap.share.ShareClient;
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
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * High Resolution Map Picture: remembers what you see from above while you play, shows it as an overview (key K) and renders selected
 * rectangles as high-resolution images. Changes of the surface can be shared live to a web map ({@code share}).
 */
public final class HighResMapClient implements ClientModInitializer {
    public static final String MOD_ID = "high_resolution_map_picture";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);
    static KeyMapping openKey;
    private static boolean openSettings, openRequested;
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
    static volatile boolean renderCancelled;
    @Override
    public void onInitializeClient() {
        Settings.load();
        ShareClient.init();
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "map"));
        openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.high_resolution_map_picture.open", InputConstants.KEY_K, category));

        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (!prepare(Minecraft.getInstance(), level)) return;
            scanner.chunkLoaded(chunk.getPos());
        });
        ClientLifecycleEvents.CLIENT_STARTED.register(mc -> KeyMemory.restore(mc, openKey));
        ClientTickEvents.END_CLIENT_TICK.register(HighResMapClient::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> { leaveWorld(); WorldGuard.reset(); });
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { if (store != null) store.saveAll(); if (times != null) times.save(); }, "hrmp-save"));

        Compat.addHud(Identifier.fromNamespaceAndPath(MOD_ID, "status"), Hud::draw);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("map")
                        // On the next tick: the chat closes itself after sending a command and would close the screen again.
                        .executes(ctx -> { openRequested = true; return 1; })
                        .then(ClientCommands.literal("view")
                                .then(ClientCommands.literal("on").executes(ctx -> { setView(true, false); return 1; }))
                                .then(ClientCommands.literal("off").executes(ctx -> { setView(false, false); return 1; })))
                        .then(ClientCommands.literal("gaps")
                                .then(ClientCommands.literal("on").executes(ctx -> gapsCommand(null))
                                        .then(ClientCommands.argument("area", StringArgumentType.greedyString())
                                                .suggests((ctx, builder) -> { areaNames().forEach(builder::suggest); return builder.buildFuture(); })
                                                .executes(ctx -> gapsCommand(StringArgumentType.getString(ctx, "area")))))
                                .then(ClientCommands.literal("off").executes(ctx -> gapsOff())))
                        .then(ClientCommands.literal("age")
                                .then(ClientCommands.literal("on").executes(ctx -> ageCommand(true)))
                                .then(ClientCommands.literal("off").executes(ctx -> ageCommand(false))))
                        .then(ClientCommands.literal("network")
                                .executes(ctx -> networkCommand(!Settings.network))
                                .then(ClientCommands.literal("on").executes(ctx -> networkCommand(true)))
                                .then(ClientCommands.literal("off").executes(ctx -> networkCommand(false))))
                        .then(ClientCommands.literal("folder").executes(ctx -> { openExportFolder(); return 1; }))
                        .then(ClientCommands.literal("world")
                                .executes(ctx -> { ShareClient.tellWorld(); return 1; })
                                .then(ClientCommands.literal("main").executes(ctx -> chooseWorld(false)))
                                .then(ClientCommands.literal("own").executes(ctx -> chooseWorld(true))))
                        .then(ClientCommands.literal("connect")
                                .executes(ctx -> { ShareClient.openScreen(); return 1; })
                                .then(ClientCommands.argument("line", StringArgumentType.greedyString())
                                        .executes(ctx -> shareCommand(true, StringArgumentType.getString(ctx, "line")))))
                        .then(ClientCommands.literal("share")
                                .then(ClientCommands.literal("on").executes(ctx -> shareCommand(true, null)))
                                .then(ClientCommands.literal("off").executes(ctx -> shareCommand(false, null))))
                        .then(ClientCommands.literal("position")
                                .then(ClientCommands.literal("on").executes(ctx -> positionCommand(true)))
                                .then(ClientCommands.literal("off").executes(ctx -> positionCommand(false))))
                        .then(ClientCommands.literal("status").executes(ctx -> { chat(prefixed(ShareClient.status())); return 1; }))
                        .then(ClientCommands.literal("reset").executes(ctx -> { ShareClient.reset(); return 1; }))
                        .then(ClientCommands.literal("settings").executes(ctx -> { openSettings = true; return 1; }))
                        .then(ClientCommands.literal("height")
                                .then(ClientCommands.argument("area", StringArgumentType.string())
                                        .then(ClientCommands.literal("off").executes(ctx -> heightCommand(ctx, null, null)))
                                        .then(ClientCommands.argument("from", IntegerArgumentType.integer(-2048, 2048))
                                                .then(ClientCommands.argument("to", IntegerArgumentType.integer(-2048, 2048))
                                                        .executes(ctx -> heightCommand(ctx, IntegerArgumentType.getInteger(ctx, "from"),
                                                                IntegerArgumentType.getInteger(ctx, "to")))))))
                        .then(ClientCommands.literal("render")
                                .then(ClientCommands.argument("x1", IntegerArgumentType.integer())
                                        .then(ClientCommands.argument("z1", IntegerArgumentType.integer())
                                                .then(ClientCommands.argument("x2", IntegerArgumentType.integer())
                                                        .then(ClientCommands.argument("z2", IntegerArgumentType.integer())
                                                                .executes(ctx -> renderCommand(ctx, Settings.pixelsPerBlock))
                                                                .then(ClientCommands.argument("px", IntegerArgumentType.integer(1, 128))
                                                                        .executes(ctx -> renderCommand(ctx, IntegerArgumentType.getInteger(ctx, "px")))))))))));
    }

    public static MapStore store() { return store; }

    static ChunkTimes times() { return times; }

    static String worldKey() { return worldKey; }

    /** {@code /map world main|own}: for when the mod took the lobby for your world, or your world for a lobby. */
    /**
     * {@code /map height "<area>" <from> <to>} makes one of your areas a cross-section (only the blocks from Y from to Y to count,
     * for example a base in a cave); {@code off} brings the surface back. This differs from the usual rule of "what you see from above":
     * only for your own map, and only where the server allows it. The area is read again from the next scan.
     */
    private static int heightCommand(CommandContext<?> ctx, Integer from, Integer to) {
        String name = StringArgumentType.getString(ctx, "area");
        if (from != null && from > to) {
            Integer swap = from;
            from = to;
            to = swap;
        }
        if (!Settings.setPresetRange(name, worldKey, from, to)) {
            chat(Component.translatable("high_resolution_map_picture.msg.height_unknown", name));
            return 0;
        }
        chat(Component.translatable("high_resolution_map_picture.msg.prefixed", from == null
                ? Component.translatable("high_resolution_map_picture.msg.height_off", name)
                : Component.translatable("high_resolution_map_picture.msg.height_on", name, from, to)));
        return 1;
    }

    private static int chooseWorld(boolean own) {
        if (!WorldGuard.choose(own)) {
            chat(Component.translatable("high_resolution_map_picture.msg.only_on_servers"));
            return 0;
        }
        leaveWorld();
        chat(Component.translatable("high_resolution_map_picture.msg.prefixed",
                Component.translatable(own ? "high_resolution_map_picture.msg.world_own" : "high_resolution_map_picture.msg.world_main")));
        return 1;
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
    static Component renderLine() {
        if (!rendering) return renderStatus;
        long left = remainingSeconds();
        int percent = (int) (renderProgress * 100);
        return left < 0 ? Component.translatable("high_resolution_map_picture.status.rendering", percent)
                : Component.translatable("high_resolution_map_picture.status.rendering_eta", percent, duration(left));
    }

    /** How many chunks have been read so far (used by tests). */
    public static long scannedChunks() { return scanner == null ? 0 : scanner.scannedChunks(); }

    /** The layer of the map that belongs to where you are: the dimension, or below a ceiling the chosen roof or ground. */
    public static String currentLayer() {
        ChunkScanner s = scanner;
        if (s == null) return "minecraft_overworld";
        String dim = s.dimension();
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null && level.dimensionType().hasCeiling()) {
            return Settings.netherRoof ? Names.roofLayer(dim) : Names.belowLayer(dim, Settings.netherY);
        }
        return MapStore.folderName(dim);
    }

    /** The layer you picked in the map screen; {@code null} follows you. */
    static volatile String pickedLayer;

    public static String viewedLayer() { return pickedLayer == null ? currentLayer() : pickedLayer; }

    /** Every layer of this world that can be shown. */
    static List<String> layers() {
        TreeSet<String> all = new TreeSet<>();
        MapStore s = store;
        if (s != null) all.addAll(s.layers());
        all.removeIf(layer -> layer.startsWith("shared_")); // the shared map lies on top of the own layers, it is none of its own
        all.add(currentLayer());
        ClientLevel level = Minecraft.getInstance().level;
        if (scanner != null && level != null && level.dimensionType().hasCeiling()) {
            all.add(Names.roofLayer(scanner.dimension()));
            all.add(Names.belowLayer(scanner.dimension(), Settings.netherY));
        }
        return List.copyOf(all);
    }

    static Path dataRoot() { return FabricLoader.getInstance().getGameDir().resolve("high-resolution-map-picture"); }

    public static Path exportFolder() { return dataRoot().resolve("exports"); }

    /** Switches the map in the game on or off; {@code open}: show it as soon as it is there. */
    static void setView(boolean on, boolean open) {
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
        chat(prefixed(Component.translatable(on ? "high_resolution_map_picture.msg.view_on" : "high_resolution_map_picture.msg.view_off")));
    }

    /** {@code false} and a hint if the map is off. */
    private static boolean needsView() {
        if (Settings.view) return true;
        chat(prefixed(Component.translatable("high_resolution_map_picture.msg.view_needed")));
        return false;
    }

    private static List<String> areaNames() {
        synchronized (Settings.class) {
            return Settings.presets.stream().filter(p -> p.in(worldKey)).map(Settings.Preset::name).toList();
        }
    }

    /** {@code /map gaps on [area]}: red walls and the way to the next place of the area you have never seen. */
    private static int gapsCommand(String area) {
        if (!needsView()) return 0;
        List<String> names = areaNames();
        String chosen = area == null ? (names.contains(Settings.target) ? Settings.target : names.size() == 1 ? names.getFirst() : null)
                : names.stream().filter(area::equalsIgnoreCase).findFirst().orElse(null);
        if (chosen == null) {
            chat(prefixed(names.isEmpty() ? Component.translatable("high_resolution_map_picture.msg.gaps_no_area")
                    : Component.translatable("high_resolution_map_picture.msg.gaps_which", String.join(", ", names))));
            return 0;
        }
        Settings.target = chosen;
        Settings.hud = true;
        Settings.save();
        Guide.reset();
        chat(prefixed(Component.translatable("high_resolution_map_picture.msg.gaps_on", chosen)));
        return 1;
    }

    private static int gapsOff() {
        Settings.target = "";
        Settings.save();
        Guide.reset();
        chat(prefixed(Component.translatable("high_resolution_map_picture.msg.gaps_off")));
        return 1;
    }

    private static int ageCommand(boolean on) {
        if (on && !needsView()) return 0;
        Settings.ageView = on;
        Settings.save();
        chat(prefixed(Component.translatable(on ? "high_resolution_map_picture.msg.age_on" : "high_resolution_map_picture.msg.age_off")));
        return 1;
    }

    private static int networkCommand(boolean on) {
        Settings.network = on;
        Settings.save();
        chat(prefixed(Component.translatable(on ? "high_resolution_map_picture.msg.network_on" : "high_resolution_map_picture.msg.network_off")));
        return 1;
    }

    /** Opens the map folder of the current world if needed. Returns {@code false} when no world is open. */
    private static boolean prepare(Minecraft mc, ClientLevel level) {
        if (!Settings.view) return false;
        String address = worldKeyOf(mc);
        if (address.isEmpty()) return false;
        String key = WorldGuard.resolve(level, address);
        // Just entered a world behind this address and not recognised it yet: nothing of it may reach a map.
        if (key == null) return false;
        if (store == null || !key.equals(worldKey)) {
            // A folder that cannot be used is tried again only every few seconds (this runs on every tick and chunk).
            if (key.equals(failedKey) && System.currentTimeMillis() - failedAt < RETRY_MILLIS) return false;
            if (store != null) {
                store.saveAll();
                Guide.reset();
                pickedLayer = null;
            }
            if (times != null) times.save();
            awaitPendingSave();
            try {
                store = new MapStore(dataRoot().resolve(key), MAX_TILES_IN_MEMORY);
            } catch (IOException e) {
                LOG.error("Map folder is not usable", e);
                store = null;
                scanner = null;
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
        KeyMemory.watch(openKey);
        // The chat closes itself after sending a command and would close a screen opened right away.
        if (openSettings) {
            openSettings = false;
            mc.setScreenAndShow(new SettingsScreen(null));
        }
        while (openKey.consumeClick()) {
            if (mc.level != null && mc.gui.screen() == null) openMap();
        }
        if (openRequested) {
            openRequested = false;
            openMap();
        }
        if (openWhenReady > 0 && --openWhenReady >= 0 && store != null && mc.gui.screen() == null) {
            openWhenReady = 0;
            openMap();
        }
        ClientLevel level = mc.level;
        boolean shared = level != null && mc.player != null && Settings.view;
        SharedMap.tick(shared ? store : null, shared ? ShareClient.mapHere() : null, ShareClient.mapAbout());
        if (level == null || mc.player == null || !Settings.view) return;
        WorldGuard.tick(mc, level);
        if (!prepare(mc, level)) return;
        scanner.tick(mc, level);
        XaeroTables.tick(mc, level, store);
        if (++ticks % SAVE_INTERVAL_TICKS == 0) {
            MapStore s = store;
            ChunkTimes t = times;
            Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("hrmp-save").start(() -> { s.saveAll(); t.save(); });
        }
        Guide.tick(mc);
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

    /** When re-joining quickly, wait for the save of the old session; otherwise the new one reads outdated files. */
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
        if (s != null) lastSaver = Thread.ofPlatform().name("hrmp-save").start(() -> { s.saveAll(); if (t != null) t.save(); });
        times = null;
        Guide.reset();
        store = null;
        scanner = null;
        worldKey = "";
        lockMap(null);
        pickedLayer = null;
        MapTextures.discardAll();
    }

    static void openMap() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && !Settings.view) {
            mc.setScreenAndShow(new EnableScreen());
            return;
        }
        if (store == null || mc.level == null) {
            chat(Component.translatable(WorldGuard.looking() ? "high_resolution_map_picture.msg.checking_world" : "high_resolution_map_picture.msg.no_world"));
            return;
        }
        mc.setScreenAndShow(new MapScreen());
    }

    /** A time as "19.12. 14:05". */
    static String clock(long seconds) {
        return DateTimeFormatter.ofPattern("dd.MM. HH:mm").format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()));
    }

    static Component prefixed(Component text) {
        return Component.translatable("high_resolution_map_picture.msg.prefixed", text);
    }

    /** {@code /map connect <line>} and {@code /map share on|off}. */
    private static int shareCommand(boolean on, String line) {
        Component problem = ShareClient.share(on, line);
        chat(prefixed(problem != null ? problem : Component.translatable(on ? "high_resolution_map_picture.msg.share_on" : "high_resolution_map_picture.msg.share_off")));
        return problem == null ? 1 : 0;
    }

    private static int positionCommand(boolean on) {
        ShareClient.showPosition(on);
        chat(prefixed(Component.translatable(on ? "high_resolution_map_picture.msg.position_on" : "high_resolution_map_picture.msg.position_off")));
        return 1;
    }

    static void openExportFolder() { openFolder(exportFolder()); }

    static void openFolder(Path folder) {
        try {
            Files.createDirectories(folder);
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String[] command = os.contains("win") ? new String[] {"explorer.exe", folder.toString()}
                    : os.contains("mac") ? new String[] {"open", folder.toString()}
                    : new String[] {"xdg-open", folder.toString()};
            new ProcessBuilder(command).start();
        } catch (IOException e) {
            chat(Component.translatable("high_resolution_map_picture.msg.folder_failed", String.valueOf(e.getMessage())));
        }
    }

    static void chat(Component message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> { if (mc.player != null) mc.player.sendSystemMessage(message); });
    }

    private static int renderCommand(CommandContext<?> ctx, int px) {
        if (!needsView()) return 0;
        if (store == null) { chat(Component.translatable("high_resolution_map_picture.msg.no_world")); return 0; }
        // The command means the place you are in; what the map screen showed last does not matter.
        startRender(new ImageRenderer.Request(
                IntegerArgumentType.getInteger(ctx, "x1"), IntegerArgumentType.getInteger(ctx, "z1"),
                IntegerArgumentType.getInteger(ctx, "x2"), IntegerArgumentType.getInteger(ctx, "z2"),
                px, Settings.shadowStrength, Settings.shadowLength), currentLayer());
        return 1;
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
    static List<XaeroImport.XaeroMap> xaeroMaps() {
        return store == null ? List.of() : XaeroImport.maps(xaeroProfiles(), store.root().getFileName().toString());
    }

    /** The button: fills what the map has never seen from the files of Xaero's World Map. */
    static void startXaeroImport() {
        MapStore s = store;
        ChunkTimes t = times;
        if (s == null || t == null) { chat(Component.translatable("high_resolution_map_picture.msg.no_world")); return; }
        if (rendering) { chat(Component.translatable("high_resolution_map_picture.msg.already_rendering")); return; }
        if (worldKey.startsWith(Worlds.OTHER)) {
            renderStatus = Component.translatable("high_resolution_map_picture.xaero.other_world");
            renderFailed = true;
            chat(Component.translatable("high_resolution_map_picture.msg.prefixed", renderStatus));
            return;
        }
        if (!XaeroTables.ready(s)) {
            // Only now, because you asked for it: the import starts by itself as soon as this is done.
            XaeroTables.prepare(s, HighResMapClient::startXaeroImport);
            renderStatus = Component.translatable("high_resolution_map_picture.xaero.preparing");
            renderFailed = false;
            chat(Component.translatable("high_resolution_map_picture.msg.prefixed", renderStatus));
            return;
        }
        Path game = FabricLoader.getInstance().getGameDir().toAbsolutePath();
        Path profiles = xaeroProfiles();
        renderStarted = System.currentTimeMillis();
        rendering = true;
        renderCancelled = false;
        renderFailed = false;
        renderProgress = 0;
        renderStatus = Component.translatable("high_resolution_map_picture.status.starting");
        Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("hrmp-xaero").start(() -> {
            try {
                s.saveAll();
                XaeroImport.Result result = XaeroImport.run(game, profiles, s, t, new XaeroImport.Listener() {
                        @Override public void report(int done, int total, String text) {
                            renderProgress = total == 0 ? 0 : done / (double) total;
                            renderStatus = Component.translatable("high_resolution_map_picture.xaero.running", done, total);
                        }
                        // Also ends when you leave the world: after joining again the game has its own copy of the map.
                        @Override public boolean cancelled() { return renderCancelled || store != s; }
                });
                renderStatus = Component.translatable("high_resolution_map_picture.xaero.done", result.chunks());
                MapTextures.discardAll();
            } catch (Exception | OutOfMemoryError ex) {
                renderFailed = true;
                renderStatus = Component.translatable("high_resolution_map_picture.status.failed", String.valueOf(ex.getMessage()));
                LOG.warn("Xaero import failed", ex);
            } finally {
                rendering = false;
                chat(Component.translatable("high_resolution_map_picture.msg.prefixed", renderStatus));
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
        if (rendering) { chat(Component.translatable("high_resolution_map_picture.msg.already_rendering")); return; }
        ImageRenderer.Problem problem = ImageRenderer.check(request);
        if (problem != null) {
            Component text = describe(problem);
            chat(Component.translatable("high_resolution_map_picture.msg.prefixed", text));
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
        renderStatus = Component.translatable("high_resolution_map_picture.status.starting");
        chat(Component.translatable("high_resolution_map_picture.msg.drawing", request.pixelWidth(), request.pixelHeight()));
        Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("hrmp-image").start(() -> {
            try {
                s.saveAll();
                ImageRenderer.Result result = ImageRenderer.render(s, layer, request, target, new ImageRenderer.Progress() {
                    @Override public void report(double fraction) { renderProgress = fraction; }
                    @Override public boolean cancelled() { return renderCancelled; }
                }, label, world);
                Previews.write(s, layer, request, result.image());
                lastExport = result.image();
                renderStatus = Component.translatable("high_resolution_map_picture.status.done", result.image().getFileName().toString(),
                        result.pixelWidth(), result.pixelHeight(), megabytes(result.bytes()));
                chat(Component.translatable("high_resolution_map_picture.msg.done", result.pixelWidth(), result.pixelHeight(),
                        megabytes(result.bytes()), result.image().toString()));
                if ((long) result.pixelWidth() * result.pixelHeight() > Previews.HUGE_PIXELS) chat(Component.translatable("high_resolution_map_picture.msg.huge"));
            } catch (ImageRenderer.CancelledException ex) {
                renderFailed = true;
                renderStatus = Component.translatable("high_resolution_map_picture.status.cancelled");
            } catch (Exception | OutOfMemoryError ex) {
                Component reason = ex instanceof OutOfMemoryError
                        ? Component.translatable("high_resolution_map_picture.problem.out_of_memory")
                        : Component.literal(String.valueOf(ex.getMessage()));
                renderFailed = true;
                renderStatus = Component.translatable("high_resolution_map_picture.status.failed", reason);
                chat(Component.translatable("high_resolution_map_picture.msg.failed", reason));
                LOG.warn("Image render failed", ex);
            } finally {
                rendering = false;
            }
        });
    }
}
