package io.github.josuam.highresmap;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.core.WebExport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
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
 * rectangles as high-resolution images. Everything stays on your own computer; nothing is sent to a server.
 */
public final class HighResMapClient implements ClientModInitializer {
    public static final String MOD_ID = "high_resolution_map_picture";
    static final Logger LOG = LoggerFactory.getLogger(MOD_ID);
    static KeyMapping openKey;

    /** One tick = 1/20 s; the map is saved in the background every 30 seconds. */
    private static final int SAVE_INTERVAL_TICKS = 600;
    private static final int MAX_TILES_IN_MEMORY = 24;

    private static volatile MapStore store;
    private static volatile ChunkScanner scanner;
    private static volatile WebQueue webQueue;
    /** How often changed chunks of the website maps are turned into tiles. */
    private static final int WEB_INTERVAL_TICKS = 1200;
    private static volatile Thread lastSaver;
    private static String worldKey = "";
    private static int ticks;

    // State of the running or last finished image job (shown in the map screen).
    public static volatile boolean rendering;
    static volatile double renderProgress;
    public static volatile Component renderStatus = Component.empty();
    public static volatile boolean renderFailed;
    public static volatile Path lastExport;
    static volatile boolean renderCancelled;

    @Override
    public void onInitializeClient() {
        Settings.load();
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "map"));
        openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.high_resolution_map_picture.open", InputConstants.KEY_K, category));

        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (!prepare(Minecraft.getInstance(), level)) return;
            scanner.chunkLoaded(chunk.getPos());
        });
        ClientTickEvents.END_CLIENT_TICK.register(HighResMapClient::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> leaveWorld());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { if (store != null) store.saveAll(); if (webQueue != null) webQueue.save(); }, "hrmp-save"));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("map")
                        .executes(ctx -> { openMap(); return 1; })
                        .then(ClientCommands.literal("folder").executes(ctx -> { openExportFolder(); return 1; }))
                        .then(ClientCommands.literal("web").executes(ctx -> { startWebUpdate(); return 1; }))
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
        all.add(currentLayer());
        ClientLevel level = Minecraft.getInstance().level;
        if (scanner != null && level != null && level.dimensionType().hasCeiling()) {
            all.add(Names.roofLayer(scanner.dimension()));
            all.add(Names.belowLayer(scanner.dimension(), Settings.netherY));
        }
        return List.copyOf(all);
    }

    private static Path dataRoot() { return FabricLoader.getInstance().getGameDir().resolve("high-resolution-map-picture"); }

    public static Path exportFolder() { return dataRoot().resolve("exports"); }

    /** Opens the map folder of the current world if needed. Returns {@code false} when no world is open. */
    private static boolean prepare(Minecraft mc, ClientLevel level) {
        String key = worldKeyOf(mc);
        if (key.isEmpty()) return false;
        if (store == null || !key.equals(worldKey)) {
            if (store != null) store.saveAll();
            awaitPendingSave();
            try {
                store = new MapStore(dataRoot().resolve(key), MAX_TILES_IN_MEMORY);
            } catch (IOException e) {
                LOG.error("Map folder is not usable", e);
                store = null;
                scanner = null;
                return false;
            }
            worldKey = key;
            if (webQueue != null) webQueue.save();
            webQueue = key.startsWith("server_castcrafter") ? new WebQueue(dataRoot().resolve("web").resolve("pending-" + key + ".txt")) : null;
            scanner = new ChunkScanner(store, webQueue);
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
        while (openKey.consumeClick()) {
            if (mc.level != null && mc.gui.screen() == null) openMap();
        }
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;
        if (!prepare(mc, level)) return;
        scanner.tick(mc, level);
        if (++ticks % SAVE_INTERVAL_TICKS == 0) {
            MapStore s = store;
            Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("hrmp-save").start(s::saveAll);
            if (webQueue != null) webQueue.save();
        }
        if (ticks % WEB_INTERVAL_TICKS == 0 && webQueue != null && !webQueue.isEmpty()) runWebUpdate(false);
    }

    /** When re-joining quickly, wait for the save of the old session; otherwise the new one reads outdated files. */
    private static void awaitPendingSave() {
        Thread t = lastSaver;
        if (t == null) return;
        try { t.join(10_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static void leaveWorld() {
        MapStore s = store;
        if (s != null) lastSaver = Thread.ofPlatform().name("hrmp-save").start(s::saveAll);
        if (webQueue != null) webQueue.save();
        webQueue = null;
        store = null;
        scanner = null;
        worldKey = "";
        pickedLayer = null;
        MapTextures.discardAll();
    }

    static void openMap() {
        Minecraft mc = Minecraft.getInstance();
        if (store == null || mc.level == null) {
            chat(Component.translatable("high_resolution_map_picture.msg.no_world"));
            return;
        }
        mc.setScreenAndShow(new MapScreen());
    }

    static void openExportFolder() {
        try {
            Path folder = exportFolder();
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
        if (store == null) { chat(Component.translatable("high_resolution_map_picture.msg.no_world")); return 0; }
        startRender(new ImageRenderer.Request(
                IntegerArgumentType.getInteger(ctx, "x1"), IntegerArgumentType.getInteger(ctx, "z1"),
                IntegerArgumentType.getInteger(ctx, "x2"), IntegerArgumentType.getInteger(ctx, "z2"),
                px, Settings.shadowStrength, Settings.shadowLength));
        return 1;
    }

    private static Component describe(ImageRenderer.Problem problem) {
        return Component.translatable(problem.key(), problem.args());
    }

    private static long megabytes(long bytes) { return bytes / 1024 / 1024; }

    /** Only the server the website is about feeds it. */
    private static boolean onWebsiteWorld() { return worldKey.startsWith("server_castcrafter"); }

    /** The button: looks at everything recorded in the website areas and writes what changed since the last update. */
    static void startWebUpdate() {
        if (store == null) { chat(Component.translatable("high_resolution_map_picture.msg.no_world")); return; }
        if (rendering) { chat(Component.translatable("high_resolution_map_picture.msg.already_rendering")); return; }
        if (!onWebsiteWorld()) {
            renderStatus = Component.translatable("high_resolution_map_picture.status.web_world");
            renderFailed = true;
            chat(Component.translatable("high_resolution_map_picture.msg.prefixed", renderStatus));
            return;
        }
        runWebUpdate(true);
    }

    /** {@code all}: everything recorded (the button); otherwise only the chunks that changed, silently in the background. */
    private static void runWebUpdate(boolean all) {
        MapStore s = store;
        WebQueue queue = webQueue;
        if (s == null || queue == null || rendering) return;
        String world = worldKey;
        rendering = true;
        renderCancelled = false;
        renderFailed = false;
        renderProgress = 0;
        if (all) renderStatus = Component.translatable("high_resolution_map_picture.status.starting");
        Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("hrmp-web").start(() -> {
            Map<String, Set<Long>> taken = queue.take();
            boolean done = false;
            try {
                s.saveAll();
                Map<String, Set<Long>> chunks = all ? WebExport.recorded(s, WebExport.AREAS) : taken;
                int tiles = WebExport.update(s, dataRoot().resolve("web"), world, WebExport.AREAS, chunks,
                        Settings.shadowStrength, Settings.shadowLength, new ImageRenderer.Progress() {
                            @Override public void report(double fraction) { renderProgress = fraction; }
                            @Override public boolean cancelled() { return renderCancelled; }
                        });
                done = true;
                if (all || tiles > 0) {
                    renderStatus = tiles == 0 ? Component.translatable("high_resolution_map_picture.status.web_same")
                            : Component.translatable("high_resolution_map_picture.status.web_done", tiles);
                }
                if (all) chat(Component.translatable("high_resolution_map_picture.msg.prefixed", renderStatus));
            } catch (ImageRenderer.CancelledException ex) {
                renderFailed = true;
                renderStatus = Component.translatable("high_resolution_map_picture.status.cancelled");
            } catch (Exception | OutOfMemoryError ex) {
                renderFailed = true;
                renderStatus = Component.translatable("high_resolution_map_picture.status.failed", String.valueOf(ex.getMessage()));
                LOG.warn("Website update failed", ex);
            } finally {
                if (!done) queue.giveBack(taken);
                queue.save();
                rendering = false;
            }
        });
    }

    /** Starts the image job in the background. The game reports the result in chat. */
    public static void startRender(ImageRenderer.Request request) {
        MapStore s = store;
        String layer = viewedLayer();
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
        renderStatus = Component.translatable("high_resolution_map_picture.status.starting");
        chat(Component.translatable("high_resolution_map_picture.msg.drawing", request.pixelWidth(), request.pixelHeight()));
        Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("hrmp-image").start(() -> {
            try {
                s.saveAll();
                ImageRenderer.Result result = ImageRenderer.render(s, layer, request, target, new ImageRenderer.Progress() {
                    @Override public void report(double fraction) { renderProgress = fraction; }
                    @Override public boolean cancelled() { return renderCancelled; }
                }, label, world);
                lastExport = result.image();
                renderStatus = Component.translatable("high_resolution_map_picture.status.done", result.image().getFileName().toString(),
                        result.pixelWidth(), result.pixelHeight(), megabytes(result.bytes()));
                chat(Component.translatable("high_resolution_map_picture.msg.done", result.pixelWidth(), result.pixelHeight(),
                        megabytes(result.bytes()), result.image().toString()));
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
