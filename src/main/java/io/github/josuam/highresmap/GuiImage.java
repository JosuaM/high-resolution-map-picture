package io.github.josuam.highresmap;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** A picture on the graphics card, for the gallery. Create, draw and close on the game thread. */
final class GuiImage implements AutoCloseable {
    private static int counter;

    final int width, height;
    private final GpuImage image;

    GuiImage(Previews.Pixels p) {
        width = p.width();
        height = p.height();
        Identifier id = Identifier.fromNamespaceAndPath(HighResMapClient.MOD_ID, "picture/" + ++counter);
        image = new GpuImage(id, id.toString(), width, height, p.argb());
    }

    void draw(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        if (w > 0 && h > 0) Compat.blit(g, image.id, x, y, w, h, width, height);
    }

    @Override
    public void close() {
        image.close();
    }
}
