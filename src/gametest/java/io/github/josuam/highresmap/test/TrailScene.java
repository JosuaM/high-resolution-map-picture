package io.github.josuam.highresmap.test;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.core.Identity;
import io.github.josuam.highresmap.share.core.Line;
import io.github.josuam.highresmap.share.core.Outbox;
import io.github.josuam.highresmap.share.core.Sender;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** -Pe2e -Pm8 with -PmapShareLine: Verläufe (eigene Wege, Blöcke, Kisten, Team-Einsicht) gegen den Kartenserver auf diesem Rechner. */
final class TrailScene {
    private static final UUID FRIEND = UUID.fromString("00000000-0000-4000-8000-000000000042");
    private static final String FRIEND_ID = FRIEND.toString().replace("-", "");

    private TrailScene() {}

    static void run(ClientGameTestContext ctx, Path lineFile) {
        String line, owner;
        try {
            line = Files.readString(lineFile).trim();
            owner = Files.readString(lineFile.resolveSibling(lineFile.getFileName() + ".owner")).trim();
        } catch (IOException e) {
            throw new AssertionError("Cannot read the line file");
        }
        URI map = URI.create(line.substring(0, line.indexOf('#')).replaceAll("/$", ""));
        ShareClient.keeping(false);
        ShareClient.comparing(false);
        Sender friend = null;
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            world.getServer().runCommand("gamemode survival @a");
            world.getServer().runCommand("difficulty peaceful");
            ctx.runOnClient(mc -> {
                Settings.view = true;
                Settings.mini = false;
                Settings.save();
                Settings.setOption("trailRecord", null);
                Settings.setOption("trailShow", null);
            });
            ctx.waitTicks(100);
            ctx.runOnClient(mc -> ShareClient.share(true, line));
            ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED && Members.role() != null, 1200);
            String me = ctx.computeOnClient(mc -> mc.getUser().getProfileId().toString().replace("-", ""));
            manage(map, owner, "{\"was\":\"besitzer\",\"uuid\":\"" + me + "\"}");
            manage(map, owner, "{\"was\":\"mitglied\",\"uuid\":\"" + FRIEND_ID + "\",\"name\":\"Testfreund\"}");
            reconnect(ctx, line);

            String kennung = ctx.computeOnClient(mc -> ShareClient.currentWorld()), server = ctx.computeOnClient(mc -> ShareClient.currentServer());
            friend = new Sender(Line.parse(line), server, kennung, new Outbox(), () -> new Identity(FRIEND, "Testfreund", null), new Sender.Listener() {
                @Override
                public void state(Sender.State state, String detail) {}

                @Override
                public void sent(int columns, long millis) {}
            }).start();
            Sender other = friend;
            ctx.waitFor(mc -> other.extended() != 0, 1200);
            friendBuilds(ctx, friend);

            BlockPos[] at = act(ctx, world);
            // Ausschalten schickt den Rest des Verlaufs mit; die neue Verbindung beginnt ein neues Stück.
            reconnect(ctx, line);
            String own = check(ctx, at);

