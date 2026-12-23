package io.github.josuam.highresmap.report;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.commands.Cmd;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.share.Diagnostics;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

/** Der Fehlerbericht: {@code /map report} und der Knopf in den Einstellungen (Paket M4d baut die Vorschau davor). */
public final class ReportFeature implements Feature {
    private Component status;

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(Cmd.leaf("report", ctx -> { Diagnostics.report(); return 1; }));
    }

    @Override
    public void settings(SidePanel panel) {
        panel.button("report", "alert", "high_resolution_map_picture.diagnostics.button",
                () -> Diagnostics.report(message -> { status = message; panel.rebuild(); }, true));
        if (status == null) return;
        Component shown = status;
        panel.paragraph(shown::getString, () -> shown.getStyle().getColor() == null
                ? 0xFFFFFFFF : 0xFF000000 | shown.getStyle().getColor().getValue(), 3);
    }
}
