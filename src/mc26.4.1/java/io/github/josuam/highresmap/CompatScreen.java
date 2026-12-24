package io.github.josuam.highresmap;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Minecraft 26.4.1: the mouse position comes with the graphics object. */
public abstract class CompatScreen extends Screen {
    protected CompatScreen(Component title) {
        super(title);
    }

    @Override
    public final void extractRenderState(GuiGraphicsExtractor g) {
        drawScreen(g, g.mouseX(), g.mouseY());
    }

    protected abstract void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY);

    /** Buttons and other widgets of the screen. Call from {@link #drawScreen}. */
    protected final void drawWidgets(GuiGraphicsExtractor g) {
        super.extractRenderState(g);
    }

    /** A single widget at this place in the drawing order. Call from {@link #drawScreen}. */
    protected final void drawWidget(GuiGraphicsExtractor g, Renderable widget) {
        widget.extractRenderState(g);
    }
}
