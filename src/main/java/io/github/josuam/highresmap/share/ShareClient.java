package io.github.josuam.highresmap.share;

import io.github.josuam.highresmap.HighResMapClient;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.ProfileKeyPair;

/** Sharing: blocks that change on the surface go live to a shared web map. Off until a line of a map server is pasted. */
public final class ShareClient {
    private static final Outbox outbox = new Outbox();
    private static Sender sender;
    private static Sender.State state;
    private static int sentColumns;
    private static long lastMillis = -1;
    private static boolean toldUnreachable;
    /** "Connected" was already said for this sender: a silent reconnect does not say it again. */
    private static boolean connectedSaid;
    private static String toldRelease = "";
    /** A lobby is often only passed through: the hint about another world comes after staying there, and once per game start. */
    private static final int OTHER_WORLD_TICKS = 300;
    private static int otherWorldTicks;
    private static boolean toldOtherWorld;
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
    private static Sender.State askProblem;
    /** What the map server last said about each map ("" = the map list itself). A problem of a map you do not use stays quiet. */
    private static final Map<String, Sender.State> askProblems = new LinkedHashMap<>();
    /** The problem of the map that matters here, refreshed every tick on the game thread (also read by tests off it). */
    private static volatile Sender.State relevantState;
    /** When the lists were last complete, for the pause between fetches on entering a world. */
    private static long listsAt;
    /** {@code /map karte neu}: tell the result once everything asked for has answered. */
    private static boolean reportLists;
    /** Maps whose worlds could not be asked this round, for the report. */
    private static int listFailures;
    /** The world of the map the connection sends from, {@code null} while there is no connection. */
    private static Worlds.World sharing;
    /** The map {@link #sharing} belongs to. */
    private static String sharingMap = "";
    /** The "world belongs to map X" hint was already given for this world and map. */
    private static String toldMap = "";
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

