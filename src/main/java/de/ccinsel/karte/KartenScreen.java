package de.ccinsel.karte;

import de.ccinsel.karte.kern.Bildrenderer;
import de.ccinsel.karte.kern.Region;
import de.ccinsel.karte.kern.Speicher;
import java.util.List;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Die Übersichtskarte im Spiel: zeigt, wo man schon war. Mit der linken Maustaste verschieben, mit dem Mausrad zoomen,
 * mit der rechten Maustaste ein Rechteck aufziehen und dieses als hochauflösendes Bild rendern.
 */
public final class KartenScreen extends Screen {

    /** Mitte und Zoom (Bildschirmpixel je Block) bleiben beim erneuten Öffnen erhalten. */
    private static double mitteX = Double.NaN, mitteZ, zoom = 1.0;
    private static boolean hatAuswahl;
    private static int ax, az, bx, bz;

    /** Höhe der Leiste unten; hängt davon ab, in wie viele Reihen die Knöpfe passen. */
    private int leiste = 50;
    private boolean ziehtKarte, ziehtAuswahl;
    private List<int[]> regionen = List.of();
    private long letzteListe;
    private Button rendern, aufloesung, einstellungen, loeschen, ausschnitt, ordner, abbrechen;

    /** Setzt das Auswahlrechteck von außen (für automatische Prüfungen). */
    public static void auswahlSetzen(int x1, int z1, int x2, int z2) {
        ax = x1; az = z1; bx = x2; bz = z2;
        hatAuswahl = true;
    }

    public KartenScreen() { super(Component.literal("Insel Karte")); }

    @Override
    protected void init() {
        Minecraft mc = Minecraft.getInstance();
        if (Double.isNaN(mitteX) && mc.player != null) {
            mitteX = mc.player.getX();
            mitteZ = mc.player.getZ();
        }
        // Die Knöpfe richten sich nach der Schriftbreite und rutschen in eine zweite Reihe, wenn das Fenster schmal ist.
        String[] texte = {"Bild rendern", "Auflösung: 128 px/Block", "Einstellungen", "Sichtbarer Bereich", "Auswahl weg", "Ordner öffnen", "Abbrechen"};
        int[] breite = new int[texte.length], spalte = new int[texte.length], reihe = new int[texte.length];
        int x = 6, r = 0;
        for (int i = 0; i < texte.length; i++) {
            breite[i] = font.width(texte[i]) + 16;
            if (x + breite[i] > width - 6 && x > 6) { r++; x = 6; }
            spalte[i] = x;
            reihe[i] = r;
            x += breite[i] + 4;
        }
        leiste = 26 + (r + 1) * 24;
        int y0 = height - leiste + 26;
        rendern = addRenderableWidget(Button.builder(Component.literal(texte[0]), b -> starten()).bounds(spalte[0], y0 + reihe[0] * 24, breite[0], 20).build());
        aufloesung = addRenderableWidget(Button.builder(Component.empty(), b -> naechsteStufe()).bounds(spalte[1], y0 + reihe[1] * 24, breite[1], 20).build());
        einstellungen = addRenderableWidget(Button.builder(Component.literal(texte[2]), b -> Minecraft.getInstance().setScreenAndShow(new EinstellungenScreen(this))).bounds(spalte[2], y0 + reihe[2] * 24, breite[2], 20).build());
        ausschnitt = addRenderableWidget(Button.builder(Component.literal(texte[3]), b -> sichtbarWaehlen()).bounds(spalte[3], y0 + reihe[3] * 24, breite[3], 20).build());
        loeschen = addRenderableWidget(Button.builder(Component.literal(texte[4]), b -> hatAuswahl = false).bounds(spalte[4], y0 + reihe[4] * 24, breite[4], 20).build());
        ordner = addRenderableWidget(Button.builder(Component.literal(texte[5]), b -> KarteMod.ordnerOeffnen()).bounds(spalte[5], y0 + reihe[5] * 24, breite[5], 20).build());
        abbrechen = addRenderableWidget(Button.builder(Component.literal(texte[6]), b -> KarteMod.renderAbbruch = true).bounds(spalte[6], y0 + reihe[6] * 24, breite[6], 20).build());
        beschriften();
    }

    private void beschriften() {
        aufloesung.setMessage(Component.literal("Auflösung: " + Einstellungen.pixelProBlock + " px/Block"));
    }

