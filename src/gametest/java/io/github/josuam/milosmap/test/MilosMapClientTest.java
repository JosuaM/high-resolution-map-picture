package io.github.josuam.milosmap.test;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.EnableScreen;
import io.github.josuam.milosmap.XaeroTables;
import io.github.josuam.milosmap.MapScreen;
import io.github.josuam.milosmap.biome.Biomes;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.SharedMap;
import io.github.josuam.milosmap.KeyMemory;
import io.github.josuam.milosmap.GalleryScreen;
import io.github.josuam.milosmap.core.ImageRenderer;
import io.github.josuam.milosmap.core.Region;
import io.github.josuam.milosmap.core.Textures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** Tests the mod in the real game: scan chunks, render an image, open the map. */
public class MilosMapClientTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext ctx) {
        if (System.getProperty("milosmap.mapOnly") != null || System.getProperty("milosmap.e2e") != null) return;
        // Nur die Kreaturen, zum schnellen Nachsehen: -Pradar.
        if (System.getProperty("milosmap.radar") != null) {
            RadarScene.run(ctx);
            return;
        }
        // Nur Minimap-Zusätze, eigene Wegpunkte und die Xaero-Frage: -Pextras.
        if (System.getProperty("milosmap.extras") != null) {
            ExtrasScene.run(ctx);
            return;
        }
        if (System.getProperty("milosmap.vergleich") != null) {
            XaeroScene.run(ctx);
            return;
        }
        if (System.getProperty("milosmap.optik") != null) {
            OptikScene.run(ctx);
            return;
        }
        if (System.getProperty("milosmap.bedienung") != null) {
            BedienungScene.run(ctx);
            return;
        }
        if (System.getProperty("milosmap.funktionen") != null) {
            FunktionenScene.run(ctx);
            return;
        }
        if (System.getProperty("milosmap.notizen") != null) {
            NotizScene.run(ctx);
            return;
        }
        if (System.getProperty("milosmap.zoom") != null) {
            ZoomScene.run(ctx);
            return;
        }
        if (System.getProperty("milosmap.nurStats") != null) {
            StatsScene.run(ctx);
            return;
        }
        if (System.getProperty("milosmap.tempo") != null) {
            TempoScene.run(ctx);
            return;
        }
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
            // The map is off until you say yes: nothing is recorded, and opening it asks.
            ctx.runOnClient(mc -> { Settings.view = false; Settings.save(); });
            ctx.waitTicks(40);
            if (MilosMapClient.store() != null) throw new AssertionError("The map records although it is off");
            ctx.runOnClient(mc -> mc.player.connection.sendCommand("map"));
            ctx.waitForScreen(EnableScreen.class);
            ctx.waitTicks(5);
            ctx.takeScreenshot("map-enable");
            ctx.setScreen(() -> null);
            ctx.runOnClient(mc -> { Settings.view = true; Settings.save(); });
            ctx.waitFor(mc -> MilosMapClient.scannedChunks() >= 20, 1200);
            ctx.waitTicks(80);

            int[] pos = ctx.computeOnClient(mc -> new int[] {(int) Math.floor(mc.player.getX()), (int) Math.floor(mc.player.getZ())});
            System.out.println("[MapTest] Player at " + pos[0] + " " + pos[1] + ", chunks scanned: " + MilosMapClient.scannedChunks());

