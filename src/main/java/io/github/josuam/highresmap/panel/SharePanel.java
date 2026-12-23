package io.github.josuam.highresmap.panel;

import static io.github.josuam.highresmap.SidePanel.GAP;
import static io.github.josuam.highresmap.SidePanel.INNER;
import static io.github.josuam.highresmap.SidePanel.PAD;
import static io.github.josuam.highresmap.SidePanel.ROW;

import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.core.Worlds;
import io.github.josuam.highresmap.feature.PanelTab;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.ShareConfig;
import io.github.josuam.highresmap.share.ShareScreen;
import io.github.josuam.highresmap.share.core.Line;
import io.github.josuam.highresmap.share.core.Maps;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** Der Reiter „Teilen“: Verbindung, Standort, Mini und was geteilt wird. */
public final class SharePanel extends PanelTab {
    private static final int WHITE = GuiStyle.WHITE, MUTED = GuiStyle.MUTED, GOOD = GuiStyle.GOOD, BAD = GuiStyle.BAD;

    private SidePanel panel;
    /** Whether the list of maps to look at is open under its button. */
    private boolean mapPickOpen;
    private boolean explained, areasOpen;
    private String line = "";
    private Component problem;

    public SharePanel() {
        super("share", "high_resolution_map_picture.panel.share", "share");
    }

    @Override
    public void leave(SidePanel panel) {
        mapPickOpen = false;
        problem = null;
    }

    /** Der Punkt am Symbol: grün, solange gesendet wird, gelb verbunden ohne Gebiet, grau aus. */
    @Override
    public void decorate(GuiGraphicsExtractor g, int x, int y) {
        int dot = ShareClient.working() ? 0xFF40E060 : ShareConfig.enabled ? 0xFFE0C040 : 0xFF707070;
        g.fill(x + 14, y + 14, x + 18, y + 18, dot);
        g.outline(x + 13, y + 13, 6, 6, 0xFF101010);
    }

    // ----- Live areas and sharing ------------------------------------------------------------------------------------------

    @Override
    public void build(SidePanel panel) {
        this.panel = panel;
        // Nur so hoch wie nötig: eine kurze Lage braucht keine drei Zeilen.
        int lines = panel.wrap((problem != null ? problem : ShareClient.status()).getString(), INNER).size();
        panel.paragraph(() -> (problem != null ? problem : ShareClient.status()).getString(), () -> problem != null ? BAD : ShareClient.working() ? GOOD : 0xFFE0D0A0,
                Math.max(2, Math.min(3, lines)));
        List<Maps.Entry> maps = ShareClient.maps();
        if (maps.size() > 1) {
            String pick = ShareConfig.mapPick;
            String chosen = pick.isEmpty() ? SidePanel.text("high_resolution_map_picture.panel.map_auto")
                    : maps.stream().filter(e -> e.id().equals(pick)).findFirst().map(Maps.Entry::name).orElse(pick);
            panel.button("map_pick", null, SidePanel.text("high_resolution_map_picture.panel.map", chosen), () -> mapPickOpen = !mapPickOpen, null);
            if (mapPickOpen) {
                mapPickRow("", SidePanel.text("high_resolution_map_picture.panel.map_auto"), pick.isEmpty());
                for (Maps.Entry e : maps) mapPickRow(e.id(), e.name(), pick.equals(e.id()));
            }
        }
        panel.toggle("map", "high_resolution_map_picture.panel.map_on", () -> Settings.view, () -> {
            HighResMapClient.setView(false, false);
            panel.screen().onClose();
        }, "high_resolution_map_picture.panel.map_on_tip");
        panel.toggle("mini", "high_resolution_map_picture.panel.mini", () -> Settings.mini,
                () -> HighResMapClient.setMini(!Settings.mini), "high_resolution_map_picture.panel.mini_tip");
        if (Minecraft.getInstance().getCurrentServer() != null) {
            panel.toggle("own_world", "high_resolution_map_picture.panel.own_world", () -> HighResMapClient.worldKey().startsWith(Worlds.OTHER), () -> {
                HighResMapClient.chooseWorld(!HighResMapClient.worldKey().startsWith(Worlds.OTHER));
                panel.screen().onClose();
            }, "high_resolution_map_picture.panel.own_world_tip");
        }
        panel.gap(2);
        panel.divider();
        // Ohne gespeicherte Zeile gehört das Feld nach vorn, sonst steckt es unter „Mehr“.
        boolean saved = Line.parse(ShareConfig.line) != null;
        if (!saved) connectionField();
        panel.row("connect", PAD, INNER, ROW, (g, left, top, w, hovered) -> {
            GuiStyle.button(g, left, top, w, ROW, hovered, true);
            panel.label(g, ShareConfig.enabled ? "clear" : "share", SidePanel.text(ShareConfig.enabled ? "high_resolution_map_picture.share.on" : "high_resolution_map_picture.share.off"), left, top, w, WHITE);
        }, at -> {
            problem = ShareClient.share(!ShareConfig.enabled, line.isBlank() ? null : line);
            if (problem == null && ShareConfig.enabled) line = "";
        }, null);
        panel.gap(ROW + GAP);
        panel.halfToggle("position", "high_resolution_map_picture.panel.position", () -> ShareConfig.position, () -> ShareClient.showPosition(!ShareConfig.position), false);
        panel.halfButton("tempo", null, SidePanel.text("high_resolution_map_picture.panel.tempo", SidePanel.text("high_resolution_map_picture.panel.tempo." + ShareConfig.tempo)), ShareClient::cycleTempo, null, true);
        panel.gap(ROW + GAP);
        panel.button("areas", areasOpen ? "less" : "more", "high_resolution_map_picture.panel.server_areas", () -> areasOpen = !areasOpen, null);
        if (areasOpen) liveAreas();
        panel.button("data", explained ? "less" : "more", "high_resolution_map_picture.panel.data", () -> explained = !explained, null);
        if (explained) {
            panel.note(SidePanel.text("high_resolution_map_picture.panel.share_hint"));
            panel.note(SidePanel.text("high_resolution_map_picture.share.explain"));
            if (saved) connectionField();
            panel.confirmed("reset_share", "reset", "high_resolution_map_picture.panel.reset_share", () -> {
                line = "";
                HighResMapClient.reset();
            });
        }
    }

