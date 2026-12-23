package io.github.josuam.highresmap.panel;

import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.Features;
import io.github.josuam.highresmap.feature.PanelTab;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Die Befehle zum Nachlesen, wenn keine Welt offen ist (vom Mod Menu aus): sonst gibt es dafür {@code /map help}. */
public final class HelpPanel extends PanelTab {
    public HelpPanel() {
        super("help", "high_resolution_map_picture.panel.help", "help");
    }

    @Override
    public boolean available() { return Minecraft.getInstance().level == null; }

    @Override
    public void build(SidePanel panel) {
        MutableComponent help = Component.translatable("high_resolution_map_picture.help.all");
        Features.each(feature -> feature.help(help));
        panel.note(help.getString());
    }
}
