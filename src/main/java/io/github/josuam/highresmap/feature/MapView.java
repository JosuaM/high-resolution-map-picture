package io.github.josuam.highresmap.feature;

import net.minecraft.client.gui.Font;

/** Der Kartenschirm, wie ihn die Funktionen sehen: Blöcke und Bildpunkte umrechnen, hinspringen, ein Seitenfeld öffnen. */
public interface MapView {
    int width();

    int height();

    /** Bildpunkte (der Oberfläche) je Block. */
    double zoom();

    double screenX(double blockX);

    double screenZ(double blockZ);

    double blockX(double screenX);

    double blockZ(double screenZ);

    /** Die gezeigte Ebene der eigenen Karte, etwa {@code minecraft_overworld}. */
    String layer();

    /** Der Name, den der Kartenserver der gezeigten Dimension gibt; {@code null}, solange er nicht bekannt ist. */
    String serverDimension();

    /** Die Stelle in die Mitte holen. */
    void centerOn(double blockX, double blockZ);

    /** Öffnet das Seitenfeld mit dieser Kennung ({@link PanelTab#id}). */
    void open(String tab);

    /** Nach einer Änderung neu aufbauen. */
    void rebuild();

    Font font();

    /** Linke obere Ecke des Knopfs dieser Kennung in der Spalte rechts, oder {@code null}. */
    default int[] rail(String id) { return null; }

    /** Schließt das Seitenfeld. */
    default void closePanel() {}
}
