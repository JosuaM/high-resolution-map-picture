package io.github.josuam.highresmap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Ein paar Sekunden vor dem Verbinden beim Spielstart, damit man es abbrechen kann (Knopf oder Esc). */
public final class AutoJoinScreen extends CompatScreen {
    private static final int TICKS = 100;

    private final Screen parent;
    private final String address;
    private int left = TICKS;

    AutoJoinScreen(Screen parent, String address) {
        super(Component.translatable("high_resolution_map_picture.autojoin.title"));
        this.parent = parent;
        this.address = address;
    }

    @Override
    protected void init() {
        int w = Math.min(200, width - 20), x = (width - w) / 2;
        addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.autojoin.cancel"), b -> onClose())
                .bounds(x, height / 2 + 12, w, 20).build());
    }

    @Override
    public void tick() {
        if (left > 0 && --left == 0) AutoJoin.join(parent, address);
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fill(0, 0, width, height, 0xF00E1216);
        g.centeredText(font, title.getString(), width / 2, height / 2 - 28, 0xFFFFFFFF);
        g.centeredText(font, Component.translatable("high_resolution_map_picture.autojoin.in", address, (left + 19) / 20).getString(), width / 2, height / 2 - 10, 0xFF9FB0C0);
        drawWidgets(g);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(parent);
    }
}