    private static Path backlogFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("high-resolution-map-picture-share-backlog.bin");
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
        List<Outbox.Item> items = outbox.snapshot().stream().filter(item -> !item.background()).toList();
        Map<String, List<Reconciler.Kept>> chunks = MapSync.kept();
        String key = backlogWorld(sharingMap, sharing);
        Path file = backlogFile(), stock = stockFile(key);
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
        int n = 0;
        for (Outbox.Item item : Backlog.load(backlogFile(), key, now)) {
            if (here.areaAt(item.dimension(), item.x(), item.z()) == null) continue;
            outbox.offer(item);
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
        ClientPlayConnectionEvents.JOIN.register((handler, packets, client) -> client.execute(ShareClient::forgetWorld));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(ShareClient::forgetWorld));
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
            try {
                Backlog.save(backlogFile(), "", List.of(), 0);
                try (var files = Files.newDirectoryStream(FabricLoader.getInstance().getConfigDir(), STOCK_FILE + "*")) {
                    for (Path file : files) Files.delete(file);
                }
            } catch (IOException e) {
                HighResMapClient.LOG.warn("Could not remove the waiting columns", e);
            }
        });
        say(Component.translatable("high_resolution_map_picture.share.chat.reset"));
    }

    /** {@code /map world info}: what the owner of a map needs to add this world to it. */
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
        if (askingMaps != null) askingMaps.cancel(false);
        askingMaps = null;
        for (CompletableFuture<Worlds.Answer> asking : askingWorlds.values()) asking.cancel(false);
        askingWorlds.clear();
        loadRemote();
        askAt = 0;
        askProblem = null;
        askProblems.clear();
        relevantState = null;
        refusedHere = false;
        toldMap = "";
        reportLists = false;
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
            // The map in the game needs the answer of the map server too, even while you do not share yourself.
            Line known = line == null && Settings.view ? Line.parse(ShareConfig.line) : line;
            if (known != null && address != null) askLists(known);
            if (line == null || address == null) {
                if (sender != null) stop();
                return;
            }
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
                boolean elsewhere = world != null && addressKnown(address);
                if (!elsewhere) otherWorldTicks = 0;
                else if (!toldOtherWorld && ++otherWorldTicks >= OTHER_WORLD_TICKS) {
                    toldOtherWorld = true;
                    say(Component.translatable("high_resolution_map_picture.share.status.other_world"));
                }
                return;
            }
            otherWorldTicks = 0;
            if (!found.map().equals(line.map()) && !toldMap.equals(world + "|" + found.map())) {
                toldMap = world + "|" + found.map();
                say(Component.translatable("high_resolution_map_picture.share.chat.other_map", mapName(found.map())));
            }
            if (sender != null && (!here.equals(sharing) || !found.map().equals(sharingMap))) stop();
            if (sender == null) start(line.forMap(found.map()), address, here, found.map());
            remember(mc, address);
            ChangeWatcher.resume();
            ChangeWatcher.tick(mc);
            place(mc, here);
            // Also while the map server cannot be reached: what is seen now is sent later.
            if (comparing) MapSync.tick(mc, sender, outbox, here);
            if (System.currentTimeMillis() >= keepAt) {
                keepAt = System.currentTimeMillis() + KEEP_EVERY_MS;
                keep(true);
            }
        } catch (RuntimeException e) {
            HighResMapClient.LOG.error("Map sharing stopped", e);
            stop();
            ShareConfig.enabled = false;
        }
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
        if (++placeTicks < PLACE_TICKS) return;
        placeTicks = 0;
        String dimension = ChangeWatcher.dimension(mc.level);
        int x = mc.player.getBlockX(), z = mc.player.getBlockZ();
        boolean shown = ShareConfig.position && here.areaAt(dimension, x, z) != null;
        String now = shown ? dimension + " " + x + " " + z : "";
        if (now.equals(placed)) return;
        placed = now;
        if (shown) sender.place(dimension, x, z);
        else sender.place(null, null, null);
    }

    /** The chosen tempo of the surroundings, on the outbox and on the running sender. */
    private static void tempo() {
        int[] t = TEMPO[Math.max(0, Math.min(TEMPO.length - 1, ShareConfig.tempo))];
        outbox.backgroundPerSecond(t[0]);
        if (sender != null) sender.backgroundPace(t[1], t[2], t[3]);
    }

    /** {@code /map tempo} and the panel: the next tempo of the surroundings. */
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
        askAt = now + (askProblem == Sender.State.UNREACHABLE ? ASK_AFTER_FAILURE_MS : ASK_AGAIN_MS);
        refreshLists(line, false);
    }

    /**
     * Asks the map server again: the list of maps and the worlds of every known map. Pending asks are kept unless
     * {@code force} (the command): then they are replaced and their late answers ignored.
     */
    private static void refreshLists(Line line, boolean force) {
        if (line == null) return;
        if (force || askingMaps == null) {
            if (askingMaps != null) askingMaps.cancel(false);
            askingMaps = Maps.ask(line);
            askMaps(line, askingMaps);
        }
        askWorlds(line, force);
    }

    /** Asks {@code /welten} for every known map that has no ask pending (or all of them, with {@code force}). */
    private static void askWorlds(Line line, boolean force) {
        for (Maps.Entry e : mapList()) {
            CompletableFuture<Worlds.Answer> old = askingWorlds.get(e.id());
            if (old != null && !force) continue;
            if (old != null) old.cancel(false);
            CompletableFuture<Worlds.Answer> asking = Worlds.ask(line.forMap(e.id()));
            askingWorlds.put(e.id(), asking);
            askWorld(e.id(), asking);
        }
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
            askProblem = answer.problem();
            if (answer.problem() != null) listFailures++;
            if (answer.body() == null) {
                listsDone();
                return;
            }
            Maps fresh = Maps.parse(answer.body());
            maps = fresh;
            if (!answer.body().equals(ShareConfig.maps)) {
                ShareConfig.maps = answer.body();
                ShareConfig.mapsAt = System.currentTimeMillis();
                ShareConfig.save();
            }
            // New maps on the list need their worlds asked for, too.
            askWorlds(line, false);
            listsDone();
        }));
    }

    private static void askWorld(String id, CompletableFuture<Worlds.Answer> asking) {
        asking.whenComplete((answer, failure) -> Minecraft.getInstance().execute(() -> {
            if (askingWorlds.get(id) != asking) return;
            askingWorlds.remove(id);
            if (answer == null) {
                listFailures++;
                listsDone();
                return;
            }
            problem(id, answer.problem());
            askProblem = answer.problem();
            if (answer.problem() != null) listFailures++;
            if (answer.body() == null) {
                listsDone();
                return;
            }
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

    /**
     * Remembers what the map server said about one map and tells about a wrong key or address once per map and change —
     * but only for the map that is shown here: another map of the server can have another key and still work fine.
     */
    private static void problem(String map, Sender.State problem) {
        Sender.State before = problem == null ? askProblems.remove(map) : askProblems.put(map, problem);
        if (problem == null || problem == before) return;
        if ((problem == Sender.State.WRONG_KEY || problem == Sender.State.WRONG_ADDRESS) && map.equals(relevantMap())) say(text(problem));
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
        if (!reportLists) return;
        reportLists = false;
        say(Component.translatable("high_resolution_map_picture.share.chat.maps_refreshed", mapList().size(), worldsByMap.size(), listFailures));
    }

    /** {@code /map karte neu}: fetches the list of maps and the worlds of every map again, then says how it went. */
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

    /** {@code /map karte}: the maps of the server and which one this world belongs to. */
    public static void mapsCommand() {
        Line line = Line.parse(ShareConfig.line);
        if (line == null) {
            say(Component.translatable("high_resolution_map_picture.share.problem.no_line"));
            return;
        }
        List<String> names = new ArrayList<>();
        for (Maps.Entry e : mapList()) names.add(e.name().equals(e.id()) ? e.id() : e.name() + " (" + e.id() + ")");
        String address = currentServer();
        Maps.Found found = address == null || world == null ? null : resolve(address);
        String here = found == null ? null : found.map();
        say(Component.translatable("high_resolution_map_picture.share.chat.maps", String.join(", ", names),
                here == null ? "-" : mapName(here)));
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
        toldUnreachable = false;
        connectedSaid = false;
        outbox.clear();
        sharing = here;
        sharingMap = map;
        restoreBacklog(map, here);
        keepAt = System.currentTimeMillis() + KEEP_EVERY_MS;
        Sender[] self = new Sender[1];
        self[0] = new Sender(line, address, here.id(), outbox, ShareClient::identity, new Sender.Listener() {
            @Override
            public void state(Sender.State now, String detail) {
                Minecraft.getInstance().execute(() -> { if (sender == self[0]) changed(here, now, detail); });
            }

            @Override
            public void sent(int columns, long millis) {
                HighResMapClient.LOG.info("Sent {} changed column(s), {} ms after the change", columns, millis);
                Minecraft.getInstance().execute(() -> {
                    if (sender != self[0]) return;
                    if (millis >= 0) {
                        if (lastMillis < 0) say(Component.translatable("high_resolution_map_picture.share.chat.first", millis));
                        lastMillis = millis;
                    }
                    sentColumns += columns;
                });
            }

            @Override
            public void release(Release newest) {
                Minecraft.getInstance().execute(() -> { if (sender == self[0]) offer(newest); });
            }

            @Override
            public void sync(JsonObject answer) {
                Minecraft.getInstance().execute(() -> { if (sender == self[0]) MapSync.answer(answer); });
            }
        });
        sender = self[0];
        ChangeWatcher.watch(outbox, here);
        tempo();
        sender.start();
    }

    /**
     * Ends the connection. What was waiting is put aside first, with what was only just noticed and the part that was on its
     * way. The next tick starts again if this world belongs on the map.
     */
    public static void stop() {
        if (sender != null) {
            ChangeWatcher.flush();
            sender.close(CLOSE_WAIT_MS);
            keep(false);
        }
        sender = null;
        sharing = null;
        sharingMap = "";
        state = null;
        ChangeWatcher.watch(null, null);
        MapSync.reset();
        outbox.clear();
    }

    private static void changed(Worlds.World here, Sender.State now, String detail) {
        state = now;
        HighResMapClient.LOG.info("Map sharing: {} ({})", now, detail);
        switch (now) {
            case CONNECTING -> {}
            case CONNECTED -> {
                boolean wasTold = toldUnreachable;
                toldUnreachable = false;
                if (!connectedSaid || wasTold) say(Component.translatable("high_resolution_map_picture.share.chat.connected", here.areaNames()));
                connectedSaid = true;
                // Told once, clearly: others can see where you are, and how to stop that.
                if (ShareConfig.position && !ShareConfig.positionTold && sender != null && sender.placing() != 0) {
                    ShareConfig.positionTold = true;
                    ShareConfig.save();
                    say(Component.translatable("high_resolution_map_picture.share.chat.position_notice"));
                }
            }
            case UNREACHABLE -> {
                if (!toldUnreachable) say(text(now));
                toldUnreachable = true;
            }
            // Over later, or worth another look at it: the sender keeps trying, so keep collecting.
            case MAP_FULL, REFUSED_DATA, NO_CERTIFICATE, CERTIFICATE_EXPIRED, TOO_MANY -> say(text(now));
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
                say(text(now));
            }
        }
    }

    /** Tells about a newer version of the mod, once per version and game start. */
    private static void offer(Release newest) {
        String installed = FabricLoader.getInstance().getModContainer(HighResMapClient.MOD_ID)
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("");
        if (!newest.newerThan(installed) || newest.version().equals(toldRelease)) return;
        toldRelease = newest.version();
        if (newest.link() == null) {
            say(Component.translatable("high_resolution_map_picture.share.chat.update", newest.version()));
            return;
        }
        MutableComponent link = Component.translatable("high_resolution_map_picture.share.chat.update.link")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(new ClickEvent.OpenUrl(newest.link())));
        say(Component.translatable("high_resolution_map_picture.share.chat.update.with_link", newest.version(), link));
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
        Maps.Found found = resolve(address);
        if (refusedHere || found == null) return Component.translatable("high_resolution_map_picture.share.status.other_world");
        Sender.State now = state;
        if (now == null || now == Sender.State.CONNECTING) return Component.translatable("high_resolution_map_picture.share.state.connecting");
        if (now != Sender.State.CONNECTED) return text(now);
        Worlds.Area area = areaHere();
        if (area == null) return Component.translatable("high_resolution_map_picture.share.status.outside", sharing == null ? "" : sharing.areaNames());
        return lastMillis < 0 ? Component.translatable("high_resolution_map_picture.share.status.ready", area.name())
                : Component.translatable("high_resolution_map_picture.share.status.sent", area.name(), sentColumns, lastMillis);
    }

    private static Worlds.Area areaHere() {
        Minecraft mc = Minecraft.getInstance();
        if (sharing == null || mc.level == null || mc.player == null) return null;
        return sharing.areaAt(ChangeWatcher.dimension(mc.level), mc.player.getBlockX(), mc.player.getBlockZ());
    }

    public static boolean working() {
        return ShareConfig.enabled && state == Sender.State.CONNECTED && areaHere() != null;
    }

    /** Called on the sender's thread when a connection asks who you are. */
    private static Identity identity() {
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

    private static void say(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.translatable("high_resolution_map_picture.share.chat", message));
    }
}
