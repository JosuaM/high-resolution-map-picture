package io.github.josuam.highresmap.test;

import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import java.util.Random;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/**
 * Vorher-/Nachher-Bilder der Beleuchtung: Wald, Hügel mit Steingrube und Wasser, ein Haus. Fotografiert dieselben Ausschnitte
 * ohne und mit Licht. Aufruf: {@code ./gradlew runClientGameTest -Poptik}.
 */
final class OptikScene {
    static void run(ClientGameTestContext ctx) {
        ctx.getInput().resizeWindow(1920, 1080);
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            ctx.setScreen(() -> null);
            ctx.waitTicks(40);
            ctx.runOnClient(mc -> { Settings.enabled = true; Settings.view = true; Settings.save(); });
            ctx.waitFor(mc -> HighResMapClient.store() != null && HighResMapClient.scannedChunks() > 50, 2400);
            ctx.waitTicks(100);
            int[] p = ctx.computeOnClient(mc -> new int[] {mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ()});
            java.util.function.Consumer<String> run = command -> world.getServer().runCommand("execute as @p at @s run " + command);
            // Ein Hügel aus Stein mit Grasdecke in Stufen, darin eine Grube mit Wasser (wie auf dem Bild des Nutzers).
            int[][] steps = {{8, -46, 40, -18, 2}, {12, -43, 36, -21, 4}, {15, -40, 33, -24, 6}};
            for (int[] s : steps) fill(run, s[0], 0, s[1], s[2], s[4] - 1, s[3], "stone");
            for (int[] s : steps) fill(run, s[0], s[4] - 1, s[1], s[2], s[4] - 1, s[3], "grass_block");
            fill(run, 19, 0, -38, 30, 6, -28, "air");
            fill(run, 17, 2, -35, 20, 6, -29, "air");
            fill(run, 19, 0, -38, 30, 0, -28, "stone");
            fill(run, 22, 1, -37, 26, 3, -36, "andesite");
            fill(run, 25, 0, -31, 30, 0, -28, "water");
            // Ein Haus mit Dach in zwei Höhen.
            fill(run, -44, 0, 6, -34, 3, 14, "bricks");
            fill(run, -44, 4, 6, -34, 4, 14, "spruce_planks");
            fill(run, -42, 5, 8, -36, 5, 12, "dark_oak_planks");
            // Wald: dichte Gruppen und einzelne Bäume, verschieden hoch.
            Random random = new Random(3);
            String[] kinds = {"oak", "oak", "birch", "fancy_oak", "dark_oak", "spruce"};
            for (int z = -34; z <= 34; z += 7) {
                for (int x = -56; x <= 56; x += 7) {
                    boolean clearing = x > 4 && x < 46 && z < -10 || x > -50 && x < -28 && z > 0 && z < 20 || Math.abs(x) < 8 && Math.abs(z) < 8;
                    if (clearing || random.nextInt(10) < 3) continue;
                    run.accept("place feature minecraft:" + kinds[random.nextInt(kinds.length)] + " ~" + (x + random.nextInt(4) - 2) + " ~ ~"
                            + (z + random.nextInt(4) - 2));
                }
            }
            for (int i = 0; i < 260; i++) {
                run.accept("setblock ~" + (random.nextInt(110) - 55) + " ~ ~" + (random.nextInt(70) - 35) + " minecraft:"
                        + (i % 3 == 0 ? "poppy" : "short_grass") + " keep");
            }
            ctx.waitTicks(200);
            // Der Spielerkopf soll nicht mitten im Bild stehen.
            world.getServer().runCommand("tp @p " + (p[0] - 70) + " " + p[1] + " " + (p[2] + 45));
            ctx.waitTicks(100);
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(5);
            double scale = ctx.computeOnClient(mc -> (double) mc.getWindow().getGuiScale());
            for (boolean light : new boolean[] {false, true}) {
                ctx.runOnClient(mc -> Settings.lighting = light);
                String name = light ? "mit-licht" : "ohne-licht";
                shot(ctx, "optik-nah-" + name, 16 / scale, p[0] + 6, p[2] - 17);
                shot(ctx, "optik-grube-" + name, 48 / scale, p[0] + 24, p[2] - 32);
                shot(ctx, "optik-mittel-" + name, 4 / scale, p[0] + 6, p[2] - 17);
                shot(ctx, "optik-weit-" + name, 0.36, p[0] + 6, p[2] - 17);
            }
        }
    }

    private static void fill(java.util.function.Consumer<String> run, int x1, int y1, int z1, int x2, int y2, int z2, String block) {
        run.accept("fill ~" + x1 + " ~" + y1 + " ~" + z1 + " ~" + x2 + " ~" + y2 + " ~" + z2 + " minecraft:" + block);
    }

    private static void shot(ClientGameTestContext ctx, String name, double zoom, double x, double z) {
        ctx.runOnClient(mc -> MapScreen.lookAt(x, z, zoom));
        ctx.waitTicks(80);
        ctx.takeScreenshot(name);
    }
}
