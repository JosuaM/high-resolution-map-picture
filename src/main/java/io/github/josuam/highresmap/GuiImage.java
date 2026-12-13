package io.github.josuam.highresmap;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/** A picture on the graphics card, for the gallery. Create, draw and close on the game thread. */
final class GuiImage implements AutoCloseable {
    private static int counter;

    final int width, height;
    private final Identifier id;
    private final TextureResources texture;

    GuiImage(Previews.Pixels p) {
        width = p.width();
        height = p.height();
        id = Identifier.fromNamespaceAndPath(HighResMapClient.MOD_ID, "picture/" + ++counter);
        try (NativeImage image = new NativeImage(width, height, false)) {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) image.setPixel(x, y, p.argb()[y * width + x]);
            }
            texture = TextureResources.from2dImage(() -> id.toString(), image, RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST));
        }
        Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(texture));
    }

    void draw(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        if (w > 0 && h > 0) g.blit(GuiPipeline.TEXTURED, id, x, y, 0f, 0f, w, h, width, height, width, height);
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(id);
        texture.close(); // the texture manager does not close external textures
    }
}
