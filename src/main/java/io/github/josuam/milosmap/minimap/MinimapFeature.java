package io.github.josuam.milosmap.minimap;

import static io.github.josuam.milosmap.commands.Cmd.literal;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.josuam.milosmap.feature.MapView;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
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
    private KeyMapping toggle, closer, farther, enlarge;
    /** Ein Befehl öffnet erst im nächsten Tick: der Chat schließt sich sonst gleich darüber. */
    private boolean openSettings;

    @Override
    public void init() {
        toggle = key("toggle", InputConstants.KEY_N);
        closer = key("zoom_in", InputConstants.KEY_UP);
        farther = key("zoom_out", InputConstants.KEY_DOWN);
        enlarge = key("enlarge", InputConstants.KEY_H);
    }

    private static KeyMapping key(String name, int code) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.milosmap_minimap." + name, code, MilosMapClient.keyCategory));
    }

    @Override
    public void tick(Minecraft mc) {
        while (toggle.consumeClick()) MinimapSettings.on(!MinimapSettings.on());
        while (closer.consumeClick()) MinimapSettings.zoomStep(MinimapSettings.zoomStep() + 1);
        while (farther.consumeClick()) MinimapSettings.zoomStep(MinimapSettings.zoomStep() - 1);
        MinimapRenderer.enlarged = mc.gui.screen() == null && enlarge.isDown();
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
    public void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        boolean grid = MinimapSettings.grid() && view.zoom() * 16 >= 8;
        Long seed = MinimapSettings.slime() && view.zoom() * 16 >= 6 ? Chunks.slimeSeed(view.layer()) : null;
        if (!grid && seed == null) return;
        int fromX = Math.floorDiv((int) Math.floor(view.blockX(0)), 16), toX = Math.floorDiv((int) Math.floor(view.blockX(view.width())), 16);
        int fromZ = Math.floorDiv((int) Math.floor(view.blockZ(0)), 16), toZ = Math.floorDiv((int) Math.floor(view.blockZ(view.height())), 16);
        for (int cx = fromX; cx <= toX && seed != null; cx++) {
            for (int cz = fromZ; cz <= toZ; cz++) {
                if (Chunks.slime(seed, cx, cz)) {
                    g.fill((int) view.screenX(cx * 16.0), (int) view.screenZ(cz * 16.0), (int) view.screenX(cx * 16.0 + 16),
                            (int) view.screenZ(cz * 16.0 + 16), Chunks.SLIME);
                }
            }
        }
        if (!grid) return;
        for (int cx = fromX; cx <= toX + 1; cx++) {
            int x = (int) view.screenX(cx * 16.0);
            g.fill(x, 0, x + 1, view.height(), Chunks.GRID);
        }
        for (int cz = fromZ; cz <= toZ + 1; cz++) {
            int y = (int) view.screenZ(cz * 16.0);
            g.fill(0, y, view.width(), y + 1, Chunks.GRID);
        }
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
        map.then(literal("seed").executes(ctx -> seed("")).then(ClientCommands.argument("seed", StringArgumentType.greedyString())
                .executes(ctx -> seed(StringArgumentType.getString(ctx, "seed").strip()))));
    }

    /** Den Startwert dieser Welt eintragen ({@code off}: vergessen); er zählt nur für die Schleim-Chunks. */
    private static int seed(String words) {
        Long seed = null;
        boolean off = words.equalsIgnoreCase("off");
        try {
            if (!off) seed = Long.parseLong(words);
        } catch (NumberFormatException e) {
            say("milosmap_minimap.seed.usage");
            return 0;
        }
        if (Chunks.keepSeed(seed)) say(off ? "milosmap_minimap.seed.off" : "milosmap_minimap.seed.saved");
        if (!off) MinimapSettings.slime(true);
        return 1;
    }

    private static void say(String key) {
        MilosMapClient.chat(MilosMapClient.prefixed(Component.translatable(key)));
    }

    @Override
    public void help(MutableComponent text) {
        text.append("\n").append(Component.translatable("milosmap_minimap.help"));
    }
}
