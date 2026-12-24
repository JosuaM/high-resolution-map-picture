package io.github.josuam.highresmap.share;

import io.github.josuam.highresmap.SharedMap;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.biome.Biomes;
import io.github.josuam.highresmap.share.core.Backlog;
import io.github.josuam.highresmap.share.core.Identity;
import io.github.josuam.highresmap.share.core.Line;
import io.github.josuam.highresmap.share.core.Maps;
import io.github.josuam.highresmap.share.core.Outbox;
import io.github.josuam.highresmap.share.core.Reconciler;
import io.github.josuam.highresmap.share.core.Release;
import io.github.josuam.highresmap.share.core.Sender;
import io.github.josuam.highresmap.share.core.Stock;
import io.github.josuam.highresmap.share.core.Worlds;
import io.github.josuam.highresmap.Settings;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.ProfileKeyPair;
import net.minecraft.world.level.Level;

/** Sharing: blocks that change on the surface go live to a shared web map. Off until a line of a map server is pasted. */
public final class ShareClient {
    private static final Outbox outbox = new Outbox();
    /** Changed on the game thread only; the connection thread reads it to tell whether it still counts. */
    private static volatile Sender sender;
    private static Sender.State state;
    private static int sentColumns;
    private static long lastMillis = -1;
    private static Release release;
    private static Connection joined;
    private static long joinDeadline;
    private static final Set<String> freshWorlds = new HashSet<>();
    /** How long a world is looked at before it is recognised: the spawn point arrives a moment after the world. */
    private static final int RECOGNISE_TICKS = 40;
    private static WeakReference<ClientLevel> entered = new WeakReference<>(null);
    private static int enteredTicks;
    private static String world;
    /** Set by {@code /map connect}. The screen opens on the next tick: the chat closes itself after sending and would close it again. */
    private static boolean openScreen;
    /** Comparing the surroundings with the map. Only the game test switches this off, to count single blocks. */
    private static boolean comparing = true;

    /** How often the map server is asked again whether its maps, worlds and areas are still the same. */
    private static final long ASK_AGAIN_MS = 600_000, ASK_AFTER_FAILURE_MS = 30_000;
    /**
     * How fast the surroundings catch up with the map, per {@link ShareConfig#tempo}: columns of the background lane per
     * second, the least time between two parts that carry them, the tokens that must be free for such a part, and the
     * milliseconds per token.
     */
    static final int[][] TEMPO = {
            {Outbox.BACKGROUND_PER_SECOND, 1500, 4, 1100},
            {3000, 600, 3, 500},
            {8000, 250, 2, 220},
    };
    /** On entering a world the lists are fetched again, but not more often than this (a command always does). */
    private static final long LISTS_AGAIN_MS = 300_000;
    /** The maps of the map server, as {@code /karten} last answered; {@code null} until it has said anything. */
    private static Maps maps;
    /** What the map server said about the worlds and areas of each map, map id to parsed answer. */
    private static final Map<String, Worlds> worldsByMap = new LinkedHashMap<>();
    private static CompletableFuture<Maps.Answer> askingMaps;
    private static final Map<String, CompletableFuture<Worlds.Answer>> askingWorlds = new LinkedHashMap<>();
    /** When to ask the map server next. 0: right away, so every game start asks once. */
    private static long askAt;
    /** What the map server last said about each map ("" = the map list itself). A problem of a map you do not use stays quiet. */
    private static final Map<String, Sender.State> askProblems = new LinkedHashMap<>();
    /** The problem of the map that matters here, refreshed every tick on the game thread (also read by tests off it). */
    private static volatile Sender.State relevantState;
    /** When the lists were last complete, for the pause between fetches on entering a world. */
    private static long listsAt;
    /** {@code /map maps refresh}: tell the result once everything asked for has answered. */
    private static boolean reportLists;
    private static boolean reportMaps;
    /** Maps whose worlds could not be asked this round, for the report. */
    private static int listFailures;
    /** The world of the map the connection sends from, {@code null} while there is no connection. */
    private static Worlds.World sharing;
    /** The map {@link #sharing} belongs to. */
    private static String sharingMap = "";
    private static String sharingWorld;
    /** The map server refused this address and world although its list allowed them: wait for a new list. */
    private static boolean refusedHere;

    /** Where the map server was last told you are: for which connection, and what (empty: not shown). */
    private static int placedOn;
    private static String placed = "";
    private static final int PLACE_TICKS = 40;
    private static int placeTicks;

    public static void comparing(boolean on) {
        comparing = on;
    }

