package io.github.josuam.highresmap.core;

import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;

/** Loads the stored block textures and returns them in the requested size (pixels per block). */
public final class Textures {
    private record Image(int size, int[] argb) {}

    private static final Image MISSING = new Image(0, new int[0]);

    private final MapStore store;

    /** Several drawing threads read at the same time; entries that get computed twice are harmless. */
    private final Map<String, Image> raw = new ConcurrentHashMap<>();
    private final Map<Long, int[]> scaled = new ConcurrentHashMap<>();

    public Textures(MapStore store) { this.store = store; }

    Palette palette() { return store.palette; }

    /** Side length of the largest texture used so far (16 without a high-resolution resource pack). */
    public int largestSize() {
        int largest = 16;
        for (Image i : raw.values()) largest = Math.max(largest, i.size);
        return largest;
    }

    /** Reads a texture; for animated strips only the first (square) frame counts. {@code null} if the file is not an image. */
    public static int[] readSquare(Path file, int[] sizeOut) throws IOException {
        BufferedImage image = ImageIO.read(file.toFile());
        if (image == null) return null;
        int w = image.getWidth();
        int h = Math.min(image.getHeight(), w);
        int[] pixels = new int[w * h];
        if (isGray(image)) grayPixels(image, w, h, pixels);
        else image.getRGB(0, 0, w, h, pixels, 0, w);
        // Square crops only: for (rare) images wider than tall, take the left square.
        if (h < w) {
            int[] square = new int[h * h];
            for (int y = 0; y < h; y++) System.arraycopy(pixels, y * w, square, y * h, h);
            pixels = square;
            w = h;
        }
        sizeOut[0] = w;
        return pixels;
    }

    /** Stone, grass, leaves and water are stored as gray images. */
    public static boolean isGray(BufferedImage image) {
        return image.getColorModel().getColorSpace().getType() == ColorSpace.TYPE_GRAY && !(image.getColorModel() instanceof IndexColorModel);
    }

