package io.github.josuam.highresmap;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/** A registered texture made of ARGB pixels (Minecraft 26.4.1). Game thread only. */
final class GpuImage implements AutoCloseable {
    final Identifier id;
    private final int width, height;
    private final TextureResources texture;
    /** The transfer buffer and the conversion row of the pixels: reused for every update, instead of a new megabyte of native memory per change. */
    private final NativeImage transfer;
    private byte[] rgba;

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
        transfer = new NativeImage(width, height, false);
        fill(argb);
        texture = TextureResources.from2dImage(() -> label, transfer, RenderSystem.getSamplerCache().getRepeat(filter));
        Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(texture));
    }

    void update(int[] argb) {
        fill(argb);
        transfer.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), texture.texture());
    }

    /**
     * The ARGB pixels in the transfer buffer: converted outside and copied into the native memory in one bulk, instead of
     * hundreds of thousands of single pixel calls (several milliseconds of game thread per map tile).
     */
    private void fill(int[] argb) {
        if (rgba == null) rgba = new byte[width * height * 4];
        for (int i = 0, j = 0; i < argb.length; i++, j += 4) {
            int p = argb[i];
            rgba[j] = (byte) (p >> 16);
            rgba[j + 1] = (byte) (p >> 8);
            rgba[j + 2] = (byte) p;
            rgba[j + 3] = (byte) (p >>> 24);
        }
        transfer.getPixelBytes().put(rgba);
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(id);
        texture.close(); // the texture manager does not close external textures
        transfer.close();
    }
}
