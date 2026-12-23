package io.github.josuam.highresmap.share;

import com.google.gson.JsonObject;
import io.github.josuam.highresmap.feature.Features;
import io.github.josuam.highresmap.share.core.MapObjects;
import io.github.josuam.highresmap.share.core.Sender;
import io.github.josuam.highresmap.share.core.Trail;
import io.github.josuam.highresmap.share.core.Worlds;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import net.fabricmc.fabric.api.event.client.player.ClientPlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * Everything that only a map server of protocol 4 gets and gives: the wider view (also outside the areas, never inside lock
 * zones), the objects of the map, and what is told about the player himself (history, death points, the time of the world).
 * It only watches: nothing here does anything in the game or sends anything to the Minecraft server.
 */
public final class Members {
    /** The key of the members' channel of the map {@code map}, for the map in the game. */
    public record Access(String map, String token) {}

    private static final MapObjects OBJECTS = new MapObjects();
    private static final Trail TRAIL = new Trail();
    /** Ticks: a movement point at most every 15 s, the time every 30 s, a block is looked at again after ½ s. */
    private static final int MOVE_TICKS = 300, TIME_TICKS = 600, BLOCK_TICKS = 10, CHECKS = 100;
    /**
     * The history goes out every two minutes: every bundle costs the free plan of the map server two written rows. Earlier,
     * but at most every 30 s, only when a bundle is about full.
     */
    private static final int TRAIL_TICKS = 2400, TRAIL_APART_TICKS = 600, TRAIL_FULL = 100;
    /**
     * A jump of the clock (sleeping, a command) is told as soon as the map server takes the time again (at most every 5 s), and
     * once more so that it believes it.
     */
    private static final int JUMP = 200, APART_TICKS = 120;

    private static volatile Sender.Welcome welcome;
    private static volatile Access access;

    private record Check(Level level, BlockPos pos, Block block, boolean placed, int due) {}

    private static final Deque<Check> checks = new ArrayDeque<>();
    private static int ticks, connection, movedAt, sentAt, timeAt, againAt, toldTimeAt;
    private static long clock = -1;
    private static boolean dead, noticed, sending;
    private static String movedIn = "";
    private static BlockPos movedTo;

    private static Worlds.World scopeOf, scope;
    private static Sender.Welcome scopeWelcome;
    private static int scopeRevision = -1;

    private Members() {}

