package io.github.josuam.highresmap.share;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Util;

/**
 * The {@code /map team} commands: what the owner and the team of a map may do from inside the game. The commands go over
 * the share connection, on which the map server already knows who is asking (the Mojang certificate). The owner sets the
 * team and makes new member keys; the team does the rest - but nothing to owner or team.
 */
public final class Manage {
    private static final String T = "high_resolution_map_picture.share.team.";

    private Manage() {}

    /** A command for the management panel; {@code null} while this player may not manage the map. */
    public static CompletableFuture<JsonObject> ask(JsonObject command) {
        return ShareClient.manage(command);
    }

    /**
     * The UUID (without dashes) Mojang has for this name, {@code null} if it has none. Asked through the game's sign-in, never
     * through the Minecraft server.
     */
    public static CompletableFuture<String> uuidOf(String name) {
        return CompletableFuture.supplyAsync(() -> Minecraft.getInstance().services().profileResolver().fetchByName(name)
                .map(profile -> profile.id().toString().replace("-", "")).orElse(null), Util.ioPool());
    }

    /** {@code /map team member add|remove}. */
    public static void member(String player, boolean add) {
        named(add ? "mitglied" : "mitglied_weg", player, null, add ? "hrmp_admin.done.member_added" : "hrmp_admin.done.member_removed");
    }

    /** {@code /map team helper add|remove}. */
    public static void helper(String player, boolean add) {
        named("helfer", player, add, add ? "hrmp_admin.done.helper_added" : "hrmp_admin.done.helper_removed");
    }

    /** A new member or helper may never have sent anything: the UUID goes along, so that the map server need not guess. */
    private static void named(String was, String player, Boolean on, String done) {
        uuidOf(player).whenComplete((uuid, error) -> Minecraft.getInstance().execute(() -> {
            JsonObject c = cmd(was);
            c.addProperty("name", player);
            if (uuid != null) c.addProperty("uuid", uuid);
            if (on != null) c.addProperty("an", on);
            send(c, done);
        }));
    }

    public static JsonObject cmd(String was) {
        JsonObject command = new JsonObject();
        command.addProperty("was", was);
        return command;
    }

    /** {@code /map team}: who owns the map, who is in the team, players, bans and hidden areas. */
    public static void stand() {
        send(cmd("stand"), "");
    }

    public static void add(String player) {
        JsonObject c = cmd("team");
        c.addProperty("name", player);
        send(c, "added");
    }

    public static void remove(String player) {
        JsonObject c = cmd("team_weg");
        c.addProperty("name", player);
        send(c, "removed");
    }

    public static void ban(String player) {
        JsonObject c = cmd("sperren");
        c.addProperty("name", player);
        send(c, "banned");
    }

    public static void unban(String player) {
        JsonObject c = cmd("entsperren");
        c.addProperty("name", player);
        send(c, "unbanned");
    }

    public static void revert(String player) {
        JsonObject c = cmd("zuruecknehmen");
        c.addProperty("name", player);
        send(c, "reverted");
    }