            String palette;
            try {
                palette = Files.readString(MilosMapClient.store().root().resolve("palette.txt"));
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
            // Randköpfe in der schon offenen Übersicht (Zoom 1): eine sichtbare Spielerin, eine einzelne Richtung,
            // eine Dreiergruppe und eine AFK-Spielerin. Die Liste ist nur im Spieltest eingespeist; sonst kommen Orte
            // ausschließlich vom Kartenserver. Nur wenige Ticks, damit die Tempo-Messlatte fast denselben Ablauf behält.
            ctx.runOnClient(mc -> SharedMap.playersForTest(java.util.List.of(
                    new SharedMap.Player("Ava", "overworld", pos[0] + 15, pos[1] + 10, false),
                    new SharedMap.Player("Ben", "overworld", pos[0] + 900, pos[1] + 30, false),
                    new SharedMap.Player("Cleo", "overworld", pos[0] + 800, pos[1] - 500, false),
                    new SharedMap.Player("Dana", "overworld", pos[0] + 900, pos[1] - 600, false),
                    new SharedMap.Player("Emil", "overworld", pos[0] + 1000, pos[1] - 700, false),
                    new SharedMap.Player("Fiona", "overworld", pos[0] - 900, pos[1] + 100, true),
                    // Fast dieselbe Richtung wie Ben: die beiden Marken müssen eine werden statt sich zu verdecken.
                    new SharedMap.Player("Gina", "overworld", pos[0] + 900, pos[1] + 4, false))));
            ctx.waitTicks(5);
            ctx.takeScreenshot("map-edge-heads");
            // Mit offenem Seitenfeld und der Maus auf einer Marke: die Namen stehen über dem Feld, Nordost bleibt Nordost.
            ctx.setScreen(() -> new MapScreen("picture"));
            ctx.waitTicks(5);
            double[] spot = ctx.computeOnClient(mc -> {
                double scale = mc.getWindow().getGuiScale();
                return new double[] {(mc.getWindow().getGuiScaledWidth() - 244) * scale, (mc.getWindow().getGuiScaledHeight() / 2 + 3) * scale};
            });
            ctx.getInput().setCursorPos(spot[0], spot[1]);
            ctx.waitTicks(5);
            ctx.takeScreenshot("map-edge-panel");
            ctx.getInput().setCursorPos(0, 0);
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(5);
            ctx.runOnClient(mc -> SharedMap.playersForTest(java.util.List.of()));
            // Zoomed in, the map draws the real block textures instead of only the one-pixel overview.
            ctx.runOnClient(mc -> MapScreen.lookAt(pos[0], pos[1], 8));
            ctx.waitTicks(50);
            ctx.takeScreenshot("map-detail");

            // Biome: Grenzen und Namen eingeschaltet. Die Testwelt ist flach, darum dazu ein Stück Wüste neben dem Spieler.
            ctx.runOnClient(mc -> {
                Settings.setOption("biome_names", "on");
                Settings.setOption("biome_borders", "on");
                String[] desert = new String[16];
                java.util.Arrays.fill(desert, "minecraft:desert");
                for (int cx = 1; cx < 6; cx++) for (int cz = -3; cz < 3; cz++) Biomes.record("overworld", (pos[0] >> 4) + cx, (pos[1] >> 4) + cz, desert);
                MapScreen.lookAt(pos[0], pos[1], 2);
            });
            ctx.waitTicks(40);
            ctx.takeScreenshot("map-biomes");
            ctx.runOnClient(mc -> {
                if (Biomes.find("overworld", "minecraft:desert"::equals, pos[0], pos[1], 3).isEmpty()) throw new AssertionError("Biomsuche findet die Wüste nicht");
                Settings.setOption("biome_names", null);
                Settings.setOption("biome_borders", null);
                MapScreen.lookAt(pos[0], pos[1], 8);
            });
            // Ein schneller Sprung aus einer frisch geöffneten Detailansicht: nicht mehr sichtbare Stücke müssen
            // gestrichen werden statt erst zu Ende gerechnet zu werden. Der Sprung ist weit genug für disjunkte Stücke.
            long cancelledBefore = ctx.computeOnClient(mc -> io.github.josuam.milosmap.Messung.bericht().get("auftraege_gestrichen").getAsLong());
            double wideZoom = ctx.computeOnClient(mc -> 1.51 / mc.getWindow().getGuiScale());
            ctx.runOnClient(mc -> {
                MapScreen.lookAt(pos[0] + 350, pos[1] + 350, wideZoom);
                requestDetailPieces(pos[0] + 350, pos[1] + 350, 10, 2);
            });
            ctx.runOnClient(mc -> MapScreen.lookAt(pos[0] + 1000, pos[1] + 1000, wideZoom));
            ctx.waitTicks(30);
            long cancelledAfter = ctx.computeOnClient(mc -> io.github.josuam.milosmap.Messung.bericht().get("auftraege_gestrichen").getAsLong());
            System.out.println("[MapTest] Gestrichene versteckte Stücke nach dem Sprung: " + (cancelledAfter - cancelledBefore));
            if (cancelledAfter <= cancelledBefore) throw new AssertionError("Versteckte Stücke wurden gerechnet statt gestrichen");
            ctx.runOnClient(mc -> MapScreen.lookAt(pos[0], pos[1], 1));

            ctx.runOnClient(mc -> MilosMapClient.startRender(new ImageRenderer.Request(pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 16, 40)));
            ctx.waitFor(mc -> MilosMapClient.lastExport != null || (!MilosMapClient.rendering && MilosMapClient.renderFailed), 1200);
            Path image = MilosMapClient.lastExport;
            if (image == null || !Files.isRegularFile(image)) throw new AssertionError("No image created: " + MilosMapClient.renderStatus.getString());
            System.out.println("[MapTest] Image: " + image.toAbsolutePath());
            try {
                var bi = ImageIO.read(image.toFile());
                if (bi.getWidth() != 41 * 16 || bi.getHeight() != 41 * 16) throw new AssertionError("Wrong image size " + bi.getWidth() + "x" + bi.getHeight());
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            // A name of your own stands in front of the file name, together with its layer.
            Settings.name = "Spawn_Overworld";
            MilosMapClient.lastExport = null;
            ctx.runOnClient(mc -> MilosMapClient.startRender(new ImageRenderer.Request(pos[0] - 16, pos[1] - 16, pos[0] + 6, pos[1] + 16, 128, 40)));
            ctx.waitFor(mc -> MilosMapClient.lastExport != null, 2400);
            String named = MilosMapClient.lastExport.getFileName().toString();
            if (!named.startsWith("Spawn_Overworld__overworld__x")) throw new AssertionError("Unexpected file name " + named);
            System.out.println("[MapTest] Named 128 px image: " + MilosMapClient.lastExport);
            Settings.selection = new int[] {pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20};
            Settings.putPreset(new Settings.Preset("Village", pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 16, "minecraft_overworld"));
            Settings.name = "";
            Settings.save();
            Settings.presets.clear();
            Settings.load();
            if (Settings.presets.size() != 1 || !Settings.presets.get(0).name().equals("Village")) throw new AssertionError("Preset not saved");
            MilosMapClient.lastExport = null;
            // Long shadows (2.5×) at another resolution, so the file is not overwritten.
            Settings.shadowLength = 250;
            MilosMapClient.lastExport = null;
            ctx.runOnClient(mc -> MilosMapClient.startRender(new ImageRenderer.Request(pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 8, Settings.shadowStrength, Settings.shadowLength)));
            ctx.waitFor(mc -> MilosMapClient.lastExport != null, 1200);
            System.out.println("[MapTest] Long-shadow image: " + MilosMapClient.lastExport);
            Settings.shadowLength = 100;
            // Edge cases: 1×1 block, rectangle across tile borders (x = 511/512, z = -1/0), swapped corners, negative coordinates.
            checkRender(ctx, new ImageRenderer.Request(pos[0], pos[1], pos[0], pos[1], 4, 40), 4, 4);
            checkRender(ctx, new ImageRenderer.Request(508, 3, 515, -4, 2, 40), 16, 16);
            checkRender(ctx, new ImageRenderer.Request(-3, -3, 3, 3, 1, 100), 7, 7);
            if (ImageRenderer.check(new ImageRenderer.Request(Integer.MIN_VALUE, 0, Integer.MAX_VALUE, 0, 16, 40)) == null)
                throw new AssertionError("A huge area was not rejected");
            // Dimension change: scan the Nether and come back; the mod must not stumble.
            String before = ctx.computeOnClient(mc -> MilosMapClient.currentLayer());
            world.getServer().runCommand("gamemode creative @a"); // no death by the fall or in the Nether
            world.getServer().runCommand("execute as @p in minecraft:the_nether run tp @s 0 100 0");
            ctx.waitFor(mc -> MilosMapClient.currentLayer().contains("nether"), 600);
            long scannedBefore = MilosMapClient.scannedChunks();
            ctx.waitFor(mc -> MilosMapClient.scannedChunks() > scannedBefore + 3, 1200);
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(200); // bis alles ringsum gelesen und das Bild danach noch einmal gezeichnet ist
            ctx.takeScreenshot("map-nether");
            var layers = ctx.computeOnClient(mc -> MilosMapClient.store().layers());
            for (String layer : new String[] {"minecraft_overworld", "minecraft_the_nether_roof", "minecraft_the_nether_y70"}) {
                if (!layers.contains(layer)) throw new AssertionError("Layer missing: " + layer + " in " + layers);
            }
            ctx.setScreen(() -> null);
            java.util.List<String> problems = new java.util.ArrayList<>();
            checkHeightSlider(ctx, problems);
            checkPresetsOfTwoWorlds(problems);
            if (!problems.isEmpty()) throw new AssertionError(String.join("\n", problems));
            world.getServer().runCommand("execute as @p in minecraft:overworld run tp @s " + pos[0] + " 100 " + pos[1]);
            ctx.waitFor(mc -> MilosMapClient.currentLayer().equals(before), 600);
            checkCrossSection(ctx, world, pos, problems);
            if (!problems.isEmpty()) throw new AssertionError(String.join("\n", problems));
            checkClicks(ctx);
            checkPanel(ctx, "settings", "settings");
            checkSlice(ctx);
            checkCommands(ctx);

            // Stone keeps the colour of its texture (gray pictures must not be brightened).
            try {
                int[] stone = Textures.readSquare(MilosMapClient.store().textureFile("minecraft/block/stone"), new int[1]);
                int average = Textures.averageColor(stone) & 255;
                if (average < 110 || average > 140) throw new AssertionError("Stone is too bright or dark: " + average);
                // A goal area with unseen parts.
                Settings.presets.clear();
                Settings.presets.add(new Settings.Preset("Village", pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 16, "minecraft_overworld"));
                Settings.presets.add(new Settings.Preset("Big goal", pos[0] - 100, pos[1] - 100, pos[0] + 900, pos[1] + 100, 16, "minecraft_overworld"));
                Settings.save();
                ctx.runOnClient(mc -> {
                    Settings.target = "Big goal";
                    Settings.hud = true;
                    Settings.network = true;
                    Settings.save();
                });
                ctx.waitTicks(100);
                if (!Settings.target.equals("Big goal")) throw new AssertionError("The target area was not chosen: " + Settings.target);
                ctx.takeScreenshot("hud-target");
                ctx.runOnClient(mc -> { Settings.network = false; Settings.save(); });
                // The red walls in the world: look east into the unseen part of the target area.
                world.getServer().runCommand("execute as @p at @s run tp @s ~ ~ ~ -90 -8");
                ctx.waitTicks(100);
                ctx.takeScreenshot("world-walls");
                // Kontrolle von oben: Bei freier Sicht darf die räumliche Markierung weiter groß sein.
                double[] stand = ctx.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
                world.getServer().runCommand("execute as @p at @s run tp @s ~ ~45 ~ -90 -12");
                ctx.waitTicks(20);
                ctx.takeScreenshot("world-walls-air");
                // Gegenprobe in einem geschlossenen Steinkasten: Volle Blöcke müssen die großen Markierungen verdecken,
                // oben links bleibt nur die kleine Richtungs- und Entfernungsangabe. Die Rückkehr ist absolut: Ein
                // relativer Sprung nach unten würde den während des Wartens fallenden Spieler sonst viel zu tief setzen.
                world.getServer().runCommand("tp @p " + stand[0] + " " + stand[1] + " " + stand[2] + " -90 0");
                world.getServer().runCommand("execute as @p at @s run fill ~-2 ~-1 ~-2 ~2 ~3 ~2 minecraft:stone hollow");
                ctx.waitTicks(50);
                ctx.takeScreenshot("world-walls-hidden");
                ctx.runOnClient(mc -> XaeroTables.writeNow(mc, mc.level, MilosMapClient.store()));
                Path tables = ctx.computeOnClient(mc -> MilosMapClient.store().root());
                try {
                    if (Files.readAllLines(tables.resolve("xaero-blocks.tsv")).size() < 10000 || Files.readAllLines(tables.resolve("xaero-tints.tsv")).size() < 500)
                        throw new AssertionError("Tables for the Xaero import are too small");
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
                // A chosen key is noted and comes back when a profile falls back to K.
                var key = ctx.computeOnClient(mc -> java.util.Arrays.stream(mc.options.keyMappings)
                        .filter(k -> k.getName().equals("key.milos_map.open")).findFirst().orElseThrow());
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
                // ESC and the map key close the map (a missing method once left the player stuck in it).
                for (int code : new int[] {InputConstants.KEY_ESCAPE, InputConstants.KEY_K}) {
                    ctx.setScreen(MapScreen::new);
                    ctx.waitTicks(5);
                    ctx.getInput().pressKey(code);
                    ctx.waitTicks(5);
                    if (ctx.computeOnClient(mc -> mc.gui.screen() != null)) throw new AssertionError("The map stays open after key " + code);
                }
                ctx.setScreen(() -> new MapScreen("picture"));
                ctx.waitTicks(5);
                ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).press("area:Village", 0.5));
                ctx.waitTicks(40);
                ctx.takeScreenshot("areas");
                checkPanel(ctx, "picture", "picture");
                checkPanel(ctx, "share", "share");
                ctx.setScreen(() -> new GalleryScreen(null));
                ctx.waitTicks(100);
                ctx.takeScreenshot("gallery");
                ctx.setScreen(MapScreen::new);
                Settings.ageView = true;
                ctx.waitTicks(60);
                ctx.takeScreenshot("map-target-age");
                Settings.ageView = false;
                Settings.target = "";
                Settings.save();
                ctx.setScreen(() -> null);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
        checkLobby(ctx);
        writeMesslatte(ctx);
        // Erst nach dem Schreiben der Messwerte: diese Prüfungen belasten die Mod und würden die Zahlen verfälschen.
        checkRobustness(ctx);
        GeruestScene.run(ctx);
        MeldungScene.run(ctx);
        MinimapScene.run(ctx);
        RadarScene.run(ctx);
        ExtrasScene.run(ctx);
        StatsScene.run(ctx);
    }

    /** Fälle, die einmal schiefgingen, in einer eigenen Welt. */
    private static void checkRobustness(ClientGameTestContext ctx) {
        checkWebp();
        // Die Karte schaute zuletzt weit weg und anderswo: in dieser Welt muss sie bei dir aufgehen.
        ctx.runOnClient(mc -> MapScreen.lookAt(100_000, 100_000, 1));
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            // Ein Haus neben dem Spieler, das Schatten wirft.
            world.getServer().runCommand("execute as @p at @s run fill ~3 ~ ~-10 ~10 ~5 ~-4 minecraft:bricks hollow");
            ctx.waitFor(mc -> MilosMapClient.store() != null && MilosMapClient.scannedChunks() > 50, 1200);
            ctx.waitTicks(100);
            int[] pos = ctx.computeOnClient(mc -> new int[] {mc.player.getBlockX(), mc.player.getBlockZ()});
            java.util.List<String> problems = new java.util.ArrayList<>();
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(5);
            double off = ctx.computeOnClient(mc -> Math.abs(MapScreen.center()[0] - mc.player.getX()));
            if (off > 1000) problems.add("The map opens at the place of another world, " + (int) off + " blocks away");
            ctx.setScreen(() -> null);
            checkOverview(ctx); // braucht eine Welt: nur dann werden fertige Bilder im Takt übernommen
            checkChangelog(ctx);
            checkRedrawAfterCancel(ctx, pos, problems);
            checkTextureLimit(ctx, problems);
            problems.forEach(problem -> System.out.println("[MapTest] PROBLEM: " + problem));
            checkScanError(ctx, world, pos, problems);
            if (!problems.isEmpty()) throw new AssertionError(String.join("\n", problems));
        }
    }

