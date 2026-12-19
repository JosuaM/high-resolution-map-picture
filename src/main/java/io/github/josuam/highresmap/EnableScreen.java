package io.github.josuam.highresmap;

import io.github.josuam.highresmap.share.ShareClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Asked when you open the map while it is switched off: the map costs some performance, so it is your choice. */
public final class EnableScreen extends CompatScreen {
    public EnableScreen() {
        super(Component.translatable("high_resolution_map_picture.enable.title"));
    }

    @Override
    protected void init() {
        int w = Math.min(240, width - 20), x = (width - w) / 2, y = height / 2 - 6;
        addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.enable.yes"), b -> HighResMapClient.setView(true, true))
                .bounds(x, y, w, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.settings.share"), b -> ShareClient.openScreen())
                .bounds(x, y + 24, w, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.enable.no"), b -> onClose())
                .bounds(x, y + 48, w, 20).build());
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fill(0, 0, width, height, 0xC00E1216);
        g.centeredText(font, title.getString(), width / 2, height / 2 - 40, 0xFFFFFFFF);
        g.centeredText(font, Component.translatable("high_resolution_map_picture.enable.explain").getString(), width / 2, height / 2 - 24, 0xFF9FB0C0);
        drawWidgets(g);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
