package de.ccinsel.karte;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Einstellungen der Karte: Auflösung und Schatten der Bilder. Änderungen gelten sofort und werden gespeichert. */
public final class EinstellungenScreen extends Screen {
    private final Screen zurueck;

    public EinstellungenScreen(Screen zurueck) {
        super(Component.literal("Insel Karte: Einstellungen"));
        this.zurueck = zurueck;
    }

    /** Ein Regler über ganze Zahlen von {@code min} bis {@code max} in Schritten. */
    private static final class Regler extends AbstractSliderButton {
        private final String name;
        private final int min, max, schritt;
        private final IntFunction<String> text;
        private final IntConsumer setzen;

        Regler(int x, int y, int breite, String name, int min, int max, int schritt, int start, IntFunction<String> text, IntConsumer setzen) {
            super(x, y, breite, 20, Component.empty(), (double) (start - min) / (max - min));
            this.name = name;
            this.min = min;
            this.max = max;
            this.schritt = schritt;
            this.text = text;
            this.setzen = setzen;
            updateMessage();
        }

        private int wert() {
            int v = min + (int) Math.round(value * (max - min) / schritt) * schritt;
            return Math.max(min, Math.min(max, v));
        }

        @Override protected void updateMessage() { setMessage(Component.literal(name + ": " + text.apply(wert()))); }

        @Override protected void applyValue() { setzen.accept(wert()); }
    }

    @Override
    protected void init() {
        int breite = Math.min(260, width - 20);
        int x = (width - breite) / 2;
        int y = height / 2 - 62;
        int stufen = Einstellungen.STUFEN.length;
        addRenderableWidget(new Regler(x, y, breite, "Auflösung", 0, stufen - 1, 1, indexVon(Einstellungen.pixelProBlock),
                i -> Einstellungen.STUFEN[i] + " px/Block", i -> Einstellungen.pixelProBlock = Einstellungen.STUFEN[i]));
        addRenderableWidget(new Regler(x, y + 26, breite, "Schattenstärke", 0, 100, 5, Einstellungen.schattenStaerke,
                v -> v == 0 ? "aus" : v + " %", v -> Einstellungen.schattenStaerke = v));
        addRenderableWidget(new Regler(x, y + 52, breite, "Schattenlänge", 10, 400, 5, Einstellungen.schattenLaenge,
                v -> String.format(java.util.Locale.GERMAN, "%.2f", v / 100.0) + "×", v -> Einstellungen.schattenLaenge = v));
        addRenderableWidget(Button.builder(Component.literal("Zurücksetzen"), b -> { Einstellungen.pixelProBlock = 16; Einstellungen.schattenStaerke = 40; Einstellungen.schattenLaenge = 100; rebuildWidgets(); })
                .bounds(x, y + 84, breite / 2 - 2, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Fertig"), b -> onClose()).bounds(x + breite / 2 + 2, y + 84, breite / 2 - 2, 20).build());
    }

    private static int indexVon(int px) {
        for (int i = 0; i < Einstellungen.STUFEN.length; i++) if (Einstellungen.STUFEN[i] == px) return i;
        return 3;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float teil) {
        g.fill(0, 0, width, height, 0xE00E1216);
        g.centeredText(font, "Einstellungen der Karte", width / 2, height / 2 - 86, 0xFFFFFFFF);
        super.extractRenderState(g, mx, my, teil);
        String hinweis = "Schattenlänge: 1,00× = Sonne im 45°-Winkel, größer = längere Schatten";
        g.centeredText(font, hinweis, width / 2, height / 2 + 52, 0xFF9FB0C0);
    }

    @Override
    public void onClose() {
        Einstellungen.speichern();
        Minecraft.getInstance().setScreenAndShow(zurueck);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
