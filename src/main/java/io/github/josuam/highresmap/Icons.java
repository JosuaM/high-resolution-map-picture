package io.github.josuam.highresmap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** The symbols of the map panel: Material Design Icons, drawn by {@code tools/karte/symbole.mjs} in four sizes. */
public final class Icons {
    public static final int SIZE = 12;

    private Icons() {}

    public static void draw(GuiGraphicsExtractor g, String name, int x, int y) {
        // The picture that has exactly as many pixels as the symbol covers on the screen.
        int px = SIZE * Math.max(1, Math.min(4, (int) Math.round((double) Minecraft.getInstance().getWindow().getGuiScale())));
        Identifier id = Identifier.fromNamespaceAndPath(HighResMapClient.MOD_ID, "textures/gui/icon/" + name + "_" + px + ".png");
        Compat.blit(g, id, x, y, SIZE, SIZE, px, px);
    }
}
