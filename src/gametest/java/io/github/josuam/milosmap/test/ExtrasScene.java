package io.github.josuam.milosmap.test;

import io.github.josuam.milosmap.MapScreen;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.minimap.MinimapSettings;
import io.github.josuam.milosmap.radar.RadarSettings;
import java.nio.file.Files;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** Gedrehte Minimap mit Gitter, Schleim-Chunks und Zeilen darunter; eigene Wegpunkte und Todespunkte. */
final class ExtrasScene {
    private ExtrasScene() {}

    static void run(ClientGameTestContext ctx) {
        ctx.getInput().resizeWindow(1600, 900);
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("execute as @p at @s run fill ~-30 ~-1 ~-30 ~30 ~-1 ~30 minecraft:grass_block");
            server.runCommand("execute as @p at @s run fill ~-2 ~-1 ~-20 ~2 ~-1 ~-6 minecraft:red_concrete");
            server.runCommand("execute as @p at @s run tp @s ~ ~ ~ 90 10");
            ctx.runOnClient(mc -> {
                Settings.enabled = true;
                Settings.view = true;
                Settings.mini = false;
                Settings.save();
                MinimapSettings.reset();
                MinimapSettings.size(200);
                MinimapSettings.zoomStep(6);
                RadarSettings.on(false);
                MinimapSettings.rotate(true);
                MinimapSettings.grid(true);
                MinimapSettings.slime(true);
                MinimapSettings.biome(true);
                MinimapSettings.light(true);
                MinimapSettings.clock(true);
            });
            ctx.waitFor(mc -> MilosMapClient.scannedChunks() >= 20, 1200);
            ctx.waitTicks(100);
            command(ctx, "map point add Haus");
            ctx.waitTicks(5);
            server.runCommand("execute as @p at @s run tp @s ~6 ~ ~4 90 10");
            command(ctx, "map point");
            ctx.waitTicks(40);
            ctx.takeScreenshot("extras-minimap");
            ctx.runOnClient(mc -> MinimapSettings.on(false));
            ctx.waitTicks(5);
            ctx.takeScreenshot("extras-welt");
            ctx.runOnClient(mc -> MinimapSettings.on(true));
            ctx.setScreen(() -> new MapScreen());
            ctx.waitTicks(60);
            ctx.takeScreenshot("extras-karte");
            ctx.setScreen(() -> null);

            server.runCommand("gamemode survival @a");
            server.runCommand("kill @a");
            ctx.waitTicks(40);
            ctx.takeScreenshot("extras-tod");
            var file = ctx.computeOnClient(mc -> MilosMapClient.store().root().resolve("own-points.json"));
            try {
                String saved = Files.readString(file);
                if (!saved.contains("Haus") || !saved.contains("\"death\":true")) throw new AssertionError("Own points: " + saved);
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
            ctx.runOnClient(mc -> {
                mc.player.respawn();
                mc.setScreenAndShow(null);
                MinimapSettings.reset();
                RadarSettings.on(true);
            });
        }
    }

    private static void command(ClientGameTestContext ctx, String words) {
        ctx.runOnClient(mc -> mc.player.connection.sendCommand(words));
    }
}
