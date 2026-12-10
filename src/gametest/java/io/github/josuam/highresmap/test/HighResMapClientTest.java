package io.github.josuam.highresmap.test;

import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SettingsScreen;
import io.github.josuam.highresmap.core.ImageRenderer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** Tests the mod in the real game: scan chunks, render an image, open the map. */
public class HighResMapClientTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext ctx) {
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            var server = world.getServer();
            // A small scene: sand patch, pond, brick house, tree made of wood and leaves.
            server.runCommand("execute as @p at @s run fill ~-14 ~-1 ~-14 ~14 ~-1 ~14 minecraft:grass_block");
            server.runCommand("execute as @p at @s run fill ~-12 ~-1 ~3 ~-4 ~-1 ~11 minecraft:sand");
            server.runCommand("execute as @p at @s run fill ~-11 ~-4 ~4 ~-5 ~-1 ~10 minecraft:water");
            server.runCommand("execute as @p at @s run fill ~3 ~ ~-10 ~10 ~5 ~-4 minecraft:bricks hollow");
            server.runCommand("execute as @p at @s run fill ~4 ~6 ~-9 ~9 ~6 ~-5 minecraft:spruce_planks");
            server.runCommand("execute as @p at @s run fill ~-9 ~ ~-9 ~-9 ~5 ~-9 minecraft:oak_log");
            server.runCommand("execute as @p at @s run fill ~-11 ~4 ~-11 ~-7 ~7 ~-7 minecraft:oak_leaves");
            server.runCommand("execute as @p at @s run fill ~-2 ~ ~-2 ~2 ~ ~2 minecraft:poppy");
            // Slabs, stairs and carpets have their top face away from the block edge.
            server.runCommand("execute as @p at @s run fill ~5 ~ ~4 ~12 ~ ~4 minecraft:oak_slab");
            server.runCommand("execute as @p at @s run fill ~5 ~ ~6 ~12 ~ ~6 minecraft:stone_brick_stairs");
            server.runCommand("execute as @p at @s run fill ~5 ~ ~8 ~12 ~ ~8 minecraft:red_carpet");
            server.runCommand("execute as @p at @s run fill ~5 ~ ~10 ~12 ~ ~10 minecraft:snow");
            ctx.waitTicks(40);
            ctx.waitFor(mc -> HighResMapClient.scannedChunks() >= 20, 1200);
            ctx.waitTicks(80);

            int[] pos = ctx.computeOnClient(mc -> new int[] {(int) Math.floor(mc.player.getX()), (int) Math.floor(mc.player.getZ())});
            System.out.println("[MapTest] Player at " + pos[0] + " " + pos[1] + ", chunks scanned: " + HighResMapClient.scannedChunks());

            String palette;
            try {
                palette = Files.readString(HighResMapClient.store().root().resolve("palette.txt"));
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            for (String expected : new String[] {"poppy", "oak_slab", "stone_brick_stairs", "red_carpet", "water", "bricks"}) {
                if (!palette.contains(expected)) throw new AssertionError("Not in the palette: " + expected + "\n" + palette);
            }
            MapScreen.setSelection(pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20);
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(60);
            ctx.takeScreenshot("map-overview");

            ctx.runOnClient(mc -> HighResMapClient.startRender(new ImageRenderer.Request(pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 16, 40)));
            ctx.waitFor(mc -> HighResMapClient.lastExport != null || (!HighResMapClient.rendering && HighResMapClient.renderFailed), 1200);
            Path image = HighResMapClient.lastExport;
            if (image == null || !Files.isRegularFile(image)) throw new AssertionError("No image created: " + HighResMapClient.renderStatus.getString());
            System.out.println("[MapTest] Image: " + image.toAbsolutePath());
            try {
                var bi = ImageIO.read(image.toFile());
                if (bi.getWidth() != 41 * 16 || bi.getHeight() != 41 * 16) throw new AssertionError("Wrong image size " + bi.getWidth() + "x" + bi.getHeight());
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            // Long shadows (2.5×) at another resolution, so the file is not overwritten.
            Settings.shadowLength = 250;
            HighResMapClient.lastExport = null;
            ctx.runOnClient(mc -> HighResMapClient.startRender(new ImageRenderer.Request(pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 8, Settings.shadowStrength, Settings.shadowLength)));
            ctx.waitFor(mc -> HighResMapClient.lastExport != null, 1200);
            System.out.println("[MapTest] Long-shadow image: " + HighResMapClient.lastExport);
            Settings.shadowLength = 100;
            // Edge cases: 1×1 block, rectangle across tile borders (x = 511/512, z = -1/0), swapped corners, negative coordinates.
            checkRender(ctx, new ImageRenderer.Request(pos[0], pos[1], pos[0], pos[1], 4, 40), 4, 4);
            checkRender(ctx, new ImageRenderer.Request(508, 3, 515, -4, 2, 40), 16, 16);
            checkRender(ctx, new ImageRenderer.Request(-3, -3, 3, 3, 1, 100), 7, 7);
            if (ImageRenderer.check(new ImageRenderer.Request(Integer.MIN_VALUE, 0, Integer.MAX_VALUE, 0, 16, 40)) == null)
                throw new AssertionError("A huge area was not rejected");
            // Dimension change: scan the Nether and come back; the mod must not stumble.
            String before = ctx.computeOnClient(mc -> HighResMapClient.dimension());
            world.getServer().runCommand("execute as @p in minecraft:the_nether run tp @s 0 100 0");
            ctx.waitFor(mc -> HighResMapClient.dimension().contains("nether"), 600);
            long scannedBefore = HighResMapClient.scannedChunks();
            ctx.waitFor(mc -> HighResMapClient.scannedChunks() > scannedBefore + 3, 1200);
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(40);
            ctx.takeScreenshot("map-nether");
            ctx.setScreen(() -> null);
            world.getServer().runCommand("execute as @p in minecraft:overworld run tp @s " + pos[0] + " 100 " + pos[1]);
            ctx.waitFor(mc -> HighResMapClient.dimension().equals(before), 600);
            ctx.setScreen(() -> new SettingsScreen(null));
            ctx.waitTicks(20);
            ctx.takeScreenshot("settings");
            ctx.setScreen(() -> null);
        }
    }

    private static void checkRender(ClientGameTestContext ctx, ImageRenderer.Request request, int expectedWidth, int expectedHeight) {
        HighResMapClient.lastExport = null;
        HighResMapClient.renderFailed = false;
        ctx.runOnClient(mc -> HighResMapClient.startRender(request));
        ctx.waitFor(mc -> HighResMapClient.lastExport != null || HighResMapClient.renderFailed, 1200);
        Path image = HighResMapClient.lastExport;
        if (image == null) throw new AssertionError("No image: " + HighResMapClient.renderStatus.getString());
        try {
            var bi = ImageIO.read(image.toFile());
            if (bi.getWidth() != expectedWidth || bi.getHeight() != expectedHeight)
                throw new AssertionError("Wrong image size " + bi.getWidth() + "x" + bi.getHeight() + ", expected " + expectedWidth + "x" + expectedHeight);
            // The PNG must end exactly with IEND (no duplicate ending).
            byte[] bytes = Files.readAllBytes(image);
            int n = bytes.length;
            if (!(bytes[n - 8] == 'I' && bytes[n - 7] == 'E' && bytes[n - 6] == 'N' && bytes[n - 5] == 'D')) throw new AssertionError("PNG does not end with IEND: " + image);
            if (Files.exists(image.resolveSibling(image.getFileName() + ".tmp"))) throw new AssertionError("Half-written file left over");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