    private void naechsteStufe() {
        int[] stufen = Einstellungen.STUFEN;
        int naechste = stufen[0];
        for (int i = 0; i < stufen.length; i++) {
            if (stufen[i] == Einstellungen.pixelProBlock) { naechste = stufen[(i + 1) % stufen.length]; break; }
        }
        Einstellungen.pixelProBlock = naechste;
        Einstellungen.speichern();
        beschriften();
    }

    private void sichtbarWaehlen() {
        ax = (int) Math.floor(bildschirmZuBlockX(0));
        az = (int) Math.floor(bildschirmZuBlockZ(0));
        bx = (int) Math.floor(bildschirmZuBlockX(width)) - 1;
        bz = (int) Math.floor(bildschirmZuBlockZ(height - leiste)) - 1;
        hatAuswahl = true;
    }

    private Bildrenderer.Auftrag auftrag() {
        return new Bildrenderer.Auftrag(ax, az, bx, bz, Einstellungen.pixelProBlock, Einstellungen.schattenStaerke, Einstellungen.schattenLaenge);
    }

    private void starten() {
        if (!hatAuswahl) return;
        KarteMod.starteRendern(auftrag());
    }

    private double blockZuBildschirmX(double b) { return width / 2.0 + (b - mitteX) * zoom; }

    private double blockZuBildschirmZ(double b) { return (height - leiste) / 2.0 + (b - mitteZ) * zoom; }

    private double bildschirmZuBlockX(double s) { return mitteX + (s - width / 2.0) / zoom; }

