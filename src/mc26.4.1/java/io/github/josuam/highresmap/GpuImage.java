package io.github.josuam.highresmap;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/** A registered texture made of ARGB pixels (Minecraft 26.4.1). Game thread only. */
final class GpuImage implements AutoCloseable {
    final Identifier id;
    private final int width, height;
    private final TextureResources texture;
    /**
     * Nur zum Hinübertragen, von allen Bildern gemeinsam benutzt (Spielthread, das Hochladen kopiert sofort): Je Bild ein eigener
     * Puffer hielt neben dem Grafikspeicher noch einmal das Doppelte im Hauptspeicher fest.
     */
    private static final Map<Integer, NativeImage> SHARED = new HashMap<>();
    private static final int SHARED_MOST = 1024;
    private static byte[] rgba = new byte[0];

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
        NativeImage transfer = filled(argb);
        try {
            // Nie über den Rand hinaus wiederholen. Kartenbilder auch beim Verkleinern nicht glätten: nahe 1:1 würden Hauskanten weich
            // (verglichen am 24.12.2026, weiter draußen war kein Unterschied zu sehen).
            texture = TextureResources.from2dImage(() -> label, transfer, RenderSystem.getSamplerCache().getClampToEdge(filter));
        } finally {
            done(transfer);
        }
        Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(texture));
    }

    void update(int[] argb) {
        NativeImage transfer = filled(argb);
        try {
            transfer.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), texture.texture());
        } finally {
            done(transfer);
        }
    }

    /**
     * The ARGB pixels in the transfer buffer: converted outside and copied into the native memory in one bulk, instead of
     * hundreds of thousands of single pixel calls (several milliseconds of game thread per map tile).
     */
    private NativeImage filled(int[] argb) {
        NativeImage transfer = shared() ? SHARED.computeIfAbsent(width, side -> new NativeImage(side, side, false)) : new NativeImage(width, height, false);
        int length = width * height * 4;
        byte[] rgba = shared() && GpuImage.rgba.length >= length ? GpuImage.rgba : new byte[length];
        if (shared()) GpuImage.rgba = rgba;
        for (int i = 0, j = 0; i < argb.length; i++, j += 4) {
            int p = argb[i];
            rgba[j] = (byte) (p >> 16);
            rgba[j + 1] = (byte) (p >> 8);
            rgba[j + 2] = (byte) p;
            rgba[j + 3] = (byte) (p >>> 24);
        }
        transfer.getPixelBytes().put(rgba, 0, length);
        return transfer;
    }

    /** Kartenbilder haben nur wenige feste Größen; Fotos und Vorschauen jede beliebige. */
    private boolean shared() { return width == height && width <= SHARED_MOST && Integer.bitCount(width) == 1; }

    private void done(NativeImage transfer) {
        if (!shared()) transfer.close();
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(id);
        texture.close(); // the texture manager does not close external textures
    }
}
