package io.github.josuam.milosmap.test;

import io.github.josuam.milosmap.MapScreen;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.SharedMap;
import io.github.josuam.milosmap.share.ChangeWatcher;
import io.github.josuam.milosmap.share.ShareConfig;
import io.github.josuam.milosmap.share.ShareClient;
import io.github.josuam.milosmap.share.PictureExport;
import io.github.josuam.milosmap.share.ShareScreen;
import io.github.josuam.milosmap.share.core.Sender;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * Plays in the real game: places blocks and checks what the mod notices. Without -PmapShareLine the map server is a port
 * nobody listens on, so the columns pile up and can be counted; with it they really go to that test map.
 */
public class ShareClientTest implements FabricClientGameTest {
    /** ./gradlew runClientGameTest -PexportPictures=<file>: writes the pictures of all blocks of the game (see PictureExport). */
    private static void exportPictures(ClientGameTestContext ctx, Path file) {
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            ctx.waitTicks(20);
            int count = ctx.computeOnClient(mc -> {
                try {
                    return PictureExport.run(mc, file);
                } catch (IOException e) {
                    throw new AssertionError("Cannot write the pictures: " + e);
                }
            });
            System.out.println("[MapShareTest] Block pictures written: " + count);
            if (count < 500) throw new AssertionError("Far too few block pictures: " + count);
        }
    }

    private static final int X = 8512, Y = 120, Z = -18240;

    @Override
    public void runTest(ClientGameTestContext ctx) {
        if (System.getProperty("milosmap.nurStats") != null) return;
        String export = System.getProperty("milosmap.exportPictures");
        if (export != null) {
            exportPictures(ctx, Path.of(export));
            return;
        }
        // Die einzelnen Szenen laufen statt des normalen Tests (MilosMapClientTest), nicht davor.
        for (String scene : new String[] {"optik", "bedienung", "funktionen", "notizen", "zoom", "tempo"}) {
            if (System.getProperty("milosmap." + scene) != null) return;
        }
        String file = System.getProperty("milosmap.lineFile");
        if (file != null && System.getProperty("milosmap.e2e") != null) {
            if (System.getProperty("milosmap.hoehlen") != null) CaveScene.run(ctx, Path.of(file));
            else if (System.getProperty("milosmap.waypoints") != null) WaypointScene.run(ctx, Path.of(file));
            else if (System.getProperty("milosmap.m5") != null) PostScene.run(ctx, Path.of(file));
            else if (System.getProperty("milosmap.m6") != null) TaskScene.run(ctx, Path.of(file));
            else if (System.getProperty("milosmap.m8") != null) TrailScene.run(ctx, Path.of(file));
            else if (System.getProperty("milosmap.m9") != null) ClosedMapScene.run(ctx, Path.of(file));
            else if ("verwaltung".equals(System.getenv("MILOSMAP_SZENE"))) VerwaltungScene.run(ctx, Path.of(file));
            else E2eScene.run(ctx, Path.of(file));
            return;
        }
        String line;
        try {
            line = file == null ? "http://127.0.0.1:9/probe/#nobody-listens-here" : Files.readString(Path.of(file)).trim();
        } catch (IOException e) {
            throw new AssertionError("Cannot read the line file");
        }
        boolean live = file != null;
        // Single blocks are counted first; comparing the surroundings with the map would send whole chunks in between.
        ShareClient.comparing(false);
        ShareClient.keeping(false);
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("forceload add " + (X - 32) + " " + (Z - 32) + " " + (X + 32) + " " + (Z + 32));
            server.runCommand("tp @a " + X + " " + (Y + 30) + " " + Z + " 0 90");
            ctx.waitTicks(100);
            server.runCommand(fill(-24, 0, -24, 23, 0, 23, "grass_block"));
            server.runCommand(fill(-3, 1, 20, 3, 1, 22, "stone"));
            server.runCommand("tp @a " + X + " " + (Y + 3) + " " + (Z + 21) + " 180 35");
            ctx.waitTicks(100);

            if (live && System.getProperty("milosmap.mapOnly") != null) {
                ShareClient.comparing(true);
                ctx.runOnClient(mc -> ShareClient.share(true, line));
                ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED, 1200);
                ctx.waitTicks(400);
                sharedMap(ctx);
                return;
            }

            // Typed into the chat like a player does it: the chat closes itself after sending, the screen has to survive that.
            ctx.getInput().pressKey(options -> options.keyCommand);
            ctx.waitTicks(10);
            ctx.getInput().typeChars("map connect");
            ctx.waitTicks(10);
            ctx.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN);
            ctx.waitTicks(20);
            ctx.takeScreenshot("share-0-command");
            ctx.waitForScreen(ShareScreen.class);
            ctx.setScreen(() -> null);
            ctx.waitTicks(5);

            // What the map server would say: this world belongs to the map, in one area around the test field.
            ctx.waitFor(mc -> ShareClient.currentWorld() != null, 600);
            String id = ctx.computeOnClient(mc -> ShareClient.currentWorld());
            System.out.println("[MapShareTest] This world: " + id);
            ctx.runOnClient(mc -> ShareClient.useWorlds(worlds(id)));

            ShareScreen[] screen = new ShareScreen[1];
            ctx.setScreen(() -> screen[0] = new ShareScreen());
            ctx.waitTicks(10);
            ctx.runOnClient(mc -> screen[0].flip());
            expect(!ShareConfig.enabled, "switched on without a line");
            ctx.waitTicks(5);
            ctx.takeScreenshot("share-1-no-line");
            // A new line forgets the areas of the old one; in the game the map server is asked, here they are handed over again.
            ctx.runOnClient(mc -> screen[0].paste(line));
            ctx.waitTicks(5);
            ctx.takeScreenshot("share-2-pasted");
            ctx.runOnClient(mc -> {
                screen[0].flip();
                if (!live) ShareClient.useWorlds(worlds(id));
            });
            expect(ShareConfig.enabled, "the switch did not switch on");
            ctx.waitFor(mc -> ShareClient.state() == (live ? Sender.State.CONNECTED : Sender.State.UNREACHABLE), 1200);
            expect(ShareClient.waiting() == 0 && ShareClient.sentColumns() == 0, "something was collected before any block changed");

            // One block on the surface: exactly one column.
            server.runCommand(set(0, 1, 0, "gold_block"));
            if (live) {
                ctx.waitFor(mc -> ShareClient.sentColumns() == 1, 600);
                System.out.println("[MapShareTest] One block: " + ShareClient.lastMillis() + " ms from the change to the map server's answer");
            } else {
                ctx.waitFor(mc -> ShareClient.waiting() == 1, 600);
            }
            ctx.waitTicks(60);
            int afterOne = count(live);
            expect(afterOne == 1, "one placed block gave " + afterOne + " columns");

            // Outside the area nothing is noticed.
            server.runCommand("forceload add " + (X + 72) + " " + Z + " " + (X + 80) + " " + (Z + 8));
            ctx.waitTicks(40);
            server.runCommand(fill(72, 1, 0, 78, 1, 6, "gold_block"));
            ctx.waitTicks(100);
            expect(count(live) == afterOne, "something outside the area was noticed (" + count(live) + " columns)");

            // Below the grass nothing is visible from above: nothing may be noticed.
            server.runCommand(fill(-6, -12, -6, 6, -6, 6, "diamond_block"));
            server.runCommand(fill(-4, -10, -4, 4, -8, 4, "air"));
            ctx.waitTicks(100);
            expect(count(live) == afterOne, "digging underground was noticed (" + count(live) + " columns)");

            // Taking the block away again is a change too.
            if (!live) {
                server.runCommand(set(5, 1, 5, "poppy"));
                ctx.waitFor(mc -> ShareClient.waiting() == 2, 600);
                server.runCommand(set(5, 1, 5, "air"));
                ctx.waitTicks(40);
                expect(ShareClient.waiting() == 2, "a changed column waits twice");
            }

            // Something to look at on the map: red field, gold square, water, a lantern of glowstone.
            server.runCommand(fill(-16, 1, -16, 15, 1, -13, "red_wool"));
            server.runCommand(fill(-16, 1, 12, 15, 1, 15, "red_wool"));
            server.runCommand(fill(-16, 1, -12, -13, 1, 11, "red_wool"));
            server.runCommand(fill(12, 1, -12, 15, 1, 11, "red_wool"));
            server.runCommand(fill(-6, 1, -6, 5, 1, 5, "gold_block"));
            server.runCommand(fill(-1, 2, -1, 0, 4, 0, "lapis_block"));
            server.runCommand(fill(7, 0, -4, 10, 0, 3, "water"));
            server.runCommand(fill(-11, 1, -4, -8, 1, 3, "oak_slab"));
            int before = count(live);
            ctx.waitFor(mc -> count(live) > before + 500, 1200);
            ctx.waitTicks(120);
            System.out.println("[MapShareTest] Columns " + (live ? "sent" : "waiting") + " after the picture: " + count(live));
            if (live) {
                expect(ShareClient.waiting() == 0, "columns were left unsent");
                // One more single block, now that everything is warm: this is the time that counts.
                int sent = ShareClient.sentColumns();
                server.runCommand(set(0, 5, 0, "emerald_block"));
                ctx.waitFor(mc -> ShareClient.sentColumns() > sent, 600);
                System.out.println("[MapShareTest] One block, warm: " + ShareClient.lastMillis() + " ms from the change to the map server's answer");
            }
            ctx.setScreen(() -> screen[0] = new ShareScreen());
            ctx.waitTicks(10);
            ctx.takeScreenshot("share-3-on");

            if (live) sharedMap(ctx);

            if (live) {
                // With an empty test map the surroundings go to it by themselves, once.
                int had = count(true);
                ctx.runOnClient(mc -> ShareClient.comparing(true));
                ctx.waitFor(mc -> count(true) > had + 2000, 2400);
                // While the surroundings are still being caught up, what the player does goes out at once.
                long lastBefore = ShareClient.lastMillis();
                server.runCommand(set(2, 1, 2, "diamond_block"));
                ctx.waitFor(mc -> ShareClient.lastMillis() != lastBefore, 200);
                System.out.println("[MapShareTest] One block while catching up: " + ShareClient.lastMillis() + " ms from the change to the map server's answer");
                expect(ShareClient.lastMillis() < 2000, "a placed block waited behind the surroundings (" + ShareClient.lastMillis() + " ms)");
                ctx.waitTicks(900);
                int settled = count(true);
                ctx.waitTicks(300);
                System.out.println("[MapShareTest] Surroundings: " + (settled - had) + " columns by themselves, then " + (count(true) - settled) + " more");
                expect(count(true) - settled < 256, "the surroundings are sent again and again");

                // Built while sharing was off: found afterwards, and only there.
                ctx.runOnClient(mc -> screen[0].flip());
                server.runCommand(fill(-20, 1, 6, -18, 1, 8, "hay_block"));
                ctx.waitTicks(60);
                ctx.runOnClient(mc -> screen[0].flip());
                ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED && count(true) >= 256, 2400);
                ctx.waitTicks(400);
                System.out.println("[MapShareTest] Built while sharing was off: " + count(true) + " columns sent by themselves");
                expect(count(true) <= 4 * 256, "more than the changed chunks was sent");

                // Only flown past: gone again before the map server was even asked, and still sent. The test map takes the
                // test field only, so whatever goes out while the player is far away is from the chunks left behind.
                ctx.runOnClient(mc -> screen[0].flip());
                server.runCommand("forceload remove all");
                server.runCommand(fill(16, 1, 16, 22, 1, 22, "diamond_block"));
                ctx.waitTicks(60);
                ctx.runOnClient(mc -> screen[0].flip());
                ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED, 1200);
                ctx.waitTicks(20);
                // (A single block may change by itself meanwhile and go out live.)
                expect(count(true) < 64, "sent before the player was gone, the test says nothing (" + count(true) + " columns)");
                server.runCommand("tp @a " + (X + 4000) + " " + (Y + 30) + " " + Z + " 0 90");
                ctx.waitFor(mc -> mc.level.getChunkSource().getChunk((X + 16) >> 4, (Z + 16) >> 4, ChunkStatus.FULL, false) == null, 1200);
                System.out.println("[MapShareTest] Flown past, gone: " + ctx.computeOnClient(mc -> count(true) + " columns sent, " + ShareClient.chunksWaiting() + " chunk(s) waiting"));
                ctx.waitFor(mc -> count(true) >= 256 && ShareClient.chunksWaiting() == 0, 2400);
                System.out.println("[MapShareTest] Flown past: " + count(true) + " columns sent after the chunks were gone");
                expect(count(true) <= 4 * 256, "more than the changed chunks was sent");
                server.runCommand("tp @a " + X + " " + (Y + 3) + " " + (Z + 21) + " 180 35");
                ctx.waitTicks(100);
                ctx.runOnClient(mc -> ShareClient.comparing(false));

                String wrong = line.substring(0, line.indexOf('#') + 1) + "this-key-is-wrong";
                ctx.runOnClient(mc -> screen[0].flip());
                ctx.runOnClient(mc -> screen[0].paste(wrong));
                ctx.runOnClient(mc -> screen[0].flip());
                ctx.waitFor(mc -> ShareClient.state() == Sender.State.WRONG_KEY, 600);
                ctx.waitTicks(10);
                ctx.takeScreenshot("share-4-wrong-key");
            }

            if (!live) {
                // What the game draws in its own way is on the map too, and water stays water.
                ctx.runOnClient(mc -> {
                    seen(mc, Blocks.CHEST, "1:minecraft:chest");
                    seen(mc, Blocks.SHULKER_BOX, "1:minecraft:shulker_box");
                    seen(mc, Blocks.DECORATED_POT, "1:minecraft:decorated_pot");
                    seen(mc, Blocks.END_PORTAL, "1:minecraft:end_portal");
                    seen(mc, Blocks.BUBBLE_COLUMN, "2:minecraft:water");
                    // Growth is a look of its own.
                    BlockState sown = Blocks.WHEAT.defaultBlockState();
                    String ripe = PictureExport.seenAs(mc, sown.setValue(CropBlock.AGE, 7));
                    expect(!Objects.equals(ripe, PictureExport.seenAs(mc, sown)) && ripe.contains("minecraft:wheat/v-"), "ripe wheat is seen as " + ripe);
                    seen(mc, Blocks.BARRIER, null);
                    seen(mc, Blocks.LIGHT, null);
                    seen(mc, Blocks.STRUCTURE_VOID, null);
                });
                int had = count(false);
                server.runCommand(set(20, 1, 0, "chest"));
                ctx.waitFor(mc -> count(false) == had + 1, 600);

                // To the Nether and back: the connection stays, and nothing that waits gets lost.
                int held = count(false);
                server.runCommand("execute as @a in minecraft:the_nether run tp @s 0 100 0");
                ctx.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.NETHER, 1200);
                ctx.waitTicks(100);
                server.runCommand("execute as @a in minecraft:overworld run tp @s " + X + " " + (Y + 3) + " " + (Z + 21) + " 180 35");
                ctx.waitFor(mc -> mc.level != null && mc.level.dimension() == Level.OVERWORLD, 1200);
                for (int i = 0; i < 100; i++) {
                    ctx.waitTicks(1);
                    expect(ShareClient.state() != null && count(false) >= held, "back from the Nether the connection was torn down (" + count(false) + " of " + held + " columns)");
                }
                server.runCommand(set(19, 1, 0, "gold_block"));
                ctx.waitFor(mc -> count(false) > held, 1200);
            }

            // The same server, but a world that is not on the list (a lobby): nothing is noticed, and it goes on when the list allows it.
            if (!live) {
                ctx.runOnClient(mc -> ShareClient.useWorlds(worlds("another-world")));
                ctx.waitTicks(10);
                expect(ShareClient.state() == null && ShareClient.waiting() == 0, "still running in another world");
                server.runCommand(set(-18, 1, -18, "gold_block"));
                ctx.waitTicks(80);
                expect(ShareClient.waiting() == 0, "something was collected in another world");
                ctx.setScreen(() -> screen[0] = new ShareScreen());
                ctx.waitTicks(10);
                ctx.takeScreenshot("share-4-other-world");
                ctx.runOnClient(mc -> ShareClient.useWorlds(worlds(id)));
                ctx.waitFor(mc -> ShareClient.state() == Sender.State.UNREACHABLE, 1200);
            }

            // Switched off: nothing is noticed.
            ctx.runOnClient(mc -> screen[0].flip());
            expect(!ShareConfig.enabled, "the switch did not switch off");
            server.runCommand(set(-20, 1, -20, "gold_block"));
            ctx.waitTicks(80);
            expect(ShareClient.waiting() == 0 && ShareClient.state() == null, "something was collected while off");

            if (!live) cave(ctx, world);

            // /map reset, typed into the chat: line and areas are gone.
            ctx.setScreen(() -> null);
            ctx.waitTicks(5);
            ctx.getInput().pressKey(options -> options.keyCommand);
            ctx.waitTicks(10);
            ctx.getInput().typeChars("map reset");
            ctx.waitTicks(10);
            ctx.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN);
            ctx.waitTicks(20);
            expect(ShareConfig.line.isEmpty() && ShareConfig.worlds.isEmpty() && !ShareConfig.enabled && ShareConfig.position, "/map reset left something behind, or the position stayed off");
            System.out.println("[MapShareTest] all good");
        } finally {
            // The line holds a key: it does not stay behind in the test's game folder.
            ShareConfig.line = "";
            ShareConfig.enabled = false;
            ShareConfig.save();
        }
    }

    /**
     * The map in the game with the shared map of the server: the test field as it was just sent, and a place far away that
     * this player has never been to (it has to come from the base map of the test server).
     */
    private static void sharedMap(ClientGameTestContext ctx) {
        ctx.setScreen(() -> null);
        ctx.runOnClient(mc -> Settings.view = true);
        ctx.waitTicks(60);
        look(ctx, X, Z, 0.7, "share-map-field");
        look(ctx, X, Z, 8, "share-map-field-near");
        look(ctx, 5300, -21300, 0.7, "share-map-far-away");
        look(ctx, 5300, -21300, 6, "share-map-far-away-near");
        ctx.setScreen(() -> null);
        ctx.waitTicks(5);
    }

    private static void look(ClientGameTestContext ctx, double x, double z, double zoom, String shot) {
        ctx.setScreen(() -> null);
        ctx.waitTicks(2);
        ctx.runOnClient(mc -> MapScreen.lookAt(x, z, zoom));
        ctx.setScreen(MapScreen::new);
        ctx.waitFor(mc -> SharedMap.live(), 900);
        ctx.waitTicks(300);
        ctx.takeScreenshot(shot);
    }

    /** A cave area: rock over a cave is taken off, roofs of buildings and open ground stay. */
    private static void cave(ClientGameTestContext ctx, TestSingleplayerContext world) {
        var server = world.getServer();
        server.runCommand("tp @a " + X + " " + (Y + 40) + " " + Z + " 0 90");
        server.runCommand(fill(-20, 1, -20, 20, 40, 20, "air"));
        // Four columns on the grass: rock over a cave, a house in a cave, a house under the open sky, nothing but rock.
        server.runCommand(fill(-10, 10, 0, -10, 12, 0, "stone"));
        server.runCommand(fill(-6, 20, 0, -6, 22, 0, "stone"));
        server.runCommand(set(-6, 6, 0, "oak_planks"));
        server.runCommand(set(-2, 8, 0, "oak_planks"));
        server.runCommand(fill(2, 1, 0, 2, 12, 0, "stone"));
        ctx.waitTicks(60);
        caveAt(ctx, -10, 30, 9, "rock over a cave");
        caveAt(ctx, -6, 30, 19, "a house in a cave");
        caveAt(ctx, -6, 15, 15, "a house in a cave, cut below the ceiling");
        caveAt(ctx, -2, 30, 8, "a house under the open sky");
        caveAt(ctx, 2, 30, 12, "nothing but rock");
    }

    private static void caveAt(ClientGameTestContext ctx, int x, int high, int expected, String what) {
        int got = ctx.computeOnClient(mc -> ChangeWatcher.caveTop(mc.level.getChunk((X + x) >> 4, Z >> 4), X + x, Z, Y - 2, Y + high)) - Y;
        expect(got == expected, what + ": looked at from " + got + " instead of " + expected);
        System.out.println("[MapShareTest] Cave, " + what + ": " + got);
    }

    /** The answer of a map server that takes one area around the test field from the given world. */
    private static String worlds(String id) {
        return "{\"welten\":[{\"name\":\"Test\",\"kennung\":\"" + id + "\",\"adressen\":[],\"gebiete\":[{\"name\":\"Testfeld\",\"dim\":\"overworld\",\"x1\":"
                + (X - 64) + ",\"z1\":" + (Z - 64) + ",\"x2\":" + (X + 63) + ",\"z2\":" + (Z + 63) + "}]}]}";
    }

    private static void seen(Minecraft mc, Block block, String expected) {
        String got = PictureExport.seenAs(mc, block.defaultBlockState());
        expect(Objects.equals(got, expected), block + " is seen as " + got + " instead of " + expected);
    }

    private static int count(boolean live) {
        return live ? ShareClient.sentColumns() : ShareClient.waiting();
    }

    private static String set(int x, int y, int z, String block) {
        return "setblock " + (X + x) + " " + (Y + y) + " " + (Z + z) + " minecraft:" + block;
    }

    private static String fill(int x1, int y1, int z1, int x2, int y2, int z2, String block) {
        return "fill " + (X + x1) + " " + (Y + y1) + " " + (Z + z1) + " " + (X + x2) + " " + (Y + y2) + " " + (Z + z2) + " minecraft:" + block;
    }

    private static void expect(boolean good, String otherwise) {
        if (!good) throw new AssertionError(otherwise);
    }
}
