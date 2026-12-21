package io.github.josuam.highresmap;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/** A registered texture made of ARGB pixels (Minecraft 26.4.1). Game thread only. */
final class GpuImage implements AutoCloseable {
    final Identifier id;
    private final int width, height;
    private final TextureResources texture;

    GpuImage(Identifier id, String label, int width, int height, int[] argb) {
        this(id, label, width, height, argb, FilterMode.NEAREST);
    }

    /** Smoothly scaled picture (the website's overview images), unlike the hard pixels of the map itself. */
    static GpuImage smooth(Identifier id, String label, int width, int height, int[] argb) {
        return new GpuImage(id, label, width, height, argb, FilterMode.LINEAR);
    }

    private GpuImage(Identifier id, String label, int width, int height, int[] argb, FilterMode filter) {
        this.id = id;
        this.width = width;
        this.height = height;
        // NativeImage is only the transfer buffer; the pixels stay on the graphics card.
        try (NativeImage image = pixels(argb)) {
            texture = TextureResources.from2dImage(() -> label, image, RenderSystem.getSamplerCache().getRepeat(filter));
        }
        Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(texture));
    }

    void update(int[] argb) {
        try (NativeImage image = pixels(argb)) {
            image.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), texture.texture());
        }
    }

    private NativeImage pixels(int[] argb) {
        NativeImage image = new NativeImage(width, height, false);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) image.setPixel(x, y, argb[y * width + x]);
        }
        return image;
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(id);
        texture.close(); // the texture manager does not close external textures
    }
}
