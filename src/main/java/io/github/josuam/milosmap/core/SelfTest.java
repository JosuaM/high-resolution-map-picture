package io.github.josuam.milosmap.core;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import javax.imageio.ImageIO;

/**
 * Tests the core without Minecraft: builds a small made-up world (hills, lake, tree, house), stores it, loads it again and
 * draws it. Run with {@code ./gradlew selfTest}, or {@code java -cp build/classes/java/main io.github.josuam.milosmap.core.SelfTest <folder>}.
 */
public final class SelfTest {
    private static void require(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("Failed: " + what);
    }

    /** Umzug vom alten Namen: nichts überschreiben, nichts verlieren, Tasten behalten. */
    private static void migration(java.nio.file.Path folder) throws Exception {
        var game = folder.resolve("profiles/a");
        var config = game.resolve("config");
        java.nio.file.Files.createDirectories(game.resolve("high-resolution-map-picture/server_x"));
        java.nio.file.Files.createDirectories(config);
        java.nio.file.Files.writeString(config.resolve("high-resolution-map-picture-share.properties"), "line=1");
        java.nio.file.Files.writeString(config.resolve("hrmp-stats.json"), "{}");
        java.nio.file.Files.writeString(folder.resolve("profiles/high-resolution-map-picture-key.txt"), "key.keyboard.m");
        java.nio.file.Files.writeString(game.resolve("options.txt"), "key_key.high_resolution_map_picture.open:key.keyboard.m\nkey_key.hrmp_minimap.zoom:key.keyboard.n\n");
        require(Migration.run(game, config).isEmpty(), "migration without problems");
        require(java.nio.file.Files.isDirectory(game.resolve("milos-map/server_x")), "map folder moved");
        require(java.nio.file.Files.isRegularFile(config.resolve("milos-map-share.properties")), "share line moved");
        require(java.nio.file.Files.isRegularFile(config.resolve("milosmap-stats.json")), "stats moved");
        require(java.nio.file.Files.isRegularFile(folder.resolve("profiles/milos-map-key.txt")), "key memory moved");
        require(java.nio.file.Files.readString(game.resolve("options.txt")).equals("key_key.milos_map.open:key.keyboard.m\nkey_key.milosmap_minimap.zoom:key.keyboard.n\n"), "keys renamed");
        java.nio.file.Files.writeString(config.resolve("high-resolution-map-picture-share.properties"), "line=old");
        Migration.run(game, config);
        require(java.nio.file.Files.readString(config.resolve("milos-map-share.properties")).equals("line=1"), "never overwrites");
    }

    public static void main(String[] args) throws Exception {
        // Sharing first: it ends the program by itself if something fails.
        io.github.josuam.milosmap.share.core.SelfTest.main(args);
        Path folder = Path.of(args.length > 0 ? args[0] : "selftest");
        Files.createDirectories(folder);
        keptImagesAndShownTiles(folder);
        migration(folder.resolve("umzug-" + System.nanoTime()));
        farColours();
        lighting();
        movement();
        changelog();
        autoJoin();
        io.github.josuam.milosmap.waypoints.WaypointsSelfTest.run();
        io.github.josuam.milosmap.report.ReportSelfTest.run();
        io.github.josuam.milosmap.inbox.InboxSelfTest.run();
        io.github.josuam.milosmap.tasks.TasksSelfTest.run();
        io.github.josuam.milosmap.trail.TrailSelfTest.run();
        io.github.josuam.milosmap.minimap.MinimapSelfTest.run();
        io.github.josuam.milosmap.stats.StatsSelfTest.run();
        measures();
        savingDoesNotBlock(folder);
        storeKeepsTrack();
        edgeMarks();
        MapStore store = new MapStore(folder.resolve("world"), 8);

        writeNoiseTexture(store, "minecraft/block/grass_block_top", 0x6fa843, 22);
        writeNoiseTexture(store, "minecraft/block/stone", 0x7d7d7d, 14);
        writeNoiseTexture(store, "minecraft/block/sand", 0xdccb8a, 8);
        writeWaterTexture(store, "minecraft/block/water_still", 0x3f76e4, 180);
        writeLeavesTexture(store, "minecraft/block/oak_leaves");
        writeNoiseTexture(store, "minecraft/block/oak_log_top", 0x9c7f4e, 18);
        writePlantTexture(store, "minecraft/block/poppy");
        writeNoiseTexture(store, "minecraft/block/bricks", 0x96574b, 20);

        int grass = store.palette.idFor("minecraft/block/grass_block_top", Palette.OPAQUE, Textures.averageColor(readTexture(store, "minecraft/block/grass_block_top")), "grass_block");
        int stone = store.palette.idFor("minecraft/block/stone", Palette.OPAQUE, 0x7d7d7d, "stone");
        int sand = store.palette.idFor("minecraft/block/sand", Palette.OPAQUE, 0xdccb8a, "sand");
        int water = store.palette.idFor("minecraft/block/water_still", Palette.WATER, 0x3f76e4, "water");
        int leaves = store.palette.idFor("minecraft/block/oak_leaves", Palette.LEAVES | Palette.OPAQUE, 0x3a7d2a, "oak_leaves");
        int log = store.palette.idFor("minecraft/block/oak_log_top", Palette.OPAQUE, 0x9c7f4e, "oak_log");
        int poppy = store.palette.idFor("minecraft/block/poppy", 0, 0xaa3030, "poppy");
        int bricks = store.palette.idFor("minecraft/block/bricks", Palette.OPAQUE, 0x96574b, "bricks");

        Region region = store.region("minecraft:overworld", 0, 0, true);
        Random random = new Random(7);
        for (int z = 0; z < 160; z++) {
            for (int x = 0; x < 160; x++) {
                int i = Region.index(x, z);
                double hillHeight = 64 + 9 * Math.sin(x / 17.0) + 7 * Math.cos(z / 13.0) + 3 * Math.sin((x + z) / 6.0);
                int h = (int) Math.round(hillHeight);
                short[] ids = new short[3], heights = new short[3];
                int[] tints = new int[3];
                Arrays.fill(tints, 0xFFFFFF);
                if (h < 62) {
                    ids[0] = (short) water; heights[0] = 62; tints[0] = 0x3f76e4;
                    ids[2] = (short) sand; heights[2] = (short) h;
                } else if (h < 64) {
                    ids[2] = (short) sand; heights[2] = (short) h;
                } else {
                    ids[2] = (short) grass; heights[2] = (short) h; tints[2] = 0x7cbd6b;
                    if (random.nextInt(9) == 0) { ids[0] = (short) poppy; heights[0] = (short) (h + 1); }
                }
                if (h > 72) { ids[2] = (short) stone; heights[2] = (short) h; tints[2] = 0xFFFFFF; }
                region.set(i, ids, heights, tints);
            }
        }
        // A tree and a house (brick roof, higher than the terrain).
        for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
            if (dx * dx + dz * dz > 10) continue;
            int i = Region.index(60 + dx, 70 + dz);
            region.set(i, new short[] {(short) leaves, 0, 0}, new short[] {78, 0, 0}, new int[] {0x59ae30, 0, 0});
        }
        region.set(Region.index(60, 70), new short[] {(short) log, 0, 0}, new short[] {80, 0, 0}, new int[] {0xFFFFFF, 0, 0});
        for (int dz = 0; dz < 6; dz++) for (int dx = 0; dx < 8; dx++) {
            region.set(Region.index(90 + dx, 100 + dz), new short[] {(short) bricks, 0, 0}, new short[] {90, 0, 0}, new int[] {0xFFFFFF, 0, 0});
        }
        // Negative Höhen (der tiefe Untergrund) müssen die Datei ebenfalls exakt überstehen.
        region.set(Region.index(4, 4), new short[] {0, 0, (short) stone}, new short[] {0, 0, -61}, new int[] {0, 0, 0xFFFFFF});
        store.saveAll();

