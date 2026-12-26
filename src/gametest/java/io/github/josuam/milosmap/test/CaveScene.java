package io.github.josuam.milosmap.test;

import io.github.josuam.milosmap.MapScreen;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.SharedMap;
import io.github.josuam.milosmap.core.Names;
import io.github.josuam.milosmap.minimap.MinimapSettings;
import io.github.josuam.milosmap.share.CaveWatcher;
import io.github.josuam.milosmap.share.Members;
import io.github.josuam.milosmap.share.ShareClient;
import io.github.josuam.milosmap.share.ShareConfig;
import io.github.josuam.milosmap.share.core.Sender;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/**
 * -Pe2e -Phoehlen with -PmapShareLine (and {@code <file>.owner}): the shared cave map against a map server on this computer.
 * A cave is dug at height 0, the mod records it while the player stands inside, and it comes back on the map and the minimap.
 */
final class CaveScene {
    private static final int X = 8512, Y = 0, Z = -18240;

    private CaveScene() {}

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
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("difficulty peaceful");
            server.runCommand("forceload add " + (X - 48) + " " + (Z - 48) + " " + (X + 47) + " " + (Z + 47));
            server.runCommand("tp @a " + X + " 80 " + Z);
            ctx.waitTicks(100);
            // Ein Felsblock und darin eine Halle, ein Gang, ein See und etwas Erz.
            for (int y = -10; y <= 30; y++) server.runCommand("fill " + (X - 40) + " " + y + " " + (Z - 40) + " " + (X + 39) + " " + y + " " + (Z + 39) + " minecraft:stone");
            server.runCommand(fill(-10, 0, -8, 10, 5, 8, "air"));
            server.runCommand(fill(11, 0, -1, 34, 3, 2, "air"));
            server.runCommand(fill(-34, 0, 3, -11, 3, 6, "air"));
            server.runCommand(fill(20, 0, -24, 23, 3, -2, "air"));
            // Darunter, nur 6 Bloecke tiefer, ein Kreuzgang: Ihn sieht man erst, wenn der Regler unter die Halle geht.
            server.runCommand(fill(-20, -6, -14, 20, -4, -12, "air"));
            server.runCommand(fill(-2, -6, -28, 1, -4, 20, "air"));
            server.runCommand(fill(-8, -1, -6, -3, -1, -1, "water"));
            server.runCommand(fill(4, -1, 2, 8, -1, 6, "lava"));
            server.runCommand(fill(6, -1, -6, 8, -1, -4, "diamond_ore"));
            server.runCommand("gamemode creative @a");
            server.runCommand("tp @a " + X + " " + (Y + 0.1) + " " + Z + " 180 30");
            ctx.waitTicks(60);
            ctx.runOnClient(mc -> {
                Settings.view = true;
                Settings.mini = false;
                Settings.save();
                ShareConfig.caves = true;
                ShareClient.share(true, line);
            });
            ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED && Members.role() != null, 1200);
            String me = ctx.computeOnClient(mc -> mc.getUser().getProfileId().toString().replace("-", ""));
            manage(map, owner, "{\"was\":\"besitzer\",\"uuid\":\"" + me + "\"}");
            ctx.runOnClient(mc -> ShareClient.stop());
            ctx.waitTicks(20);
            ctx.runOnClient(mc -> ShareClient.share(true, line));
            ctx.waitFor(mc -> CaveWatcher.available(), 1200);
            ctx.waitFor(mc -> CaveWatcher.underground(mc), 200);
            // 25 Chunks, einer alle 5 Ticks, dazu Senden und Zurückkommen.
            ctx.waitTicks(600);
            ctx.takeScreenshot("hoehlen-1-minimap");
            String layer = Names.CAVE;
            ctx.runOnClient(mc -> {
                MilosMapClient.pickLayer(layer);
                MapScreen.lookAt(X, Z, 5);
            });
            ctx.setScreen(MapScreen::new);
            ctx.waitFor(mc -> SharedMap.live(), 900);
            ctx.waitTicks(300);
            ctx.takeScreenshot("hoehlen-2-karte");
            ctx.runOnClient(mc -> SharedMap.caveY(-4));
            ctx.waitTicks(150);
            ctx.takeScreenshot("hoehlen-2b-tiefer");
            ctx.setScreen(() -> null);
            ctx.runOnClient(mc -> MinimapSettings.caves(false));
            ctx.waitTicks(100);
            ctx.takeScreenshot("hoehlen-3-minimap-aus");
            ctx.runOnClient(mc -> MinimapSettings.caves(true));

            // Verbietet der Server die Höhlenansicht, gibt es weder Erfassen noch Ansehen.
            server.runCommand("tellraw @a {\"text\":\"\\u00a7m\\u00a7i\\u00a7l\\u00a7o\\u00a7n\\u00a7o\\u00a7c\\u00a7a\\u00a7v\\u00a7e\"}");
            ctx.waitTicks(40);
            if (ctx.computeOnClient(mc -> CaveWatcher.available())) throw new AssertionError("Cave scene: the server rule is ignored");
            ctx.takeScreenshot("hoehlen-4-verboten");
            System.out.println("[CaveScene] done");
        } finally {
            MinimapSettings.caves(true);
            ShareConfig.line = "";
            ShareConfig.enabled = false;
            ShareConfig.save();
        }
    }

    private static String fill(int x1, int y1, int z1, int x2, int y2, int z2, String block) {
        return "fill " + (X + x1) + " " + (Y + y1) + " " + (Z + z1) + " " + (X + x2) + " " + (Y + y2) + " " + (Z + z2) + " minecraft:" + block;
    }

    private static void manage(URI map, String owner, String command) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(map + "/verwalten")).header("Authorization", "Bearer " + owner)
                    .POST(HttpRequest.BodyPublishers.ofString(command)).build(), HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() != 200) throw new AssertionError("manage: " + answer.statusCode() + " " + answer.body());
        } catch (IOException | InterruptedException e) {
            throw new AssertionError("The test map server does not answer: " + e);
        }
    }
}