    /** Das Feld für die Zeile des Kartenservers. */
    private void connectionField() {
        Line saved = Line.parse(ShareConfig.line);
        EditBox field = panel.box("high_resolution_map_picture.share.field", line, 512, panel.x(PAD), INNER, t -> line = t);
        ShareScreen.hideKey(field);
        field.setHint(saved == null ? Component.translatable("high_resolution_map_picture.share.field.empty")
                : Component.translatable("high_resolution_map_picture.share.field.saved", saved.label()));
        panel.field(field);
        panel.gap(ROW + GAP);
    }

    /** The areas the map server has given for this world. Clicking one centres the map on it. */
    private void liveAreas() {
        io.github.josuam.highresmap.share.core.Worlds.World world = ShareClient.currentMapWorld();
        if (world == null || world.areas().isEmpty()) {
            panel.note(SidePanel.text("high_resolution_map_picture.panel.no_server_areas"));
            return;
        }
        for (io.github.josuam.highresmap.share.core.Worlds.Area area : world.areas()) {
            String name = (area.name().isEmpty() ? area.dimension() : area.name()) + " · " + area.dimension();
            panel.row("live_area:" + area.name() + ":" + area.x1() + ":" + area.z1(), PAD, INNER, ROW, (g, left, top, w, hovered) -> {
                GuiStyle.inset(g, left, top, w, ROW, hovered, false);
                g.text(panel.font(), panel.font().plainSubstrByWidth(name, w - 12), left + 6, top + 6, hovered ? WHITE : MUTED);
            }, at -> panel.screen().useLiveArea(area), "high_resolution_map_picture.panel.live_area_tip");
            panel.gap(ROW + 2);
        }
    }

    /** One row of the open map picker: "" is the automatic choice, a map id picks that map. */
    private void mapPickRow(String id, String name, boolean chosen) {
        panel.row("map_pick_" + id, PAD + 8, INNER - 8, ROW, (g, left, top, w, hovered) -> {
            GuiStyle.inset(g, left, top, w, ROW, hovered, chosen);
            panel.center(g, panel.font().plainSubstrByWidth(name, w - 8), left, top + 6, w, chosen ? WHITE : MUTED);
        }, f -> {
            mapPickOpen = false;
            if (!ShareConfig.mapPick.equals(id)) {
                ShareClient.pickMap(id);
                panel.rebuild();
            }
        }, null);
        panel.gap(ROW + GAP);
    }
}
