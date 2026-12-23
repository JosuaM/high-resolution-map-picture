package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.ImageRenderer;
import io.github.josuam.highresmap.core.MapStore;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Small versions of the images for the gallery, in {@code exports/.preview}. The images themselves are never copied; a preview
 * is at most {@link #SIDE} pixels wide and high.
 */
public final class Previews {
    public static final int SIDE = 2048;
    /** From this size on, ordinary image viewers give up. */
    static final long HUGE_PIXELS = 400_000_000L;

    /** Pixels of an image or a part of it: {@code argb} row by row. */
    record Pixels(int[] argb, int width, int height, int sourceWidth, int sourceHeight) {}

    private Previews() {}

    static Path file(Path image) { return image.resolveSibling(".preview").resolve(image.getFileName().toString()); }

    /** Right after rendering: draws the preview from the map, which is much faster than reading a huge image again. */
    static void write(MapStore store, String layer, ImageRenderer.Request r, Path image) {
        if (Math.max(r.pixelWidth(), r.pixelHeight()) <= SIDE) return;
        int px = Math.max(1, SIDE / Math.max(r.blocksWide(), r.blocksHigh()));
        if (px >= r.px()) return;
        try {
            ImageRenderer.render(store, layer, new ImageRenderer.Request(r.x1(), r.z1(), r.x2(), r.z2(), px, r.shadow(), r.shadowLength(), r.light()), file(image), null);
            Files.deleteIfExists(file(image).resolveSibling(file(image).getFileName().toString().replaceAll("\\.png$", "") + ".json"));
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            HighResMapClient.LOG.warn("No preview for {}", image.getFileName(), e);
        }
    }

    /** The preview of an image, making it first if it is missing. Slow for huge images, so not for the game thread. */
    static Pixels preview(Path image) throws IOException {
        Path preview = file(image);
        Pixels full = read(image, 0, 0, 0, 0, 0); // only the size
        if (Files.isRegularFile(preview)) {
            Pixels p = read(preview, 0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE, SIDE);
            return new Pixels(p.argb(), p.width(), p.height(), full.sourceWidth(), full.sourceHeight());
        }
        Pixels p = read(image, 0, 0, full.sourceWidth(), full.sourceHeight(), SIDE);
        if (Math.max(full.sourceWidth(), full.sourceHeight()) > SIDE) {
            Files.createDirectories(preview.getParent());
            BufferedImage small = new BufferedImage(p.width(), p.height(), BufferedImage.TYPE_INT_ARGB);
            small.setRGB(0, 0, p.width(), p.height(), p.argb(), 0, p.width());
            // List and view may make it at the same time: each writes its own file and moves it into place.
            Path temp = Files.createTempFile(preview.getParent(), "preview", ".tmp");
            try {
                ImageIO.write(small, "png", temp.toFile());
                Files.move(temp, preview, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                Files.deleteIfExists(temp); // the other one was faster
            }
        }
        return p;
    }

    /**
     * The rectangle {@code x, y, w, h} of a PNG, reduced to at most {@code side} pixels per side by skipping pixels. With
     * {@code side} 0 only the size is read.
     */
    static Pixels read(Path image, int x, int y, int w, int h, int side) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(image.toFile())) {
            Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);
            if (readers == null || !readers.hasNext()) throw new IOException("Not an image: " + image.getFileName());
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int sw = reader.getWidth(0), sh = reader.getHeight(0);
                if (side == 0) return new Pixels(new int[0], 0, 0, sw, sh);
                x = Math.max(0, Math.min(x, sw - 1));
                y = Math.max(0, Math.min(y, sh - 1));
                w = Math.max(1, Math.min(w, sw - x));
                h = Math.max(1, Math.min(h, sh - y));
                int step = Math.max(1, (Math.max(w, h) + side - 1) / side);
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceRegion(new java.awt.Rectangle(x, y, w, h));
                param.setSourceSubsampling(step, step, 0, 0);
                BufferedImage result = reader.read(0, param);
                int rw = result.getWidth(), rh = result.getHeight();
                return new Pixels(result.getRGB(0, 0, rw, rh, null, 0, rw), rw, rh, sw, sh);
            } finally {
                reader.dispose();
            }
        }
    }
}
