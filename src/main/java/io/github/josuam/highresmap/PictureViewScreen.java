package io.github.josuam.highresmap;

import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareConfig;
import io.github.josuam.highresmap.share.core.Line;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Die Bilder einer Aufgabe, groß über der Karte: eines nach dem anderen, vom Kartenserver geholt ({@code /<karte>/blobs/<id>})
 * mit der Anmeldung der Karte. Geschlossen ist man wieder auf der Karte.
 */
public final class PictureViewScreen extends CompatScreen {
    private static final int MOST_BYTES = 1 << 20, MOST_SIDE = 2048;
    /** Mehr Bildpunkte wird nicht entpackt: ein kleines PNG kann riesig sein und den Speicher des Spiels sprengen. */
    private static final long MOST_PIXELS = 4096L * 4096;

    private final Screen back;
    private final List<String> ids;
    private int index;
    private GpuImage image;
    private int imageWidth, imageHeight;
    private boolean failed;
    /** Zählt jedes Laden: eine späte Antwort zum vorigen Bild wird verworfen. */
    private int asked;
    private boolean removed;

    public PictureViewScreen(Screen back, List<String> ids) {
        super(Component.translatable("hrmp_tasks.pictures.title"));
        this.back = back;
        this.ids = ids;
        load();
    }

    @Override
    protected void init() {
        if (removed) { // wieder geöffnet: das Bild war freigegeben
            removed = false;
            load();
        }
        int y = height - 26;
        if (ids.size() > 1) {
            addRenderableWidget(Button.builder(Component.literal("<"), b -> step(-1)).bounds(width / 2 - 86, y, 40, 20).build());
            addRenderableWidget(Button.builder(Component.literal(">"), b -> step(1)).bounds(width / 2 + 46, y, 40, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose()).bounds(width / 2 - 40, y, 80, 20).build());
    }

    private void step(int by) {
        index = Math.floorMod(index + by, ids.size());
        load();
    }

    private void load() {
        release();
        failed = false;
        int mine = ++asked;
        Members.Access access = Members.access();
        Line line = Line.parse(ShareConfig.line);
        String id = ids.get(index);
        if (access == null || line == null || !id.matches("[a-z0-9_-]{1,60}")) {
            failed = true;
            return;
        }
        URI address = line.forMap(access.map()).action("blobs/" + id);
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        client.sendAsync(HttpRequest.newBuilder(address).timeout(Duration.ofSeconds(20))
                        .header("Authorization", "Bearer " + access.token()).build(), HttpResponse.BodyHandlers.ofByteArray())
                .thenApplyAsync(response -> response.statusCode() == 200 && response.body().length <= MOST_BYTES ? decode(response.body()) : null)
                .whenComplete((picture, error) -> Minecraft.getInstance().execute(() -> {
                    client.close();
                    if (mine != asked) return;
                    if (picture == null) {
                        failed = true;
                        return;
                    }
                    imageWidth = picture.getWidth();
                    imageHeight = picture.getHeight();
                    Identifier name = Identifier.fromNamespaceAndPath(HighResMapClient.MOD_ID, "task_picture/" + id.toLowerCase(Locale.ROOT));
                    image = GpuImage.smooth(name, HighResMapClient.MOD_ID + " task picture", imageWidth, imageHeight,
                            picture.getRGB(0, 0, imageWidth, imageHeight, null, 0, imageWidth));
                }));
    }

    /** Höchstens {@link #MOST_SIDE} Punkte je Seite; {@code null}: kein Bild. */
    private static BufferedImage decode(byte[] data) {
        try {
            BufferedImage source;
            try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
                if (!readers.hasNext()) return null;
                ImageReader reader = readers.next();
                try {
                    reader.setInput(in, true, true);
                    if ((long) reader.getWidth(0) * reader.getHeight(0) > MOST_PIXELS) return null;
                    source = reader.read(0);
                } finally {
                    reader.dispose();
                }
            }
            double scale = Math.min(1, MOST_SIDE / (double) Math.max(source.getWidth(), source.getHeight()));
            int w = Math.max(1, (int) (source.getWidth() * scale)), h = Math.max(1, (int) (source.getHeight() * scale));
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(source, 0, 0, w, h, null);
            g.dispose();
            return out;
        } catch (IOException | RuntimeException e) {
            HighResMapClient.LOG.warn("Could not read a task picture", e);
            return null;
        }
    }

    private void release() {
        if (image != null) image.close();
        image = null;
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fill(0, 0, width, height, 0xE00E1216);
        if (image != null) {
            double fit = Math.min((width - 20.0) / imageWidth, (height - 50.0) / imageHeight);
            int w = (int) (imageWidth * fit), h = (int) (imageHeight * fit);
            Compat.blit(g, image.id, (width - w) / 2, 10 + (height - 50 - h) / 2, w, h, imageWidth, imageHeight);
        } else {
            g.centeredText(font, Component.translatable(failed ? "hrmp_tasks.pictures.failed" : "hrmp_tasks.pictures.loading"), width / 2,
                    height / 2 - 4, failed ? GuiStyle.BAD : GuiStyle.MUTED);
        }
        if (ids.size() > 1) g.centeredText(font, (index + 1) + " / " + ids.size(), width / 2, height - 38, GuiStyle.MUTED);
        drawWidgets(g);
    }

    /** Auch wenn ein anderes Fenster dieses verdrängt (Tod, Weltwechsel): das Bild gibt seinen Grafikspeicher zurück. */
    @Override
    public void removed() {
        removed = true;
        asked++;
        release();
        super.removed();
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(back);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