        // Load again, so that saving and reading are tested as well.
        MapStore reloaded = new MapStore(folder.resolve("world"), 8);
        Region loaded = reloaded.region("minecraft:overworld", 0, 0, false);
        if (loaded == null) throw new IllegalStateException("Tile was not loaded again");
        for (int layer = 0; layer < Region.LAYERS; layer++) {
            if (!Arrays.equals(loaded.paletteId[layer], region.paletteId[layer])) throw new IllegalStateException("Palette ids changed in layer " + layer);
            if (!Arrays.equals(loaded.height[layer], region.height[layer])) throw new IllegalStateException("Heights changed in layer " + layer);
            if (!Arrays.equals(loaded.tint[layer], region.tint[layer])) throw new IllegalStateException("Tints changed in layer " + layer);
        }

        for (int px : new int[] {4, 16}) {
            Path image = folder.resolve("test-" + px + ".png");
            long t0 = System.nanoTime();
            ImageRenderer.Result result = ImageRenderer.render(reloaded, "minecraft:overworld", new ImageRenderer.Request(0, 0, 159, 159, px, 40), image, null);
            System.out.println(px + " px/block: " + result.pixelWidth() + "x" + result.pixelHeight() + ", " + result.bytes() / 1024 + " KB, " + (System.nanoTime() - t0) / 1_000_000 + " ms, known " + result.knownBlocks());
            BufferedImage bi = ImageIO.read(image.toFile());
            if (bi.getWidth() != 160 * px || bi.getHeight() != 160 * px) throw new IllegalStateException("Wrong image size");
        }
        // Drawing in strips (tiny buffer, several bands per block row) must give exactly the same image.
        Path normal = folder.resolve("test-16.png"), banded = folder.resolve("test-16-bands.png");
        ImageRenderer.bufferBytes = 2L * 4 * 2560 * 3; // three pixel rows per band
        try {
            ImageRenderer.render(reloaded, "minecraft:overworld", new ImageRenderer.Request(0, 0, 159, 159, 16, 40), banded, null);
        } finally {
            ImageRenderer.bufferBytes = 48L << 20;
        }
        BufferedImage b1 = ImageIO.read(normal.toFile()), b2 = ImageIO.read(banded.toFile());
        for (int y = 0; y < b1.getHeight(); y++) for (int x = 0; x < b1.getWidth(); x++) {
            if (b1.getRGB(x, y) != b2.getRGB(x, y)) throw new IllegalStateException("Bands differ at " + x + "," + y);
        }
        // An area beyond the edge: unknown blocks stay transparent.
        ImageRenderer.render(reloaded, "minecraft:overworld", new ImageRenderer.Request(140, 140, 200, 200, 8, 40), folder.resolve("test-edge.png"), null);
        // Coordinates at the end of the number range would make the loops run for ever: such a request is refused.
        if (ImageRenderer.check(new ImageRenderer.Request(Integer.MAX_VALUE, 0, Integer.MAX_VALUE, 0, 1, 40)) == null
                || ImageRenderer.check(new ImageRenderer.Request(0, Integer.MIN_VALUE, 0, Integer.MIN_VALUE, 1, 40)) == null
                || ImageRenderer.check(new ImageRenderer.Request(-30_000_000, -30_000_000, -29_999_000, -29_999_000, 1, 40)) != null) {
            throw new IllegalStateException("Coordinates at the edge of the number range are not handled");
        }
        // Even when memory runs out, no half-written image stays behind.
        Path broken = folder.resolve("test-memory.png");
        try {
            ImageRenderer.render(reloaded, "minecraft:overworld", new ImageRenderer.Request(0, 0, 40, 40, 4, 40), broken, new ImageRenderer.Progress() {
                @Override public void report(double fraction) { throw new OutOfMemoryError("test"); }
                @Override public boolean cancelled() { return false; }
            });
            throw new IllegalStateException("The memory error was swallowed");
        } catch (OutOfMemoryError expected) {
            if (Files.exists(broken.resolveSibling(broken.getFileName() + ".tmp")) || Files.exists(broken)) throw new IllegalStateException("A half-written image was left behind");
        }
        // A tile on disk is not "missing", and a tile that does not exist is.
        if (!reloaded.tileFileExists("minecraft:overworld", 0, 0) || reloaded.tileFileExists("minecraft:overworld", 77, 77)) {
            throw new IllegalStateException("tileFileExists is wrong");
        }
        int[] overview = Overview.colors(loaded, new Textures(reloaded));
        BufferedImage overviewImage = new BufferedImage(160, 160, BufferedImage.TYPE_INT_ARGB);
        for (int z = 0; z < 160; z++) for (int x = 0; x < 160; x++) overviewImage.setRGB(x, z, overview[z * Region.SIZE + x]);
        ImageIO.write(overviewImage, "png", folder.resolve("test-overview.png").toFile());
        // Biome colours are blended when drawing: a hard edge becomes a smooth one, plain blocks stay untouched.
        Region biome = new Region(5, 5);
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            biome.set(Region.index(x, z), new short[] {0, 0, (short) grass}, new short[] {0, 0, 64}, new int[] {0xFFFFFF, 0xFFFFFF, x < 8 ? 0x000000 : 0x707070});
        }
        Tints.Tiles only = (x, z) -> x >= 0 && z >= 0 && x < 16 && z < 16 ? biome : null;
        if (Tints.blended(only, biome, 0, 4, 2) != 0 || Tints.blended(only, biome, 8, 4, 2) != 0x404040) throw new IllegalStateException("Blending wrong");
        // Der schnelle Weg innerhalb der eigenen Kachel mischt wie der allgemeine über die Nachbarsuche.
        Region mixed = new Region(0, 0);
        java.util.Random mix = new java.util.Random(7);
        for (int z = 90; z < 130; z++) for (int x = 90; x < 130; x++) {
            mixed.set(Region.index(x, z), new short[] {0, 0, (short) (mix.nextBoolean() ? grass : 0)}, new short[] {0, 0, 64}, new int[] {0, 0, mix.nextInt(0xFFFFFF)});
        }
        for (int z = 100; z < 120; z++) for (int x = 100; x < 120; x++) {
            // Dieselbe Säule, einmal als eigene Kachel und einmal als fremde Stelle: dann läuft die Nachbarsuche.
            if (Tints.blended((a, b) -> mixed, mixed, x, z, 2) != Tints.blended((a, b) -> mixed, mixed, x + 7 * Region.SIZE, z, 2)) {
                throw new IllegalStateException("Fast blending differs at " + x + " " + z);
            }
        }
        // Chunk times: known chunks of an older map get the age of their tile; a new look is remembered.
        Files.deleteIfExists(reloaded.root().resolve(MapStore.folderName("minecraft:overworld")).resolve("t.0.0.bin")); // from an earlier run
        ChunkTimes times = new ChunkTimes(reloaded);
        if (times.seconds("minecraft:overworld", 0, 0) == 0 || times.seconds("minecraft:overworld", 20, 20) != 0) throw new IllegalStateException("Times of an old map wrong");
        times.mark("minecraft:overworld", loaded, 20, 20, 2_000_000_000L);
        times.save();
        if (new ChunkTimes(reloaded).seconds("minecraft:overworld", 20, 20) != 2_000_000_000) throw new IllegalStateException("Time not saved");
        // Gray textures keep the values of the file (Java would brighten them).
        Path gray = folder.resolve("gray.png");
        BufferedImage g = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) g.getRaster().setSample(x, y, 0, 125);
        ImageIO.write(g, "png", gray.toFile());
        if (Textures.readSquare(gray, new int[1])[0] != 0xFF7D7D7D) throw new IllegalStateException("Gray texture changed: " + Integer.toHexString(Textures.readSquare(gray, new int[1])[0]));
        // Names and layers: a name never turns into a dimension, and two underscores only separate the parts.
        expect(Names.sanitize(" Insel  Ozean__/x "), "Insel Ozean_ x");
        expect(Names.fileName("Base_Overworld", "w", Names.belowLayer("minecraft:the_nether", 70), new ImageRenderer.Request(1, 2, 3, 4, 8, 0),
                java.time.LocalDateTime.of(2026, 1, 2, 3, 4, 5)), "Base_Overworld__nether-y70__x1_z2_x3_z4__8px__2026-01-02_03.04.05.png");
        expect(Names.label(Names.roofLayer("minecraft:the_nether")), "nether-roof");
        expect(Names.dimensionOf("minecraft_the_nether_y-10"), "minecraft_the_nether");
        // A flat face is drawn where it is; upright faces are drawn leaning to the north.
        int[] red = new int[256];
        java.util.Arrays.fill(red, 0xFFFF0000);
        float[][] uv = {{0, 0}, {0, 1}, {1, 1}, {1, 0}};
        TopView.View half = TopView.draw(java.util.List.of(new TopView.Face(new float[][] {{0, 0.5f, 0}, {0, 0.5f, 1}, {0.5f, 0.5f, 1}, {0.5f, 0.5f, 0}}, uv, red, 16, false)));
        if (half.upright() || half.argb()[0] != 0xFFFF0000 || half.argb()[15] != 0) throw new IllegalStateException("Flat face drawn wrong");
        TopView.View plant = TopView.draw(java.util.List.of(new TopView.Face(new float[][] {{0, 1, 0}, {0, 0, 0}, {1, 0, 1}, {1, 1, 1}}, uv, red, 16, true)));
        if (!plant.upright() || !plant.tinted() || plant.argb()[15 * 16] != 0 || plant.argb()[8 * 16 + 8] != 0xFFFF0000) throw new IllegalStateException("Plant drawn wrong");
        // Xaero's World Map: one saved tile of grass, sand under water and a named biome.
        Path xaero = folder.resolve("0_0.zip");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(xaero))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("region.xaero"));
            var out = new java.io.DataOutputStream(zip);
            out.writeByte(255);
            out.writeInt((8 << 16) | 8);
            out.writeByte(0x12); // tile chunk 1, 2
            for (int tile = 0; tile < 16; tile++) {
                if (tile != 0) { out.writeInt(-1); continue; }
                for (int i = 0; i < 256; i++) {
                    if (i == 0) {
                        // Sand under water: new block state, one overlay, top height and a new biome.
                        out.writeInt(1 | 2 | 0x200000 | 0x1000000 | 0x100000 | 0x400000 | (60 << 12));
                        out.writeByte(10);
                        out.writeUTF("");
                        out.writeByte(8);
                        out.writeUTF("Name");
                        out.writeUTF("minecraft:sand");
                        out.writeByte(0);
                        out.writeByte(62);
                        out.writeByte(1);
                        out.writeInt(10 << 11);
                        out.writeUTF("minecraft:ocean");
                    } else {
                        out.writeInt(70 << 12); // grass
                    }
                }
                out.writeByte(0);
                out.writeInt(0);
                out.writeByte(0);
            }
            out.flush();
            zip.closeEntry();
        }
        java.util.List<XaeroImport.Column> columns = new java.util.ArrayList<>();
        int[] corner = new int[2];
        XaeroImport.read(xaero, 0, 0, (x, z, c) -> {
            if (columns.isEmpty()) { corner[0] = x; corner[1] = z; }
            columns.add(c);
        });
        XaeroImport.Column under = columns.get(0), meadow = columns.get(1);
        if (columns.size() != 256 || corner[0] != 64 || corner[1] != 128 || !under.block().equals("minecraft:sand") || under.height() != 60 || under.top() != 62
                || !under.overlays().equals(java.util.List.of("minecraft:water[level=0]")) || !under.biome().equals("minecraft:ocean")
                || !meadow.block().startsWith("minecraft:grass_block") || meadow.height() != 70) throw new IllegalStateException("Xaero file read wrong: " + under + " " + meadow);

        // Choosing one of several Xaero maps by the name Xaero shows.
        Path world = folder.resolve("profiles/one/xaero/world-map/Multiplayer_Example.org");
        for (String id : new String[] {"mw$1", "mw$2"}) {
            Files.createDirectories(world.resolve("null").resolve(id));
            Files.copy(xaero, world.resolve("null").resolve(id).resolve("0_0.zip"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        Files.copy(xaero, world.resolve("null/mw$2/1_0.zip"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(world.resolve("dimension_config.txt"), "MWName:mw$2:Main" + System.lineSeparator());
        var maps = XaeroImport.maps(folder.resolve("profiles"), "server_example.org");
        if (maps.size() != 2 || !maps.get(0).name().equals("Main") || maps.get(0).files() != 2) throw new IllegalStateException("Xaero maps wrong: " + maps);
        var chosen = XaeroImport.sources(null, "server_example.org", folder.resolve("profiles"), "Main");
        if (chosen.size() != 1 || !chosen.get(0).endsWith("mw$2")) throw new IllegalStateException("Xaero choice wrong: " + chosen);

        // A palette line that could not be written must not shift the ids of all blocks that come after it.
        Path paletteFolder = folder.resolve("palette-" + System.nanoTime());
        Files.createDirectories(paletteFolder);
        Path paletteFile = paletteFolder.resolve("palette.txt"), aside = paletteFolder.resolve("aside.txt");
        Palette written = new Palette(paletteFile);
        int idA = written.idFor("a", 0, 1, "a");
        Files.move(paletteFile, aside);
        Files.createDirectories(paletteFile.resolve("blocked")); // now neither appending nor replacing works
        int idB = written.idFor("b", 0, 2, "b");
        Files.delete(paletteFile.resolve("blocked"));
        Files.delete(paletteFile);
        Files.move(aside, paletteFile);
        int idC = written.idFor("c", 0, 3, "c");
        Palette again = new Palette(paletteFile);
        if (again.get(idA) == null || again.get(idB) == null || again.get(idC) == null
                || !again.get(idB).texture().equals("b") || !again.get(idC).texture().equals("c")) {
            throw new IllegalStateException("One failed write shifted the palette: " + Files.readAllLines(paletteFile));
        }

        // A line that was only half written (game killed) must not swallow the next one.
        Files.writeString(paletteFile, "half", java.nio.file.StandardOpenOption.APPEND);
        Palette cut = new Palette(paletteFile);
        int idD = cut.idFor("d", 0, 4, "d");
        Palette reread = new Palette(paletteFile);
        if (reread.get(idD) == null || !reread.get(idD).texture().equals("d") || !reread.get(idC).texture().equals("c")) {
            throw new IllegalStateException("A half written line shifted the palette: " + Files.readAllLines(paletteFile));
        }

        // Several worlds behind one server address: which map is taken, and that the choice is remembered.
        Path servers = folder.resolve("servers-" + System.nanoTime());
        Files.createDirectories(servers.resolve("server_x"));
        Worlds worlds = new Worlds(servers, "server_x");
        if (!worlds.untouched()) throw new IllegalStateException("A server without any tile counts as known");
        String island = "minecraft:overworld|63|-64|384|0,0", lobby = "minecraft:overworld|-63|-64|384|8,8", nether = "minecraft:the_nether|32|0|256|0,0";
        java.util.function.BiFunction<Integer, Integer, java.util.List<Worlds.Score>> main = (checked, same) -> java.util.List.of(new Worlds.Score("server_x", checked, same));
        expect(String.valueOf(worlds.decide(island, main.apply(500, 480), false)), "server_x");
        expect(String.valueOf(worlds.decide(island, main.apply(500, 40), false)), "other_server_x_2");
        expect(String.valueOf(worlds.decide(island, main.apply(100, 90), false)), "null");
        expect(String.valueOf(worlds.decide(island, java.util.List.of(new Worlds.Score("server_x", 500, 40), new Worlds.Score("other_server_x_2", 100, 95)), false)), "null");
        expect(String.valueOf(worlds.decide(island, main.apply(100, 90), true)), "server_x");
        expect(String.valueOf(worlds.decide(island, main.apply(0, 0), true)), "server_x");
        worlds.assign(island, "server_x", false);
        worlds.assign(lobby, "other_server_x_2", true);
        Worlds remembered = new Worlds(servers, "server_x");
        expect(remembered.mapOf(island) + " " + remembered.mapOf(lobby) + " " + remembered.pinned(island) + " " + remembered.pinned(lobby), "server_x other_server_x_2 false true");
        expect(remembered.newMap(), "other_server_x_3");
        // Nothing to compare: a known world keeps its map, a new dimension is the normal world, another spawn point is not.
        expect(String.valueOf(remembered.decide(island, main.apply(0, 0), true)), "server_x");
        expect(String.valueOf(remembered.decide(nether, main.apply(0, 0), true)), "server_x");
        expect(String.valueOf(remembered.decide("minecraft:overworld|63|-64|384|9000,9000", main.apply(0, 0), true)), "other_server_x_3");

        sharedMap(folder);

        System.out.println("Self test passed: " + folder.toAbsolutePath());
    }

    /** Spielerköpfe gleiten ruhig zwischen den Meldungen, ziehen nach Stillstand kurz nach und springen bei großen Sprüngen. */
    private static void movement() {
        Tracks tracks = new Tracks();
        for (int i = 0; i <= 3; i++) tracks.heard("a", "overworld", 10 * i, 0, 2000L * i);
        if (Math.abs(tracks.at("a", 2000 + 3000).x() - 15) > 0.01) throw new IllegalStateException("No calm movement: " + tracks.at("a", 5000).x());
        if (tracks.at("a", 100_000).x() != 30) throw new IllegalStateException("Does not stop at the last place");
        tracks.heard("a", "overworld", 30, 0, 9000); // unverändert: zählt nicht
        tracks.heard("a", "overworld", 40, 0, 60_000); // nach langem Stillstand
        if (tracks.at("a", 59_000).x() != 30) throw new IllegalStateException("Glides slowly after standing still");
        if (tracks.at("a", 62_000).x() != 40) throw new IllegalStateException("Does not catch up within one step");
        tracks.heard("a", "overworld", 500, 0, 61_000);
        if (tracks.at("a", 61_100).x() != 500) throw new IllegalStateException("A jump is not set directly");
        tracks.heard("a", "the_nether", 501, 0, 62_000);
        if (tracks.at("a", 62_100).x() != 501) throw new IllegalStateException("A dimension change is not set directly");
        tracks.keep(java.util.Set.of());
        if (tracks.at("a", 62_000) != null) throw new IllegalStateException("A player who left stays");
    }

    /** {@code /map changelog} zeigt die neueste Fassung mit neuen Funktionen; reine Fehlerbehebungen nicht. */
    private static void changelog() throws java.io.IOException {
        Changelog.Entry entry = Changelog.latestMajor("# Änderungen\n\n## 3\n**Fehlerbehebung**\n\n- c\n\n## 2\n**Großes Update**\n\n- b lang\n  umbrochen\n- b2\n\n## 1\n**Großes Update**\n- a\n");
        if (entry == null || !entry.version().equals("2") || !entry.lines().equals(java.util.List.of("b lang umbrochen", "b2"))) {
            throw new IllegalStateException("Changelog read wrong: " + entry);
        }
        if (Changelog.latestMajor("## 3\n**Fehlerbehebung**\n- c\n") != null) throw new IllegalStateException("A bugfix counts as major");
        Path real = Path.of("CHANGELOG.md");
        if (Files.exists(real) && Changelog.latestMajor(Files.readString(real)) == null) throw new IllegalStateException("The real changelog has no major entry");
    }

    /** Die Beleuchtung: eben bleibt unverändert, Türme werfen Schatten nach Südosten, Gruben sind dunkler, auch über Kachelränder. */
    private static void lighting() throws Exception {
        Light flat = new Light((x, z) -> 64, 40, 100);
        flat.at(0, 0, 64, false, true);
        if (flat.light(0.5f, 0.5f, 0.1f) != 1 || flat.shade(0.5f, 0.5f) != 0) throw new IllegalStateException("Flat ground is not neutral");
        Light tower = new Light((x, z) -> x == 0 && z == 0 ? 72 : 64, 40, 100);
        tower.at(2, 1, 64, false, true);
        float behind = tower.shade(0.5f, 0.5f);
        tower.at(-2, -1, 64, false, true);
        if (behind <= 0.05f || tower.shade(0.5f, 0.5f) != 0) throw new IllegalStateException("The shadow falls the wrong way");
        tower.at(0, 0, 72, false, true);
        if (tower.light(0.02f, 0.5f, 0.1f) <= tower.light(0.98f, 0.5f, 0.1f)) throw new IllegalStateException("A raised block has no edges");
        Light pit = new Light((x, z) -> Math.abs(x) < 3 && Math.abs(z) < 3 ? 58 : 64, 40, 100);
        pit.at(0, 0, 58, false, false);
        if (pit.light(0.5f, 0.5f, 0) >= 0.85f) throw new IllegalStateException("A pit is not darker");
        Light missing = new Light((x, z) -> Short.MIN_VALUE, 40, 100);
        missing.at(0, 0, 64, false, true);
        if (missing.light(0.5f, 0.5f, 0.1f) != 1 || missing.shade(0.5f, 0.5f) != 0) throw new IllegalStateException("Unknown heights change the light");
        // Über einem Höhenfeld (Kartenbilder) und über die Schnittstelle (Export) kommt dasselbe heraus.
        int side = 64, margin = 21;
        short[] ground = new short[side * side];
        java.util.Random rough = new java.util.Random(11);
        for (int i = 0; i < ground.length; i++) ground[i] = rough.nextInt(20) == 0 ? Short.MIN_VALUE : (short) (60 + rough.nextInt(12));
        Light quick = new Light(ground, side, margin, 40, 100);
        Light general = new Light((x, z) -> x + margin < 0 || z + margin < 0 || x + margin >= side || z + margin >= side
                ? Short.MIN_VALUE : ground[(z + margin) * side + x + margin], 40, 100);
        for (int z = -margin; z < side - margin; z++) {
            for (int x = -margin; x < side - margin; x++) {
                quick.at(x, z, 64, false, true);
                general.at(x, z, 64, false, true);
                if (quick.light(0.1f, 0.9f, 0.1f) != general.light(0.1f, 0.9f, 0.1f) || quick.shade(0.3f, 0.6f) != general.shade(0.3f, 0.6f)) {
                    throw new IllegalStateException("The two ways light differently at " + x + " " + z);
                }
            }
        }
        // Übersicht einer Kachel: Eine Mauer am Ostrand der westlichen Nachbarkachel beschattet ihren Westrand.
        Path folder = Files.createTempDirectory("milosmap-light");
        MapStore store = new MapStore(folder, 8);
        short stone = (short) store.palette.idFor("minecraft/block/stone", Palette.OPAQUE, 0xFF808080, "stone");
        Region west = new Region(-1, 0), here = new Region(0, 0);
        for (int z = 0; z < Region.SIZE; z++) {
            for (int x = 0; x < Region.SIZE; x++) {
                west.set(Region.index(x, z), new short[] {0, 0, stone}, new short[] {0, 0, (short) (x == Region.SIZE - 1 ? 74 : 64)}, new int[] {0, 0, 0xFFFFFF});
                here.set(Region.index(x, z), new short[] {0, 0, stone}, new short[] {0, 0, 64}, new int[] {0, 0, 0xFFFFFF});
            }
        }
        store.keep("minecraft_overworld", west);
        store.keep("minecraft_overworld", here);
        Textures textures = new Textures(store);
        Overview.Shading shading = new Overview.Shading(40, 100, (dx, dz) -> store.heights("minecraft_overworld", dx, dz));
        int[] lit = Overview.colors(here, textures, 1, shading), plain = Overview.colors(here, textures);
        int edge = 100 * Region.SIZE + 2, middle = 100 * Region.SIZE + 200;
        if ((lit[edge] & 255) >= (lit[middle] & 255) - 8) throw new IllegalStateException("No shadow across the tile edge");
        if (lit[middle] != plain[middle]) throw new IllegalStateException("Light changed flat ground");
        if ((Overview.colors(here, textures, 4, new Overview.Shading(40, 100, null))[0] & 0xFF000000) == 0) {
            throw new IllegalStateException("The coarse lit picture is empty");
        }
        long before = store.surroundingStamp("minecraft_overworld", 0, 0);
        west.set(0, new short[] {0, 0, stone}, new short[] {0, 0, 90}, new int[] {0, 0, 0xFFFFFF});
        west.write(folder.resolve("minecraft_overworld").resolve("r.-1.0.hrm"));
        if (new MapStore(folder, 8).surroundingStamp("minecraft_overworld", 0, 0) == before) {
            throw new IllegalStateException("A changed neighbour keeps the old lit image");
        }
    }

    /** Abgelegte Kartenbilder gelten nur für genau den Stand der Dateien; zum Zeichnen gelesene Kacheln werden geteilt. */
    /** Weit draußen hat jeder Block dieselbe Farbe wie der Durchschnitt des nah gezeichneten: Wasser, Laub, Pflanzen und Glas. */
    private static void farColours() throws Exception {
        MapStore store = new MapStore(Files.createTempDirectory("milosmap-far"), 8);
        writeNoiseTexture(store, "t/stone", 0x7F7F7F, 12);
        writeWaterTexture(store, "t/water", 0xB0B0B0, 180);
        writeLeavesTexture(store, "t/leaves");
        writePlantTexture(store, "t/plant");
        BufferedImage pane = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < 16; i++) { pane.setRGB(i, 0, 0xFFE0F0F8); pane.setRGB(0, i, 0xFFE0F0F8); }
        save(store, "t/glass", pane);
        String[] names = {"t/water", "t/leaves", "t/plant", "t/glass", "t/stone"};
        int[] flags = {Palette.WATER, Palette.LEAVES, 0, 0, Palette.OPAQUE};
        int[] tints = {0x3F76E4, 0x59AE30, 0xFFFFFF, 0xFFFFFF, 0xFFFFFF};
        short stone = (short) store.palette.idFor("t/stone", Palette.OPAQUE, 0x7F7F7F, "stone");
        Region region = new Region(0, 0);
        for (int n = 0; n < names.length; n++) {
            // Die gemerkte Durchschnittsfarbe ist absichtlich falsch: es zählt das Bild.
            short id = n == 4 ? stone : (short) store.palette.idFor(names[n], flags[n], 0xFF00FF, names[n]);
            for (int z = 0; z < 16; z++) for (int x = n * 16; x < n * 16 + 16; x++) {
                region.set(Region.index(x, z), new short[] {id, 0, stone}, new short[] {64, 0, (short) (n == 0 ? 58 : 64)}, new int[] {tints[n], 0, 0xFFFFFF});
            }
        }
        store.keep("minecraft_overworld", region);
        int[] far = Overview.colors(region, new Textures(store));
        for (int n = 0; n < names.length; n++) {
            int[] near = new ImageRenderer.Piece(store).draw("minecraft_overworld", n * 16 + 8, 8, 1, 16, 0, 100);
            int seen = far[8 * Region.SIZE + n * 16 + 8];
            for (int shift = 0; shift <= 16; shift += 8) {
                int sum = 0;
                for (int c : near) sum += c >> shift & 255;
                if (Math.abs(sum / near.length - (seen >> shift & 255)) > 3) {
                    throw new IllegalStateException(names[n] + " looks different from far away: " + Integer.toHexString(seen) + ", near " + sum / near.length + " at bit " + shift);
                }
            }
        }
    }

    private static void keptImagesAndShownTiles(Path folder) throws Exception {
        if (Files.isDirectory(folder.resolve("kept"))) { // Reste eines früheren Laufs
            try (var old = Files.walk(folder.resolve("kept"))) {
                for (Path p : old.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        MapStore store = new MapStore(folder.resolve("kept"), 8);
        String dim = "minecraft_overworld", both = dim + MapStore.SHARED;
        short stone = (short) store.palette.idFor("minecraft/block/stone", Palette.OPAQUE, 0xFF808080, "stone");
        Region region = new Region(0, 0);
        region.set(0, new short[] {0, 0, stone}, new short[] {0, 0, 64}, new int[] {0, 0, 0xFFFFFF});
        store.keep(dim, region);
        MapStore fresh = new MapStore(folder.resolve("kept"), 8);
        long stamp = fresh.fileStamp(dim, 0, 0);
        if (stamp == 0 || fresh.fileStamp(dim, 5, 5) != 0 || fresh.fileStamp(both, 0, 0) == 0 || fresh.fileStamp(both, 0, 0) == stamp) {
            throw new IllegalStateException("File stamps wrong");
        }
        Path image = fresh.imageFile(dim, 0, 0, 4);
        int[] pixels = new int[128 * 128];
        for (int i = 0; i < pixels.length; i++) pixels[i] = 0xFF000000 | i;
        ImageCache.write(image, stamp, 128, pixels);
        if (!java.util.Arrays.equals(ImageCache.read(image, stamp, 128), pixels)) throw new IllegalStateException("Kept image differs");
        if (ImageCache.read(image, stamp + 1, 128) != null || ImageCache.read(image, stamp, 256) != null) {
            throw new IllegalStateException("An outdated kept image was used");
        }
        Files.write(image, new byte[] {1, 2, 3});
        if (ImageCache.read(image, stamp, 128) != null) throw new IllegalStateException("A damaged kept image was used");
        // Zum Zeichnen: dieselbe Kachel nur einmal, eine geänderte Datei neu, für „+shared“ zusammengelegt.
        Region shown = fresh.viewRegion(dim, 0, 0);
        if (shown != fresh.viewRegion(dim, 0, 0)) throw new IllegalStateException("The shown tile was read twice");
        Region combined = fresh.viewRegion(both, 0, 0);
        if (combined != fresh.viewRegion(both, 0, 0)) throw new IllegalStateException("The combined tile was built twice");
        Region other = new Region(0, 0);
        other.set(1, new short[] {0, 0, stone}, new short[] {0, 0, 70}, new int[] {0, 0, 0xFFFFFF});
        other.write(folder.resolve("kept").resolve(MapStore.sharedLayer(dim)).resolve("r.0.0.hrm"));
        Region after = fresh.viewRegion(both, 0, 0);
        if (after == combined || !after.isKnown(1) || !after.isKnown(0)) throw new IllegalStateException("A new shared tile did not show");
        // Sieht ein Eintrag der Farbtabelle anders aus, gelten alte Bilder nicht mehr, auch nach einem Neustart.
        long before = fresh.fileStamp(dim, 0, 0);
        fresh.palette.replace(stone, "minecraft/block/stone", Palette.OPAQUE, 0xFF808080);
        if (fresh.fileStamp(dim, 0, 0) != before) throw new IllegalStateException("An unchanged colour dropped the images");
        fresh.palette.replace(stone, "minecraft/block/stone", Palette.OPAQUE, 0xFF707070);
        if (fresh.fileStamp(dim, 0, 0) == before) throw new IllegalStateException("A changed colour keeps the old images");
        if (new MapStore(folder.resolve("kept"), 8).fileStamp(dim, 0, 0) != fresh.fileStamp(dim, 0, 0)) {
            throw new IllegalStateException("The colour revision is not kept");
        }
        // Ungeschriebene Änderungen im Speicher: kein abgelegtes Bild darf gelten.
        Region held = fresh.region(dim, 0, 0, false);
        held.set(2, new short[] {0, 0, stone}, new short[] {0, 0, 65}, new int[] {0, 0, 0xFFFFFF});
        if (fresh.fileStamp(dim, 0, 0) != 0 || fresh.fileStamp(both, 0, 0) != 0) throw new IllegalStateException("Unsaved changes are ignored");
        if (!fresh.viewRegion(both, 0, 0).isKnown(2)) throw new IllegalStateException("A recorded column does not show");
    }

    /** Die Zahlen der Messanzeige sind, was ihre Namen sagen: je Minute heißt über die letzte Minute gezählt. */
    private static void measures() {
        for (int i = 0; i < 120; i++) io.github.josuam.milosmap.Messung.scanChunk(1_000_000L);
        for (int i = 0; i < 30; i++) io.github.josuam.milosmap.Messung.upload();
        io.github.josuam.milosmap.Messung.sync(500, 10);
        io.github.josuam.milosmap.Messung.sync(300, 10);
        var report = io.github.josuam.milosmap.Messung.bericht();
        expect("chunks " + report.get("scan_chunks_min").getAsInt(), "chunks 120");
        expect("uploads " + report.get("uploads_min").getAsInt(), "uploads 30");
        expect("columns " + report.get("sync_spalten_min").getAsInt(), "columns 800");
    }

    /**
     * Writing a tile takes a tenth of a second. The game thread asks the store every frame what is in memory and must not
     * wait for that.
     */
    private static void savingDoesNotBlock(Path folder) throws Exception {
        MapStore store = new MapStore(folder.resolve("busy"), 8);
        Region region = new Region(0, 0);
        Random random = new Random(1);
        for (int i = 0; i < Region.CELLS; i++) {
            region.set(i, new short[] {0, 0, (short) (1 + random.nextInt(40))}, new short[] {0, 0, (short) (60 + random.nextInt(12))},
                    new int[] {0, 0, random.nextInt(8)});
        }
        long[] writing = new long[1];
        Throwable[] failed = new Throwable[1];
        Thread writer = new Thread(() -> {
            long from = System.nanoTime();
            try {
                for (int i = 0; i < 5; i++) {
                    region.set(0, new short[] {0, 0, 1}, new short[] {0, 0, (short) (100 + i)}, new int[3]); // Unverändertes schreibt keep nicht
                    store.keep("minecraft_overworld", region);
                }
            } catch (Exception e) {
                failed[0] = e;
            }
            writing[0] = (System.nanoTime() - from) / 5;
        });
        writer.start();
        long worst = 0;
        while (writer.isAlive()) {
            long from = System.nanoTime();
            store.cachedVersion("minecraft_overworld", 0, 0);
            worst = Math.max(worst, System.nanoTime() - from);
            Thread.sleep(1);
        }
        writer.join();
        if (failed[0] != null) throw new IllegalStateException("Saving failed", failed[0]);
        System.out.println("writing a tile " + writing[0] / 1_000_000 + " ms, longest wait of the game thread " + worst / 1_000_000 + " ms");
        if (worst > writing[0] / 2) throw new IllegalStateException("The game thread waits while a tile is written: " + worst / 1_000_000 + " ms");
        Region loaded = new MapStore(folder.resolve("busy"), 8).region("minecraft_overworld", 0, 0, false);
        if (loaded == null || !Arrays.equals(loaded.paletteId[2], region.paletteId[2])) throw new IllegalStateException("The kept tile was not saved");
    }

    /** Zähler je Fläche, Sichern und kaputte Dateien des Kachelspeichers. */
    private static void storeKeepsTrack() throws Exception {
        Path folder = Files.createTempDirectory("milosmap-store");
        String dim = "minecraft_overworld";
        short[] stone = {0, 0, 4}, heights = new short[3];
        MapStore store = new MapStore(folder, 4);
        Region region = store.region(dim, 0, 0, true);
        long near = store.changes(dim, 0, 0, 31, 31), far = store.changes(dim, 64, 64, 95, 95), across = store.changes(dim, -40, 0, 10, 10), all = Region.changes();
        region.set(Region.index(5, 5), stone, heights, new int[3]);
        if (store.changes(dim, 0, 0, 31, 31) == near || store.changes(dim, -40, 0, 10, 10) == across || Region.changes() == all) throw new IllegalStateException("A change is not counted");
        if (store.changes(dim, 64, 64, 95, 95) != far) throw new IllegalStateException("A change counts for the whole tile");
        if (store.changes(dim + MapStore.SHARED, 0, 0, 511, 511) != store.changes(dim, 0, 0, 511, 511)) throw new IllegalStateException("The shared layer counts differently");
        // Verdrängen und wieder lesen ist keine Änderung; danach zählt sie weiter.
        near = store.changes(dim, 0, 0, 31, 31);
        for (int rx = 1; rx < 6; rx++) store.region(dim, rx, 0, true).set(0, stone, heights, new int[3]);
        expect("held " + (store.cachedVersion(dim, 0, 0) >= 0), "held false");
        Region again = store.region(dim, 0, 0, false);
        if (again == region || !again.isKnown(Region.index(5, 5))) throw new IllegalStateException("The dropped tile was not saved");
        if (store.changes(dim, 0, 0, 31, 31) != near) throw new IllegalStateException("Reading again counts as a change");
        again.set(Region.index(6, 5), stone, heights, new int[3]);
        if (store.changes(dim, 0, 0, 31, 31) == near) throw new IllegalStateException("The counter was lost with the tile");
        // Geändert, bis die Datei wirklich da ist; ein gescheitertes Schreiben ändert daran nichts.
        expect("dirty " + again.dirty(), "dirty true");
        Path blocked = Files.write(folder.resolve("file"), new byte[] {1});
        try {
            again.write(blocked.resolve("r.0.0.hrm"));
            throw new IllegalStateException("Writing below a file worked");
        } catch (java.io.IOException expected) {
            expect("dirty " + again.dirty(), "dirty true");
        }
        store.saveAll();
        expect("dirty " + again.dirty(), "dirty false");
        // Kaputte Dateien bleiben alle liegen, eine zweite überschreibt die erste nicht.
        for (int n = 0; n < 2; n++) {
            Files.write(folder.resolve(dim).resolve("r.9.9.hrm"), new byte[] {1, 2, 3});
            if (new MapStore(folder, 4).region(dim, 9, 9, false) != null) throw new IllegalStateException("A damaged tile was read");
        }
        byte[] whole = Files.readAllBytes(folder.resolve(dim).resolve("r.0.0.hrm"));
        Files.write(folder.resolve(dim).resolve("r.0.0.hrm"), Arrays.copyOf(whole, whole.length / 2));
        if (new MapStore(folder, 4).region(dim, 0, 0, false) != null) throw new IllegalStateException("A cut off tile was read");
        for (String name : new String[] {"r.9.9.hrm.broken", "r.9.9.hrm.broken2", "r.0.0.hrm.broken"}) {
            if (!Files.isRegularFile(folder.resolve(dim).resolve(name))) throw new IllegalStateException("Not set aside: " + name);
        }
        // Nur gerade nicht lesbar (hier: ein Ordner an der Stelle der Datei): nie beiseitelegen, nie leer neu beginnen.
        Path odd = Files.createDirectories(folder.resolve(dim).resolve("r.8.8.hrm"));
        try {
            store.region(dim, 8, 8, true);
            throw new IllegalStateException("An unreadable tile was started over");
        } catch (java.io.UncheckedIOException expected) {
            if (!Files.isDirectory(odd)) throw new IllegalStateException("An unreadable tile was moved");
        }
    }

    /** Marken am Kartenrand verdecken sich nie, wo auch immer die Spieler stehen. */
    private static void edgeMarks() {
        // Zwei mit einem Punkt Abstand gehören zusammen, auch wo ein festes Raster seine Grenze hätte.
        var near = EdgeMarks.group(java.util.List.of(new double[] {100, 85.9}, new double[] {100, 86.1}), p -> p[0], p -> p[1], 38);
        expect("groups " + near.size(), "groups 1");
        Random random = new Random(3);
        java.util.List<double[]> many = new java.util.ArrayList<>();
        for (int i = 0; i < 200; i++) many.add(new double[] {random.nextInt(2) * 370 + 28, 48 + random.nextDouble() * 150});
        var groups = EdgeMarks.group(many, p -> p[0], p -> p[1], 38);
        int members = 0;
        for (var group : groups) {
            members += group.size();
            for (var other : groups) {
                double[] a = group.get(0), b = other.get(0);
                if (group != other && Math.abs(a[0] - b[0]) < 38 && Math.abs(a[1] - b[1]) < 38) throw new IllegalStateException("Two edge markers overlap");
            }
        }
        expect("players " + members, "players 200");
        // Seitenfeld auf schmalem Schirm: die freie Fläche endet links der Mitte. Nordost zeigt trotzdem Nordost.
        double[] at = EdgeMarks.place(1100, 20, 213, 120, 28, 183, 48, 206);
        if (at == null || at[0] != 183 || at[1] >= 127) throw new IllegalStateException("Marker to the north east: " + Arrays.toString(at));
        at = EdgeMarks.place(1100, 120, 213, 120, 28, 399, 48, 206);
        expect(Math.round(at[0]) + " " + Math.round(at[1]), "399 120");
    }

    /** The files of the shared map: a base tile, a built-in tile on top, a change, and both laid over the own map. */
    private static void sharedMap(Path folder) throws Exception {
        int n = 3 * SharedFormat.CELLS;
        java.nio.ByteBuffer base = little(8 * n);
        base.putChar(2 * (2 * SharedFormat.CELLS + 5), (char) 7);                       // ground block 7 in column 5
        base.putShort(2 * n + 2 * (2 * SharedFormat.CELLS + 5), (short) 64);
        SharedFormat.Tile tile = SharedFormat.base(packed(base.array()));
        expect((int) tile.id()[2 * SharedFormat.CELLS + 5] + " " + tile.height()[2 * SharedFormat.CELLS + 5], "7 64");

        // Two columns built in: one over what the base map still shows, one over something that has changed since.
        byte[] head = "{\"tex\":[[50000,1,\"#112233\",\"mod:block\"]],\"k\":2}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.nio.ByteBuffer kachel = little(8 + head.length + 2 * 30);
        kachel.putInt(4, head.length);
        kachel.put(8, head);
        int q = 8 + head.length;
        kachel.putChar(q, (char) 5);
        kachel.putChar(q + 2, (char) 6);
        kachel.putInt(q + 4, SharedFormat.groundNumber(tile, 5));
        kachel.putInt(q + 8, 12345);
        kachel.putChar(q + 12 + 2 * 4, (char) 50000);
        kachel.putChar(q + 12 + 2 * 5, (char) 50000);
        byte[] member = packed(kachel.array());
        java.nio.ByteBuffer file = little(4 + member.length);
        file.putInt(0, member.length);
        file.put(4, member);
        SharedFormat.Tile out = tile.copy();
        java.util.List<SharedFormat.Named> named = SharedFormat.built(tile, out, file.array());
        expect(named.get(0).number() + " " + named.get(0).name(), "50000 mod:block");
        expect((int) out.id()[2 * SharedFormat.CELLS + 5] + " " + (int) out.id()[2 * SharedFormat.CELLS + 6], "50000 0");

        byte[] partHead = "{\"tex\":[],\"n\":{\"overworld\":1}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.nio.ByteBuffer part = little(8 + partHead.length + 8 + 24);
        part.putInt(4, partHead.length);
        part.put(8, partHead);
        int o = 8 + partHead.length;
        part.putInt(o, -3);
        part.putInt(o + 4, 700);
        part.putChar(o + 8 + 2 * 2, (char) 20001);
        SharedFormat.Changes change = SharedFormat.part(packed(part.array()), 0, packed(part.array()).length).changes().get(0);
        expect(change.dimension() + " " + change.x()[0] + " " + change.z()[0] + " " + (int) change.id()[2], "overworld -3 700 20001");

        // The shared map lies on top of the own one, column by column.
        MapStore store = new MapStore(folder.resolve("shared"), 8);
        String layer = "minecraft_overworld";
        store.region(layer, 0, 0, true).set(1, new short[] {0, 0, 4}, new short[3], new int[3]);
        store.region(layer, 0, 0, true).set(2, new short[] {0, 0, 4}, new short[3], new int[3]);
        store.region(MapStore.sharedLayer(layer), 0, 0, true).set(2, new short[] {0, 0, 9}, new short[3], new int[3]);
        Region both = store.readRegion(layer + MapStore.SHARED, 0, 0);
        expect(both.paletteId[2][1] + " " + both.paletteId[2][2], "4 9");
        expect(String.valueOf(store.cachedVersion(layer + MapStore.SHARED, 0, 0)), String.valueOf(both.version));
        expect(Names.label("minecraft_the_nether_roof" + MapStore.SHARED), "nether-roof");

        // The tile just asked for stays in memory, even when all others are unsaved: it is about to be written into.
        MapStore full = new MapStore(folder.resolve("full"), 4);
        for (int rx = 0; rx < 5; rx++) {
            full.region(layer, rx, 0, true).set(0, new short[] {0, 0, 4}, new short[3], new int[3]);
            expect(String.valueOf(full.cachedVersion(layer, rx, 0) >= 0), "true");
        }
        // The tiles of a layer are its own only, not those of other layers that happen to be in memory.
        expect("tiles " + full.regions(layer).size() + " " + full.regions("minecraft_the_end").size(), "tiles 5 0");
    }

    private static java.nio.ByteBuffer little(int size) {
        return java.nio.ByteBuffer.allocate(size).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] packed(byte[] raw) throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream out = new java.util.zip.GZIPOutputStream(bytes)) {
            out.write(raw);
        }
        return bytes.toByteArray();
    }

    private static void expect(String actual, String expected) {
        if (!actual.equals(expected)) throw new IllegalStateException("Expected " + expected + " but got " + actual);
    }

    private static int[] readTexture(MapStore store, String name) throws Exception {
        return Textures.readSquare(store.textureFile(name), new int[1]);
    }

    private static int channel(int value) { return Math.max(0, Math.min(255, value)); }

    private static void writeNoiseTexture(MapStore store, String name, int color, int noise) throws Exception {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Random random = new Random(name.hashCode());
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            int d = random.nextInt(noise * 2 + 1) - noise;
            int r = channel(((color >> 16) & 255) + d), g = channel(((color >> 8) & 255) + d), b = channel((color & 255) + d);
            image.setRGB(x, y, 0xFF000000 | (r << 16) | (g << 8) | b);
        }
        save(store, name, image);
    }

    private static void writeWaterTexture(MapStore store, String name, int color, int alpha) throws Exception {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Random random = new Random(5);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            int d = random.nextInt(21) - 10;
            int r = channel(((color >> 16) & 255) + d), g = channel(((color >> 8) & 255) + d), b = channel((color & 255) + d);
            image.setRGB(x, y, (alpha << 24) | (r << 16) | (g << 8) | b);
        }
        save(store, name, image);
    }

    private static void writeLeavesTexture(MapStore store, String name) throws Exception {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Random random = new Random(3);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            image.setRGB(x, y, random.nextInt(5) == 0 ? 0 : 0xFF000000 | (0x30 + random.nextInt(40) << 8) | 0x10);
        }
        save(store, name, image);
    }

    private static void writePlantTexture(MapStore store, String name) throws Exception {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 5; y < 10; y++) for (int x = 6; x < 10; x++) image.setRGB(x, y, 0xFFCC2222);
        for (int y = 10; y < 16; y++) image.setRGB(8, y, 0xFF2D7A22);
        save(store, name, image);
    }

    private static void save(MapStore store, String name, BufferedImage image) throws Exception {
        Path file = store.textureFile(name);
        Files.createDirectories(file.getParent());
        ImageIO.write(image, "png", file.toFile());
    }

    /** „Beim Start verbinden“: genau einmal, und nie nachdem schon eine Welt, ein Versuch oder eine Trennung da war. */
    private static void autoJoin() {
        AutoJoinRule rule = new AutoJoinRule();
        if (rule.due(AutoJoinRule.Seen.OTHER) || rule.due(AutoJoinRule.Seen.OTHER)) throw new IllegalStateException("Joined while the game loads");
        if (!rule.due(AutoJoinRule.Seen.TITLE)) throw new IllegalStateException("Not joined on the first title screen");
        if (rule.due(AutoJoinRule.Seen.TITLE) || rule.due(AutoJoinRule.Seen.GAME) || rule.due(AutoJoinRule.Seen.TITLE)) throw new IllegalStateException("Joined twice");
        rule = new AutoJoinRule();
        if (rule.due(AutoJoinRule.Seen.GAME) || rule.due(AutoJoinRule.Seen.TITLE)) throw new IllegalStateException("Joined after a game or a kick");
        System.out.println("  ok     join at start: once, never after a game or a disconnect");
    }
}
