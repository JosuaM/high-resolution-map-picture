package io.github.josuam.milosmap.test;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Die Clan-Stats gegen einen nachgebauten Stats-Server auf diesem PC: Frage im Chat, Zustimmung, Zählen (setzen, abbauen,
 * erlegen), /playtime mitlesen, Hochladen und die Ansichten von {@code /mapstats}.
 */
final class StatsScene {
    private StatsScene() {}

    private static final String ANNA = "1".repeat(32), BEN = "2".repeat(32);
    private static final List<String> UPLOADS = new CopyOnWriteArrayList<>(), CONSENT = new CopyOnWriteArrayList<>(),
            TOTALS = new CopyOnWriteArrayList<>();

    static void run(ClientGameTestContext ctx) {
        HttpServer server = server();
        System.setProperty("milosmap.statsUrl", "http://127.0.0.1:" + server.getAddress().getPort());
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            world.getServer().runCommand("gamemode creative @a");
            // Nach dem Beitritt meldet sich die Mod an und fragt.
            ctx.waitTicks(220);
            ctx.takeScreenshot("stats-frage");
            ctx.runOnClient(mc -> mc.player.connection.sendCommand("mapstats ja"));
            ctx.waitFor(mc -> !CONSENT.isEmpty(), 200);
            ctx.waitTicks(20);

            // Setzen und abbauen, wie ein Spieler es tut.
            world.getServer().runCommand("item replace entity @a weapon.mainhand with minecraft:stone 64");
            ctx.waitTicks(10);
            BlockPos floor = ctx.computeOnClient(mc -> mc.player.blockPosition().offset(2, -1, 0));
            world.getServer().runCommand("fill " + floor.getX() + " " + floor.getY() + " " + floor.getZ() + " " + floor.getX() + " " + floor.getY() + " " + floor.getZ() + " minecraft:dirt");
            world.getServer().runCommand("fill " + floor.getX() + " " + (floor.getY() + 1) + " " + floor.getZ() + " " + floor.getX() + " " + (floor.getY() + 2) + " " + floor.getZ() + " minecraft:air");
            ctx.waitTicks(10);
            ctx.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(floor).add(0, 0.5, 0), Direction.UP, floor, false)));
            ctx.waitTicks(20);
            ctx.runOnClient(mc -> mc.gameMode.startDestroyBlock(floor.above(), Direction.UP));
            ctx.waitTicks(20);
            // Ernten und sofort neu pflanzen: Beides zählt, obwohl gleich wieder Weizen dasteht.
            BlockPos crop = floor.above();
            world.getServer().runCommand("setblock " + floor.getX() + " " + floor.getY() + " " + floor.getZ() + " minecraft:farmland[moisture=7]");
            world.getServer().runCommand("setblock " + crop.getX() + " " + crop.getY() + " " + crop.getZ() + " minecraft:wheat[age=7]");
            world.getServer().runCommand("item replace entity @a weapon.mainhand with minecraft:wheat_seeds 64");
            ctx.waitTicks(20);
            BlockHitResult soil = new BlockHitResult(Vec3.atCenterOf(floor).add(0, 0.4, 0), Direction.UP, floor, false);
            ctx.runOnClient(mc -> {
                mc.gameMode.startDestroyBlock(crop, Direction.UP);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, soil);
            });
            ctx.waitTicks(20);
            // Benutzen: Der Stapel in der Hand wird kleiner.
            world.getServer().runCommand("gamemode survival @a");
            world.getServer().runCommand("item replace entity @a weapon.mainhand with minecraft:bone_meal 64");
            ctx.waitTicks(20);
            ctx.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(crop), Direction.UP, crop, false)));
            ctx.waitTicks(20);
            world.getServer().runCommand("gamemode creative @a");
            // Erlegen: Schaden vom Spieler, wie ihn der Server meldet.
            world.getServer().runCommand("execute as @p at @s run summon minecraft:pig ~3 ~ ~3 {NoAI:1b}");
            ctx.waitTicks(20);
            world.getServer().runCommand("execute as @e[type=minecraft:pig] run damage @s 100 minecraft:player_attack by @p");
            ctx.waitTicks(20);

            // Der Spieler gibt selbst /playtime ein; die Antwort wird nur mitgelesen.
            ctx.runOnClient(mc -> mc.player.connection.sendCommand("playtime"));
            world.getServer().runCommand("tellraw @a \"» | Total: 3h 20m 00s\"");
            ctx.waitFor(mc -> !UPLOADS.isEmpty(), 400);
            String sent = String.join("", UPLOADS);
            for (String needed : List.of("\"gesetzt\":{\"minecraft:stone\":1,\"minecraft:wheat\":1}",
                    "\"abgebaut\":{\"minecraft:stone\":1,\"minecraft:wheat\":1}", "\"minecraft:bone_meal\":1",
                    "\"erlegt\":{\"minecraft:pig\":1}", "\"sek\":12000", "\"zeit\":")) {
                if (!sent.contains(needed)) throw new AssertionError("Stats upload is missing " + needed + ": " + sent);
            }

            // Der Spieler öffnet selbst Esc → Statistiken: Was der Server dem Spiel schickt, liest die Mod mit.
            ctx.setScreen(() -> new net.minecraft.client.gui.screens.achievement.StatsScreen(null, net.minecraft.client.Minecraft.getInstance().player.getStats()));
            ctx.waitFor(mc -> !TOTALS.isEmpty(), 200);
            ctx.setScreen(() -> null);
            for (String needed : List.of("\"minecraft:mined\":{", "\"minecraft:play_time\":", "\"minecraft:used\":{")) {
                if (!TOTALS.get(0).contains(needed)) throw new AssertionError("Totals are missing " + needed + ": " + TOTALS.get(0));
            }

            ctx.runOnClient(mc -> mc.player.connection.sendCommand("mapstats"));
            ctx.waitTicks(40);
            ctx.takeScreenshot("stats-rangliste");
            ctx.clickScreenButton("milosmap_stats.tab.profile");
            ctx.waitTicks(40);
            ctx.takeScreenshot("stats-profil");
            ctx.clickScreenButton("milosmap_stats.tab.events");
            ctx.waitTicks(20);
            ctx.takeScreenshot("stats-events");
            ctx.clickScreenButton("milosmap_stats.new_event");
            ctx.waitTicks(10);
            ctx.takeScreenshot("stats-neues-event");
            ctx.clickScreenButton("milosmap_stats.tab.watch");
            ctx.waitTicks(10);
            ctx.takeScreenshot("stats-meldungen");
            ctx.setScreen(() -> null);
        } finally {
            System.clearProperty("milosmap.statsUrl");
            server.stop(0);
        }
        System.out.println("[MapTest] Clan stats: consent, counting, upload and screens work");
    }

    private static String player(String uuid, String name, int f) {
        return "{\"uuid\":\"" + uuid + "\",\"name\":\"" + name + "\",\"w\":{\"spielzeit\":" + 360000 * f + ",\"playtime\":" + 250000 * f
                + ",\"aktiv30\":" + 9000 * f + ",\"abgebaut\":" + 51234 * f + ",\"erlegt\":" + 800 * f + ",\"weg\":" + 9500000L * f
                + ",\"xp\":" + 120000 * f + ",\"level\":" + 20 * f + "},\"skills\":{\"surf:mining_experience\":" + 5000 * f + "}}";
    }

    private static HttpServer server() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String me = net.minecraft.client.Minecraft.getInstance().getUser().getProfileId().toString().replace("-", "");
                String answer = "{}";
                if (path.equals("/anmelden")) {
                    answer = exchange.getRequestMethod().equals("GET")
                            ? "{\"zufall\":\"abc-" + "0".repeat(24) + "-" + "x".repeat(43) + "\"}"
                            : "{\"sitzung\":\"t.t\",\"bis\":" + (System.currentTimeMillis() + 3_600_000) + ",\"zustimmung\":\"offen\",\"jetzt\":" + System.currentTimeMillis() + ",\"gesamtFehlt\":false}";
                } else if (path.equals("/zustimmen")) {
                    CONSENT.add(body);
                    answer = "{\"ok\":true,\"gesamtFehlt\":true}";
                } else if (path.equals("/gesamt")) {
                    TOTALS.add(body);
                    answer = "{\"ok\":true,\"genommen\":true}";
                } else if (path.equals("/hochladen")) {
                    UPLOADS.add(body);
                } else if (path.equals("/uebersicht")) {
                    answer = "{\"spieler\":[" + player(ANNA, "Anna", 3) + "," + player(me, "Du", 2) + "," + player(BEN, "Ben", 1) + "]}";
                } else if (path.startsWith("/spieler/")) {
                    answer = "{\"stats\":{\"minecraft:mined\":{\"minecraft:stone\":4000,\"minecraft:dirt\":1500},"
                            + "\"minecraft:killed\":{\"minecraft:zombie\":70,\"minecraft:pig\":12}}}";
                } else if (path.equals("/events")) {
                    answer = "{\"events\":[{\"id\":\"abcdef1234\",\"name\":\"Weizenfeld 1000 x 1000\",\"art\":\"gesetzt\",\"ziele\":[\"minecraft:wheat\"],"
                            + "\"von\":" + System.currentTimeMillis() + ",\"bis\":" + (System.currentTimeMillis() + 86_400_000) + "}]}";
                }
                byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
