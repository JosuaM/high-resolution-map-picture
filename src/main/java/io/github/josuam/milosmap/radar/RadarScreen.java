package io.github.josuam.milosmap.radar;

import io.github.josuam.milosmap.CompatScreen;
import io.github.josuam.milosmap.GuiStyle;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Die Einstellungen der Kreaturen. Was der Server verbietet, ist ausgegraut. */
public final class RadarScreen extends CompatScreen {
    private static final int W = 130, H = 20, GAP = 4, ROWS = 6;

    private final Screen back;
    private int top;

    public RadarScreen(Screen back) {
        super(Component.translatable("milosmap_radar.title"));
        this.back = back;
    }

    @Override
    protected void init() {
        int left = width / 2 - W - GAP / 2, right = width / 2 + GAP / 2;
        top = Math.max(24, height / 2 - (ROWS * (H + GAP)) / 2);
        int row = top;
        toggle(left, row, "milosmap_radar.on", RadarSettings.on(), () -> RadarSettings.on(!RadarSettings.on()));
        button(right, row, Component.translatable(RadarSettings.heads() ? "milosmap_radar.style.heads" : "milosmap_radar.style.dots"),
                () -> RadarSettings.heads(!RadarSettings.heads()));
        row += H + GAP;
        toggle(left, row, "milosmap_radar.map", RadarSettings.onMap(), () -> RadarSettings.onMap(!RadarSettings.onMap()));
        toggle(right, row, "milosmap_radar.minimap", RadarSettings.onMinimap(), () -> RadarSettings.onMinimap(!RadarSettings.onMinimap()));
        row += H + GAP;
        int column = 0;
        for (RadarSettings.Kind kind : RadarSettings.Kind.values()) {
            String key = "milosmap_radar." + kind.key();
            boolean forbidden = RadarSettings.forbidden(kind);
            Button button = button(column == 0 ? left : right, row, forbidden
                            ? Component.translatable(key, Component.translatable("milosmap_radar.forbidden"))
                            : Component.translatable(key, onOff(RadarSettings.shows(kind))),
                    () -> RadarSettings.shows(kind, !RadarSettings.shows(kind)));
            button.active = !forbidden;
            if (++column == 2) {
                column = 0;
                row += H + GAP;
            }
        }
        button(left, row, Component.translatable("milosmap_radar.size", RadarSettings.size()), () -> {
            int next = RadarSettings.size() + 1;
            RadarSettings.size(next > RadarSettings.SIZE_MOST ? RadarSettings.SIZE_LEAST : next);
        });
        int height = RadarSettings.height();
        button(right, row, height == 0 ? Component.translatable("milosmap_radar.height.all") : Component.translatable("milosmap_radar.height", height),
                () -> {
                    int[] steps = RadarSettings.HEIGHTS;
                    int at = 0;
                    while (at < steps.length && steps[at] != height) at++;
                    RadarSettings.height(steps[(at + 1) % steps.length]);
                });
        row += H + GAP;
        button(width / 2 - W / 2, row, Component.translatable("gui.done"), this::onClose);
    }

    private static Component onOff(boolean on) {
        return Component.translatable(on ? "options.on" : "options.off");
    }

    private Button button(int x, int y, Component words, Runnable action) {
        return addRenderableWidget(Button.builder(words, b -> {
            action.run();
            if (minecraftScreen()) rebuildWidgets();
        }).bounds(x, y, W, H).build());
    }

    private boolean minecraftScreen() {
        return Minecraft.getInstance().gui.screen() == this;
    }

    private void toggle(int x, int y, String key, boolean on, Runnable flip) {
        button(x, y, Component.translatable(key, onOff(on)), flip);
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        GuiStyle.panel(g, width / 2 - W - 10, top - 18, 2 * W + 20, ROWS * (H + GAP) + 22);
        g.centeredText(font, title.getString(), width / 2, top - 12, GuiStyle.WHITE);
        drawWidgets(g);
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
