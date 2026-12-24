package io.github.josuam.highresmap;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Minecraft 26.3: the mouse position is a parameter of the draw method. */
public abstract class CompatScreen extends Screen {
    private int lastMouseX, lastMouseY;
    private float lastPartialTick;

    protected CompatScreen(Component title) {
        super(title);
    }

    @Override
    public final void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        lastMouseX = mouseX;
        lastMouseY = mouseY;
        lastPartialTick = partialTick;
        drawScreen(g, mouseX, mouseY);
    }

    protected abstract void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY);

    /** Buttons and other widgets of the screen. Call from {@link #drawScreen}. */
    protected final void drawWidgets(GuiGraphicsExtractor g) {
        super.extractRenderState(g, lastMouseX, lastMouseY, lastPartialTick);
    }

    /** A single widget at this place in the drawing order. Call from {@link #drawScreen}. */
    protected final void drawWidget(GuiGraphicsExtractor g, Renderable widget) {
        widget.extractRenderState(g, lastMouseX, lastMouseY, lastPartialTick);
    }
}
