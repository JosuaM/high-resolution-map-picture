package io.github.josuam.highresmap.share.core;

import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;

/** Reading block textures and writing them in the size the map draws them. */
public final class Pictures {
    /** Side length of a texture on the map. */
    public static final int CELL = 32;

    public record Square(int[] argb, int size) {}

    private Pictures() {}

    /** Reads a texture; for animated strips only the first (square) frame counts. {@code null} if it is not an image. */
    public static Square read(byte[] file) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(file));
        if (image == null) return null;
        int w = image.getWidth();
        int h = Math.min(image.getHeight(), w);
        int[] pixels = new int[w * h];
        if (image.getColorModel().getColorSpace().getType() == ColorSpace.TYPE_GRAY && !(image.getColorModel() instanceof IndexColorModel)) gray(image, w, h, pixels);
        else image.getRGB(0, 0, w, h, pixels, 0, w);
        if (h < w) {
            int[] square = new int[h * h];
            for (int y = 0; y < h; y++) System.arraycopy(pixels, y * w, square, y * h, h);
            return new Square(square, h);
        }
        return new Square(pixels, w);
    }

    /** The values exactly as they are in the file: {@code getRGB} would treat gray as linear light and make stone far too bright. */
    private static void gray(BufferedImage image, int w, int h, int[] out) {
        var raster = image.getRaster();
        int bands = raster.getNumBands();
        int max = (1 << raster.getSampleModel().getSampleSize(0)) - 1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = raster.getSample(x, y, 0) * 255 / max;
                int a = bands > 1 ? raster.getSample(x, y, 1) * 255 / max : 255;
                out[y * w + x] = (a << 24) | (v << 16) | (v << 8) | v;
            }
        }
    }

    /** The picture as a PNG of CELL × CELL pixels: hard pixels when enlarged, averaged when shrunk. */
    public static byte[] png(int[] argb, int size) {
        BufferedImage out = new BufferedImage(CELL, CELL, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < CELL; y++) {
            int y0 = y * size / CELL, y1 = Math.max(y0 + 1, (y + 1) * size / CELL);
            for (int x = 0; x < CELL; x++) {
                int x0 = x * size / CELL, x1 = Math.max(x0 + 1, (x + 1) * size / CELL);
                long a = 0, r = 0, g = 0, b = 0;
                for (int yy = y0; yy < y1; yy++) {
                    for (int xx = x0; xx < x1; xx++) {
                        int c = argb[yy * size + xx], alpha = c >>> 24;
                        a += alpha;
                        r += (long) ((c >> 16) & 255) * alpha;
                        g += (long) ((c >> 8) & 255) * alpha;
                        b += (long) (c & 255) * alpha;
                    }
                }
                if (a > 0) out.setRGB(x, y, (int) (a / ((y1 - y0) * (x1 - x0))) << 24 | (int) (r / a) << 16 | (int) (g / a) << 8 | (int) (b / a));
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            ImageIO.write(out, "png", bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
