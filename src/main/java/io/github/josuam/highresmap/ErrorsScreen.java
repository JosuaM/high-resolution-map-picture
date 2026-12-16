package io.github.josuam.highresmap;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The history of failed uploads and website updates, newest first. */
public final class ErrorsScreen extends CompatScreen {
    private final Screen parent;
    private List<Website.Failure> failures = List.of();
    private int first;

    public ErrorsScreen(Screen parent) {
        super(Component.translatable("high_resolution_map_picture.errors.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        failures = Website.failures();
        first = 0;
        addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.settings.done"), b -> onClose())
                .bounds(width / 2 - 60, height - 28, 120, 20).build());
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        first = Math.max(0, Math.min(Math.max(0, failures.size() - 1), first - (int) Math.signum(dy)));
        return true;
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseXNow, int mouseYNow) {
        g.fill(0, 0, width, height, 0xE00E1216);
        g.centeredText(font, title.getString(), width / 2, 12, 0xFFFFFFFF);
        drawWidgets(g);
        if (failures.isEmpty()) g.centeredText(font, Component.translatable("high_resolution_map_picture.errors.none").getString(), width / 2, 40, 0xFF9FB0C0);
        int w = Math.min(420, width - 20), x = (width - w) / 2, y = 30;
        for (int i = first; i < failures.size() && y < height - 56; i++) {
            Website.Failure f = failures.get(i);
            g.text(font, Website.clock(f.time()), x, y, 0xFF9FB0C0);
            String rest = f.message();
            do {
                y += 11;
                String part = font.plainSubstrByWidth(rest, w);
                if (part.isEmpty()) break;
                g.text(font, part, x, y, 0xFFE0A0A0);
                rest = rest.substring(part.length());
            } while (!rest.isEmpty() && y < height - 44);
            y += 15;
        }
    }

    @Override
    public void onClose() { Minecraft.getInstance().setScreenAndShow(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
