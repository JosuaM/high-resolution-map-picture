package io.github.josuam.highresmap.feature;

import com.google.gson.JsonObject;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.share.core.Sender;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.MutableComponent;

/**
 * Ein Teil der Mod, der sich an festen Stellen einhängt, ohne dass dafür gemeinsame Dateien geändert werden. Alle stehen in
 * {@link Features}. Alles außer {@link #init} und {@link #commands} läuft nur, solange die Mod eingeschaltet ist; alles auf
 * dem Spielthread. Die Mod bleibt dabei rein beobachtend: nie Eingaben, Bewegung oder Pakete an den Minecraft-Server.
 */
public interface Feature {
    /** Einmal beim Start des Spiels (Ereignisse anmelden). */
    default void init() {}

    default void tick(Minecraft mc) {}

    /** Befehle unter {@code /map}; Bausteine in {@code commands/Cmd}. Vollständige Teilbäume anhängen. */
    default void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {}

    /** Zeilen für {@code /map help}, jede mit führendem Zeilenumbruch anhängen. */
    default void help(MutableComponent text) {}

    /** Ein Abschnitt in den Einstellungen. */
    default void settings(SidePanel panel) {}

    /** Einträge im Rechtsklick-Menü der Karte. */
    default void menu(MapMenu menu, MapPoint at, MapView view) {}

    /** Eine Ebene auf der Karte, unter Spielerköpfen und Seitenfeld. */
    default void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {}

    /** Über allem auf der Karte: eigene Knöpfe, Symbole, Hinweise. */
    default void drawOver(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {}

    /** {@code true}: der Klick gehört dieser Funktion; die Karte bewegt sich dann nicht, Ziehen und Loslassen kommen auch hierher. */
    default boolean mousePressed(MapView view, MouseButtonEvent event) { return false; }

    default void mouseDragged(MapView view, MouseButtonEvent event) {}

    default void mouseReleased(MapView view, MouseButtonEvent event) {}

    default boolean keyPressed(MapView view, KeyEvent event) { return false; }

    /** Im Spiel, ohne offenen Schirm (angepinnte Aufgaben etwa); auch im Mini-Modus. */
    default void hud(GuiGraphicsExtractor g) {}

    /** Ein Kartenserver mit Protokoll 4 hat die Verbindung angenommen. */
    default void connected(Sender.Welcome welcome) {}

    default void disconnected() {}

    /** Ein Objekt der Karte wurde neu, geändert oder gelöscht ({@code objektNeu}); {@code Members.objects()} ist schon aktuell. */
    default void object(JsonObject event) {}
}
