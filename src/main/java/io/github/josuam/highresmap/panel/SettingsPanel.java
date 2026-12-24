package io.github.josuam.highresmap.panel;

import static io.github.josuam.highresmap.SidePanel.GAP;
import static io.github.josuam.highresmap.SidePanel.INNER;
import static io.github.josuam.highresmap.SidePanel.PAD;
import static io.github.josuam.highresmap.SidePanel.ROW;

import io.github.josuam.highresmap.AutoJoin;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.ModLanguage;
import io.github.josuam.highresmap.help.HelpFeature;
import io.github.josuam.highresmap.BiomeLayer;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.Features;
import io.github.josuam.highresmap.feature.PanelTab;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import net.minecraft.client.Minecraft;

/** Der Reiter „Einstellungen“ samt Höhenschichten. Weitere Abschnitte kommen aus {@code Feature.settings}. */
public final class SettingsPanel extends PanelTab {
    private static final int WHITE = GuiStyle.WHITE, MUTED = GuiStyle.MUTED;

    /** Whether the list of servers to join at the start is open under its button. */
    private boolean serverPickOpen;
    /**
     * Heights on the sliders that do not apply yet: they do when the slider is let go (or the section is left), because every
     * pair of heights the map sees gets a layer of its own.
     */
    private Integer pendingFrom, pendingTo;

    public SettingsPanel() {
        super("settings", "high_resolution_map_picture.panel.settings", "settings");
    }

    @Override
    public void leave(SidePanel panel) {
        serverPickOpen = false;
        applyHeights();
    }

    @Override
    public void released(SidePanel panel) {
        applyHeights();
    }

    private void applyHeights() {
        if (pendingFrom == null && pendingTo == null) return;
        if (ceiling()) {
            if (pendingTo != null) Settings.netherY = pendingTo;
            if (pendingFrom != null) Settings.netherFrom = Math.min(pendingFrom, Settings.netherY - 1);
        } else {
            if (pendingTo != null) Settings.sliceTo = pendingTo;
            if (pendingFrom != null) Settings.sliceFrom = Math.min(pendingFrom, Settings.sliceTo - 1);
            if (Settings.sliceTo <= Settings.sliceFrom) Settings.sliceTo = Settings.sliceFrom + 1;
        }
        pendingFrom = pendingTo = null;
        HighResMapClient.pickLayer(null);
        Settings.save();
    }

    private static boolean ceiling() {
        var level = Minecraft.getInstance().level;
        return level != null && level.dimensionType().hasCeiling();
    }

    @Override
    public void build(SidePanel panel) {
        if (!Settings.enabled) {
            panel.button("on", "power", "high_resolution_map_picture.panel.on", () -> {
                HighResMapClient.setEnabled(true);
                panel.rebuild();
            }, null);
        }
        panel.toggle("light", "high_resolution_map_picture.panel.light", () -> Settings.lighting, () -> { Settings.lighting = !Settings.lighting; Settings.save(); },
                "high_resolution_map_picture.panel.light_tip");
        panel.toggle("biome_names", "high_resolution_map_picture.panel.biome_names", BiomeLayer::names,
                () -> Settings.setOption("biome_names", BiomeLayer.names() ? null : "on"));
        panel.toggle("biome_borders", "high_resolution_map_picture.panel.biome_borders", BiomeLayer::borders,
                () -> Settings.setOption("biome_borders", BiomeLayer.borders() ? null : "on"));
        panel.toggle("hud", "high_resolution_map_picture.panel.hud", () -> Settings.hud, () -> { Settings.hud = !Settings.hud; Settings.save(); },
                "high_resolution_map_picture.panel.hud_tip");
        panel.toggle("network", "high_resolution_map_picture.panel.network", () -> Settings.network, () -> { Settings.network = !Settings.network; Settings.save(); },
                "high_resolution_map_picture.panel.network_tip");
        panel.toggle("messung", "high_resolution_map_picture.panel.messung", () -> Settings.messung, () -> { Settings.messung = !Settings.messung; Settings.save(); },
                "high_resolution_map_picture.panel.messung_tip");
        panel.toggle("seen", "high_resolution_map_picture.panel.seen", Settings::seenShown,
                () -> Settings.setOption("seen", Settings.seenShown() ? null : "on"));
        panel.toggle("help_call", "high_resolution_map_picture.panel.help_call", HelpFeature::enabled,
                () -> Settings.setOption("help", HelpFeature.enabled() ? "off" : null), "high_resolution_map_picture.panel.help_call_tip");
        String language = ModLanguage.chosen();
        panel.button("language", null, SidePanel.text("high_resolution_map_picture.panel.language",
                SidePanel.text("high_resolution_map_picture.panel.language." + (language.isEmpty() ? "game" : language))), () -> {
            ModLanguage.choose(ModLanguage.CHOICES.get((ModLanguage.CHOICES.indexOf(language) + 1) % ModLanguage.CHOICES.size()));
            panel.rebuild();
        }, null);
        autoJoin(panel);
        if (HighResMapClient.store() != null) {
            // Was sonst keinen eigenen Knopf mehr hat: der Verlauf und die Bereiche.
            panel.button("history", "age", "hrmp_trail.title", () -> panel.screen().open("trail"), null);
            panel.button("areas", "area", "high_resolution_map_picture.panel.areas", () -> {
                PicturePanel.askAreas();
                panel.screen().open("picture");
            }, null);
        }
        Features.each(feature -> feature.settings(panel));
        if (Minecraft.getInstance().level != null) layers(panel);
        panel.gap(4);
        panel.divider();
        panel.button("defaults", "reset", "high_resolution_map_picture.panel.defaults", () -> {
            Settings.resetToDefaults();
            pendingFrom = pendingTo = null;
            panel.rebuild();
        }, null);
        if (Settings.enabled) {
            panel.confirmed("off", "power", "high_resolution_map_picture.panel.off", () -> {
                HighResMapClient.setEnabled(false);
                panel.screen().onClose();
            });
        }
    }

