package io.github.josuam.highresmap.report;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.commands.Cmd;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.share.Diagnostics;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Der Fehlerbericht: {@code /map report} und der Knopf in den Einstellungen. Beide zeigen erst, was gesendet wird. */
public final class ReportFeature implements Feature {
    /** Der Chat schließt sich nach dem Befehl und nähme einen sofort geöffneten Schirm mit: erst im nächsten Tick. */
    private boolean asked;
    private Component problem;

    @Override
    public void init() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!asked) return;
            asked = false;
            open(mc.gui.screen());
        });
    }

    public static void open(Screen parent) {
        Minecraft.getInstance().setScreenAndShow(new ReportScreen(parent));
    }

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(Cmd.leaf("report", ctx -> {
            Component blocked = Diagnostics.blocked();
            if (blocked != null) Diagnostics.chat(blocked);
            else asked = true;
            return 1;
        }));
    }

    @Override
    public void settings(SidePanel panel) {
        panel.button("report", "alert", "high_resolution_map_picture.diagnostics.button", () -> {
            problem = Diagnostics.blocked();
            if (problem != null) panel.rebuild();
            else open(Minecraft.getInstance().gui.screen());
        });
        if (problem == null) return;
        Component shown = problem;
        panel.paragraph(shown::getString, () -> shown.getStyle().getColor() == null
                ? 0xFFFFFFFF : 0xFF000000 | shown.getStyle().getColor().getValue(), 3);
    }
}
