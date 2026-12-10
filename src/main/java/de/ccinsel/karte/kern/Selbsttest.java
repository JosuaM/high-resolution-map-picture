package de.ccinsel.karte.kern;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import javax.imageio.ImageIO;

/**
 * Prüft den Kern ohne Minecraft: baut eine kleine Phantasiewelt (Hügel, See, Baum, Haus), speichert sie, lädt sie wieder
 * und zeichnet sie. Aufruf: {@code java -cp build/classes/java/main de.ccinsel.karte.kern.Selbsttest <Ordner>}.
 */
public final class Selbsttest {
    public static void main(String[] args) throws Exception {
        Path ordner = Path.of(args.length > 0 ? args[0] : "selbsttest");
        Files.createDirectories(ordner);
        Speicher sp = new Speicher(ordner.resolve("welt"), 8);

        int gras = textur(sp, "minecraft/block/grass_block_top", 16, 0x6fa843, 22, false, 0);
        int stein = textur(sp, "minecraft/block/stone", 16, 0x7d7d7d, 14, false, 0);
        int sand = textur(sp, "minecraft/block/sand", 16, 0xdccb8a, 8, false, 0);
        int wasser = texturMitAlpha(sp, "minecraft/block/water_still", 16, 0x3f76e4, 180);
        int blatt = texturBlatt(sp, "minecraft/block/oak_leaves");
        int stamm = textur(sp, "minecraft/block/oak_log_top", 16, 0x9c7f4e, 18, false, 0);
        int blume = pflanze(sp, "minecraft/block/poppy");
        int dach = textur(sp, "minecraft/block/bricks", 16, 0x96574b, 20, false, 0);

        int pGras = sp.palette.holen("minecraft/block/grass_block_top", Palette.UNDURCHSICHTIG, Texturen.mittelfarbe(gl(sp, "minecraft/block/grass_block_top")), "grass_block");
        int pStein = sp.palette.holen("minecraft/block/stone", Palette.UNDURCHSICHTIG, 0x7d7d7d, "stone");
        int pSand = sp.palette.holen("minecraft/block/sand", Palette.UNDURCHSICHTIG, 0xdccb8a, "sand");
        int pWasser = sp.palette.holen("minecraft/block/water_still", Palette.WASSER, 0x3f76e4, "water");
        int pBlatt = sp.palette.holen("minecraft/block/oak_leaves", Palette.BLATT | Palette.UNDURCHSICHTIG, 0x3a7d2a, "oak_leaves");
        int pStamm = sp.palette.holen("minecraft/block/oak_log_top", Palette.UNDURCHSICHTIG, 0x9c7f4e, "oak_log");
        int pBlume = sp.palette.holen("minecraft/block/poppy", 0, 0xaa3030, "poppy");
        int pDach = sp.palette.holen("minecraft/block/bricks", Palette.UNDURCHSICHTIG, 0x96574b, "bricks");
        if (gras + stein + sand + wasser + blatt + stamm + blume + dach < 0) throw new IllegalStateException();

        Region r = sp.region("minecraft:overworld", 0, 0, true);
        Random zufall = new Random(7);
        for (int z = 0; z < 160; z++) {
            for (int x = 0; x < 160; x++) {
                int i = Region.index(x, z);
                double hh = 64 + 9 * Math.sin(x / 17.0) + 7 * Math.cos(z / 13.0) + 3 * Math.sin((x + z) / 6.0);
                int h = (int) Math.round(hh);
                short[] p = new short[3], hs = new short[3];
                int[] f = new int[3];
                java.util.Arrays.fill(f, 0xFFFFFF);
                if (h < 62) {
                    p[0] = (short) pWasser; hs[0] = 62; f[0] = 0x3f76e4;
                    p[2] = (short) pSand; hs[2] = (short) h;
                } else if (h < 64) {
                    p[2] = (short) pSand; hs[2] = (short) h;
                } else {
                    p[2] = (short) pGras; hs[2] = (short) h; f[2] = 0x7cbd6b;
                    if (zufall.nextInt(9) == 0) { p[0] = (short) pBlume; hs[0] = (short) (h + 1); }
                }
                if (h > 72) { p[2] = (short) pStein; hs[2] = (short) h; f[2] = 0xFFFFFF; }
                r.setzen(i, p, hs, f);
            }
        }
        // Ein Baum und ein Haus (Ziegeldach, höher als das Gelände).
        for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
            if (dx * dx + dz * dz > 10) continue;
            int i = Region.index(60 + dx, 70 + dz);
            short[] p = {(short) pBlatt, 0, 0}, hs = {(short) 78, 0, 0};
            int[] f = {0x59ae30, 0, 0};
            r.setzen(i, p, hs, f);
        }
        r.setzen(Region.index(60, 70), new short[] {(short) pStamm, 0, 0}, new short[] {80, 0, 0}, new int[] {0xFFFFFF, 0, 0});
        for (int dz = 0; dz < 6; dz++) for (int dx = 0; dx < 8; dx++) {
            r.setzen(Region.index(90 + dx, 100 + dz), new short[] {(short) pDach, 0, 0}, new short[] {90, 0, 0}, new int[] {0xFFFFFF, 0, 0});
        }
        sp.alleSpeichern();

        // Neu laden, damit auch das Speichern und Lesen geprüft wird.
        Speicher sp2 = new Speicher(ordner.resolve("welt"), 8);
        Region r2 = sp2.region("minecraft:overworld", 0, 0, false);
        if (r2 == null) throw new IllegalStateException("Kartenstück nicht wieder geladen");
        if (r2.pal[2][Region.index(30, 30)] != r.pal[2][Region.index(30, 30)]) throw new IllegalStateException("Daten verändert");