    /** „Beim Start verbinden“: einmal nach dem Start auf diesen Server; von Haus aus aus. */
    private void autoJoin(SidePanel panel) {
        String chosen = Settings.autojoin.isEmpty() ? SidePanel.text("high_resolution_map_picture.settings.off") : Settings.autojoin;
        panel.button("autojoin", null, SidePanel.text("high_resolution_map_picture.panel.autojoin", chosen), () -> {
            serverPickOpen = !serverPickOpen;
            panel.rebuild();
        }, null);
        if (!serverPickOpen) return;
        serverRow(panel, "", SidePanel.text("high_resolution_map_picture.settings.off"));
        for (AutoJoin.Server server : AutoJoin.servers()) {
            serverRow(panel, server.address(), server.name().isEmpty() ? server.address() : server.name() + " · " + server.address());
        }
    }

    private void serverRow(SidePanel panel, String address, String name) {
        boolean chosen = Settings.autojoin.equalsIgnoreCase(address);
        panel.row("autojoin_" + address, PAD + 8, INNER - 8, ROW, (g, left, top, w, hovered) -> {
            GuiStyle.inset(g, left, top, w, ROW, hovered, chosen);
            panel.center(g, panel.font().plainSubstrByWidth(name, w - 8), left, top + 6, w, chosen ? WHITE : MUTED);
        }, f -> {
            AutoJoin.set(address);
            serverPickOpen = false;
            panel.rebuild();
        }, null);
        panel.gap(ROW + GAP);
    }

    private void layers(SidePanel panel) {
        panel.gap(4);
        panel.divider();
        panel.heading("high_resolution_map_picture.panel.layers");
        boolean ceiling = ceiling();
        // Where you are: the roof or what is below it; without a ceiling the surface or a slice between two heights.
        boolean roof = io.github.josuam.highresmap.core.Names.isRoof(HighResMapClient.viewedLayer());
        boolean lower = ceiling ? !roof : Settings.slice;
        panel.choice("upper", ceiling ? "high_resolution_map_picture.panel.roof" : "high_resolution_map_picture.panel.surface_view",
                ceiling ? roof : !Settings.slice, () -> choose(panel, ceiling, false), false);
        panel.choice("lower", ceiling ? "high_resolution_map_picture.panel.below" : "high_resolution_map_picture.panel.slice",
                lower, () -> choose(panel, ceiling, true), true);
        panel.gap(ROW + GAP);
        if (lower) {
            var level = Minecraft.getInstance().level;
            int bottom = ceiling || level == null ? 0 : level.getMinY();
            int top = ceiling || level == null ? 127 : level.getMinY() + level.getHeight() - 1;
            heightSlider(panel, "nether_y", "high_resolution_map_picture.panel.height_to", () -> pendingTo != null ? pendingTo : ceiling ? Settings.netherY : Settings.sliceTo,
                    bottom + 5, top, v -> pendingTo = v);
            heightSlider(panel, "height_from", "high_resolution_map_picture.panel.height_from", () -> pendingFrom != null ? pendingFrom : ceiling ? Settings.netherFrom : Settings.sliceFrom,
                    bottom, top - 1, v -> pendingFrom = v);
        }
        panel.toggle("age", "high_resolution_map_picture.panel.age", () -> Settings.ageView, () -> { Settings.ageView = !Settings.ageView; Settings.save(); });
    }

    private void choose(SidePanel panel, boolean ceiling, boolean lower) {
        if (ceiling) {
            var level = Minecraft.getInstance().level;
            String dim = level.dimension().identifier().toString();
            String wanted = lower ? io.github.josuam.highresmap.core.Names.rangeLayer(dim, Settings.netherFrom <= 0 ? null : Settings.netherFrom, Settings.netherY)
                    : io.github.josuam.highresmap.core.Names.roofLayer(dim);
            // Die Ebene, auf der du stehst, folgt dir wieder; die andere bleibt, bis du wechselst.
            HighResMapClient.pickLayer(wanted.equals(HighResMapClient.currentLayer()) ? null : wanted);
        } else {
            Settings.slice = lower;
            Settings.save();
            HighResMapClient.pickLayer(null);
        }
        panel.rebuild();
    }

    private void heightSlider(SidePanel panel, String id, String key, IntSupplier shown, int least, int most, IntConsumer change) {
        int span = Math.max(1, most - least);
        panel.slider(id, () -> SidePanel.text(key, shown.getAsInt()), (shown.getAsInt() - least) / (double) span, f -> change.accept(least + (int) Math.round(f * span)));
    }
}
