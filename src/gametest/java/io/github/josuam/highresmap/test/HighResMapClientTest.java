package io.github.josuam.highresmap.test;

import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.XaeroTables;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SettingsScreen;
import io.github.josuam.highresmap.ErrorsScreen;
import io.github.josuam.highresmap.KeyMemory;
import io.github.josuam.highresmap.AreasScreen;
import io.github.josuam.highresmap.GalleryScreen;
import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.Region;
import io.github.josuam.highresmap.core.Textures;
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
            server.runCommand("execute as @p at @s run fill ~6 ~-1 ~12 ~13 ~-1 ~14 minecraft:stone");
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
            // Plants and other things that are not full blocks are drawn as seen from above.
            server.runCommand("execute as @p at @s run fill ~-12 ~ ~-4 ~-5 ~ ~-3 minecraft:short_grass");
            server.runCommand("execute as @p at @s run fill ~-12 ~ ~-6 ~-5 ~ ~-6 minecraft:dandelion");
            server.runCommand("execute as @p at @s run fill ~-12 ~ ~-2 ~-5 ~ ~-2 minecraft:oak_fence");
            server.runCommand("execute as @p at @s run fill ~-12 ~ ~0 ~-5 ~ ~0 minecraft:torch");
            server.runCommand("execute as @p at @s run fill ~-12 ~-1 ~1 ~-5 ~-1 ~1 minecraft:farmland[moisture=7]");
            server.runCommand("execute as @p at @s run fill ~-12 ~ ~1 ~-5 ~ ~1 minecraft:wheat[age=7]");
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
            for (String plant : new String[] {"short_grass", "poppy", "dandelion", "wheat"}) {
                if (palette.lines().noneMatch(line -> line.startsWith("generated/") && line.endsWith("minecraft:" + plant)))
                    throw new AssertionError("Not drawn from above: " + plant + "\n" + palette);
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
            // A name of your own stands in front of the file name, together with its layer.
            Settings.name = "Spawn_Overworld";
            HighResMapClient.lastExport = null;
            ctx.runOnClient(mc -> HighResMapClient.startRender(new ImageRenderer.Request(pos[0] - 16, pos[1] - 16, pos[0] + 6, pos[1] + 16, 128, 40)));
            ctx.waitFor(mc -> HighResMapClient.lastExport != null, 2400);
            String named = HighResMapClient.lastExport.getFileName().toString();
            if (!named.startsWith("Spawn_Overworld__overworld__x")) throw new AssertionError("Unexpected file name " + named);
            System.out.println("[MapTest] Named 128 px image: " + HighResMapClient.lastExport);
            Settings.selection = new int[] {pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20};
            Settings.putPreset(new Settings.Preset("Village", pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 16, "minecraft_overworld"));
            Settings.name = "";
            Settings.save();
            Settings.presets.clear();
            Settings.load();
            if (Settings.presets.size() != 1 || !Settings.presets.get(0).name().equals("Village")) throw new AssertionError("Preset not saved");
            HighResMapClient.lastExport = null;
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
            String before = ctx.computeOnClient(mc -> HighResMapClient.currentLayer());
            world.getServer().runCommand("gamemode creative @a"); // no death by the fall or in the Nether
            world.getServer().runCommand("execute as @p in minecraft:the_nether run tp @s 0 100 0");
            ctx.waitFor(mc -> HighResMapClient.currentLayer().contains("nether"), 600);
            long scannedBefore = HighResMapClient.scannedChunks();
            ctx.waitFor(mc -> HighResMapClient.scannedChunks() > scannedBefore + 3, 1200);
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(40);
            ctx.takeScreenshot("map-nether");
            var layers = ctx.computeOnClient(mc -> HighResMapClient.store().layers());
            for (String layer : new String[] {"minecraft_overworld", "minecraft_the_nether_roof", "minecraft_the_nether_y70"}) {
                if (!layers.contains(layer)) throw new AssertionError("Layer missing: " + layer + " in " + layers);
            }
            ctx.setScreen(() -> null);
            java.util.List<String> problems = new java.util.ArrayList<>();
            checkChangedColumns(problems);
            checkHeightSlider(ctx, problems);
            checkPresetsOfTwoWorlds(problems);
            checkQueueWhileWriting(problems);
            if (!problems.isEmpty()) throw new AssertionError(String.join("\n", problems));
            world.getServer().runCommand("execute as @p in minecraft:overworld run tp @s " + pos[0] + " 100 " + pos[1]);
            ctx.waitFor(mc -> HighResMapClient.currentLayer().equals(before), 600);
            checkRenderWhileLive(ctx, pos, problems);
            checkRenderCommandLayer(ctx, pos, problems);
            checkCrossSection(ctx, world, pos, problems);
            if (!problems.isEmpty()) throw new AssertionError(String.join("\n", problems));
            ctx.setScreen(() -> new SettingsScreen(null));
            ctx.waitTicks(20);
            ctx.takeScreenshot("settings");
            ctx.setScreen(() -> null);

            // Stone keeps the colour of its texture (gray pictures must not be brightened).
            try {
                int[] stone = Textures.readSquare(HighResMapClient.store().textureFile("minecraft/block/stone"), new int[1]);
                int average = Textures.averageColor(stone) & 255;
                if (average < 110 || average > 140) throw new AssertionError("Stone is too bright or dark: " + average);
                // Website coupling: an area of your own, tiles in the folder, the answer of an uploader.
                Settings.presets.clear();
                Settings.webEnabled = true;
                Settings.presets.add(new Settings.Preset("Village", pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 16, "minecraft_overworld", true, ""));
                Settings.presets.add(new Settings.Preset("Big goal", pos[0] - 100, pos[1] - 100, pos[0] + 900, pos[1] + 100, 16, "minecraft_overworld", false, ""));
                Settings.target = "Big goal";
                Settings.webLive = true;
                Settings.save();
                Path web = HighResMapClient.exportFolder().getParent().resolve("web");
                ctx.runOnClient(mc -> mc.player.connection.sendCommand("map web"));
                ctx.waitFor(mc -> !HighResMapClient.rendering && Files.isDirectory(web.resolve("outbox")), 1200);
                ctx.waitTicks(100);
                ctx.takeScreenshot("hud-live-target");
                checkOneBlockLive(ctx, world, web, pos);
                // The red walls in the world: look east into the unseen part of the target area.
                world.getServer().runCommand("execute as @p at @s run tp @s ~ ~ ~ -90 -8");
                ctx.waitTicks(100);
                ctx.takeScreenshot("world-walls");
                ctx.runOnClient(mc -> XaeroTables.writeNow(mc, mc.level, HighResMapClient.store()));
                Path tables = ctx.computeOnClient(mc -> HighResMapClient.store().root());
                try {
                    if (Files.readAllLines(tables.resolve("xaero-blocks.tsv")).size() < 10000 || Files.readAllLines(tables.resolve("xaero-tints.tsv")).size() < 500)
                        throw new AssertionError("Tables for the Xaero import are too small");
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
                Files.writeString(web.resolve("status.json"),
                        "{\"state\":\"uploading\",\"percent\":63,\"time\":" + (System.currentTimeMillis() / 1000 + 5) + "}");
                ctx.waitTicks(100);
                ctx.takeScreenshot("hud-upload-percent");
                // A failure is shown for a few seconds only; the history in the settings keeps it.
                Files.writeString(web.resolve("status.json"), "{\"state\":\"failed\",\"message\":\"Cloudflare is not reachable: network error, only part of the files arrived\",\"time\":" + (System.currentTimeMillis() / 1000) + "}");
                ctx.waitTicks(60);
                ctx.takeScreenshot("hud-failed");
                ctx.waitTicks(200);
                ctx.takeScreenshot("hud-failed-gone");
                ctx.setScreen(() -> new SettingsScreen(null));
                ctx.waitTicks(20);
                ctx.takeScreenshot("settings-with-errors");
                ctx.setScreen(() -> new ErrorsScreen(null));
                ctx.waitTicks(20);
                ctx.takeScreenshot("errors");
                ctx.setScreen(() -> null);
                // A chosen key is noted and comes back when a profile falls back to K.
                var key = ctx.computeOnClient(mc -> java.util.Arrays.stream(mc.options.keyMappings)
                        .filter(k -> k.getName().equals("key.high_resolution_map_picture.open")).findFirst().orElseThrow());
                ctx.runOnClient(mc -> { key.setKey(com.mojang.blaze3d.platform.InputConstants.getKey("key.keyboard.j")); net.minecraft.client.KeyMapping.resetMapping(); });
                ctx.waitTicks(5);
                String back = ctx.computeOnClient(mc -> {
                    key.setKey(key.getDefaultKey());
                    KeyMemory.restore(mc, key);
                    String restored = key.saveString();
                    key.setKey(key.getDefaultKey());
                    net.minecraft.client.KeyMapping.resetMapping();
                    return restored;
                });
                if (!back.equals("key.keyboard.j")) throw new AssertionError("The chosen key did not come back: " + back);
                Files.writeString(web.resolve("status.json"),
                        "{\"state\":\"done\",\"time\":" + (System.currentTimeMillis() / 1000 + 5) + ",\"tiles\":9}");
                ctx.waitTicks(100);
                ctx.setScreen(() -> new AreasScreen(null));
                ctx.waitTicks(40);
                ctx.takeScreenshot("areas");
                ctx.setScreen(() -> new GalleryScreen(null));
                ctx.waitTicks(100);
                ctx.takeScreenshot("gallery");
                ctx.setScreen(MapScreen::new);
                Settings.ageView = true;
                ctx.waitTicks(60);
                ctx.takeScreenshot("map-target-age");
                Settings.ageView = false;
                Settings.webEnabled = false;
                Settings.webLive = false;
                Settings.target = "";
                Settings.save();
                ctx.setScreen(() -> null);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
        checkLobby(ctx);
    }

    /** Two different worlds behind the same server address (an island and its lobby) get a map each. */
    private static void checkLobby(ClientGameTestContext ctx) {
        java.util.Properties island = new java.util.Properties();
        island.setProperty("level-seed", "1234");
        island.setProperty("gamemode", "creative");
        island.setProperty("force-gamemode", "true");
        java.util.Properties lobby = new java.util.Properties();
        lobby.putAll(island);
        lobby.setProperty("level-seed", "987654");
        java.util.List<String> problems = new java.util.ArrayList<>();

        Path main = visit(ctx, island);
        if (!main.getFileName().toString().startsWith("server_")) throw new AssertionError("Not recorded as a server: " + main);
        var before = tiles(main);
        if (before.isEmpty()) throw new AssertionError("Nothing was recorded on the island server");
        Path second = visit(ctx, lobby);
        if (second.equals(main)) problems.add("The lobby was recorded into the map of the island: " + second.getFileName());
        if (!tiles(main).equals(before)) problems.add("Being in the lobby changed the map of the island");
        Path back = visit(ctx, island);
        if (!back.equals(main)) problems.add("Back on the island the mod opened another map: " + back.getFileName());
        Path lobbyAgain = visit(ctx, lobby);
        if (!lobbyAgain.equals(second)) problems.add("The lobby got a new map on the second visit: " + lobbyAgain.getFileName());
        if (!problems.isEmpty()) throw new AssertionError(String.join("\n", problems));
        // Your own word wins: the lobby can be given to the normal map, and taken out of it again.
        try (var server = world(ctx, lobby).createServer(lobby)) {
            try (var connection = server.connect()) {
                connection.waitForChunksDownload();
                ctx.waitFor(mc -> HighResMapClient.store() != null, 600);
                ctx.runOnClient(mc -> mc.player.connection.sendCommand("map world main"));
                ctx.waitFor(mc -> HighResMapClient.store() != null && HighResMapClient.store().root().equals(main), 600);
                ctx.runOnClient(mc -> mc.player.connection.sendCommand("map world own"));
                ctx.waitFor(mc -> HighResMapClient.store() != null && HighResMapClient.store().root().getFileName().toString().startsWith("other_"), 600);
            }
        }
        ctx.waitTicks(100);
        System.out.println("[MapTest] Island " + main.getFileName() + ", lobby " + second.getFileName());
    }

    /** Joins a fresh server with these settings, waits until the mod has recorded something, leaves and returns the map folder. */
    private static Path visit(ClientGameTestContext ctx, java.util.Properties properties) {
        Path root;
        try (var server = world(ctx, properties).createServer(properties)) {
            try (var connection = server.connect()) {
                connection.waitForChunksDownload();
                ctx.waitFor(mc -> HighResMapClient.store() != null && HighResMapClient.scannedChunks() >= 20, 1800);
                ctx.waitTicks(100);
                root = ctx.computeOnClient(mc -> HighResMapClient.store().root());
                System.out.println("[MapTest] " + properties.getProperty("level-seed") + " -> " + root.getFileName());
            }
        }
        ctx.waitTicks(100); // the map is saved in the background after leaving
        return root;
    }

    /** The island is a normal landscape with a fixed seed, the lobby the flat world of the test harness. */
    private static net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldBuilder world(ClientGameTestContext ctx, java.util.Properties properties) {
        String seed = properties.getProperty("level-seed");
        if (!seed.equals("1234")) return ctx.worldBuilder();
        return ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(settings -> settings.setSeed(seed));
    }

    /** Name, size and time of the recorded tiles of a map. */
    private static java.util.Map<String, String> tiles(Path root) {
        java.util.Map<String, String> result = new java.util.TreeMap<>();
        try (var files = Files.walk(root)) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".hrm"))::iterator) {
                var digest = java.security.MessageDigest.getInstance("SHA-256");
                result.put(root.relativize(p).toString(), java.util.HexFormat.of().formatHex(digest.digest(Files.readAllBytes(p))));
            }
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
        return result;
    }

    /** Dragging the height slider in the Nether must not leave a map layer behind for every height it passes. */
    private static void checkHeightSlider(ClientGameTestContext ctx, java.util.List<String> problems) {
        ctx.setScreen(() -> new SettingsScreen(null));
        for (int y : new int[] {65, 60, 55, 50}) {
            ctx.runOnClient(mc -> {
                var slider = mc.gui.screen().children().stream().filter(c -> c instanceof net.minecraft.client.gui.components.AbstractSliderButton)
                        .skip(3).findFirst().orElseThrow();
                try {
                    var set = net.minecraft.client.gui.components.AbstractSliderButton.class.getDeclaredMethod("setValue", double.class);
                    set.setAccessible(true);
                    set.invoke(slider, (y - 5) / 122.0);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
            ctx.waitTicks(25);
        }
        ctx.setScreen(() -> null);
        ctx.waitTicks(40);
        var layers = ctx.computeOnClient(mc -> HighResMapClient.store().layers());
        for (int y : new int[] {65, 60, 55}) {
            if (layers.contains("minecraft_the_nether_y" + y)) problems.add("Height slider left a layer behind: y" + y + " in " + layers);
        }
        if (Settings.netherY != 50) problems.add("Height slider did not keep the chosen height: " + Settings.netherY);
        Settings.netherY = 70;
        Settings.save();
        ctx.waitTicks(10);
    }

    /** An area with the same name on another server is another area, and never inherits the website switch. */
    private static void checkPresetsOfTwoWorlds(java.util.List<String> problems) {
        var before = java.util.List.copyOf(Settings.presets);
        Settings.presets.clear();
        Settings.putPreset(new Settings.Preset("Spawn", 0, 0, 100, 100, 16, "minecraft_overworld", true, "server_island"));
        Settings.putPreset(new Settings.Preset("Spawn", 5000, 5000, 5100, 5100, 16, "minecraft_overworld", false, "server_other"));
        var island = Settings.presets.stream().filter(p -> p.world().equals("server_island")).findFirst().orElse(null);
        var other = Settings.presets.stream().filter(p -> p.world().equals("server_other")).findFirst().orElse(null);
        if (island == null || island.x2() != 100 || !island.web()) problems.add("The area of the first server was overwritten: " + Settings.presets);
        if (other != null && other.web()) problems.add("The area of the other server feeds the website without being asked: " + other);
        Settings.presets.clear();
        Settings.presets.addAll(before);
        Settings.save();
    }

    /** Chunks that are being written right now are still waiting if the game is closed before they are done. */
    private static void checkQueueWhileWriting(java.util.List<String> problems) {
        try {
            Path file = Files.createTempDirectory("hrmp-queue").resolve("pending.txt");
            Files.writeString(file, "minecraft_overworld 42\n");
            Class<?> type = Class.forName("io.github.josuam.highresmap.WebQueue");
            var create = type.getDeclaredConstructor(Path.class);
            create.setAccessible(true);
            Object queue = create.newInstance(file);
            var take = type.getDeclaredMethod("take");
            var save = type.getDeclaredMethod("save");
            take.setAccessible(true);
            save.setAccessible(true);
            take.invoke(queue);
            save.invoke(queue);
            if (!Files.readString(file).contains("42")) problems.add("Chunks of a running website update are lost when the game closes");
        } catch (IOException | ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** The quiet live update in the background does not stand in the way of an image, and is not what "Cancel" stops. */
    private static void checkRenderWhileLive(ClientGameTestContext ctx, int[] pos, java.util.List<String> problems) {
        var presets = java.util.List.copyOf(Settings.presets);
        ctx.runOnClient(mc -> {
            try {
            Settings.webEnabled = true;
            Settings.presets.clear();
            Settings.presets.add(new Settings.Preset("Live", pos[0] - 8, pos[1] - 8, pos[0] + 8, pos[1] + 8, 1, "minecraft_overworld", true, ""));
            HighResMapClient.lastExport = null;
            HighResMapClient.renderFailed = false;
            var store = HighResMapClient.store();
            // While this thread holds the map, the background update stands still in its first step (saving the map).
            synchronized (store) {
                var live = HighResMapClient.class.getDeclaredMethod("runWebUpdate", boolean.class);
                live.setAccessible(true);
                live.invoke(null, false);
                if (HighResMapClient.rendering) problems.add("The live update counts as a running image: Cancel would stop it");
                HighResMapClient.startRender(new ImageRenderer.Request(pos[0] - 3, pos[1] - 3, pos[0] + 3, pos[1] + 3, 3, 40));
            }
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        ctx.waitTicks(200);
        if (HighResMapClient.lastExport == null) problems.add("No image could be rendered while the live update was running");
        ctx.waitFor(mc -> !HighResMapClient.rendering, 1200);
        Settings.webEnabled = false;
        Settings.presets.clear();
        Settings.presets.addAll(presets);
        Settings.save();
    }

    /** {@code /map render} draws where you stand, whatever you looked at in the map screen before. */
    private static void checkRenderCommandLayer(ClientGameTestContext ctx, int[] pos, java.util.List<String> problems) {
        ctx.runOnClient(mc -> {
            try {
            var picked = HighResMapClient.class.getDeclaredField("pickedLayer");
            picked.setAccessible(true);
            picked.set(null, "minecraft_the_nether_roof");
            HighResMapClient.lastExport = null;
            HighResMapClient.renderFailed = false;
            mc.player.connection.sendCommand("map render " + (pos[0] - 2) + " " + (pos[1] - 2) + " " + (pos[0] + 2) + " " + (pos[1] + 2) + " 1");
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        ctx.waitTicks(160);
        Path image = HighResMapClient.lastExport;
        if (image == null || !image.getFileName().toString().contains("__overworld__")) problems.add("/map render drew the wrong layer: " + image);
        ctx.runOnClient(mc -> {
            try {
            var picked = HighResMapClient.class.getDeclaredField("pickedLayer");
            picked.setAccessible(true);
            picked.set(null, null);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        ctx.waitFor(mc -> !HighResMapClient.rendering, 1200);
    }

    /** An area with a height range records what lies between the two heights, not the roof above; "off" brings the surface back. */
    private static void checkCrossSection(ClientGameTestContext ctx, TestSingleplayerContext world, int[] pos, java.util.List<String> problems) {
        var presets = java.util.List.copyOf(Settings.presets);
        int x = pos[0] + 4, z = pos[1] + 4;
        world.getServer().runCommand("setblock " + x + " -55 " + z + " minecraft:gold_block");
        world.getServer().runCommand("setblock " + x + " -40 " + z + " minecraft:diamond_block");
        ctx.waitFor(mc -> heightAt(x, z) == -40, 1200);
        ctx.runOnClient(mc -> {
            Settings.presets.clear();
            Settings.presets.add(new Settings.Preset("Cave", x - 2, z - 2, x + 2, z + 2, 4, "minecraft_overworld"));
            mc.player.connection.sendCommand("map height \"Cave\" -61 -50");
        });
        ctx.waitTicks(600);
        int cut = ctx.computeOnClient(mc -> heightAt(x, z));
        if (cut != -55) problems.add("The cross-section did not look below the roof: height " + cut);
        ctx.runOnClient(mc -> mc.player.connection.sendCommand("map height \"Cave\" off"));
        ctx.waitTicks(600);
        int surface = ctx.computeOnClient(mc -> heightAt(x, z));
        if (surface != -40) problems.add("Without a range the surface did not come back: height " + surface);
        world.getServer().runCommand("setblock " + x + " -55 " + z + " minecraft:air");
        world.getServer().runCommand("setblock " + x + " -40 " + z + " minecraft:air");
        Settings.presets.clear();
        Settings.presets.addAll(presets);
        Settings.save();
    }

    /** Height of the covering block recorded in this column of the Overworld. */
    private static int heightAt(int x, int z) {
        var region = HighResMapClient.store().region("minecraft_overworld", Math.floorDiv(x, 512), Math.floorDiv(z, 512), false);
        return region == null ? Integer.MIN_VALUE : region.height[Region.LAYERS - 1][Region.index(x, z)];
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

    /** One placed block reaches the outbox within a few seconds, marked as exactly one changed column. */
    private static void checkOneBlockLive(ClientGameTestContext ctx, TestSingleplayerContext world, Path web, int[] pos) {
        ctx.waitTicks(400);
        Path outbox = web.resolve("outbox");
        for (Path old : packets(outbox)) deleteAll(old);
        int x = pos[0] + 3, z = pos[1] + 5;
        world.getServer().runCommand("setblock " + x + " 190 " + z + " minecraft:gold_block");
        int[] ticks = {0};
        // Other things in the world may change too; what counts is the packet that names the placed column.
        ctx.waitFor(mc -> {
            ticks[0]++;
            for (Path packet : packets(outbox)) if (namesColumn(packet, x, z)) return true;
            return false;
        }, 600);
        System.out.println("[hrmp] one block reached the outbox after " + ticks[0] + " ticks");
        if (ticks[0] > 200) throw new AssertionError("A placed block took " + ticks[0] + " ticks to reach the outbox");
    }

    private static boolean namesColumn(Path packet, int x, int z) {
        Path columns = packet.resolve("overworld").resolve("spalten.bin");
        if (!Files.isRegularFile(columns)) return false;
        try (var in = new java.util.zip.GZIPInputStream(Files.newInputStream(columns))) {
            java.nio.ByteBuffer data = java.nio.ByteBuffer.wrap(in.readAllBytes());
            while (data.hasRemaining()) {
                int cx = data.getInt(), cz = data.getInt();
                byte[] mask = new byte[32];
                data.get(mask);
                int set = 0;
                for (byte b : mask) set += Integer.bitCount(b & 255);
                int bit = (z & 15) * 16 + (x & 15);
                if (cx == (x >> 4) && cz == (z >> 4) && (mask[bit >> 3] >> (bit & 7) & 1) == 1) {
                    if (set > 3) throw new AssertionError("One placed block marked " + set + " columns");
                    return true;
                }
            }
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    private static java.util.List<Path> packets(Path outbox) {
        if (!Files.isDirectory(outbox)) return java.util.List.of();
        try (var all = Files.list(outbox)) {
            return all.filter(p -> Files.isRegularFile(p.resolve("ready.json"))).sorted().toList();
        } catch (IOException e) {
            return java.util.List.of();
        }
    }

    private static void deleteAll(Path folder) {
        try (var all = Files.walk(folder)) {
            all.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** Changed columns survive a restart, a failed update and are read by no older format. */
    private static void checkChangedColumns(java.util.List<String> problems) {
        try {
            Path dir = Files.createTempDirectory("hrmp-columns");
            Path file = dir.resolve("pending.txt");
            var areas = java.util.List.of(new io.github.josuam.highresmap.core.WebExport.Area("t", "overworld", 0, 0, 15, 15));
            long key = io.github.josuam.highresmap.core.ImageRenderer.chunkKey(0, 0);
            var make = Class.forName("io.github.josuam.highresmap.WebQueue").getDeclaredConstructor(Path.class);
            make.setAccessible(true);
            Object queue = make.newInstance(file);
            call(queue, "add", areas, "minecraft_overworld", 0, 0, new long[] {1, 0, 0, 0});
            call(queue, "add", areas, "minecraft_overworld", 0, 0, new long[] {4, 0, 0, 0});
            Object taken = call(queue, "take");
            call(queue, "add", areas, "minecraft_overworld", 0, 0, new long[] {8, 0, 0, 0});
            call(queue, "giveBack", taken);
            call(queue, "save");
            if (!Files.readAllLines(file).equals(java.util.List.of("minecraft_overworld " + key))) problems.add("The queue file changed its format: " + Files.readAllLines(file));
            Object again = make.newInstance(file);
            call(again, "take");
            @SuppressWarnings("unchecked")
            var masks = (java.util.Map<String, java.util.Map<Long, long[]>>) call(again, "takenColumns");
            long[] mask = masks.getOrDefault("minecraft_overworld", java.util.Map.of()).get(key);
            if (mask == null || mask[0] != 13) problems.add("Changed columns were lost: " + (mask == null ? "none" : mask[0]));
            deleteAll(dir);
        } catch (ReflectiveOperationException | IOException e) {
            problems.add("Changed columns: " + e);
        }
    }

    private static Object call(Object target, String name, Object... args) throws ReflectiveOperationException {
        for (var m : target.getClass().getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                m.setAccessible(true);
                return m.invoke(target, args);
            }
        }
        throw new NoSuchMethodException(name);
    }
}