    static void init() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (welcome != null && level.isClientSide() && player == Minecraft.getInstance().player
                    && player.getItemInHand(hand).getItem() instanceof BlockItem item) {
                for (BlockPos pos : new BlockPos[] {hit.getBlockPos(), hit.getBlockPos().relative(hit.getDirection())}) {
                    if (!level.getBlockState(pos).is(item.getBlock())) check(level, pos, item.getBlock(), true);
                }
            }
            return InteractionResult.PASS;
        });
        ClientPlayerBlockBreakEvents.AFTER.register((level, player, pos, state) -> {
            if (welcome != null) check(level, pos, state.getBlock(), false);
        });
    }

    private static void check(Level level, BlockPos pos, Block block, boolean placed) {
        if (checks.size() < CHECKS) checks.add(new Check(level, pos.immutable(), block, placed, ticks + BLOCK_TICKS));
    }

    /** The objects of the map this player may see. */
    public static MapObjects objects() {
        return OBJECTS;
    }

    /** The right on this map as the map server said it ("besitzer", "team", "mitglied"), {@code null} without protocol 4. */
    public static String role() {
        Sender.Welcome more = welcome;
        return more == null ? null : more.role();
    }

    /** Whether this player may give out tasks and write without the hourly limit (helpers, team, owner). */
    public static boolean helper() {
        Sender.Welcome more = welcome;
        return more != null && more.helper();
    }

    /** The number of this world on the map server, {@code null} without protocol 4 or if the map has none. */
    public static Integer world() {
        Sender.Welcome more = welcome;
        return more == null ? null : more.world();
    }

    /** Unread messages in the mailbox when the connection was made. */
    public static int unread() {
        Sender.Welcome more = welcome;
        return more == null ? 0 : more.unread();
    }

    /** {@code null} unless the connection speaks protocol 4. May be asked from any thread. */
    public static Access access() {
        return access;
    }

    /** Called by the connection thread, before anything is compared or sent over the new connection. */
    static void welcomed(Sender.Welcome more) {
        if (more != null) OBJECTS.zones(more.zones()); // the zones first: whoever sees the welcome sees them
        welcome = more;
        if (more != null) {
            Minecraft.getInstance().execute(() -> {
                if (welcome == more) Features.each(feature -> feature.connected(more));
            });
        }
    }

    static void event(JsonObject object) {
        OBJECTS.event(object);
        Minecraft.getInstance().execute(() -> Features.each(feature -> feature.object(object)));
    }

    static boolean extended() {
        return welcome != null;
    }

    /** The world as it is looked at: wider where the map server keeps that for members, never inside a lock zone. */
    static Worlds.World scope(Worlds.World here) {
        Sender.Welcome now = welcome;
        int revision = OBJECTS.revision();
        if (here != scopeOf || now != scopeWelcome || revision != scopeRevision) {
            scopeOf = here;
            scopeWelcome = now;
            scopeRevision = revision;
            scope = now == null ? here : here.widened(now.everywhere(), OBJECTS.locked(now.world()));
        }
        return scope;
    }

    /** Once per game tick while sharing. */
    static void tick(Minecraft mc, Sender sender, Worlds.World world, String map) {
        ticks++;
        Sender.Welcome more = welcome;
        lookAtBlocks(mc, world, more);
        if (more == null || mc.player == null || mc.level == null) {
            access = null;
            return;
        }
        Sender.Token token = sender.token();
        access = token == null ? null : new Access(map, token.token());
        String dimension = ChangeWatcher.dimension(mc.level);
        BlockPos at = mc.player.blockPosition();
        boolean locked = world.locked(dimension, at.getX(), at.getZ());

        int now = sender.extended();
        if (now != 0 && now != connection) {
            connection = now;
            sending = false;
            sentAt = timeAt = ticks;
            TRAIL.connected(now);
            load(sender, null, true);
            notice(mc, more);
        }

        if (now != 0 && loadAgainAt != 0 && System.currentTimeMillis() >= loadAgainAt) {
            loadAgainAt = 0;
            load(sender, null, true);
        }

        boolean dying = mc.player.isDeadOrDying();
        if (dying && !dead && now != 0 && !locked) {
            JsonObject data = place(more, dimension, at);
            data.addProperty("clientZeit", System.currentTimeMillis());
            sender.object(request("anlegen", "death", data));
        }
        dead = dying;

        // Only the Overworld has a time of day. A jump is told right away.
        if (mc.level.dimension() == Level.OVERWORLD) {
            long day = Math.floorMod(mc.level.getOverworldClockTime(), 24000L);
            if (clock >= 0 && Math.abs(day - clock) > JUMP && Math.abs(day - clock) < 24000 - JUMP) {
                timeAt = Math.max(ticks, toldTimeAt + APART_TICKS);
                againAt = timeAt + APART_TICKS;
            }
            clock = day;
            if (now != 0 && (ticks >= timeAt || ticks == againAt)) {
                timeAt = ticks + TIME_TICKS;
                toldTimeAt = ticks;
                JsonObject data = new JsonObject();
                if (more.world() != null) data.addProperty("welt", more.world());
                data.addProperty("dimension", "overworld");
                data.addProperty("ticks", day);
                sender.object(request("anlegen", "time", data));
            }
        } else clock = -1;

        // Coarse movement, only while the position is shown.
        if (ticks >= movedAt) {
            movedAt = ticks + MOVE_TICKS;
            if (ShareConfig.position && !locked && (!dimension.equals(movedIn) || movedTo == null || movedTo.distSqr(at) >= 4)) {
                movedIn = dimension;
                movedTo = at.immutable();
                TRAIL.add(entry("bewegen", more, dimension, at));
            }
        }
        if (now != 0 && !sending && (ticks >= sentAt + TRAIL_TICKS || TRAIL.size() >= TRAIL_FULL && ticks >= sentAt + TRAIL_APART_TICKS)) {
            sentAt = ticks;
            send(mc, sender, now);
        }
    }

    private static void lookAtBlocks(Minecraft mc, Worlds.World world, Sender.Welcome more) {
        while (!checks.isEmpty() && checks.peek().due <= ticks) {
            Check c = checks.poll();
            if (more == null || mc.level == null || c.level != mc.level) continue;
            // Only what is really so half a second later counts: the server may have refused it.
            if (mc.level.getBlockState(c.pos).is(c.block) != c.placed) continue;
            String dimension = ChangeWatcher.dimension(mc.level);
            if (world.locked(dimension, c.pos.getX(), c.pos.getZ())) continue;
            JsonObject entry = entry(c.placed ? "block_setzen" : "block_entfernen", more, dimension, c.pos);
            entry.addProperty("block", BuiltInRegistries.BLOCK.getKey(c.block).toString());
            TRAIL.add(entry);
        }
    }

    private static void send(Minecraft mc, Sender sender, int now) {
        JsonObject bundle = TRAIL.bundle(false);
        if (bundle == null) return;
        sending = true;
        sender.object(bundle).whenComplete((answer, failure) -> mc.execute(() -> {
            sending = false;
            if (failure != null) return; // said again on the next connection
            boolean ok = answer.has("ok") && answer.get("ok").getAsBoolean();
            String error = answer.has("fehler") ? answer.get("fehler").getAsString() : "";
            // What the map server will never take is dropped; "too often" is tried again later.
            if (ok || !error.equals("rate") && !error.equals("nicht_verbunden")) TRAIL.done(bundle, now);
        }));
    }

    /** When to ask for the objects again after the map server said "not now", {@code 0}: nothing to repeat. */
    private static volatile long loadAgainAt;

    /** Loads the objects of the map, page by page. */
    private static void load(Sender sender, Long after, boolean first) {
        sender.object(OBJECTS.request(after)).thenAccept(answer -> {
            String error = answer.has("fehler") ? answer.get("fehler").getAsString() : "";
            if (error.equals("rate") || error.equals("limit")) loadAgainAt = System.currentTimeMillis() + 30_000;
            Long next = OBJECTS.page(answer, first);
            if (next != null) load(sender, next, false);
        });
    }

    private static JsonObject request(String action, String type, JsonObject data) {
        JsonObject request = new JsonObject();
        request.addProperty("aktion", action);
        request.addProperty("typ", type);
        request.add("daten", data);
        return request;
    }

    private static JsonObject place(Sender.Welcome more, String dimension, BlockPos pos) {
        JsonObject data = new JsonObject();
        if (more.world() != null) data.addProperty("welt", more.world());
        data.addProperty("dimension", dimension);
        data.addProperty("x", pos.getX());
        data.addProperty("y", pos.getY());
        data.addProperty("z", pos.getZ());
        return data;
    }

    private static JsonObject entry(String type, Sender.Welcome more, String dimension, BlockPos pos) {
        JsonObject entry = place(more, dimension, pos);
        entry.addProperty("typ", type);
        entry.addProperty("clientZeit", Instant.now().truncatedTo(ChronoUnit.MILLIS).toString());
        return entry;
    }

    /** Once per visit of a Minecraft server: what this connection means. */
    private static void notice(Minecraft mc, Sender.Welcome more) {
        if (noticed || mc.player == null) return;
        noticed = true;
        List<String> keys = more.everywhere() ? List.of("shared", "history") : List.of("history");
        for (String key : keys) {
            mc.player.sendSystemMessage(Component.translatable("high_resolution_map_picture.share.notice." + key).withStyle(ChatFormatting.YELLOW));
        }
    }

    /** A Minecraft server is joined: the notice is due again. */
    static void joined() {
        noticed = false;
    }

    /** Before the connection is closed on purpose: the rest of the history goes along. */
    static void stopping(Sender sender) {
        sender.farewell(welcome == null ? null : TRAIL.bundle(true));
    }

    /** Sharing has stopped: what belonged to that map and world is forgotten. */
    static void forget() {
        if (welcome != null) Features.each(feature -> feature.disconnected());
        loadAgainAt = 0;
        welcome = null;
        access = null;
        OBJECTS.clear();
        TRAIL.clear();
        checks.clear();
        connection = 0;
        clock = -1;
        dead = false;
        movedTo = null;
    }
}