    /** Fordert bewusst eine große Teilansicht an: Auf diesem schnellen Prüfrechner wäre ein einzelnes normales Kartenbild oft schon fertig, bevor der Sprung die Streichung prüfen kann. */
    private static void requestDetailPieces(int centerX, int centerZ, int radius, int px) {
        try {
            Class<?> type = Class.forName("io.github.josuam.milosmap.MapTextures");
            Class<?> storeType = Class.forName("io.github.josuam.milosmap.core.MapStore");
            var method = type.getDeclaredMethod("detail", storeType, String.class, int.class, int.class, int.class);
            method.setAccessible(true);
            Object store = MilosMapClient.store();
            String layer = MilosMapClient.viewedLayer();
            int pieceX = Math.floorDiv(centerX, 128), pieceZ = Math.floorDiv(centerZ, 128);
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    method.invoke(null, store, layer, pieceX + dx, pieceZ + dz, px);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Detailstücke konnten nicht angefordert werden", e);
        }
    }

    /** Ein Stück, dessen Neuzeichnen gestrichen wurde (aus dem Bild geschoben), muss beim nächsten Ansehen doch neu werden. */
    private static void checkRedrawAfterCancel(ClientGameTestContext ctx, int[] pos, java.util.List<String> problems) {
        int bx = Math.floorDiv(pos[0] + 6, 128), bz = Math.floorDiv(pos[1] - 7, 128), shadows = Settings.shadowStrength;
        ctx.runOnClient(mc -> Settings.shadowStrength = 80);
        ctx.waitFor(mc -> pieceReady(bx, bz), 600);
        ctx.waitTicks(20);
        byte[] shaded = ctx.computeOnClient(mc -> piecePixels(bx, bz));
        // Das neue Bild anfordern und im selben Moment wegsehen: die Arbeit wird gestrichen oder ihr Ergebnis verworfen.
        ctx.runOnClient(mc -> {
            Settings.shadowStrength = 0;
            pieceReady(bx, bz);
            mapTextures("closeView");
        });
        ctx.waitTicks(20);
        ctx.runOnClient(mc -> pieceReady(bx, bz));
        ctx.waitTicks(60);
        byte[] flat = ctx.computeOnClient(mc -> piecePixels(bx, bz));
        if (java.util.Arrays.equals(shaded, flat)) problems.add("A cancelled piece keeps its old shadows for ever");
        ctx.runOnClient(mc -> Settings.shadowStrength = shadows);
    }

