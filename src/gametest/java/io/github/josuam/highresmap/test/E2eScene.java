package io.github.josuam.highresmap.test;

import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SharedMap;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.ShareConfig;
import io.github.josuam.highresmap.share.ShareScreen;
import io.github.josuam.highresmap.share.core.Sender;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/**
 * -Pe2e with -PmapShareLine: the whole of protocol 4 against a map server on this computer ({@code wrangler dev}). A script
 * beside it sets up a lock zone and another player's columns and reads on the map server what arrived; see
 * docs/insel-minecraft-karte.md.
 */
final class E2eScene {
    private static final int X = 8512, Y = 120, Z = -18240;

    private E2eScene() {}

    static void run(ClientGameTestContext ctx, Path lineFile) {
        String line;
        try {
            line = Files.readString(lineFile).trim();
        } catch (IOException e) {
            throw new AssertionError("Cannot read the line file");
        }
        ShareClient.keeping(false);
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("forceload add " + (X - 32) + " " + (Z - 32) + " " + (X + 127) + " " + (Z + 31));
            server.runCommand("tp @a " + X + " " + (Y + 30) + " " + Z + " 0 90");
            ctx.waitTicks(100);
            server.runCommand(fill(-24, 0, -24, 95, 0, 23, "grass_block"));
            server.runCommand("tp @a " + X + " " + (Y + 1) + " " + (Z + 10) + " 180 45");
            ctx.waitTicks(100);

            ctx.runOnClient(mc -> ShareClient.share(true, line));
            ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED && Members.access() != null, 1200);
            ctx.waitTicks(10);
            ctx.takeScreenshot("e2e-1-connected");

            // In the public area, outside every area (members only) and in the lock zone (nobody).
            server.runCommand(fill(0, 1, 0, 7, 1, 7, "gold_block"));
            server.runCommand(fill(66, 1, 0, 73, 1, 7, "diamond_block"));
            server.runCommand(fill(82, 1, 2, 89, 1, 9, "redstone_block"));
            ctx.waitTicks(400);
            System.out.println("[MapShareE2e] Sent: " + ctx.computeOnClient(mc -> ShareClient.sentColumns()) + " columns");

            // Placed and taken away by the player himself.
            server.runCommand("item replace entity @a weapon.mainhand with minecraft:stone 64");
            ctx.waitTicks(20);
            ctx.getInput().pressKey(options -> options.keyUse);
            ctx.waitTicks(40);
            ctx.getInput().pressKey(options -> options.keyAttack);
            ctx.waitTicks(40);

            // Walking: coarse movement, at most one point in 15 seconds.
            for (int step = 1; step <= 3; step++) {
                server.runCommand("tp @a " + (X + step * 6) + " " + (Y + 1) + " " + (Z + 10) + " 180 45");
                ctx.waitTicks(320);
            }

            server.runCommand("time set 1000");
            ctx.waitTicks(100);
            server.runCommand("time set 13000");
            ctx.waitTicks(200);
            server.runCommand("time set 6000");
            ctx.waitTicks(200);

            server.runCommand("gamemode survival @a");
            server.runCommand("kill @a");
            ctx.waitTicks(60);
            ctx.runOnClient(mc -> mc.player.respawn());
            ctx.waitTicks(60);
            ctx.setScreen(() -> null);
            server.runCommand("gamemode creative @a");
            server.runCommand("tp @a " + X + " " + (Y + 1) + " " + (Z + 10) + " 180 45");
            ctx.waitTicks(100);

            System.out.println("[MapShareE2e] Position off at " + System.currentTimeMillis());
            ctx.runOnClient(mc -> ShareClient.showPosition(false));
            ctx.waitTicks(100);
            System.out.println("[MapShareE2e] Position on at " + System.currentTimeMillis());
            ctx.runOnClient(mc -> ShareClient.showPosition(true));
            ctx.waitTicks(100);

            // The map in the game: far away, where this player has never been. Left public, right for members only.
            ctx.runOnClient(mc -> Settings.view = true);
            ctx.runOnClient(mc -> MapScreen.lookAt(X + 1216, Z + 64, 1.6));
            ctx.setScreen(MapScreen::new);
            ctx.waitFor(mc -> SharedMap.live(), 900);
            ctx.waitTicks(600);
            ctx.takeScreenshot("e2e-2-map");
            ctx.setScreen(() -> null);
            ctx.waitTicks(5);

            // Switched off: the rest of the history goes along.
            ctx.runOnClient(mc -> ShareClient.share(false, line));
            ctx.waitTicks(60);
            // The words about what is shared have to fit above the field, in both languages.
            ctx.setScreen(ShareScreen::new);
            ctx.waitTicks(10);
            ctx.takeScreenshot("e2e-3-share-en");
            ctx.setScreen(() -> null);
            var reload = ctx.computeOnClient(mc -> {
                mc.getLanguageManager().setSelected("de_de");
                mc.options.languageCode = "de_de";
                return mc.reloadResourcePacks();
            });
            ctx.waitFor(mc -> reload.isDone(), 1200);
            ctx.waitTicks(60);
            ctx.setScreen(ShareScreen::new);
            ctx.waitTicks(10);
            ctx.takeScreenshot("e2e-4-share-de");
            ctx.setScreen(() -> null);
            System.out.println("[MapShareE2e] done");
        } finally {
            ShareConfig.line = "";
            ShareConfig.enabled = false;
            ShareConfig.position = true;
            ShareConfig.save();
        }
    }

    private static String fill(int x1, int y1, int z1, int x2, int y2, int z2, String block) {
        return "fill " + (X + x1) + " " + (Y + y1) + " " + (Z + z1) + " " + (X + x2) + " " + (Y + y2) + " " + (Z + z2) + " minecraft:" + block;
    }
}
