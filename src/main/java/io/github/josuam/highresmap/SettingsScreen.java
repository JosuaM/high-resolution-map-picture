package io.github.josuam.highresmap;

import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Settings of the map: resolution and shadows of the images. Changes apply immediately and are saved. */
public final class SettingsScreen extends CompatScreen {
    private final Screen parent;
    /** The height on the slider. It applies when the screen closes: every height the map sees gets a layer of its own. */
    private int netherY = Settings.netherY;

    public SettingsScreen(Screen parent) {
        super(Component.translatable("high_resolution_map_picture.settings.title"));
        this.parent = parent;
    }

    /** A slider over whole numbers from {@code min} to {@code max} in steps. */
    private static final class IntSlider extends AbstractSliderButton {
        private final String labelKey;
        private final int min, max, step;
        private final IntFunction<String> valueText;
        private final IntConsumer onChange;

        IntSlider(int x, int y, int width, String labelKey, int min, int max, int step, int start, IntFunction<String> valueText, IntConsumer onChange) {
            super(x, y, width, 20, Component.empty(), (double) (start - min) / (max - min));
            this.labelKey = labelKey;
            this.min = min;
            this.max = max;
            this.step = step;
            this.valueText = valueText;
            this.onChange = onChange;
            updateMessage();
        }

        private int current() {
            int v = min + (int) Math.round(value * (max - min) / step) * step;
            return Math.max(min, Math.min(max, v));
        }

        @Override protected void updateMessage() { setMessage(Component.translatable(labelKey, valueText.apply(current()))); }

        @Override protected void applyValue() { onChange.accept(current()); }
    }

    @Override
    protected void init() {
        int w = Math.min(260, width - 20);
        int x = (width - w) / 2;
        int y = height / 2 - 87;
        int steps = Settings.RESOLUTIONS.length;
        addRenderableWidget(new IntSlider(x, y, w, "high_resolution_map_picture.settings.resolution", 0, steps - 1, 1, indexOf(Settings.pixelsPerBlock),
                i -> Settings.RESOLUTIONS[i] + " px/block", i -> { Settings.pixelsPerBlock = Settings.RESOLUTIONS[i]; Settings.save(); }));
        addRenderableWidget(new IntSlider(x, y + 26, w, "high_resolution_map_picture.settings.shadow_strength", 0, 100, 5, Settings.shadowStrength,
                v -> v == 0 ? Component.translatable("high_resolution_map_picture.settings.off").getString() : v + " %", v -> { Settings.shadowStrength = v; Settings.save(); }));
        addRenderableWidget(new IntSlider(x, y + 52, w, "high_resolution_map_picture.settings.shadow_length", 10, 400, 5, Settings.shadowLength,
                v -> String.format(Locale.ROOT, "%.2f", v / 100.0) + "×", v -> { Settings.shadowLength = v; Settings.save(); }));
        addRenderableWidget(new IntSlider(x, y + 78, w, "high_resolution_map_picture.settings.nether_y", 5, 127, 1, netherY,
                v -> "Y " + v, v -> netherY = v));
        addRenderableWidget(Button.builder(hudLabel(), b -> { Settings.hud = !Settings.hud; Settings.save(); b.setMessage(hudLabel()); })
                .bounds(x, y + 104, w, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.settings.reset"), b -> { Settings.resetToDefaults(); netherY = Settings.netherY; rebuildWidgets(); })
                .bounds(x, y + 130, w / 3 - 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.errors.button"), b -> Minecraft.getInstance().setScreenAndShow(new ErrorsScreen(this)))
                .bounds(x + w / 3 + 1, y + 130, w - 2 * (w / 3) - 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.settings.done"), b -> onClose())
                .bounds(x + w - w / 3 + 2, y + 130, w / 3 - 2, 20).build());
    }

    private static Component hudLabel() {
        return Component.translatable(Settings.hud ? "high_resolution_map_picture.settings.hud_on" : "high_resolution_map_picture.settings.hud_off");
    }

    private static int indexOf(int px) {
        for (int i = 0; i < Settings.RESOLUTIONS.length; i++) if (Settings.RESOLUTIONS[i] == px) return i;
        return 3;
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseXNow, int mouseYNow) {
        int mx = mouseXNow, my = mouseYNow;
        g.fill(0, 0, width, height, 0xE00E1216);
        g.centeredText(font, Component.translatable("high_resolution_map_picture.settings.heading").getString(), width / 2, height / 2 - 108, 0xFFFFFFFF);
        drawWidgets(g);
        g.centeredText(font, Component.translatable("high_resolution_map_picture.settings.hint").getString(), width / 2, height / 2 + 68, 0xFF9FB0C0);
    }

    @Override
    public void removed() {
        if (netherY != Settings.netherY) {
            Settings.netherY = netherY;
            Settings.save();
        }
        super.removed();
    }

    @Override
    public void onClose() {
        Settings.save();
        Minecraft.getInstance().setScreenAndShow(parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
