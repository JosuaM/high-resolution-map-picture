package io.github.josuam.highresmap.core;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import javax.imageio.ImageIO;

/**
 * Tests the core without Minecraft: builds a small made-up world (hills, lake, tree, house), stores it, loads it again and
 * draws it. Run with {@code ./gradlew selfTest}, or {@code java -cp build/classes/java/main io.github.josuam.highresmap.core.SelfTest <folder>}.
 */
public final class SelfTest {
    public static void main(String[] args) throws Exception {
        Path folder = Path.of(args.length > 0 ? args[0] : "selftest");
        Files.createDirectories(folder);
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
        store.saveAll();

        // Load again, so that saving and reading are tested as well.
        MapStore reloaded = new MapStore(folder.resolve("world"), 8);
        Region loaded = reloaded.region("minecraft:overworld", 0, 0, false);
        if (loaded == null) throw new IllegalStateException("Tile was not loaded again");
        if (loaded.paletteId[2][Region.index(30, 30)] != region.paletteId[2][Region.index(30, 30)]) throw new IllegalStateException("Data changed");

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
        int[] overview = Overview.colors(loaded, reloaded.palette);
        BufferedImage overviewImage = new BufferedImage(160, 160, BufferedImage.TYPE_INT_ARGB);
        for (int z = 0; z < 160; z++) for (int x = 0; x < 160; x++) overviewImage.setRGB(x, z, overview[z * Region.SIZE + x]);
        ImageIO.write(overviewImage, "png", folder.resolve("test-overview.png").toFile());
        // Website tiles: the first update writes all chunks, the second nothing, a change only what it touches.
        java.util.List<WebExport.Area> areas = java.util.List.of(new WebExport.Area("test", "overworld", 0, 0, 159, 159));
        java.util.Map<String, java.util.Set<Long>> chunks = WebExport.recorded(reloaded, areas);
        Path web = folder.resolve("web-" + System.nanoTime());
        int first = WebExport.update(reloaded, web, "server_test", areas, chunks, 40, 100, null);
        if (first != 100) throw new IllegalStateException("Expected 100 tiles, got " + first);
        if (WebExport.update(reloaded, web, "server_test", areas, chunks, 40, 100, null) != 0) throw new IllegalStateException("Unchanged tiles were written again");
        loaded.set(Region.index(30, 30), new short[] {0, 0, (short) bricks}, new short[] {0, 0, 70}, new int[] {0xFFFFFF, 0xFFFFFF, 0xFFFFFF});
        reloaded.saveAll(); // the mod saves before every update
        int changed = WebExport.update(reloaded, web, "server_test", areas, chunks, 40, 100, null);
        if (changed < 1 || changed > 16) throw new IllegalStateException("A single block changed " + changed + " tiles");
        // Names and layers: a name never turns into a dimension, and two underscores only separate the parts.
        expect(Names.sanitize(" Insel  Ozean__/x "), "Insel Ozean_ x");
        expect(Names.fileName("Base_Overworld", "w", Names.belowLayer("minecraft:the_nether", 70), new ImageRenderer.Request(1, 2, 3, 4, 8, 0),
                java.time.LocalDateTime.of(2026, 1, 2, 3, 4, 5)), "Base_Overworld__nether-y70__x1_z2_x3_z4__8px__2026-01-02_03.04.05.png");
        expect(Names.label(Names.roofLayer("minecraft:the_nether")), "nether-roof");
        expect(Names.dimensionOf("minecraft_the_nether_y-10"), "minecraft_the_nether");
        // A flat face is drawn where it is; upright faces only become a rosette.
        int[] red = new int[256];
        java.util.Arrays.fill(red, 0xFFFF0000);
        float[][] uv = {{0, 0}, {0, 1}, {1, 1}, {1, 0}};
        TopView.View half = TopView.draw(java.util.List.of(new TopView.Face(new float[][] {{0, 0.5f, 0}, {0, 0.5f, 1}, {0.5f, 0.5f, 1}, {0.5f, 0.5f, 0}}, uv, red, 16, false)));
        if (half.rosette() || half.argb()[0] != 0xFFFF0000 || half.argb()[15] != 0) throw new IllegalStateException("Flat face drawn wrong");
        TopView.View plant = TopView.draw(java.util.List.of(new TopView.Face(new float[][] {{0, 1, 0}, {0, 0, 0}, {1, 0, 1}, {1, 1, 1}}, uv, red, 16, true)));
        if (!plant.rosette() || !plant.tinted() || plant.argb()[0] != 0 || plant.argb()[8 * 16 + 8] != 0xFFFF0000) throw new IllegalStateException("Plant drawn wrong");
        System.out.println("Self test passed: " + folder.toAbsolutePath());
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
}