    private double bildschirmZuBlockZ(double s) { return mitteZ + (s - (height - leiste) / 2.0) / zoom; }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void tick() {
        long jetzt = System.currentTimeMillis();
        if (jetzt - letzteListe > 2000) {
            Speicher sp = KarteMod.speicher();
            if (sp != null) regionen = sp.regionen(KarteMod.dimension());
            letzteListe = jetzt;
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float teil) {
        Speicher sp = KarteMod.speicher();
        int kartenHoehe = height - leiste;
        g.fill(0, 0, width, height, 0xFF0E1216);
        if (sp == null) {
            g.centeredText(font, "Keine Welt geöffnet.", width / 2, height / 2, 0xFFFFFFFF);
            return;
        }
        if (regionen.isEmpty()) tick();
        String dim = KarteMod.dimension();

        g.enableScissor(0, 0, width, kartenHoehe);
        int lod = zoom < 0.35 ? 4 : 1;
        int n = Region.B / lod;
        double links = bildschirmZuBlockX(0), rechts = bildschirmZuBlockX(width);
        double oben = bildschirmZuBlockZ(0), unten = bildschirmZuBlockZ(kartenHoehe);
        for (int[] r : regionen) {
            double x0 = r[0] * (double) Region.B, z0 = r[1] * (double) Region.B;
            if (x0 > rechts || x0 + Region.B < links || z0 > unten || z0 + Region.B < oben) continue;
            Identifier id = KartenTexturen.holen(sp, dim, r[0], r[1], lod);
            int sx0 = (int) Math.round(blockZuBildschirmX(x0)), sx1 = (int) Math.round(blockZuBildschirmX(x0 + Region.B));
            int sz0 = (int) Math.round(blockZuBildschirmZ(z0)), sz1 = (int) Math.round(blockZuBildschirmZ(z0 + Region.B));
            if (id == null) {
                g.fill(sx0, sz0, sx1, sz1, 0xFF1A2128);
                continue;
            }
            g.blit(RenderPipelines.GUI_TEXTURED, id, sx0, sz0, 0f, 0f, sx1 - sx0, sz1 - sz0, n, n, n, n);
        }

        // Auswahlrechteck
        if (hatAuswahl) {
            int minX = Math.min(ax, bx), maxX = Math.max(ax, bx), minZ = Math.min(az, bz), maxZ = Math.max(az, bz);
            int sx0 = (int) Math.round(blockZuBildschirmX(minX)), sx1 = (int) Math.round(blockZuBildschirmX(maxX + 1));
            int sz0 = (int) Math.round(blockZuBildschirmZ(minZ)), sz1 = (int) Math.round(blockZuBildschirmZ(maxZ + 1));
            g.fill(sx0, sz0, sx1, sz1, 0x3340A0FF);
            g.outline(sx0, sz0, Math.max(1, sx1 - sx0), Math.max(1, sz1 - sz0), 0xFF40A0FF);
        }

        // Spieler
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            int px = (int) Math.round(blockZuBildschirmX(mc.player.getX())), pz = (int) Math.round(blockZuBildschirmZ(mc.player.getZ()));
            g.fill(px - 3, pz - 3, px + 4, pz + 4, 0xFF000000);
            g.fill(px - 2, pz - 2, px + 3, pz + 3, 0xFFFFFFFF);
        }
        g.disableScissor();

        // Leiste unten
        g.fill(0, kartenHoehe, width, height, 0xE0101820);
        g.fill(0, kartenHoehe, width, kartenHoehe + 1, 0xFF30404F);
        int blockX = (int) Math.floor(bildschirmZuBlockX(mx)), blockZ = (int) Math.floor(bildschirmZuBlockZ(my));
        String ort = my < kartenHoehe ? "X " + blockX + "  Z " + blockZ : "";
        String auswahl;
        if (hatAuswahl) {
            Bildrenderer.Auftrag a = auftrag();
            String fehler = Bildrenderer.pruefen(a);
            double mp = a.pixelBreite() * (double) a.pixelHoehe() / 1_000_000.0;
            auswahl = "Auswahl X " + a.x1() + " bis " + a.x2() + ", Z " + a.z1() + " bis " + a.z2() + "  ·  " + a.breite() + " × " + a.hoehe() + " Blöcke  →  "
                    + a.pixelBreite() + " × " + a.pixelHoehe() + " Pixel (" + String.format(java.util.Locale.GERMAN, "%.1f", mp) + " MP)" + (fehler != null ? "  ·  geht nicht (Meldung beim Rendern)" : "");
        } else {
            auswahl = "Rechte Maustaste gedrückt halten und ziehen: Ausschnitt wählen";
        }
        g.text(font, auswahl, 6, kartenHoehe + 4, 0xFFFFFFFF);
        String status = KarteMod.rendertGerade ? "Bild wird gezeichnet: " + (int) (KarteMod.renderAnteil * 100) + " %" : KarteMod.renderMeldung;
        if (!status.isEmpty()) g.text(font, font.plainSubstrByWidth(status, Math.max(40, width - 24 - font.width(ort))), 6, kartenHoehe + 15, KarteMod.rendertGerade ? 0xFFFFD060 : 0xFFA0D0A0);
        g.text(font, ort, width - 6 - font.width(ort), kartenHoehe + 15, 0xFFB0C0D0);

        rendern.active = hatAuswahl && !KarteMod.rendertGerade;
        abbrechen.active = KarteMod.rendertGerade;
        loeschen.active = hatAuswahl;
        super.extractRenderState(g, mx, my, teil);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doppelt) {
        if (super.mouseClicked(e, doppelt)) return true;
        if (e.y() >= height - leiste) return false;
        if (e.button() == 0 || e.button() == 2) { ziehtKarte = true; return true; } // links oder mittlere Maustaste: verschieben
        if (e.button() == 1) {
            ziehtAuswahl = true;
            ax = bx = (int) Math.floor(bildschirmZuBlockX(e.x()));
            az = bz = (int) Math.floor(bildschirmZuBlockZ(e.y()));
            hatAuswahl = true;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (ziehtKarte && (e.button() == 0 || e.button() == 2)) {
            mitteX -= dx / zoom;
            mitteZ -= dy / zoom;
            return true;
        }
        if (ziehtAuswahl && e.button() == 1) {
            bx = (int) Math.floor(bildschirmZuBlockX(e.x()));
            bz = (int) Math.floor(bildschirmZuBlockZ(e.y()));
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean war = ziehtKarte || ziehtAuswahl;
        ziehtKarte = false;
        ziehtAuswahl = false;
        return war || super.mouseReleased(e);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double sx, double sy) {
        if (y >= height - leiste || sy == 0) return super.mouseScrolled(x, y, sx, sy);
        double vorher = zoom;
        zoom = Math.max(0.05, Math.min(48.0, zoom * Math.pow(1.25, sy)));
        // Der Block unter der Maus bleibt unter der Maus.
        double bxm = mitteX + (x - width / 2.0) / vorher, bzm = mitteZ + (y - (height - leiste) / 2.0) / vorher;
        mitteX = bxm - (x - width / 2.0) / zoom;
        mitteZ = bzm - (y - (height - leiste) / 2.0) / zoom;
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (KarteMod.oeffnen != null && KeyMappingHelper.isActiveAndMatches(KarteMod.oeffnen, e)) { onClose(); return true; }
        return super.keyPressed(e);
    }
}
