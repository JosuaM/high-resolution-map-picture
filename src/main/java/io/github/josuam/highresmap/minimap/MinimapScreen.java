package io.github.josuam.highresmap.minimap;

import java.util.Locale;
import io.github.josuam.highresmap.CompatScreen;
import io.github.josuam.highresmap.GuiStyle;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Die Einstellungen der Minimap. Sie bleibt dabei im Spiel zu sehen: mit der Maus an ihren Platz ziehen, mit dem Mausrad
 * darüber näher oder weiter.
 */
public final class MinimapScreen extends CompatScreen {
    private static final int W = 130, H = 20, GAP = 4;

    private final Screen back;
    private boolean dragging;
    private double grabX, grabY;
    private int top, middle;

    MinimapScreen(Screen back) {
        super(Component.translatable("hrmp_minimap.title"));
        this.back = back;
    }

    @Override
    protected void init() {
        // Neben die Minimap, damit sie keine Regler verdeckt (solange der Platz reicht).
        int[] map = area();
        int half = W + 10;
        boolean onRight = map[0] + map[2] / 2 > width / 2;
        middle = onRight ? Math.max(half + 2, Math.min(width / 2, map[0] - half - 4))
                : Math.min(width - half - 2, Math.max(width / 2, map[0] + map[2] + half + 4));
        int left = middle - W - GAP / 2, right = middle + GAP / 2;
        top = Math.max(24, height / 2 - (6 * (H + GAP)) / 2);
        int row = top;
        toggle(left, row, "hrmp_minimap.on", MinimapSettings::on, () -> MinimapSettings.on(!MinimapSettings.on()));
        slider(right, row, () -> text("hrmp_minimap.size", MinimapSettings.size()),
                share(MinimapSettings.size(), MinimapSettings.SIZE_LEAST, MinimapSettings.SIZE_MOST),
                v -> MinimapSettings.size(pick(v, MinimapSettings.SIZE_LEAST, MinimapSettings.SIZE_MOST)));
        row += H + GAP;
        slider(left, row, () -> text("hrmp_minimap.round", MinimapSettings.roundness()), MinimapSettings.roundness() / 100.0,
                v -> MinimapSettings.roundness(pick(v, 0, 100)));
        int zooms = MinimapSettings.ZOOMS.length - 1;
        slider(right, row, () -> text("hrmp_minimap.zoom", zoomText()), MinimapSettings.zoomStep() / (double) zooms,
                v -> MinimapSettings.zoomStep(pick(v, 0, zooms)));
        row += H + GAP;
        toggle(left, row, "hrmp_minimap.border", MinimapSettings::border, () -> MinimapSettings.border(!MinimapSettings.border()));
        slider(right, row, () -> text("hrmp_minimap.thickness", MinimapSettings.thickness()),
                share(MinimapSettings.thickness(), 1, MinimapSettings.THICK_MOST),
                v -> MinimapSettings.thickness(pick(v, 1, MinimapSettings.THICK_MOST)));
        row += H + GAP;
        marks(left, row, "hrmp_minimap.players", MinimapSettings::players, () -> MinimapSettings.players(next(MinimapSettings.players())));
        marks(right, row, "hrmp_minimap.points", MinimapSettings::points, () -> MinimapSettings.points(next(MinimapSettings.points())));
        row += H + GAP;
        toggle(left, row, "hrmp_minimap.coords", MinimapSettings::coords, () -> MinimapSettings.coords(!MinimapSettings.coords()));
        button(right, row, text("hrmp_minimap.reset"), () -> {
            MinimapSettings.reset();
            rebuildWidgets();
        });
        row += H + GAP;
        button(middle - W / 2, row, text("gui.done"), this::onClose);
    }

    private static MinimapSettings.Marks next(MinimapSettings.Marks marks) {
        return MinimapSettings.Marks.values()[(marks.ordinal() + 1) % MinimapSettings.Marks.values().length];
    }

    private static String zoomText() {
        double z = MinimapSettings.zoom();
        return (z == Math.floor(z) ? Integer.toString((int) z) : Double.toString(z)) + "×";
    }

    private static Component text(String key, Object... args) {
        return Component.translatable(key, args);
    }

    private static String text(String key) {
        return Component.translatable(key).getString();
    }

    private static double share(int value, int least, int most) {
        return (value - least) / (double) (most - least);
    }

    private static int pick(double share, int least, int most) {
        return least + (int) Math.round(share * (most - least));
    }

    private void button(int x, int y, String words, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(words), b -> action.run()).bounds(x, y, W, H).build());
    }

    private void button(int x, int y, Component words, Runnable action) {
        addRenderableWidget(Button.builder(words, b -> action.run()).bounds(x, y, W, H).build());
    }

    private void toggle(int x, int y, String key, Supplier<Boolean> on, Runnable flip) {
        button(x, y, text(key, text(on.get() ? "options.on" : "options.off")), () -> {
            flip.run();
            rebuildWidgets();
        });
    }

    private void marks(int x, int y, String key, Supplier<MinimapSettings.Marks> value, Runnable change) {
        button(x, y, text(key, text("hrmp_minimap.marks." + value.get().name().toLowerCase(Locale.ROOT))), () -> {
            change.run();
            rebuildWidgets();
        });
    }

    private void slider(int x, int y, Supplier<Component> words, double start, DoubleConsumer change) {
        addRenderableWidget(new AbstractSliderButton(x, y, W, H, words.get(), start) {
            @Override
            protected void updateMessage() {
                setMessage(words.get());
            }

            @Override
            protected void applyValue() {
                change.accept(value);
            }
        });
    }

    private int[] area() {
        return MinimapRenderer.area(width, height);
    }

    private boolean over(double x, double y) {
        int[] a = area();
        return x >= a[0] && x < a[0] + a[2] && y >= a[1] && y < a[1] + a[2];
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (MinimapSettings.on() && over(e.x(), e.y())) {
            int[] a = area();
            dragging = true;
            grabX = e.x() - a[0];
            grabY = e.y() - a[1];
            return true;
        }
        return super.mouseClicked(e, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (!dragging) return super.mouseDragged(e, dx, dy);
        int size = area()[2], extra = MinimapSettings.coords() ? 12 : 0;
        MinimapSettings.place((e.x() - grabX - 4) / Math.max(1, width - size - 8), (e.y() - grabY - 4) / Math.max(1, height - size - extra - 8));
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if (dragging) MinimapSettings.savePlace();
        dragging = false;
        return super.mouseReleased(e);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (vertical == 0 || !MinimapSettings.on() || !over(x, y)) return super.mouseScrolled(x, y, horizontal, vertical);
        MinimapSettings.zoomStep(MinimapSettings.zoomStep() + (vertical > 0 ? 1 : -1));
        rebuildWidgets();
        return true;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        // Kein Weichzeichner: man stellt ein, was man im Spiel sieht.
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        GuiStyle.panel(g, middle - W - 10, top - 18, 2 * W + 20, 6 * (H + GAP) + 22);
        g.centeredText(font, title.getString(), middle, top - 12, GuiStyle.WHITE);
        drawWidgets(g);
        if (MinimapSettings.on() && MinimapRenderer.available()) {
            MinimapRenderer.draw(g);
            int[] a = area();
            if (over(mouseX, mouseY) || dragging) g.outline(a[0] - 2, a[1] - 2, a[2] + 4, a[2] + 4, GuiStyle.WHITE);
        }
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
