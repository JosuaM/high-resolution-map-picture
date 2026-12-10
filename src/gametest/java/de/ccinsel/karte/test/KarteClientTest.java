package de.ccinsel.karte.test;

import de.ccinsel.karte.Einstellungen;
import de.ccinsel.karte.EinstellungenScreen;
import de.ccinsel.karte.KarteMod;
import de.ccinsel.karte.KartenScreen;
import de.ccinsel.karte.kern.Bildrenderer;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** Prüft die Mod im echten Spiel: Chunks sammeln, Bild rendern, Karte öffnen. */
public class KarteClientTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext ctx) {
        try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
            var server = sp.getServer();
            // Eine kleine Szene: Sandplatz, Teich, Backsteinhaus, Baum aus Holz und Blättern.
            server.runCommand("execute as @p at @s run fill ~-14 ~-1 ~-14 ~14 ~-1 ~14 minecraft:grass_block");
            server.runCommand("execute as @p at @s run fill ~-12 ~-1 ~3 ~-4 ~-1 ~11 minecraft:sand");
            server.runCommand("execute as @p at @s run fill ~-11 ~-4 ~4 ~-5 ~-1 ~10 minecraft:water");
            server.runCommand("execute as @p at @s run fill ~3 ~ ~-10 ~10 ~5 ~-4 minecraft:bricks hollow");
            server.runCommand("execute as @p at @s run fill ~4 ~6 ~-9 ~9 ~6 ~-5 minecraft:spruce_planks");
            server.runCommand("execute as @p at @s run fill ~-9 ~ ~-9 ~-9 ~5 ~-9 minecraft:oak_log");
            server.runCommand("execute as @p at @s run fill ~-11 ~4 ~-11 ~-7 ~7 ~-7 minecraft:oak_leaves");
            server.runCommand("execute as @p at @s run fill ~-2 ~ ~-2 ~2 ~ ~2 minecraft:poppy");
            // Halbstufen, Treppen und Teppiche haben ihre Oberseite nicht am Blockrand.
            server.runCommand("execute as @p at @s run fill ~5 ~ ~4 ~12 ~ ~4 minecraft:oak_slab");
            server.runCommand("execute as @p at @s run fill ~5 ~ ~6 ~12 ~ ~6 minecraft:stone_brick_stairs");
            server.runCommand("execute as @p at @s run fill ~5 ~ ~8 ~12 ~ ~8 minecraft:red_carpet");
            server.runCommand("execute as @p at @s run fill ~5 ~ ~10 ~12 ~ ~10 minecraft:snow");
            ctx.waitTicks(40);
            ctx.waitFor(mc -> KarteMod.erfasst() >= 20, 1200);
            ctx.waitTicks(80);

            int[] pos = ctx.computeOnClient(mc -> new int[] {(int) Math.floor(mc.player.getX()), (int) Math.floor(mc.player.getZ())});
            System.out.println("[KarteTest] Spieler bei " + pos[0] + " " + pos[1] + ", Chunks gelesen: " + KarteMod.erfasst());