    /**
     * The values exactly as they are in the file. {@code getRGB} would treat gray as linear light and make it much brighter
     * than in the game (stone 185 instead of 125).
     */
    private static void grayPixels(BufferedImage image, int w, int h, int[] out) {
        var raster = image.getRaster();
        int bands = raster.getNumBands();
        int max = (1 << raster.getSampleModel().getSampleSize(0)) - 1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = raster.getSample(x, y, 0) * 255 / max;
                int a = bands > 1 ? raster.getSample(x, y, 1) * 255 / max : 255;
                if (bands == 1 && image.getColorModel().hasAlpha()) a = 255;
                out[y * w + x] = (a << 24) | (v << 16) | (v << 8) | v;
            }
        }
    }

    /** So oft scheiterte das Lesen; danach gilt die Textur als fehlend. */
    private final Map<String, Integer> failures = new ConcurrentHashMap<>();
    private static final int TRIES = 3;

    /** {@code null}: es gibt sie nicht. Lässt sie sich nur gerade nicht lesen, scheitert der Aufruf: das darf niemand behalten. */
    private Image raw(String texture) throws IOException {
        Image image = raw.get(texture);
        if (image != null) return image == MISSING ? null : image;
        try {
            Path file = store.textureFile(texture);
            if (Files.isRegularFile(file)) {
                int[] size = new int[1];
                int[] pixels = readSquare(file, size);
                if (pixels != null) image = new Image(size[0], pixels);
            }
        } catch (IOException e) {
            if (failures.merge(texture, 1, Integer::sum) < TRIES) throw e;
            image = null;
        }
        raw.putIfAbsent(texture, image == null ? MISSING : image);
        return image;
    }

    /** The texture of a palette entry as s × s pixels (ARGB), ready for layering. Never {@code null}. */
    public int[] scaled(int paletteId, int s) {
        long key = ((long) paletteId << 16) | s;
        int[] existing = scaled.get(key);
        if (existing != null) return existing;
        int[] fresh;
        try {
            fresh = computeScaled(paletteId, s, false);
        } catch (IOException e) {
            // Gerade nicht lesbar: dieses eine Mal die Durchschnittsfarbe, beim nächsten Bild wird sie wieder gelesen.
            try {
                return computeScaled(paletteId, s, true);
            } catch (IOException never) {
                throw new java.io.UncheckedIOException(never);
            }
        }
        int[] previous = scaled.putIfAbsent(key, fresh);
        return previous != null ? previous : fresh;
    }

    private int[] computeScaled(int paletteId, int s, boolean plain) throws IOException {
        Palette.Entry entry = store.palette.get(paletteId);
        int[] result = new int[s * s];
        if (entry == null) return result;
        Image image = plain ? null : raw(entry.texture());
        int average = 0xFF000000 | entry.average();
        if (image == null) {
            Arrays.fill(result, average);
        } else if (image.size == s) {
            System.arraycopy(image.argb, 0, result, 0, s * s);
        } else if (image.size < s) {
            // Enlarge without smoothing: hard pixels like in the game.
            for (int y = 0; y < s; y++) {
                int sy = y * image.size / s;
                for (int x = 0; x < s; x++) result[y * s + x] = image.argb[sy * image.size + x * image.size / s];
            }
        } else {
            shrink(image, s, result);
        }
        // Leaves with holes, or blocks that always cover what is below: make everything opaque.
        if (entry.isOpaque() || entry.isLeaves()) {
            int dark = darken(average, entry.isLeaves() ? 0.62 : 1.0);
            for (int i = 0; i < result.length; i++) {
                int a = result[i] >>> 24;
                if (a < 255) result[i] = a < 40 ? dark : (result[i] | 0xFF000000);
            }
        }
        return result;
    }

    /** Die Flächen aller Einträge zum Stand {@code revision} der Palette; 0: noch nicht gemessen. */
    private record Flats(int revision, int[] argb) {}

    private volatile Flats flats = new Flats(0, new int[0]);

    /**
     * Ein ganzer Block als eine Farbe (ARGB): der Durchschnitt genau der Bildpunkte, die nah herangezoomt dort stehen. Die
     * Deckkraft sagt, wie viel vom Darunter zu sehen bleibt: eine Blume bedeckt wenig, Glas mehr, Laub alles. Damit hat die
     * Karte weit draußen dieselben Farben wie nah.
     */
    public int flat(int paletteId) {
        Flats f = flats;
        if (f.revision == store.palette.revision() && paletteId < f.argb.length && f.argb[paletteId] != 0) return f.argb[paletteId];
        int revision = store.palette.revision();
        int[] pixels = null;
        while (pixels == null) {
            try {
                pixels = computeScaled(paletteId, 16, false);
            } catch (IOException e) {
                // Gerade nicht lesbar: noch einmal, nach TRIES Versuchen gilt das Bild als fehlend. Geraten wird nicht, die Bilder bleiben liegen.
            }
        }
        long alpha = 0;
        for (int c : pixels) alpha += c >>> 24;
        int cover = (int) ((alpha + pixels.length / 2) / pixels.length);
        int argb = cover == 0 ? 0xFFFFFF : cover << 24 | averageColor(pixels);
        synchronized (this) {
            f = flats;
            if (f.revision != revision || paletteId >= f.argb.length) {
                int size = Math.max(paletteId + 1, store.palette.size() + 64);
                f = new Flats(revision, f.revision == revision ? Arrays.copyOf(f.argb, size) : new int[size]);
            }
            f.argb[paletteId] = argb;
            flats = f;
        }
        return argb;
    }

    private static int darken(int argb, double factor) {
        int r = (int) (((argb >> 16) & 255) * factor), g = (int) (((argb >> 8) & 255) * factor), b = (int) ((argb & 255) * factor);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Shrinks by averaging over the covered area (weighted by alpha). */
    private static void shrink(Image image, int s, int[] out) {
        int size = image.size;
        for (int y = 0; y < s; y++) {
            int y0 = y * size / s, y1 = Math.max(y0 + 1, (y + 1) * size / s);
            for (int x = 0; x < s; x++) {
                int x0 = x * size / s, x1 = Math.max(x0 + 1, (x + 1) * size / s);
                long sumA = 0, sumR = 0, sumG = 0, sumB = 0;
                int count = 0;
                for (int yy = y0; yy < y1; yy++) {
                    for (int xx = x0; xx < x1; xx++) {
                        int c = image.argb[yy * size + xx];
                        int a = c >>> 24;
                        sumA += a;
                        sumR += (long) ((c >> 16) & 255) * a;
                        sumG += (long) ((c >> 8) & 255) * a;
                        sumB += (long) (c & 255) * a;
                        count++;
                    }
                }
                if (sumA == 0) { out[y * s + x] = 0; continue; }
                int a = (int) (sumA / count);
                out[y * s + x] = (a << 24) | ((int) (sumR / sumA) << 16) | ((int) (sumG / sumA) << 8) | (int) (sumB / sumA);
            }
        }
    }

    /** Average colour of a texture (RGB, weighted by alpha). */
    public static int averageColor(int[] argb) {
        long sumA = 0, sumR = 0, sumG = 0, sumB = 0;
        for (int c : argb) {
            int a = c >>> 24;
            sumA += a;
            sumR += (long) ((c >> 16) & 255) * a;
            sumG += (long) ((c >> 8) & 255) * a;
            sumB += (long) (c & 255) * a;
        }
        if (sumA == 0) return 0x808080;
        return ((int) (sumR / sumA) << 16) | ((int) (sumG / sumA) << 8) | (int) (sumB / sumA);
    }
}