    /** Hides a rectangle of the shared map, in the dimension the player is in. */
    public static void hide(int x1, int z1, int x2, int z2, String name) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            noWorld();
            return;
        }
        JsonObject c = cmd("ausblenden");
        c.addProperty("dim", ChangeWatcher.dimension(mc.level));
        c.addProperty("x1", x1);
        c.addProperty("z1", z1);
        c.addProperty("x2", x2);
        c.addProperty("z2", z2);
        if (name != null && !name.isBlank()) c.addProperty("name", name);
        send(c, "hidden");
    }

    /** Shows a hidden area again; its number is what {@code /map team} lists. */
    public static void unhide(int id) {
        JsonObject c = cmd("einblenden");
        c.addProperty("id", id);
        c.addProperty("gebiet", id);
        send(c, "shown");
    }

    /** The world you are in becomes a lobby of the map: sharing stays off there. */
    public static void lobby() {
        String address = ShareClient.currentServer(), world = ShareClient.currentWorld();
        if (address == null || world == null) {
            noWorld();
            return;
        }
        JsonObject c = cmd("lobby");
        c.addProperty("adresse", address);
        c.addProperty("kennung", world);
        send(c, "lobby_done");
    }

    /** Sets which worlds and areas go on the map: the same JSON the admin page uses, {@code off} for the default. */
    public static void worlds(String text) {
        JsonObject c = cmd("welten_setzen");
        if (text.equalsIgnoreCase("off")) {
            c.add("welten", JsonNull.INSTANCE);
        } else {
            JsonElement welten;
            try {
                welten = JsonParser.parseString(text);
            } catch (RuntimeException e) {
                ShareClient.say(Component.translatable(T + "bad_json").withStyle(ChatFormatting.RED));
                return;
            }
            c.add("welten", welten);
        }
        send(c, "worlds_done");
    }

    /** Allows or stops automatic discovery for the world the owner is in, with the address the game is really connected to. */
    public static void discover(boolean on) {
        String address = ShareClient.currentServer(), world = ShareClient.currentWorld();
        if (address == null || world == null) {
            noWorld();
            return;
        }
        JsonObject c = cmd("entdecken");
        c.addProperty("adresse", address);
        c.addProperty("kennung", world);
        c.addProperty("an", on);
        String ip = ShareClient.currentServerIp();
        if (ip != null) c.addProperty("ip", ip);
        send(c, on ? "discover_on" : "discover_off");
    }

    /** A new member key: the old line stops working, the new one is said only to the sender. */
    public static void key() {
        send(cmd("schluessel"), "");
    }

    private static void noWorld() {
        ShareClient.say(Component.translatable("high_resolution_map_picture.share.problem.no_world").withStyle(ChatFormatting.RED));
    }

    private static void send(JsonObject command, String done) {
        CompletableFuture<JsonObject> asking = ShareClient.manage(command);
        if (asking == null) {
            ShareClient.say(Component.translatable(T + "no_right").withStyle(ChatFormatting.RED));
            return;
        }
        String was = command.get("was").getAsString();
        asking.whenComplete((answer, error) -> Minecraft.getInstance().execute(() -> {
            if (error != null || answer == null) {
                ShareClient.say(Component.translatable(T + "failed").withStyle(ChatFormatting.RED));
                return;
            }
            if (answer.has("fehler")) {
                ShareClient.say(Component.translatable(T + "error", answer.get("fehler").getAsString()).withStyle(ChatFormatting.RED));
                return;
            }
            if (answer.has("zeile")) {
                newKey(answer.get("zeile").getAsString());
                return;
            }
            if ("stand".equals(was)) {
                stand(answer);
                return;
            }
            ShareClient.say(Component.translatable(done.startsWith("hrmp_") ? done : T + done).withStyle(ChatFormatting.GREEN));
        }));
    }

    /** The stand as the map server answered it: owner and team first, then players, bans and hidden areas. */
    private static void stand(JsonObject d) {
        String owner = d.has("besitzer") && d.get("besitzer").isJsonObject()
                ? d.getAsJsonObject("besitzer").get("name").getAsString() : "–";
        List<String> team = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("team")) team.add(e.getAsJsonObject().get("name").getAsString());
        int players = 0, online = 0, banned = 0;
        for (JsonElement e : d.getAsJsonArray("spieler")) {
            JsonObject s = e.getAsJsonObject();
            players++;
            if (s.get("online").getAsBoolean()) online++;
            if (s.get("gesperrt").getAsBoolean()) banned++;
        }
        List<String> areas = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("gebiete")) {
            JsonObject g = e.getAsJsonObject();
            areas.add(g.get("id").getAsInt() + " " + g.get("name").getAsString());
        }
        int open = d.has("offen") ? d.get("offen").getAsInt() : 0;
        ShareClient.say(Component.translatable(T + "stand_owner", owner, team.isEmpty() ? "–" : String.join(", ", team)));
        ShareClient.say(Component.translatable(T + "stand_players", players, online, banned, areas.size(), open));
        if (!areas.isEmpty()) ShareClient.say(Component.translatable(T + "stand_areas", String.join(" · ", areas)));
    }

    /** The new member key line, clickable to copy: only the one asking sees it. */
    private static void newKey(String line) {
        MutableComponent copy = Component.translatable("high_resolution_map_picture.share.chat.copy")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(new ClickEvent.CopyToClipboard(line)));
        ShareClient.say(Component.translatable(T + "key", line, copy));
    }
}