            String palette;
            try {
                palette = Files.readString(KarteMod.speicher().wurzel().resolve("palette.txt"));
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
            for (String erwartet : new String[] {"poppy", "oak_slab", "stone_brick_stairs", "red_carpet", "water", "bricks"}) {
                if (!palette.contains(erwartet)) throw new AssertionError("Nicht in der Palette: " + erwartet + "\n" + palette);
            }
            KartenScreen.auswahlSetzen(pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20);
            ctx.setScreen(KartenScreen::new);
            ctx.waitTicks(60);
            ctx.takeScreenshot("karte-uebersicht");

            ctx.runOnClient(mc -> KarteMod.starteRendern(new Bildrenderer.Auftrag(pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 16, 40)));
            ctx.waitFor(mc -> KarteMod.letzterExport != null || (!KarteMod.rendertGerade && !KarteMod.renderMeldung.isEmpty() && KarteMod.renderMeldung.startsWith("Fehl")), 1200);
            Path bild = KarteMod.letzterExport;
            if (bild == null || !Files.isRegularFile(bild)) throw new AssertionError("Kein Bild erzeugt: " + KarteMod.renderMeldung);
            System.out.println("[KarteTest] Bild: " + bild.toAbsolutePath());
            try {
                var bi = javax.imageio.ImageIO.read(bild.toFile());
                if (bi.getWidth() != 41 * 16 || bi.getHeight() != 41 * 16) throw new AssertionError("Falsche Bildgröße " + bi.getWidth() + "x" + bi.getHeight());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
            // Lange Schatten (2,5×) mit anderer Auflösung, damit die Datei nicht überschrieben wird.
            Einstellungen.schattenLaenge = 250;
            KarteMod.letzterExport = null;
            ctx.runOnClient(mc -> KarteMod.starteRendern(new Bildrenderer.Auftrag(pos[0] - 20, pos[1] - 20, pos[0] + 20, pos[1] + 20, 8, Einstellungen.schattenStaerke, Einstellungen.schattenLaenge)));
            ctx.waitFor(mc -> KarteMod.letzterExport != null, 1200);
            System.out.println("[KarteTest] Bild lang: " + KarteMod.letzterExport);
            Einstellungen.schattenLaenge = 100;
            // Randfälle: 1×1 Block, Rechteck über Regionsgrenzen (x = 511/512, z = -1/0), vertauschte Ecken, negative Koordinaten.
            kontrolliert(ctx, new Bildrenderer.Auftrag(pos[0], pos[1], pos[0], pos[1], 4, 40), 4, 4);
            kontrolliert(ctx, new Bildrenderer.Auftrag(508, 3, 515, -4, 2, 40), 16, 16);
            kontrolliert(ctx, new Bildrenderer.Auftrag(-3, -3, 3, 3, 1, 100), 7, 7);
            if (Bildrenderer.pruefen(new Bildrenderer.Auftrag(Integer.MIN_VALUE, 0, Integer.MAX_VALUE, 0, 16, 40)) == null)
                throw new AssertionError("Riesiger Ausschnitt wurde nicht abgelehnt");
            // Dimensionswechsel: Nether erfassen, wieder zurück; die Mod darf nicht stolpern.
            String vorher = ctx.computeOnClient(mc -> KarteMod.dimension());
            sp.getServer().runCommand("execute as @p in minecraft:the_nether run tp @s 0 100 0");
            ctx.waitFor(mc -> KarteMod.dimension().contains("nether"), 600);
            long vorN = KarteMod.erfasst();
            ctx.waitFor(mc -> KarteMod.erfasst() > vorN + 3, 1200);
            ctx.setScreen(KartenScreen::new);
            ctx.waitTicks(40);
            ctx.takeScreenshot("karte-nether");
            ctx.setScreen(() -> null);
            sp.getServer().runCommand("execute as @p in minecraft:overworld run tp @s " + pos[0] + " 100 " + pos[1]);
            ctx.waitFor(mc -> KarteMod.dimension().equals(vorher), 600);
            ctx.setScreen(() -> new EinstellungenScreen(null));
            ctx.waitTicks(20);
            ctx.takeScreenshot("einstellungen");
            ctx.setScreen(() -> null);
        }
    }

    private static void kontrolliert(ClientGameTestContext ctx, Bildrenderer.Auftrag a, int erwartetB, int erwartetH) {
        KarteMod.letzterExport = null;
        KarteMod.renderMeldung = "";
        ctx.runOnClient(mc -> KarteMod.starteRendern(a));
        ctx.waitFor(mc -> KarteMod.letzterExport != null || KarteMod.renderMeldung.startsWith("Fehl"), 1200);
        Path bild = KarteMod.letzterExport;
        if (bild == null) throw new AssertionError("Kein Bild: " + KarteMod.renderMeldung);
        try {
            var bi = javax.imageio.ImageIO.read(bild.toFile());
            if (bi.getWidth() != erwartetB || bi.getHeight() != erwartetH)
                throw new AssertionError("Falsche Bildgröße " + bi.getWidth() + "x" + bi.getHeight() + ", erwartet " + erwartetB + "x" + erwartetH);
            // Das PNG muss genau mit IEND enden (kein doppelter Abschluss).
            byte[] b = Files.readAllBytes(bild);
            int n = b.length;
            if (!(b[n - 8] == 'I' && b[n - 7] == 'E' && b[n - 6] == 'N' && b[n - 5] == 'D')) throw new AssertionError("PNG endet nicht mit IEND: " + bild);
            if (Files.exists(bild.resolveSibling(bild.getFileName() + ".tmp"))) throw new AssertionError("Halbfertige Datei übrig");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }
}
