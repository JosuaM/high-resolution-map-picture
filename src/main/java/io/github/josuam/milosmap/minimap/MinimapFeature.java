package io.github.josuam.milosmap.minimap;

import static io.github.josuam.milosmap.commands.Cmd.literal;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.SidePanel;
import io.github.josuam.milosmap.feature.Feature;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Die Minimap: im Spiel zeigen, ihre Tasten (an/aus, näher, weiter) und der Weg zu ihren Einstellungen. */
public final class MinimapFeature implements Feature {
    private KeyMapping toggle, closer, farther;
    /** Ein Befehl öffnet erst im nächsten Tick: der Chat schließt sich sonst gleich darüber. */
    private boolean openSettings;

    @Override
    public void init() {
        toggle = key("toggle", InputConstants.KEY_N);
        closer = key("zoom_in", InputConstants.KEY_UP);
        farther = key("zoom_out", InputConstants.KEY_DOWN);
    }

    private static KeyMapping key(String name, int code) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.milosmap_minimap." + name, code, MilosMapClient.keyCategory));
    }

    @Override
    public void tick(Minecraft mc) {
        while (toggle.consumeClick()) MinimapSettings.on(!MinimapSettings.on());
        while (closer.consumeClick()) MinimapSettings.zoomStep(MinimapSettings.zoomStep() + 1);
        while (farther.consumeClick()) MinimapSettings.zoomStep(MinimapSettings.zoomStep() - 1);
        if (openSettings) {
            openSettings = false;
            mc.setScreenAndShow(new MinimapScreen(null));
        }
        if (!MinimapSettings.on() || !MinimapRenderer.available()) {
            if (!(mc.gui.screen() instanceof MinimapScreen)) MinimapRenderer.hidden();
        }
    }

    @Override
    public void hud(GuiGraphicsExtractor g) {
        if (MinimapRenderer.visible()) MinimapRenderer.draw(g);
    }

    @Override
    public void settings(SidePanel panel) {
        panel.button("minimap", "target", "milosmap_minimap.settings",
                () -> Minecraft.getInstance().setScreenAndShow(new MinimapScreen(panel.screen())));
    }

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(literal("minimap").executes(ctx -> {
            openSettings = true;
            return 1;
        }));
    }

    @Override
    public void help(MutableComponent text) {
        text.append("\n").append(Component.translatable("milosmap_minimap.help"));
    }
}