    /** What waits in the outbox is kept in a file between game starts. Only the game test switches this off. */
    private static boolean keeping = true;
    private static final long KEEP_EVERY_MS = 120_000;
    /** How long the sender gets to hand back the part that was on its way. */
    private static final long CLOSE_WAIT_MS = 1000;
    private static long keepAt;
    /** What came out of the file of the last game and may still wait in the outbox. */
    private static final Set<Outbox.Item> restored = new HashSet<>();
    private static final ExecutorService keeper = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "hrmp-share-keep");
        thread.setDaemon(true);
        return thread;
    });

    public static void keeping(boolean on) {
        keeping = on;
    }

    /** Only the game test: how many columns a second the background lane lets through. */
    public static void backgroundPace(int columnsPerSecond) {
        outbox.backgroundPerSecond(columnsPerSecond);
    }

    private static final String BACKLOG_FILE = "high-resolution-map-picture-share-backlog";

    /** One file per world of the map, like {@link #stockFile}: in another world there is often nothing waiting, which removes the file. */
    private static Path backlogFile(String world) {
        return FabricLoader.getInstance().getConfigDir().resolve(BACKLOG_FILE + "-" + String.format("%08x", world.hashCode()) + ".bin");
    }

    private static final String STOCK_FILE = "high-resolution-map-picture-share-stock-";

    /** One file per world of the map, so a visit to an event world does not replace what waits for the other one. */
    private static Path stockFile(String world) {
        return FabricLoader.getInstance().getConfigDir().resolve(STOCK_FILE + String.format("%08x", world.hashCode()) + ".bin");
    }

    private static String backlogWorld(String map, Worlds.World here) {
        return map + "|" + here.name() + "|" + here.id();
    }

    /**
     * Puts what waits aside, right now ({@code later}: in the background, for a game that goes on). One thread writes, in the
     * order asked, so an older state never ends up over a newer one.
     */
    private static void keep(boolean later) {
        if (!keeping || sharing == null) return;
        // The surroundings are not put aside column by column: their chunks are kept packed until the map has them.
        // What the last game left behind travels in the same lane but is no part of them: it is kept until it has gone out.
        List<Outbox.Item> all = outbox.snapshot();
        if (!restored.isEmpty()) restored.retainAll(new HashSet<>(all));
        List<Outbox.Item> items = all.stream().filter(item -> !item.background() || restored.contains(item)).toList();
        Map<String, List<Reconciler.Kept>> chunks = MapSync.kept();
        String key = backlogWorld(sharingMap, sharing);
        Path file = backlogFile(key), stock = stockFile(key);
        Runnable write = () -> {
            try {
                Backlog.save(file, key, items, System.currentTimeMillis());
                Stock.save(stock, key, chunks);
            } catch (IOException | RuntimeException e) {
                HighResMapClient.LOG.warn("Could not put the waiting columns aside", e);
            }
        };
        Future<?> done = keeper.submit(write);
        if (later) return;
        try {
            done.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            HighResMapClient.LOG.warn("Could not put the waiting columns aside", e);
        }
    }

    /** What the last game left behind for this world of this map goes back into the outbox, as far as it lies in the areas. */
    private static void restoreBacklog(String map, Worlds.World here) {
        if (!keeping) return;
        long now = System.currentTimeMillis();
        String key = backlogWorld(map, here);
        restored.clear();
        int n = 0;
        Path file = backlogFile(key);
        Backlog.takeOver(file.resolveSibling(BACKLOG_FILE + ".bin"), file, key, now);
        for (Outbox.Item item : Backlog.load(file, key, now)) {
            // Also outside the areas: a map server that does not keep that drops it.
            if (here.widened(true, List.of()).areaAt(item.dimension(), item.x(), item.z()) == null) continue;
            outbox.offer(item);
            restored.add(item);
            n++;
        }
        if (n > 0) HighResMapClient.LOG.info("{} column(s) from the last game are still to be sent", n);
        MapSync.restore(Stock.load(stockFile(key), key, now));
        if (MapSync.waiting() > 0) HighResMapClient.LOG.info("{} chunk(s) seen earlier are still to be compared with the map", MapSync.waiting());
    }

    public static void init() {
        ShareConfig.load();
        loadRemote();
        MapSync.register();
        ClientTickEvents.END_CLIENT_TICK.register(ShareClient::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            try {
                stop();
            } catch (RuntimeException e) {
                HighResMapClient.LOG.warn("Could not put the waiting columns aside", e);
            }
        });
        // A proxy can move you to another server without you leaving: what was recognised before says nothing about it.
        ClientPlayConnectionEvents.JOIN.register((handler, packets, client) -> client.execute(() -> {
            forgetWorld();
            Discovery.reset();
            if (joined == handler.getConnection()) return;
            joined = handler.getConnection();
            io.github.josuam.highresmap.update.Updater.joined();
            release = null;
            freshWorlds.clear();
            askAt = 0;
            joinDeadline = Settings.enabled && ShareConfig.enabled ? System.nanoTime() + TimeUnit.SECONDS.toNanos(20) : 0;
        }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            forgetWorld();
            Discovery.reset();
            joined = null;
            joinDeadline = 0;
            reportLists = reportMaps = false;
        }));
    }

    /** Opens the window with the line of the map server, on the next tick. */
    public static void openScreen() {
        openScreen = true;
    }

    /**
     * Connects with a line of a map server, or switches sharing with the stored line on or off ({@code line} {@code null}).
     * Returns what is wrong, or {@code null}.
     */
    public static Component share(boolean on, String line) {
        if (on) {
            String use = line == null || line.isBlank() ? ShareConfig.line : line.trim();
            if (Line.parse(use) == null) {
                return Component.translatable(line == null || line.isBlank()
                        ? "high_resolution_map_picture.share.problem.no_line" : "high_resolution_map_picture.share.problem.bad_line");
            }
            // What another map server said about its maps, worlds and areas does not apply to this one.
            if (!use.equals(ShareConfig.line)) ShareConfig.clearRemote();
            ShareConfig.line = use;
        }
        ShareConfig.enabled = on;
        ShareConfig.save();
        restart();
        return null;
    }

    public static void forgetWorld() {
        stop();
        entered = new WeakReference<>(null);
        world = null;
        refusedHere = false;
    }

    /** Part of {@code /map reset}: forgets line, maps, areas and what waits to be sent. */
    public static void reset() {
        ShareConfig.line = "";
        ShareConfig.enabled = false;
        ShareConfig.clearRemote();
        ShareConfig.lastWorld = "";
        ShareConfig.position = true;
        ShareConfig.positionTold = false;
        ShareConfig.save();
        worldsByMap.clear();
        maps = null;
        restart();
        keeper.execute(() -> {
            String waiting = "{" + BACKLOG_FILE + "," + STOCK_FILE + "}*";
            try (var files = Files.newDirectoryStream(FabricLoader.getInstance().getConfigDir(), waiting)) {
                for (Path file : files) Files.delete(file);
            } catch (IOException e) {
                HighResMapClient.LOG.warn("Could not remove the waiting columns", e);
            }
        });
    }

    /** {@code /map world}: what the owner of a map needs to add this world to it. */
    public static void tellWorld() {
        String address = currentServer(), id = world;
        if (address == null || id == null) {
            say(Component.translatable("high_resolution_map_picture.share.problem.no_world"));
            return;
        }
        String both = address + "  " + id;
        MutableComponent copy = Component.translatable("high_resolution_map_picture.share.chat.copy")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(new ClickEvent.CopyToClipboard(both)));
        say(Component.translatable("high_resolution_map_picture.share.chat.world", address, id, copy));
    }

    /** Ends the connection and asks the map server again. Called when the player connects or disconnects. */
    public static void restart() {
        stop();
        var oldMaps = askingMaps;
        askingMaps = null;
        if (oldMaps != null) oldMaps.cancel(false);
        var oldWorlds = List.copyOf(askingWorlds.values());
        askingWorlds.clear();
        oldWorlds.forEach(request -> request.cancel(false));
        loadRemote();
        askAt = 0;
        askProblems.clear();
        relevantState = null;
        refusedHere = false;
        freshWorlds.clear();
        reportLists = reportMaps = false;
        listFailures = 0;
    }

    /** What the map server last said, as stored: map id to raw answer for the worlds, the raw list for the maps. */
    private static void loadRemote() {
        worldsByMap.clear();
        for (Map.Entry<String, String> e : ShareConfig.worldsAll().entrySet()) {
            Worlds w = Worlds.parse(e.getValue());
            if (w != null) worldsByMap.put(e.getKey(), w);
        }
        maps = Maps.parse(ShareConfig.maps);
    }

    /** Takes worlds and areas as if the map server had said them, for the map of the line (for the game test). */
    public static void useWorlds(String answer) {
        Line line = Line.parse(ShareConfig.line);
        String id = line == null ? "" : line.map();
        ShareConfig.worldsFor(id, answer);
        Worlds w = Worlds.parse(answer);
        if (w != null) worldsByMap.put(id, w);
        else worldsByMap.remove(id);
    }

    /** The Minecraft server you are on; {@code null} in singleplayer and in the menu. */
    public static String currentServer() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        if (mc.hasSingleplayerServer()) return System.getProperty("hrmp.test") != null ? "test" : null;
        ServerData server = mc.getCurrentServer();
        if (server == null || server.ip == null) return null;
        String address = server.ip.trim().toLowerCase(Locale.ROOT);
        if (address.endsWith(":25565")) address = address.substring(0, address.length() - 6);
        while (address.endsWith(".")) address = address.substring(0, address.length() - 1);
        return address;
    }

    /**
     * The numeric address the game is really connected to, read from the existing connection only. Nothing is resolved
     * for this and nothing is sent to the Minecraft server. {@code null} while there is no connected multiplayer socket.
     */
    public static String currentServerIp() {
        if (joined == null || !(joined.getRemoteAddress() instanceof InetSocketAddress address) || address.getAddress() == null) return null;
        return address.getAddress().getHostAddress().toLowerCase(Locale.ROOT);
    }

    /**
     * What the world behind the server address is recognised by: a lobby or an event world has another spawn point, other
     * heights or another name. In the Nether and the End it stays the one you came from. {@code null} while it is not known.
     */
    public static String currentWorld() {
        return world;
    }

    private static void recognise(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;
        boolean base = level.dimension() != Level.NETHER && level.dimension() != Level.END;
        if (entered.get() != level) {
            entered = new WeakReference<>(level);
            enteredTicks = 0;
            if (base) world = null;
        }
        if (world != null || enteredTicks >= RECOGNISE_TICKS || ++enteredTicks < RECOGNISE_TICKS) return;
        BlockPos spawn = level.getRespawnData().pos();
        if (base) {
            String id = level.getSeaLevel() + "|" + level.getMinY() + "|" + level.getHeight() + "|" + spawn.getX() + "," + spawn.getZ();
            if (level.dimension() != Level.OVERWORLD) id += "|" + level.dimension().identifier();
            world = id;
        } else {
            // Joined straight into the Nether or the End: the world you were in last, if the spawn point is still the same.
            world = Worlds.remembered(ShareConfig.lastWorld, currentServer(), spawn.getX(), spawn.getZ());
        }
        refusedHere = false;
        // A world was recognised: the lists of the map server may have changed since (a new event map, for example).
        if (world != null && System.currentTimeMillis() - listsAt > LISTS_AGAIN_MS) {
            Line line = Line.parse(ShareConfig.line);
            if (line != null) refreshLists(line, false);
        }
    }

    private static void remember(Minecraft mc, String address) {
        if (mc.level.dimension() == Level.NETHER || mc.level.dimension() == Level.END) return;
        String memory = Worlds.memory(address, world);
        if (memory.equals(ShareConfig.lastWorld)) return;
        ShareConfig.lastWorld = memory;
        ShareConfig.save();
    }

    /** What the connection is doing, {@code null} while there is none (also used by tests). */
    public static Sender.State state() {
        if (state == null && ShareConfig.enabled && relevantState == Sender.State.WRONG_KEY) return Sender.State.WRONG_KEY;
        return state;
    }

    /**
     * Sends an object request ({@code aktion}, {@code typ}, {@code daten} and so on) to the map server. {@code null} while
     * there is no connection of protocol 4. The answer arrives on the connection thread.
     */
    public static CompletableFuture<JsonObject> object(JsonObject request) {
        return sender == null || !Members.extended() ? null : sender.object(request);
    }

    /** How many columns the map server has taken since sharing started (also used by tests). */
    public static int sentColumns() {
        return sentColumns;
    }

    /** From noticing the last sent change to the map server's answer (also used by tests). */
    public static long lastMillis() {
        return lastMillis;
    }

    /** How many changed columns wait to be sent (also used by tests). */
    public static int waiting() {
        return outbox.size();
    }

    /** How many chunks seen earlier still wait to be compared with the map or sent (also used by tests). */
    public static int chunksWaiting() {
        return MapSync.waiting();
    }

    private static void tick(Minecraft mc) {
        try {
            if (openScreen) {
                openScreen = false;
                mc.setScreenAndShow(new ShareScreen());
            }
            // The mod is switched off: nothing is sent and the map server is not asked either.
            if (!Settings.enabled) {
                if (sender != null) stop();
                return;
            }
            recognise(mc);
            relevantState = relevantProblem();
            Line line = ShareConfig.enabled ? Line.parse(ShareConfig.line) : null;
            String address = mc.player == null ? null : currentServer();
            if (address != null && ShareConfig.line.isBlank()) Discovery.tick(address);
            // The map in the game needs the answer of the map server too, even while you do not share yourself.
            Line known = line == null && Settings.view && !Settings.mini ? Line.parse(ShareConfig.line) : line;
            if (known != null && address != null) askLists(known);
            if (line == null || address == null) {
                if (line == null) joinDeadline = 0;
                if (sender != null) stop();
                return;
            }
            joinStatus(address);
            // Just arrived in another level (back from the Nether, for example) and not recognised yet: the connection stays,
            // only nothing new is noticed until it is clear that this is still the same world.
            if (sender != null && world == null && enteredTicks < RECOGNISE_TICKS) {
                ChangeWatcher.pause();
                return;
            }
            Maps.Found found = refusedHere ? null : resolve(address);
            Worlds.World here = found == null ? null : found.world();
            if (here == null) {
                if (sender != null) stop();
                return;
            }
            if (sender != null && (!here.equals(sharing) || !found.map().equals(sharingMap) || !Objects.equals(world, sharingWorld))) stop();
            if (sender == null) start(line.forMap(found.map()), address, here, found.map());
            remember(mc, address);
            // Read before the scope: once comparing may start, what the map server added in its welcome is known.
            int syncing = sender.syncing();
            Worlds.World scope = Members.scope(here);
            ChangeWatcher.resume();
            ChangeWatcher.scope(scope);
            ChangeWatcher.tick(mc);
            Members.tick(mc, sender, scope, sharingMap);
            place(mc, scope);
            // Also while the map server cannot be reached: what is seen now is sent later.
            if (comparing && !Settings.mini) MapSync.tick(mc, sender, outbox, scope, syncing);
            if (!Settings.mini && mc.level != null) Biomes.share(sender, sharingMap, scope, ChangeWatcher.dimension(mc.level));
            if (System.currentTimeMillis() >= keepAt) {
                keepAt = System.currentTimeMillis() + KEEP_EVERY_MS;
                keep(true);
            }
        } catch (RuntimeException e) {
            HighResMapClient.LOG.error("Map sharing stopped", e);
            Diagnostics.note("SHARE_STOPPED");
            joinStatus(false);
            stop();
            ShareConfig.enabled = false;
        }
    }

    private static void joinStatus(String address) {
        if (joinDeadline == 0) return;
        boolean lobby = freshWorlds.stream().anyMatch(id -> isLobby(id, address));
        if (lobby || state == Sender.State.CONNECTED && Objects.equals(world, sharingWorld) && freshWorlds.contains(sharingMap)) {
            joinStatus(true);
        } else if (System.nanoTime() >= joinDeadline ||
                world != null && askingMaps == null && askingWorlds.isEmpty() && resolve(address) == null) {
            joinStatus(false);
        }
    }

    private static void joinStatus(boolean connected) {
        if (joinDeadline == 0) return;
        joinDeadline = 0;
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        player.sendSystemMessage(Component.translatable("high_resolution_map_picture.share.join." + connected
                        + (connected && !ShareConfig.position ? ".position_off" : ""))
                .withStyle(connected ? ChatFormatting.GREEN : ChatFormatting.RED));
    }

    private static boolean isLobby(String map, String address) {
        Worlds w = worldsByMap.get(map);
        return w != null && w.isLobby(address, world);
    }

    /** Every two seconds: tells the map server where you are, if it changed. Only inside the areas, and only if you allow it. */
    private static void place(Minecraft mc, Worlds.World here) {
        int connection = sender.placing();
        if (connection == 0) return;
        if (connection != placedOn) {
            placedOn = connection;
            placed = "";
            placeTicks = PLACE_TICKS;
        }
        // Im Takt, den der Kartenserver nennt (ohne Angabe alle zwei Sekunden).
        if (++placeTicks < Math.max(10, sender.placeMs() / 50)) return;
        placeTicks = 0;
        String dimension = ChangeWatcher.dimension(mc.level);
        int bx = mc.player.getBlockX(), bz = mc.player.getBlockZ();
        // With protocol 4 members see the position everywhere; otherwise only inside the areas.
        boolean shown = ShareConfig.position && (Members.extended() ? !here.locked(dimension, bx, bz) : here.areaAt(dimension, bx, bz) != null);
        boolean afk = Activity.afk();
        // Auf ein Zehntel genau, sobald der Server das nimmt: dann gleiten die Köpfe bei den anderen ruhig.
        boolean exact = Members.extended() || SharedMap.exactPlaces();
        Number x = exact ? (Number) (Math.round(mc.player.getX() * 10) / 10.0) : (Number) bx;
        Number z = exact ? (Number) (Math.round(mc.player.getZ() * 10) / 10.0) : (Number) bz;
        String now = shown ? dimension + " " + x + " " + z + " " + afk : "";
        if (now.equals(placed)) return;
        placed = now;
        if (shown) sender.place(dimension, x, z, afk);
        else sender.place(null, null, null, afk);
    }

    /** The chosen tempo of the surroundings, on the outbox and on the running sender. */
    private static void tempo() {
        int[] t = TEMPO[Math.max(0, Math.min(TEMPO.length - 1, ShareConfig.tempo))];
        outbox.backgroundPerSecond(t[0]);
        if (sender != null) sender.backgroundPace(t[1], t[2], t[3]);
    }

    /** The panel: the next tempo of the surroundings. */
    public static void cycleTempo() {
        ShareConfig.tempo = (ShareConfig.tempo + 1) % TEMPO.length;
        ShareConfig.save();
        tempo();
    }

    /** {@code /map position on|off}: takes effect at once. */
    public static void showPosition(boolean on) {
        ShareConfig.position = on;
        ShareConfig.positionTold = true;
        ShareConfig.save();
        placeTicks = PLACE_TICKS;
        if (sender != null) sender.positions(on);
    }

    /**
     * The line of the map if the shared map may be shown here: a line is set up, the map has said which worlds it takes, and
     * you are in one of them. It does not matter whether you share yourself. {@code null} otherwise.
     */
    public static Line mapHere() {
        Line line = Line.parse(ShareConfig.line);
        String address = currentServer();
        if (line == null || worldsByMap.isEmpty() || address == null) return null;
        String id = shownMap(address);
        return id == null ? null : line.forMap(id);
    }

    /** The connection that could take an old map now: protocol 4 and a map server that keeps what is outside the areas. */
    static Sender oldMapSender() {
        return sender != null && state == Sender.State.CONNECTED && Members.everywhere() ? sender : null;
    }

    /** Whether this is still the connection of the game, also while it is interrupted for a moment. */
    static boolean current(Sender other) {
        return sender == other && !other.ended();
    }

    /** What the map server last said about the map that is shown here, as it came. */
    public static String mapAbout() {
        String address = currentServer();
        if (address == null) return "";
        String id = shownMap(address);
        return id == null ? "" : ShareConfig.worldsFor(id);
    }

    /** The map the shared map in the game would show here, {@code null} if none applies. */
    private static String shownMap(String address) {
        if (worldsByMap.isEmpty()) return null;
        // A picked map is shown even where the world belongs to another one; sending keeps to the world's own map.
        String pick = ShareConfig.mapPick;
        if (!pick.isEmpty() && mapList().stream().anyMatch(e -> e.id().equals(pick))) return pick;
        if (world == null) return viewMap(address);
        Maps.Found found = resolve(address);
        return found == null ? null : found.map();
    }

    /** Which map this world belongs to, over all known maps: exact fingerprint before wildcard. */
    private static Maps.Found resolve(String address) {
        return Maps.find(mapList(), worldsByMap, address, world);
    }

    /** Whether any known map takes blocks from this server address. */
    private static boolean addressKnown(String address) {
        for (Maps.Entry e : mapList()) {
            Worlds w = worldsByMap.get(e.id());
            if (w != null && w.knowsAddress(address)) return true;
        }
        return false;
    }

    /** The addresses all known maps take blocks from, for the "wrong server" hint. */
    private static String allAddresses() {
        List<String> all = new ArrayList<>();
        for (Maps.Entry e : mapList()) {
            Worlds w = worldsByMap.get(e.id());
            if (w == null) continue;
            for (Worlds.World wld : w.list()) for (String a : wld.addresses()) if (!all.contains(a)) all.add(a);
        }
        return String.join(", ", all);
    }

    /** While the world is not recognised yet: the first map (in order) that knows this server address. */
    private static String viewMap(String address) {
        for (Maps.Entry e : mapList()) {
            Worlds w = worldsByMap.get(e.id());
            if (w != null && w.knowsAddress(address)) return e.id();
        }
        return null;
    }

    /** The maps of the server: the answer of {@code /karten}, plus the map of the line as fallback. */
    private static List<Maps.Entry> mapList() {
        Line line = Line.parse(ShareConfig.line);
        List<Maps.Entry> list = maps == null ? List.of() : maps.list();
        if (line != null && list.stream().noneMatch(e -> e.id().equals(line.map()))) {
            List<Maps.Entry> all = new ArrayList<>(list.size() + 1);
            all.add(new Maps.Entry(line.map(), line.map()));
            all.addAll(list);
            return all;
        }
        return list;
    }

    /** The display name of a map: the one of {@code /karten}, or the id itself. */
    private static String mapName(String id) {
        Maps.Entry e = maps == null ? null : maps.entry(id);
        return e == null ? id : e.name();
    }

    /** Once per game start, then every ten minutes: which maps, worlds and areas apply right now? */
    private static void askLists(Line line) {
        long now = System.currentTimeMillis();
        if (now < askAt) return;
        askAt = now + ASK_AGAIN_MS;
        refreshLists(line, false);
    }

    /**
     * Asks the map server again: the list of maps and the worlds of every known map. Pending asks are kept unless
     * {@code force} (the command): then they are replaced and their late answers ignored.
     */
    private static void refreshLists(Line line, boolean force) {
        if (line == null) return;
        if (force || askingMaps == null) {
            var old = askingMaps;
            askingMaps = Maps.ask(line);
            if (old != null) old.cancel(false);
            askWorlds(line, force, Set.of());
            askMaps(line, askingMaps);
        } else {
            askWorlds(line, force, Set.of());
        }
    }

    /** Asks {@code /welten} for every known map that has no ask pending (or all of them, with {@code force}). */
    private static void askWorlds(Line line, boolean force, Set<String> skip) {
        Map<String, CompletableFuture<Worlds.Answer>> started = new LinkedHashMap<>();
        for (Maps.Entry e : mapList()) {
            if (skip.contains(e.id())) continue;
            CompletableFuture<Worlds.Answer> old = askingWorlds.get(e.id());
            if (old != null && !force) continue;
            CompletableFuture<Worlds.Answer> asking = Worlds.ask(line.forMap(e.id()));
            askingWorlds.put(e.id(), asking);
            if (old != null) old.cancel(false);
            started.put(e.id(), asking);
        }
        started.forEach(ShareClient::askWorld);
    }

    private static void askMaps(Line line, CompletableFuture<Maps.Answer> asking) {
        asking.whenComplete((answer, failure) -> Minecraft.getInstance().execute(() -> {
            if (askingMaps != asking) return;
            askingMaps = null;
            if (answer == null) {
                listFailures++;
                listsDone();
                return;
            }
            problem("", answer.problem());
            if (answer.problem() != null) listFailures++;
            if (answer.body() == null) {
                listsDone();
                return;
            }
            Set<String> known = new HashSet<>();
            for (Maps.Entry e : mapList()) known.add(e.id());
            Maps fresh = Maps.parse(answer.body());
            maps = fresh;
            if (!answer.body().equals(ShareConfig.maps)) {
                ShareConfig.maps = answer.body();
                ShareConfig.mapsAt = System.currentTimeMillis();
                ShareConfig.save();
            }
            // New maps on the list need their worlds asked for, too.
            askWorlds(line, false, known);
            listsDone();
        }));
    }

    private static void askWorld(String id, CompletableFuture<Worlds.Answer> asking) {
        asking.whenComplete((answer, failure) -> Minecraft.getInstance().execute(() -> {
            if (askingWorlds.get(id) != asking) return;
            askingWorlds.remove(id);
            if (answer == null) {
                freshWorlds.remove(id);
                listFailures++;
                listsDone();
                return;
            }
            problem(id, answer.problem());
            if (answer.problem() != null) listFailures++;
            if (answer.body() == null) {
                freshWorlds.remove(id);
                listsDone();
                return;
            }
            freshWorlds.add(id);
            String before = ShareConfig.worldsFor(id);
            Worlds fresh = Worlds.parse(answer.body());
            if (!Objects.equals(fresh, worldsByMap.get(id))) refusedHere = false;
            if (fresh != null) worldsByMap.put(id, fresh);
            else worldsByMap.remove(id);
            if (!answer.body().equals(before)) {
                ShareConfig.worldsFor(id, answer.body());
                ShareConfig.save();
            }
            listsDone();
        }));
    }

    private static void problem(String map, Sender.State problem) {
        Sender.State before = problem == null ? askProblems.remove(map) : askProblems.put(map, problem);
        if (problem != null && problem != before) Diagnostics.note(problem.name());
        if (problem == Sender.State.UNREACHABLE) askAt = Math.min(askAt, System.currentTimeMillis() + ASK_AFTER_FAILURE_MS);
    }

    /** The map whose problems matter right now: the one shown (picked or the world's own), else the map of the line. */
    private static String relevantMap() {
        String address = currentServer();
        if (address != null) {
            String shown = shownMap(address);
            if (shown != null) return shown;
        }
        Line line = Line.parse(ShareConfig.line);
        return line == null ? "" : line.map();
    }

    /** The last problem of the map that matters here, or of the map list if that map has none. */
    private static Sender.State relevantProblem() {
        String shown = relevantMap();
        Sender.State p = shown.isEmpty() ? null : askProblems.get(shown);
        return p != null ? p : askProblems.get("");
    }

    /** Called whenever an ask has answered: the lists are complete once nothing is pending any more. */
    private static void listsDone() {
        if (askingMaps != null || !askingWorlds.isEmpty()) return;
        listsAt = System.currentTimeMillis();
        if (reportMaps) {
            reportMaps = false;
            showWritableMaps();
        }
        if (!reportLists) return;
        reportLists = false;
        say(Component.translatable("high_resolution_map_picture.share.chat.maps_refreshed", mapList().size(), worldsByMap.size(), listFailures));
    }

    /** {@code /map maps refresh}: fetches the list of maps and the worlds of every map again, then says how it went. */
    public static void refreshCommand() {
        Line line = Line.parse(ShareConfig.line);
        if (line == null) {
            say(Component.translatable("high_resolution_map_picture.share.problem.no_line"));
            return;
        }
        reportLists = true;
        listFailures = 0;
        refreshLists(line, true);
    }

    static void reloadMaps() {
        refreshLists(Line.parse(ShareConfig.line), true);
    }

    public static void mapsCommand() {
        Line line = Line.parse(ShareConfig.line);
        if (line == null) {
            say(Component.translatable("high_resolution_map_picture.share.problem.no_line"));
            return;
        }
        reportMaps = true;
        refreshLists(line, true);
    }

    private static void showWritableMaps() {
        List<String> names = new ArrayList<>();
        for (Maps.Entry e : mapList()) {
            Worlds w = worldsByMap.get(e.id());
            if (freshWorlds.contains(e.id()) && w != null && w.list().stream().anyMatch(x -> !x.areas().isEmpty())) {
                names.add(e.name().equals(e.id()) ? e.id() : e.name() + " (" + e.id() + ")");
            }
        }
        String address = currentServer();
        Maps.Found found = address == null || world == null ? null : resolve(address);
        String here = found == null ? null : found.map();
        say(names.isEmpty() ? Component.translatable("high_resolution_map_picture.share.chat.no_writable_maps")
                : Component.translatable("high_resolution_map_picture.share.chat.writable_maps", String.join(", ", names),
                        here == null || !freshWorlds.contains(here) ? "–" : mapName(here)));
    }

    /** The maps for the panel's picker. */
    public static List<Maps.Entry> maps() {
        return mapList();
    }

    /** The map that is active here, for the panel; {@code null} while none applies. */
    public static Maps.Entry activeMap() {
        String address = currentServer();
        if (address == null) return null;
        String id = shownMap(address);
        if (id == null) return null;
        Maps.Entry e = maps == null ? null : maps.entry(id);
        return e != null ? e : new Maps.Entry(id, id);
    }

    /** The world of the map server you are in, with the areas it takes blocks from; {@code null} while it is not known. */
    public static Worlds.World currentMapWorld() {
        String address = currentServer();
        if (address == null || world == null) return null;
        Maps.Found found = resolve(address);
        return found == null ? null : found.world();
    }

    /** The panel's picker: which map the shared map shows; empty means the world decides. */
    public static void pickMap(String id) {
        ShareConfig.mapPick = id;
        ShareConfig.save();
        askAt = 0; // its worlds may not have been asked for yet
    }

    private static void start(Line line, String address, Worlds.World here, String map) {
        state = null;
        sentColumns = 0;
        lastMillis = -1;
        outbox.clear();
        sharing = here;
        sharingMap = map;
        sharingWorld = world;
        restoreBacklog(map, here);
        keepAt = System.currentTimeMillis() + KEEP_EVERY_MS;
        Sender[] self = new Sender[1];
        self[0] = new Sender(line, address, sharingWorld, currentServerIp(), outbox, ShareClient::identity, new Sender.Listener() {
            @Override
            public void state(Sender.State now, String detail) {
                Minecraft.getInstance().execute(() -> { if (sender == self[0]) changed(now, detail); });
            }

            @Override
            public void sent(int columns, long millis) {
                HighResMapClient.LOG.info("Sent {} changed column(s), {} ms after the change", columns, millis);
                Minecraft.getInstance().execute(() -> {
                    if (sender != self[0]) return;
                    io.github.josuam.highresmap.Messung.sync(columns, millis);
                    if (millis >= 0) {
                        lastMillis = millis;
                    }
                    sentColumns += columns;
                });
            }

            @Override
            public void release(Release newest) {
                Minecraft.getInstance().execute(() -> { if (sender == self[0]) release = newest; });
            }

            @Override
            public void welcome(Sender.Welcome more) {
                if (sender == self[0]) Members.welcomed(more);
            }

            @Override
            public void object(JsonObject event) {
                if (sender == self[0]) Members.event(event);
            }

            @Override
            public void sync(JsonObject answer) {
                Minecraft.getInstance().execute(() -> { if (sender == self[0]) MapSync.answer(answer); });
            }

            @Override
            public void rights(String right) {
                Minecraft.getInstance().execute(() -> { if (sender == self[0]) rememberRights(line, right); });
            }
        });
        self[0].positions(ShareConfig.position);
        sender = self[0];
        ChangeWatcher.watch(outbox, here);
        tempo();
        io.github.josuam.highresmap.Messung.connecting();
        sender.start();
    }

    /**
     * Ends the connection. What was waiting is put aside first, with what was only just noticed and the part that was on its
     * way. The next tick starts again if this world belongs on the map.
     */
    public static void stop() {
        if (sender != null) {
            ChangeWatcher.flush();
            Members.stopping(sender);
            sender.close(CLOSE_WAIT_MS);
            keep(false);
        }
        sender = null;
        sharing = null;
        sharingMap = "";
        sharingWorld = null;
        state = null;
        ChangeWatcher.watch(null, null);
        MapSync.reset();
        outbox.clear();
        Members.forget();
    }

    private static void positionNotice() {
        // Einmal deutlich sagen, wenn der Standort öffentlich ist; danach ist es eine bewusste, gespeicherte Wahl.
        if (!ShareConfig.position || ShareConfig.positionTold || sender == null || sender.placing() == 0) return;
        ShareConfig.positionTold = true;
        ShareConfig.save();
        say(Component.translatable("high_resolution_map_picture.share.chat.position_notice"));
    }

    private static void changed(Sender.State now, String detail) {
        state = now;
        Diagnostics.note(now.name());
        HighResMapClient.LOG.info("Map sharing: {} ({})", now, detail);
        switch (now) {
            case CONNECTED -> {
                io.github.josuam.highresmap.Messung.connected();
                positionNotice();
            }
            case CONNECTING, UNREACHABLE, MAP_FULL, REFUSED_DATA, NO_CERTIFICATE, CERTIFICATE_EXPIRED, TOO_MANY -> {}
            case AREAS_CHANGED -> {
                stop();
                askAt = 0;
            }
            case WRONG_WORLD -> {
                stop();
                refusedHere = true;
                askAt = 0;
            }
            default -> {
                // Trying again would not help: nothing more is collected until the player connects again. What already waits
                // stays and is put aside, for a newer mod or another line.
                ChangeWatcher.watch(null, null);
            }
        }
    }

    /** The people of the map, for members (see {@link Sender#people}); {@code null} while there is no connection. */
    public static CompletableFuture<JsonObject> people() {
        Sender s = sender;
        return s == null ? null : s.people();
    }

    public static JsonObject playerSource() {
        Sender s = sender;
        return s == null ? null : s.playerSource();
    }

    /** The right this player has on the shared map: "besitzer", "team" or {@code null}. */
    public static String rights() {
        return sender == null ? null : sender.rights();
    }

    /**
     * The right for showing team commands: the live one of the connection, or the last one the map server confirmed for
     * the map of the line. Only ever a display hint: what may really be done is always decided by the map server itself.
     */
    public static String displayRights() {
        String live = rights();
        if (live != null) return live;
        Line parsed = Line.parse(ShareConfig.line);
        if (parsed != null && !ShareConfig.rights.isEmpty() && ShareConfig.rightsMap.equals(parsed.host() + "/" + parsed.map())) return ShareConfig.rights;
        return null;
    }

    /** The map server confirmed a right in its welcome ({@code null}: none): remembered for {@link #displayRights}. */
    private static void rememberRights(Line line, String right) {
        String key = line.host() + "/" + line.map();
        if (!key.equals(ShareConfig.rightsMap) && right == null) return;
        if (key.equals(ShareConfig.rightsMap) && (right == null ? "" : right).equals(ShareConfig.rights)) return;
        ShareConfig.rightsMap = key;
        ShareConfig.rights = right == null ? "" : right;
        ShareConfig.save();
    }

    /**
     * A management command for the map server, over the share connection ({@code was} as the server documents it).
     * {@code null} while there is no connection or this player may not manage the map.
     */
    public static CompletableFuture<JsonObject> manage(JsonObject command) {
        Sender s = sender;
        return s == null || s.rights() == null ? null : s.manage(command);
    }

    public static void versionCommand() {
        String installed = Diagnostics.version(HighResMapClient.MOD_ID);
        MutableComponent version = Component.translatable("high_resolution_map_picture.share.chat.version", installed);
        if (release != null && release.newerThan(installed)) {
            MutableComponent update = Component.translatable("high_resolution_map_picture.share.chat.version_update", release.version());
            if (release.link() != null) {
                update.withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(new ClickEvent.OpenUrl(release.link())));
            } else {
                update.withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(new ClickEvent.RunCommand("/map update")));
            }
            version.append(" · ").append(update);
        }
        say(version);
    }

    private static Component text(Sender.State state) {
        return Component.translatable("high_resolution_map_picture.share.state." + state.name().toLowerCase(Locale.ROOT));
    }

    /** What the settings screen says about the connection. */
    public static Component status() {
        if (!ShareConfig.enabled) return Component.translatable("high_resolution_map_picture.share.status.off");
        if (worldsByMap.isEmpty()) {
            if (relevantState != null) return text(relevantState);
            if (!ShareConfig.worldsAll().isEmpty()) return Component.translatable("high_resolution_map_picture.share.status.no_areas");
            return Component.translatable(currentServer() == null ? "high_resolution_map_picture.share.status.no_server" : "high_resolution_map_picture.share.state.connecting");
        }
        if (relevantState == Sender.State.WRONG_KEY || relevantState == Sender.State.WRONG_ADDRESS) return text(relevantState);
        String address = currentServer();
        if (address == null) return Component.translatable("high_resolution_map_picture.share.status.no_server");
        if (!addressKnown(address)) {
            return Component.translatable("high_resolution_map_picture.share.status.other_server", allAddresses());
        }
        if (world == null) return Component.translatable("high_resolution_map_picture.share.problem.no_world");
        if (mapList().stream().anyMatch(e -> isLobby(e.id(), address))) return Component.translatable("high_resolution_map_picture.share.status.lobby");
        Maps.Found found = resolve(address);
        if (refusedHere || found == null) return Component.translatable("high_resolution_map_picture.share.status.other_world");
        Sender.State now = state;
        if (now == null || now == Sender.State.CONNECTING) return Component.translatable("high_resolution_map_picture.share.state.connecting");
        if (now != Sender.State.CONNECTED) return text(now);
        Worlds.Area area = areaHere();
        if (area == null && Members.extended() && sharing != null && locked()) return Component.translatable("high_resolution_map_picture.share.status.locked");
        if (area == null && Members.extended() && sharing != null && widenedHere()) {
            return Component.translatable("high_resolution_map_picture.share.status.members", sentColumns);
        }
        if (area == null) return Component.translatable("high_resolution_map_picture.share.status.outside", sharing == null ? "" : sharing.areaNames());
        return lastMillis < 0 ? Component.translatable("high_resolution_map_picture.share.status.ready", area.name())
                : Component.translatable("high_resolution_map_picture.share.status.sent", area.name(), sentColumns, lastMillis);
    }

    private static Worlds.Area areaHere() {
        Minecraft mc = Minecraft.getInstance();
        if (sharing == null || mc.level == null || mc.player == null) return null;
        return sharing.areaAt(ChangeWatcher.dimension(mc.level), mc.player.getBlockX(), mc.player.getBlockZ());
    }

    private static boolean locked() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && mc.player != null
                && Members.scope(sharing).locked(ChangeWatcher.dimension(mc.level), mc.player.getBlockX(), mc.player.getBlockZ());
    }

    /** Outside the areas, but the map server takes it for its members. */
    private static boolean widenedHere() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && mc.player != null
                && Members.scope(sharing).areaAt(ChangeWatcher.dimension(mc.level), mc.player.getBlockX(), mc.player.getBlockZ()) != null;
    }

    public static boolean working() {
        return ShareConfig.enabled && state == Sender.State.CONNECTED && (areaHere() != null || Members.extended() && sharing != null && widenedHere());
    }

    /** Called on a background thread when a connection or the automatic join asks who you are. */
    public static Identity identity() {
        Minecraft mc = Minecraft.getInstance();
        Identity.Certificate certificate = null;
        try {
            ProfileKeyPair pair = mc.submit(() -> mc.getProfileKeyPairManager().prepareKeyPair()).get(10, TimeUnit.SECONDS).get(20, TimeUnit.SECONDS).orElse(null);
            if (pair != null) {
                var data = pair.publicKey().data();
                certificate = new Identity.Certificate(pair.privateKey(), data.key(), data.expiresAt(), data.keySignature());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            HighResMapClient.LOG.warn("Minecraft did not hand out the player certificate", e);
        }
        return new Identity(mc.getUser().getProfileId(), mc.getUser().getName(), certificate);
    }

    static void say(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.translatable("high_resolution_map_picture.share.chat", message));
    }
}
