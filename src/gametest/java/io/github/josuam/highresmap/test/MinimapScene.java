package io.github.josuam.highresmap.test;

import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SharedMap;
import io.github.josuam.highresmap.minimap.MinimapSettings;
import io.github.josuam.highresmap.waypoints.Marks;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** Die Minimap in drei Formen, ihre Einstellungen und die Markierungen in der Welt. */
final class MinimapScene {
    private MinimapScene() {}

    static void run(ClientGameTestContext ctx) {
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("execute as @p at @s run fill ~-30 ~-1 ~-30 ~30 ~-1 ~30 minecraft:grass_block");
            server.runCommand("execute as @p at @s run fill ~-22 ~-1 ~5 ~-6 ~-1 ~20 minecraft:water");
            server.runCommand("execute as @p at @s run fill ~6 ~ ~-18 ~14 ~4 ~-10 minecraft:bricks");
            server.runCommand("execute as @p at @s run fill ~10 ~-1 ~8 ~24 ~-1 ~12 minecraft:sand");
            server.runCommand("execute as @p at @s run tp @s ~ ~ ~ 180 8");
            ctx.runOnClient(mc -> {
                Settings.view = true;
                Settings.mini = false;
                Settings.save();
                MinimapSettings.reset();
            });
            ctx.waitFor(mc -> HighResMapClient.scannedChunks() >= 20, 1200);
            ctx.waitTicks(80);
            int[] pos = ctx.computeOnClient(mc -> new int[] {mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ()});
            ctx.runOnClient(mc -> {
                SharedMap.playersForTest(List.of(new SharedMap.Player("Ava", "overworld", pos[0] + 12, pos[2] + 6, false),
                        new SharedMap.Player("Ben", "overworld", pos[0] - 900, pos[2] + 30, false)));
                Marks.useForTest(List.of(new Marks.Mark(pos[0] - 6, pos[1], pos[2] - 24, "Bahnhof", 0xFF55FF55, false, "a"),
                        new Marks.Mark(pos[0] + 10, pos[1] + 5, pos[2] - 14, "Ziegelhaus", 0xFFFFAA00, false, "a"),
                        new Marks.Mark(pos[0] + 700, null, pos[2] + 300, "Fern", 0xFF5555FF, false, "a"),
                        new Marks.Mark(pos[0] + 2, pos[1], pos[2] - 9, "Josua", 0xFFB03030, true, "")));
            });
            ctx.waitTicks(40);
            ctx.takeScreenshot("minimap-default");
            ctx.runOnClient(mc -> {
                MinimapSettings.roundness(100);
                MinimapSettings.thickness(6);
                MinimapSettings.size(120);
                MinimapSettings.zoomStep(6);
            });
            ctx.waitTicks(40);
            ctx.takeScreenshot("minimap-round");
            ctx.runOnClient(mc -> {
                MinimapSettings.roundness(0);
                MinimapSettings.thickness(2);
                MinimapSettings.zoomStep(1);
                MinimapSettings.place(0, 1);
            });
            ctx.waitTicks(40);
            ctx.takeScreenshot("minimap-square");
            ctx.runOnClient(mc -> {
                MinimapSettings.reset();
                mc.player.connection.sendCommand("map minimap");
            });
            ctx.waitTicks(20);
            ctx.takeScreenshot("minimap-settings");
            ctx.setScreen(() -> new MapScreen("settings"));
            ctx.waitTicks(10);
            ctx.takeScreenshot("minimap-panel");
            ctx.setScreen(() -> null);
            ctx.runOnClient(mc -> {
                Marks.useForTest(null);
                SharedMap.playersForTest(List.of());
                MinimapSettings.on(false);
            });
        }
        System.out.println("[MinimapTest] Minimap and world markers drawn");
    }
}
