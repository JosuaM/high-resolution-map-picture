package io.github.josuam.highresmap;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/** A registered texture made of ARGB pixels (Minecraft 26.3). Game thread only. */
final class GpuImage implements AutoCloseable {
    final Identifier id;
    private final int width, height;
    private final DynamicTexture texture;

    GpuImage(Identifier id, String label, int width, int height, int[] argb) {
        this.id = id;
        this.width = width;
        this.height = height;
        texture = new DynamicTexture(() -> label, width, height, false);
        Minecraft.getInstance().getTextureManager().register(id, texture);
        update(argb);
    }

    /** Same as the normal image: this version's textures have no filter choice (like every other texture here). */
    static GpuImage smooth(Identifier id, String label, int width, int height, int[] argb) {
        return new GpuImage(id, label, width, height, argb);
    }

    void update(int[] argb) {
        NativeImage image = texture.getPixels();
        if (image == null) return;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int c = argb[y * width + x];
                // NativeImage expects ABGR here.
                image.setPixelABGR(x, y, (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16));
            }
        }
        texture.upload();
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(id); // also closes the texture
    }
}
