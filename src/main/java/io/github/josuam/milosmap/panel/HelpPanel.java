package io.github.josuam.milosmap.panel;

import io.github.josuam.milosmap.SidePanel;
import io.github.josuam.milosmap.feature.Features;
import io.github.josuam.milosmap.feature.PanelTab;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Die Befehle zum Nachlesen, wenn keine Welt offen ist (vom Mod Menu aus): sonst gibt es dafür {@code /map help}. */
public final class HelpPanel extends PanelTab {
    public HelpPanel() {
        super("help", "milos_map.panel.help", "help");
    }

    @Override
    public boolean available() { return Minecraft.getInstance().level == null; }

    @Override
    public void build(SidePanel panel) {
        MutableComponent help = Component.translatable("milos_map.help.all");
        Features.each(feature -> feature.help(help));
        panel.note(help.getString());
    }
}
