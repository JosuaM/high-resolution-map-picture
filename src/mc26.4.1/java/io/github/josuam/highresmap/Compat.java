package io.github.josuam.highresmap;

import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.resources.Identifier;

/** What differs between the supported Minecraft versions (here: 26.4.1). */
final class Compat {
    private Compat() {}

    /** Draws a whole texture of the given size into the rectangle. */
    static void blit(GuiGraphicsExtractor g, Identifier id, int x, int y, int w, int h, int textureWidth, int textureHeight) {
        g.blit(GuiPipeline.TEXTURED, id, x, y, 0f, 0f, w, h, textureWidth, textureHeight, textureWidth, textureHeight);
    }

    /** Draws one of Minecraft's nine-sliced GUI sprites into the rectangle. */
    static void sprite(GuiGraphicsExtractor g, Identifier id, int x, int y, int w, int h) {
        g.blitSprite(GuiPipeline.TEXTURED, id, x, y, w, h);
    }

    static void addHud(Identifier id, Consumer<GuiGraphicsExtractor> draw) {
        HudElementRegistry.addLast(id, draw::accept);
    }
}