        for (int px : new int[] {4, 16}) {
            Path bild = ordner.resolve("test-" + px + ".png");
            long t0 = System.nanoTime();
            Bildrenderer.Ergebnis e = Bildrenderer.rendern(sp2, "minecraft:overworld", new Bildrenderer.Auftrag(0, 0, 159, 159, px, 40), bild, null);
            System.out.println(px + " px/Block: " + e.pixelBreite() + "x" + e.pixelHoehe() + ", " + e.bytes() / 1024 + " KB, " + (System.nanoTime() - t0) / 1_000_000 + " ms, bekannt " + e.bekannteBloecke());
            BufferedImage bi = ImageIO.read(bild.toFile());
            if (bi.getWidth() != 160 * px || bi.getHeight() != 160 * px) throw new IllegalStateException("Falsche Bildgröße");
        }
        // Streifenweises Zeichnen (winziger Puffer, mehrere Bänder je Blockzeile) muss exakt dasselbe Bild ergeben.
        Path normal = ordner.resolve("test-16.png"), band = ordner.resolve("test-16-baender.png");
        Bildrenderer.pufferBytes = 2L * 4 * 2560 * 3; // drei Pixelzeilen je Band
        try {
            Bildrenderer.rendern(sp2, "minecraft:overworld", new Bildrenderer.Auftrag(0, 0, 159, 159, 16, 40), band, null);
        } finally {
            Bildrenderer.pufferBytes = 48L << 20;
        }
        BufferedImage b1 = ImageIO.read(normal.toFile()), b2 = ImageIO.read(band.toFile());
        for (int y = 0; y < b1.getHeight(); y++) for (int x = 0; x < b1.getWidth(); x++) {
            if (b1.getRGB(x, y) != b2.getRGB(x, y)) throw new IllegalStateException("Bänder weichen ab bei " + x + "," + y);
        }
        // Ein Ausschnitt über den Rand hinaus: Unbekanntes bleibt durchsichtig.
        Bildrenderer.rendern(sp2, "minecraft:overworld", new Bildrenderer.Auftrag(140, 140, 200, 200, 8, 40), ordner.resolve("test-rand.png"), null);
        int[] ueb = Uebersicht.farben(r2, sp2.palette);
        BufferedImage ub = new BufferedImage(160, 160, BufferedImage.TYPE_INT_ARGB);
        for (int z = 0; z < 160; z++) for (int x = 0; x < 160; x++) ub.setRGB(x, z, ueb[z * Region.B + x]);
        ImageIO.write(ub, "png", ordner.resolve("test-uebersicht.png").toFile());
        System.out.println("Selbsttest bestanden: " + ordner.toAbsolutePath());
    }

    private static int[] gl(Speicher sp, String name) throws Exception {
        int[] g = new int[1];
        return Texturen.lesenQuadratisch(sp.texturDatei(name), g);
    }

    private static int textur(Speicher sp, String name, int s, int farbe, int rauschen, boolean x, int y) throws Exception {
        BufferedImage bi = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Random z = new Random(name.hashCode());
        for (int yy = 0; yy < s; yy++) for (int xx = 0; xx < s; xx++) {
            int d = z.nextInt(rauschen * 2 + 1) - rauschen;
            int r = Math.max(0, Math.min(255, ((farbe >> 16) & 255) + d)), g = Math.max(0, Math.min(255, ((farbe >> 8) & 255) + d)), b = Math.max(0, Math.min(255, (farbe & 255) + d));
            bi.setRGB(xx, yy, 0xFF000000 | (r << 16) | (g << 8) | b);
        }
        speichern(sp, name, bi);
        return 1;
    }

    private static int texturMitAlpha(Speicher sp, String name, int s, int farbe, int alpha) throws Exception {
        BufferedImage bi = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Random z = new Random(5);
        for (int yy = 0; yy < s; yy++) for (int xx = 0; xx < s; xx++) {
            int d = z.nextInt(21) - 10;
            int r = Math.max(0, Math.min(255, ((farbe >> 16) & 255) + d)), g = Math.max(0, Math.min(255, ((farbe >> 8) & 255) + d)), b = Math.max(0, Math.min(255, (farbe & 255) + d));
            bi.setRGB(xx, yy, (alpha << 24) | (r << 16) | (g << 8) | b);
        }
        speichern(sp, name, bi);
        return 1;
    }

    private static int texturBlatt(Speicher sp, String name) throws Exception {
        BufferedImage bi = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Random z = new Random(3);
        for (int yy = 0; yy < 16; yy++) for (int xx = 0; xx < 16; xx++) {
            bi.setRGB(xx, yy, z.nextInt(5) == 0 ? 0 : 0xFF000000 | (0x30 + z.nextInt(40) << 8) | 0x10);
        }
        speichern(sp, name, bi);
        return 1;
    }

    private static int pflanze(Speicher sp, String name) throws Exception {
        BufferedImage bi = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int yy = 5; yy < 10; yy++) for (int xx = 6; xx < 10; xx++) bi.setRGB(xx, yy, 0xFFCC2222);
        for (int yy = 10; yy < 16; yy++) bi.setRGB(8, yy, 0xFF2D7A22);
        speichern(sp, name, bi);
        return 1;
    }

    private static void speichern(Speicher sp, String name, BufferedImage bi) throws Exception {
        Path p = sp.texturDatei(name);
        Files.createDirectories(p.getParent());
        ImageIO.write(bi, "png", p.toFile());
    }
}