            var reload = ctx.computeOnClient(mc -> {
                mc.getLanguageManager().setSelected("de_de");
                mc.options.languageCode = "de_de";
                return mc.reloadResourcePacks();
            });
            ctx.waitFor(mc -> reload.isDone() && mc.gui.overlay() == null, 1200);
            screens(ctx, own, map, owner, friend, at);
        } finally {
            if (friend != null) friend.close();
            ctx.runOnClient(mc -> {
                Settings.setOption("trailShow", null);
                ShareClient.stop();
            });
        }
        System.out.println("[MapTrail] History of own routes, blocks and chests works");
    }

    private static void reconnect(ClientGameTestContext ctx, String line) {
        ctx.runOnClient(mc -> ShareClient.stop());
        ctx.waitTicks(40);
        ctx.runOnClient(mc -> ShareClient.share(true, line));
        ctx.waitFor(mc -> Members.role() != null && Members.objects().complete(), 2400);
        ctx.waitTicks(20);
    }

    private static JsonObject ask(ClientGameTestContext ctx, Sender who, JsonObject request) {
        var answer = who == null ? ctx.computeOnClient(mc -> ShareClient.object(request)) : who.object(request);
        ctx.waitFor(mc -> answer.isDone(), 600);
        need(answer.join().get("ok").getAsBoolean(), "answer: " + answer.join());
        return answer.join();
    }

    private static JsonObject trace(String action) {
        JsonObject request = new JsonObject();
        request.addProperty("aktion", action);
        request.addProperty("typ", "trace");
        return request;
    }

    private static int[] friendFolge = {1};

    /** Der Freund ist gelaufen und hat gebaut, wie seine Mod es melden würde. */
    private static void friendBuilds(ClientGameTestContext ctx, Sender friend) {
        BlockPos at = ctx.computeOnClient(mc -> mc.player.blockPosition());
        Integer world = ctx.computeOnClient(mc -> Members.world());
        JsonArray entries = new JsonArray();
        for (int i = 0; i < 4; i++) {
            entries.add(entry("bewegen", world, at.getX() - 10 - 6 * i, at.getZ() + 14 + 5 * i, Instant.now().minusSeconds(60 - 15 * i), null));
        }
        entries.add(entry("block_setzen", world, at.getX() - 26, at.getZ() + 30, Instant.now().minusSeconds(5), "minecraft:oak_planks"));
        send(ctx, friend, entries);
    }

    private static void send(ClientGameTestContext ctx, Sender friend, JsonArray entries) {
        JsonObject data = new JsonObject();
        data.addProperty("folge", friendFolge[0]);
        data.add("eintraege", entries);
        friendFolge[0] += entries.size();
        JsonObject request = trace("fortschreiben");
        request.add("daten", data);
        ask(ctx, friend, request);
    }

    private static JsonObject entry(String type, Integer world, int x, int z, Instant time, String block) {
        JsonObject entry = new JsonObject();
        entry.addProperty("typ", type);
        entry.addProperty("clientZeit", time.toString());
        if (world != null) entry.addProperty("welt", world);
        entry.addProperty("dimension", "overworld");
        entry.addProperty("x", x);
        entry.addProperty("y", -60);
        entry.addProperty("z", z);
        if (block != null) entry.addProperty("block", block);
        return entry;
    }

    /** Laufen, aus einer Kiste nehmen und hineinlegen, einen Block setzen und wieder abbauen. Gibt Kiste und Block zurück. */
    private static BlockPos[] act(ClientGameTestContext ctx, TestSingleplayerContext world) {
        for (int[] step : new int[][] {{14, 0}, {0, 12}, {14, 6}}) {
            world.getServer().runCommand("execute as @a at @s run tp @s ~" + step[0] + " ~ ~" + step[1]);
            ctx.waitTicks(330);
        }
        BlockPos at = ctx.computeOnClient(mc -> mc.player.blockPosition());
        BlockPos chest = at.offset(2, 0, 0), ground = at.offset(-2, -1, 1), block = ground.above();
        world.getServer().runCommand("setblock " + chest.getX() + " " + chest.getY() + " " + chest.getZ()
                + " chest{Items:[{Slot:0b,id:\"minecraft:diamond\",count:8}]}");
        world.getServer().runCommand("clear @a");
        world.getServer().runCommand("give @a cobblestone 5");
        ctx.waitTicks(20);
        ctx.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit(chest)));
        ctx.waitFor(mc -> mc.gui.screen() instanceof AbstractContainerScreen<?>, 200);
        ctx.waitTicks(10);
        ctx.runOnClient(mc -> {
            var menu = mc.player.containerMenu;
            mc.gameMode.handleContainerInput(menu.containerId, 0, 0, ContainerInput.QUICK_MOVE, mc.player);
            var cobble = menu.slots.stream().filter(s -> s.container == mc.player.getInventory() && s.getItem().is(Items.COBBLESTONE)).findFirst()
                    .orElseThrow(() -> new AssertionError("No cobblestone"));
            mc.gameMode.handleContainerInput(menu.containerId, cobble.index, 0, ContainerInput.QUICK_MOVE, mc.player);
        });
        ctx.waitTicks(10);
        ctx.runOnClient(mc -> mc.player.closeContainer());
        ctx.waitTicks(20);
        world.getServer().runCommand("clear @a");
        world.getServer().runCommand("give @a stone 4");
        ctx.waitTicks(20);
        ctx.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit(ground)));
        ctx.waitTicks(30);
        need(ctx.computeOnClient(mc -> !mc.level.getBlockState(block).isAir()), "the block was not placed");
        world.getServer().runCommand("gamemode creative @a");
        ctx.waitTicks(10);
        ctx.runOnClient(mc -> mc.gameMode.startDestroyBlock(block, Direction.UP));
        ctx.waitTicks(30);
        world.getServer().runCommand("gamemode survival @a");
        ctx.waitTicks(20);
        return new BlockPos[] {chest, block};
    }

    private static BlockHitResult hit(BlockPos pos) {
        return new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false);
    }

    /** Was beim Kartenserver angekommen ist; gibt die Kennung des eigenen Stücks mit den Handlungen zurück. */
    private static String check(ClientGameTestContext ctx, BlockPos[] at) {
        JsonObject list = ask(ctx, null, trace("lesen"));
        for (JsonElement segment : list.getAsJsonArray("objekte")) {
            String id = segment.getAsJsonObject().get("id").getAsString();
            JsonObject request = trace("lesen");
            request.addProperty("objektId", id);
            List<JsonObject> entries = new ArrayList<>();
            ask(ctx, null, request).getAsJsonArray("eintraege").forEach(e -> entries.add(e.getAsJsonObject()));
            if (entries.stream().noneMatch(e -> e.get("typ").getAsString().equals("aktion"))) continue;
            long moves = entries.stream().filter(e -> e.get("typ").getAsString().equals("bewegen")).count();
            need(moves >= 3, "moves: " + moves);
            JsonObject box = entries.stream().filter(e -> e.get("typ").getAsString().equals("aktion")).findFirst().orElseThrow();
            need(box.get("details").getAsString().equals("+5 cobblestone, -8 diamond") && box.get("sicherheit").getAsString().equals("unsicher")
                    && box.get("block").getAsString().equals("minecraft:chest") && box.get("x").getAsInt() == at[0].getX(), "chest: " + box);
            for (String type : new String[] {"block_setzen", "block_entfernen"}) {
                need(entries.stream().anyMatch(e -> e.get("typ").getAsString().equals(type) && e.get("x").getAsInt() == at[1].getX()
                        && e.get("block").getAsString().equals("minecraft:stone")), "missing " + type + ": " + entries);
            }
            // Geschrieben wird alle 30 s.
            ctx.waitTicks(620);
            String local = ctx.computeOnClient(mc -> {
                try {
                    return Files.readString(HighResMapClient.store().root().resolve("trail.jsonl"));
                } catch (IOException e) {
                    throw new AssertionError("No local trail: " + e);
                }
            });
            need(local.contains("+5 cobblestone, -8 diamond") && local.contains("block_entfernen") && local.contains("bewegen"), "local trail: " + local);
            return id;
        }
        throw new AssertionError("No segment with the chest: " + list);
    }

    private static void screens(ClientGameTestContext ctx, String own, URI map, String owner, Sender friend, BlockPos[] at) {
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(20);
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).open("trail"));
        ctx.waitTicks(10);
        double[] middle = ctx.computeOnClient(mc -> new double[] {mc.getWindow().getGuiScaledWidth() / 2.0, mc.getWindow().getGuiScaledHeight() / 2.0});
        cursor(ctx, middle[0] - 90, middle[1]);
        for (int i = 0; i < 3; i++) ctx.getInput().scroll(1);
        press(ctx, "trail_show");
        ctx.waitTicks(20);
        ctx.takeScreenshot("verlauf-pc");

        press(ctx, "trail_server");
        ctx.waitTicks(30);
        ctx.takeScreenshot("verlauf-server");
        press(ctx, "trail_seg_" + own);
        ctx.waitTicks(30);
        ctx.takeScreenshot("verlauf-server-offen");
        double[] chest = ctx.computeOnClient(mc -> {
            MapScreen screen = (MapScreen) mc.gui.screen();
            return new double[] {screen.screenX(at[0].getX() + 0.5), screen.screenZ(at[0].getZ() + 0.5)};
        });
        cursor(ctx, chest[0], chest[1]);
        ctx.takeScreenshot("verlauf-hinweis");

        var people = ctx.computeOnClient(mc -> ShareClient.people());
        ctx.waitFor(mc -> people.isDone(), 600);
        String uuid = people.join().getAsJsonArray("personen").asList().stream().map(JsonElement::getAsJsonObject)
                .map(p -> p.get("uuid").getAsString()).filter(u -> u.replace("-", "").equals(FRIEND_ID)).findFirst()
                .orElseThrow(() -> new AssertionError("The friend is not in the list: " + people.join()));
        press(ctx, "trail_who");
        ctx.waitTicks(20);
        ctx.takeScreenshot("verlauf-spieler");
        press(ctx, "trail_person_" + uuid);
        ctx.takeScreenshot("verlauf-einsicht");
        need(!seen(map, owner), "looked at before asking");
        press(ctx, "trail_look");
        ctx.waitTicks(30);
        need(seen(map, owner), "the look was not logged");
        JsonObject request = trace("lesen");
        String theirs = ask(ctx, friend, request).getAsJsonArray("objekte").get(0).getAsJsonObject().get("id").getAsString();
        press(ctx, "trail_seg_" + theirs);
        ctx.waitTicks(30);
        ctx.takeScreenshot("verlauf-freund");

        // Das Team löscht das laufende Stück des Freundes; dessen Aufzeichnung läuft weiter.
        press(ctx, "trail_delete_" + theirs);
        press(ctx, "trail_delete_" + theirs);
        ctx.waitTicks(20);
        ctx.waitTicks(600);
        JsonArray more = new JsonArray();
        more.add(entry("block_entfernen", ctx.computeOnClient(mc -> Members.world()), at[0].getX(), at[0].getZ(), Instant.now(), "minecraft:dirt"));
        send(ctx, friend, more);
        JsonObject again = trace("lesen");
        again.addProperty("objektId", theirs);
        need(ask(ctx, friend, again).getAsJsonArray("eintraege").size() == 1, "the friend's recording goes on, empty");

        press(ctx, "trail_local");
        press(ctx, "trail_clear");
        ctx.takeScreenshot("verlauf-loeschen");
        press(ctx, "trail_clear");
        ctx.waitTicks(10);
        need(ctx.computeOnClient(mc -> !Files.exists(HighResMapClient.store().root().resolve("trail.jsonl"))), "the local trail is still there");
        ctx.takeScreenshot("verlauf-geloescht");
        ctx.setScreen(() -> null);
    }

    private static boolean seen(URI map, String owner) {
        return manage(map, owner, "{\"was\":\"einsichten\"}").contains("verlauf");
    }

    private static void need(boolean right, String what) {
        if (!right) throw new AssertionError("Trail scene: " + what);
    }

    private static String manage(URI map, String owner, String command) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(map + "/verwalten")).header("Authorization", "Bearer " + owner)
                    .POST(HttpRequest.BodyPublishers.ofString(command)).build(), HttpResponse.BodyHandlers.ofString());
            need(answer.statusCode() == 200, "manage: " + answer.statusCode() + " " + answer.body());
            return answer.body();
        } catch (IOException | InterruptedException e) {
            throw new AssertionError("The test map server does not answer: " + e);
        }
    }

    private static void press(ClientGameTestContext ctx, String id) {
        ctx.runOnClient(mc -> {
            if (!((MapScreen) mc.gui.screen()).press(id, 0.5)) throw new AssertionError("Nothing to press: " + id);
        });
        ctx.waitTicks(8);
    }

    private static void cursor(ClientGameTestContext ctx, double x, double y) {
        double scale = ctx.computeOnClient(mc -> (double) mc.getWindow().getGuiScale());
        ctx.getInput().setCursorPos(x * scale, y * scale);
        ctx.waitTicks(2);
    }
}