    /** Fordert ein Detailstück an wie die Kartenansicht; wahr, sobald es gezeichnet ist. */
    private static boolean pieceReady(int bx, int bz) {
        mapTextures("detail", MilosMapClient.store(), MilosMapClient.viewedLayer(), bx, bz, 2);
        Object entry = entry("rx=" + bx + ", rz=" + bz + ", lod=1, px=2]");
        return entry != null && field(entry, "texture") != null && !(Boolean) field(entry, "loading");
    }

    private static byte[] piecePixels(int bx, int bz) {
        return ((byte[]) field(field(entry("rx=" + bx + ", rz=" + bz + ", lod=1, px=2]"), "texture"), "rgba")).clone();
    }

    /** Bei geschlossener Karte werden unterwegs die Kacheln ringsum bereitgehalten: sie dürfen sich nicht endlos stapeln. */
    private static void checkTextureLimit(ClientGameTestContext ctx, java.util.List<String> problems) {
        Path root = MilosMapClient.store().root().resolve("minecraft_overworld");
        java.util.List<Path> files = new java.util.ArrayList<>();
        for (int rz = 0; rz < 12; rz++) {
            for (int rx = 2000; rx < 2012; rx++) {
                Region region = new Region(rx, rz);
                region.set(0, new short[] {0, 0, 1}, new short[] {0, 0, 64}, new int[] {0, 0, 0xFFFFFF});
                Path file = root.resolve("r." + rx + "." + rz + ".hrm");
                try {
                    region.write(file);
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
                files.add(file);
            }
        }
        // 144 Kacheln zu je 1 MB, wie auf einer Reise immer ein paar auf einmal angefordert.
        for (int rz = 0; rz < 12; rz++) {
            int row = rz;
            ctx.runOnClient(mc -> {
                for (int rx = 2000; rx < 2012; rx++) mapTextures("warm", MilosMapClient.store(), "minecraft_overworld", rx, row, 1);
            });
            ctx.waitFor(mc -> idle(), 1200);
        }
        ctx.waitTicks(20);
        double mb = ctx.computeOnClient(mc -> io.github.josuam.milosmap.Messung.bericht().get("textur_mb").getAsDouble());
        System.out.println("[MapTest] Textures after a long journey with the map closed: " + mb + " MB");
        if (mb > 129) problems.add("The textures grow without limit while the map is closed: " + mb + " MB");
        ctx.runOnClient(mc -> mapTextures("discardAll"));
        files.forEach(file -> file.toFile().delete());
    }

    private static boolean idle() {
        for (Object entry : entries().values()) if ((Boolean) field(entry, "loading")) return false;
        return true;
    }

    /** Ein Fehler beim Lesen eines Chunks (etwa eine kaputte Farbe einer anderen Mod) darf das Spiel nicht abstürzen lassen. */
    private static void checkScanError(ClientGameTestContext ctx, TestSingleplayerContext world, int[] pos, java.util.List<String> problems) {
        Object broken = ctx.computeOnClient(mc -> {
            try {
                Object scanner = field(MilosMapClient.class, null, "scanner");
                @SuppressWarnings("unchecked")
                var cache = (java.util.Map<Object, Object>) field(field(scanner, "palette"), "cache");
                Class<?> tint = Class.forName("net.minecraft.client.color.block.BlockTintSource");
                Object failing = java.lang.reflect.Proxy.newProxyInstance(tint.getClassLoader(), new Class<?>[] {tint}, (proxy, method, args) -> {
                    throw new IllegalStateException("broken colour (game test)");
                });
                var info = Class.forName("io.github.josuam.milosmap.PaletteBuilder$Info").getDeclaredConstructors()[0];
                info.setAccessible(true);
                cache.put(net.minecraft.world.level.block.Blocks.EMERALD_BLOCK.defaultBlockState(), info.newInstance(1, failing, true));
                return cache;
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        world.getServer().runCommand("setblock " + (pos[0] + 2) + " 200 " + (pos[1] + 2) + " minecraft:emerald_block");
        ctx.waitTicks(100);
        world.getServer().runCommand("setblock " + (pos[0] + 2) + " 200 " + (pos[1] + 2) + " minecraft:air");
        ctx.runOnClient(mc -> ((java.util.Map<?, ?>) broken).remove(net.minecraft.world.level.block.Blocks.EMERALD_BLOCK.defaultBlockState()));
        long before = MilosMapClient.scannedChunks();
        world.getServer().runCommand("setblock " + (pos[0] + 2) + " 201 " + (pos[1] + 2) + " minecraft:gold_block");
        ctx.waitFor(mc -> MilosMapClient.scannedChunks() > before, 600);
        world.getServer().runCommand("setblock " + (pos[0] + 2) + " 201 " + (pos[1] + 2) + " minecraft:air");
    }

    /** Die Übersichtsbilder der Webseite sind WebP: Java muss den mitgelieferten Leser kennen. */
    private static void checkWebp() {
        try (var in = MilosMapClientTest.class.getResourceAsStream("/milosmap-test/uebersicht.webp")) {
            var image = javax.imageio.ImageIO.read(in);
            if (image == null || image.getWidth() != 64) throw new AssertionError("WebP pictures cannot be read");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** Der ganze Weg eines Übersichtsbilds: entpacken, verkleinert ablegen, als Textur bereitstellen; dann aus der Ablage. */
    private static void checkOverview(ClientGameTestContext ctx) {
        try {
            var folder = java.nio.file.Files.createTempDirectory("milosmap-overview");
            var file = folder.resolve("0_0.test.bin");
            try (var in = MilosMapClientTest.class.getResourceAsStream("/milosmap-test/uebersicht.webp")) {
                java.nio.file.Files.copy(in, file);
            }
            var owner = Class.forName("io.github.josuam.milosmap.SharedMap");
            var source = owner.getDeclaredField("overviewForTest");
            source.setAccessible(true);
            var textures = Class.forName("io.github.josuam.milosmap.MapTextures");
            var overview = textures.getDeclaredMethod("overview", String.class, int.class, int.class, boolean.class);
            overview.setAccessible(true);
            source.set(null, file);
            for (int round = 1; round <= 2; round++) {
                int layer = round;
                Object[] shown = new Object[1];
                for (int tick = 0; tick < 100 && shown[0] == null; tick++) {
                    ctx.runOnClient(mc -> {
                        try {
                            shown[0] = overview.invoke(null, "test" + layer, 0, 0, true);
                        } catch (ReflectiveOperationException e) {
                            throw new AssertionError(e);
                        }
                    });
                    ctx.waitTicks(1);
                }
                if (shown[0] == null) throw new AssertionError("The overview picture never appeared (round " + round + ")");
                if (!java.nio.file.Files.isRegularFile(folder.resolve("0_0.test.bin.small"))) throw new AssertionError("The small overview was not kept");
                // Zweite Runde: die Quelle ist jetzt unlesbar, es darf nur noch die abgelegte Fassung gebraucht werden.
                java.nio.file.Files.write(file, new byte[] {0});
            }
            source.set(null, null);
        } catch (IOException | ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** {@code /map changelog}: Die Änderungen reisen mit der Mod und erscheinen im Chat. */
    private static void checkChangelog(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            try {
                var command = Class.forName("io.github.josuam.milosmap.commands.GeneralCommands").getDeclaredMethod("changelog");
                command.setAccessible(true);
                if (command.getDeclaringClass().getResource("/changelog-milos-map.md") == null) {
                    throw new AssertionError("The changelog is not part of the mod");
                }
                command.invoke(null);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        ctx.waitTicks(5);
        ctx.takeScreenshot("changelog");
    }

    // ----- Blick ins Innere (die geprüften Teile sind nicht öffentlich) ---------------------------------------------------------

    private static Object mapTextures(String name, Object... args) {
        try {
            for (var method : Class.forName("io.github.josuam.milosmap.MapTextures").getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
                method.setAccessible(true);
                return method.invoke(null, args);
            }
            throw new AssertionError("No method " + name);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static java.util.Map<?, ?> entries() {
        try {
            return (java.util.Map<?, ?>) field(Class.forName("io.github.josuam.milosmap.MapTextures"), null, "ENTRIES");
        } catch (ClassNotFoundException e) {
            throw new AssertionError(e);
        }
    }

    private static Object entry(String keyEnd) {
        for (var e : entries().entrySet()) if (e.getKey().toString().endsWith(keyEnd)) return e.getValue();
        return null;
    }

    private static Object field(Object owner, String name) {
        return field(owner.getClass(), owner, name);
    }

    private static Object field(Class<?> type, Object owner, String name) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * The measuring milestone in numbers: prints every value of {@link Messung#bericht()} into the log and writes them as
     * {@code messlatte.json} next to the screenshots, so a run can be compared with the next one.
     */
    private static void writeMesslatte(ClientGameTestContext ctx) {
        var report = ctx.computeOnClient(mc -> io.github.josuam.milosmap.Messung.bericht());
        for (String key : report.keySet()) System.out.println("[Messung] " + key + " = " + report.get(key).getAsString());
        Path out = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("messlatte.json");
        try {
            Files.writeString(out, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(report));
            System.out.println("[Messung] written to " + out.toAbsolutePath());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** Two different worlds behind the same server address (an island and its lobby) get a map each. */
    private static void checkLobby(ClientGameTestContext ctx) {
        Settings.view = true;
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
                ctx.waitFor(mc -> MilosMapClient.store() != null, 600);
                ctx.runOnClient(mc -> mc.player.connection.sendCommand("map world main"));
                ctx.waitFor(mc -> MilosMapClient.store() != null && MilosMapClient.store().root().equals(main), 600);
                ctx.runOnClient(mc -> mc.player.connection.sendCommand("map world own"));
                ctx.waitFor(mc -> MilosMapClient.store() != null && MilosMapClient.store().root().getFileName().toString().startsWith("other_"), 600);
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
                ctx.waitFor(mc -> MilosMapClient.store() != null && MilosMapClient.scannedChunks() >= 20, 1800);
                ctx.waitTicks(100);
                root = ctx.computeOnClient(mc -> MilosMapClient.store().root());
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

    /**
     * Real mouse clicks, as a player does them (GUI coordinates times the GUI scale). The buttons are named by the constants of the
     * game: their numbers differ between Minecraft versions (since 26.3 the left one is 1, not 0).
     */
    private static void checkClicks(ClientGameTestContext ctx) {
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(10);
        double scale = ctx.computeOnClient(mc -> (double) mc.getWindow().getGuiScale());
        int width = ctx.computeOnClient(mc -> mc.getWindow().getGuiScaledWidth());
        int height = ctx.computeOnClient(mc -> mc.getWindow().getGuiScaledHeight());
        ctx.takeScreenshot("click-0-fullscreen");
        // Unten rechts der kleine Knopf: er zeigt Teilen, Einstellungen, Hilfe und Galerie; die Einstellungen öffnen und schließen.
        double cx = width - 16, cy = height - 16;
        double[][] spots = {{cx, cy}, {cx - 48, cy}, {cx, cy}, {cx - 48, cy}};
        String[] sections = {"none", "settings", "settings", "none"};
        for (int i = 0; i < spots.length; i++) {
            ctx.getInput().setCursorPos(spots[i][0] * scale, spots[i][1] * scale);
            ctx.waitTicks(2);
            ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
            ctx.waitTicks(5);
            ctx.takeScreenshot("click-" + (i + 1));
            String shown = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).section());
            if (!sections[i].equals(shown)) throw new AssertionError("Left click " + (i + 1) + " in the corner: " + shown + " instead of " + sections[i]);
        }
        // The layer dropdown is the dark menu at the top left.
        ctx.getInput().setCursorPos(30 * scale, 16 * scale);
        ctx.waitTicks(2);
        ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(5);
        ctx.takeScreenshot("click-4-layers");

        // On the fullscreen map: the left button moves it, the right one selects.
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(5);
        double x = width / 2.0, y = height / 3.0;
        Settings.selection = null;
        double[] before = ctx.computeOnClient(mc -> MapScreen.center());
        drag(ctx, InputConstants.MOUSE_BUTTON_LEFT, x, y, scale);
        double[] after = ctx.computeOnClient(mc -> MapScreen.center());
        if (after[0] == before[0] || Settings.selection != null) throw new AssertionError("Left drag does not move the map");
        drag(ctx, InputConstants.MOUSE_BUTTON_RIGHT, x, y, scale);
        if (Settings.selection == null || Settings.selection[0] == Settings.selection[2]) throw new AssertionError("Right drag does not select");
        Settings.selection = null;
        ctx.setScreen(() -> null);
    }

    private static void drag(ClientGameTestContext ctx, int button, double x, double y, double scale) {
        ctx.getInput().setCursorPos(x * scale, y * scale);
        ctx.waitTicks(2);
        ctx.getInput().holdMouse(button);
        ctx.waitTicks(2);
        ctx.getInput().setCursorPos((x + 40) * scale, (y + 30) * scale);
        ctx.waitTicks(3);
        ctx.getInput().releaseMouse(button);
        ctx.waitTicks(3);
    }

    /** The height view of the overworld records its own layer; the surface keeps being recorded and shown after switching back. */
    private static void checkSlice(ClientGameTestContext ctx) {
        ctx.setScreen(() -> new MapScreen("settings"));
        ctx.waitTicks(5);
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).press("lower", 0.5));
        ctx.waitFor(mc -> MilosMapClient.store().layers().contains("minecraft_overworld_y-64to62"), 600);
        ctx.waitTicks(200);
        ctx.takeScreenshot("panel-slice");
        String shown = ctx.computeOnClient(mc -> MilosMapClient.viewedLayer());
        if (!"minecraft_overworld_y-64to62".equals(shown)) throw new AssertionError("The slice is not shown: " + shown);
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).press("upper", 0.5));
        ctx.waitTicks(5);
        String back = ctx.computeOnClient(mc -> MilosMapClient.viewedLayer());
        if (!"minecraft_overworld".equals(back)) throw new AssertionError("The surface is not back: " + back);
        ctx.setScreen(() -> null);
    }

    private static void checkPanel(ClientGameTestContext ctx, String section, String shot) {
        ctx.setScreen(() -> new MapScreen(section));
        ctx.waitTicks(20);
        ctx.takeScreenshot("panel-" + shot);
        ctx.setScreen(() -> null);
    }

    /**
     * Incomplete and unknown {@code /map} commands are answered by the mod: the game must not pass them on to the server, which
     * would say "unknown command or insufficient permissions". {@code /map off} switches the whole mod off.
     */
    private static void checkCommands(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            var source = (net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource) mc.getConnection().getSuggestionsProvider();
            var dispatcher = net.fabricmc.fabric.api.client.command.v2.ClientCommands.getActiveDispatcher();
            var root = dispatcher.getRoot();
            if (root.getChild("Map") != null) throw new AssertionError("The capital alias /Map still exists");
            var map = root.getChild("map");
            if (map == null) throw new AssertionError("/map is not registered");
            for (String removed : new String[] {"Version", "share", "picture", "area", "view", "network", "karte", "settings"}) {
                if (map.getChild(removed) != null) throw new AssertionError("Removed command still exists: /map " + removed);
            }
            var team = map.getChild("team");
            if (team == null) throw new AssertionError("/map team is not registered");
            if (team.canUse(source)) throw new AssertionError("/map team is visible without owner or team rights");
            var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse("map ", source)).join().getList().stream()
                    .map(com.mojang.brigadier.suggestion.Suggestion::getText).toList();
            if (suggestions.contains("team")) throw new AssertionError("/map team is suggested without owner or team rights");
            if (!io.github.josuam.milosmap.share.Diagnostics.adminAvailable() && suggestions.contains("lobby")) {
                throw new AssertionError("/map lobby is suggested without the admin key");
            }
            for (String command : new String[] {"map nonsense", "map share", "map share maybe", "map picture", "map area", "map view",
                    "map network", "map position", "map position maybe", "map world nonsense", "map help", "map help nonsense",
                    "map help team", "map help lobby", "map version", "map Version", "map maps", "map report", "map lobby", "map team",
                    "map mini nonsense", "map team add nobody", "map waypoints x"}) {
                try {
                    dispatcher.execute(command, source);
                } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                    throw new AssertionError("/" + command + " would go to the server: " + e.getMessage());
                }
            }
        });
        // /map report zeigt jetzt auch ohne Kartenzeile seine Vorschau: erst schließen.
        ctx.waitTicks(5);
        ctx.setScreen(() -> null);
        ctx.runOnClient(mc -> mc.player.connection.sendCommand("map off"));
        ctx.waitTicks(40);
        if (Settings.enabled || MilosMapClient.store() != null) throw new AssertionError("/map off did not switch the mod off");
        ctx.runOnClient(mc -> mc.player.connection.sendCommand("map"));
        ctx.waitTicks(10);
        if (ctx.computeOnClient(mc -> mc.gui.screen() != null)) throw new AssertionError("The map opens although the mod is off");
        ctx.runOnClient(mc -> mc.player.connection.sendCommand("map on"));
        ctx.waitFor(mc -> MilosMapClient.store() != null, 600);
    }

    /** Dragging the height slider in the Nether must not leave a map layer behind for every height it passes. */
    private static void checkHeightSlider(ClientGameTestContext ctx, java.util.List<String> problems) {
        ctx.setScreen(() -> new MapScreen("settings"));
        ctx.waitTicks(5);
        for (int y : new int[] {65, 60, 55, 50}) {
            ctx.runOnClient(mc -> {
                // The position on the slider as it is hit: its track starts 6 points inside the 206 points of the element.
                if (!((MapScreen) mc.gui.screen()).press("nether_y", ((y - 5) / 122.0 * 194 + 6) / 206)) throw new AssertionError("No height slider");
            });
            ctx.waitTicks(25);
        }
        ctx.setScreen(() -> null);
        ctx.waitTicks(40);
        var layers = ctx.computeOnClient(mc -> MilosMapClient.store().layers());
        for (int y : new int[] {65, 60, 55}) {
            if (layers.contains("minecraft_the_nether_y" + y)) problems.add("Height slider left a layer behind: y" + y + " in " + layers);
        }
        if (Settings.netherY != 50) problems.add("Height slider did not keep the chosen height: " + Settings.netherY);
        Settings.netherY = 70;
        Settings.save();
        ctx.waitTicks(10);
    }

    /** An area with the same name on another server is another area. */
    private static void checkPresetsOfTwoWorlds(java.util.List<String> problems) {
        var before = java.util.List.copyOf(Settings.presets);
        Settings.presets.clear();
        Settings.putPreset(new Settings.Preset("Spawn", 0, 0, 100, 100, 16, "minecraft_overworld", "server_island"));
        Settings.putPreset(new Settings.Preset("Spawn", 5000, 5000, 5100, 5100, 16, "minecraft_overworld", "server_other"));
        var island = Settings.presets.stream().filter(p -> p.world().equals("server_island")).findFirst().orElse(null);
        var other = Settings.presets.stream().filter(p -> p.world().equals("server_other")).findFirst().orElse(null);
        if (island == null || island.x2() != 100 || other == null) problems.add("The area of the first server was overwritten: " + Settings.presets);
        Settings.presets.clear();
        Settings.presets.addAll(before);
        Settings.save();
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
            Settings.setPresetRange("Cave", "", -61, -50);
        });
        ctx.waitTicks(600);
        int cut = ctx.computeOnClient(mc -> heightAt(x, z));
        if (cut != -55) problems.add("The cross-section did not look below the roof: height " + cut);
        ctx.runOnClient(mc -> Settings.setPresetRange("Cave", "", null, null));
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
        var region = MilosMapClient.store().region("minecraft_overworld", Math.floorDiv(x, 512), Math.floorDiv(z, 512), false);
        return region == null ? Integer.MIN_VALUE : region.height[Region.LAYERS - 1][Region.index(x, z)];
    }

    private static void checkRender(ClientGameTestContext ctx, ImageRenderer.Request request, int expectedWidth, int expectedHeight) {
        MilosMapClient.lastExport = null;
        MilosMapClient.renderFailed = false;
        ctx.runOnClient(mc -> MilosMapClient.startRender(request));
        ctx.waitFor(mc -> MilosMapClient.lastExport != null || MilosMapClient.renderFailed, 1200);
        Path image = MilosMapClient.lastExport;
        if (image == null) throw new AssertionError("No image: " + MilosMapClient.renderStatus.getString());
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
