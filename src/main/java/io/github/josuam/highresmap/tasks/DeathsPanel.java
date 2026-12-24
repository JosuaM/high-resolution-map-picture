package io.github.josuam.highresmap.tasks;

import static io.github.josuam.highresmap.SidePanel.GAP;
import static io.github.josuam.highresmap.SidePanel.INNER;
import static io.github.josuam.highresmap.SidePanel.PAD;

import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.waypoints.Points;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;

/** Der Reiter „Tode“: wer wann gestorben ist, mit Kopf, und ob die Punkte auf der Karte und in der Welt stehen. */
public final class DeathsPanel extends PanelTab {
    private static final String T = "hrmp_tasks.deaths.";
    private static final int LINE = 24, MOST = 60;

    private int seen;

    public DeathsPanel() {
        super("deaths", "hrmp_tasks.deaths.title", "grave");
    }

    @Override
    public boolean available() {
        return TaskFeature.member();
    }

    @Override
    public void tick(SidePanel panel) {
        if (seen != Members.objects().revision()) panel.rebuild();
    }

    @Override
    public void build(SidePanel panel) {
        seen = Members.objects().revision();
        panel.toggle("deaths_map", T + "map", () -> TaskFeature.option("deathLayer", true), () -> TaskFeature.flip("deathLayer", true));
        panel.toggle("deaths_world", T + "world", () -> Settings.deathsInWorld, () -> {
            Settings.deathsInWorld = !Settings.deathsInWorld;
            Settings.save();
        });
        panel.divider();
        List<Tasks.Death> deaths = TaskFeature.deaths().stream().sorted(Comparator.comparing(Tasks.Death::at).reversed()).limit(MOST).toList();
        if (deaths.isEmpty()) panel.note(SidePanel.text(T + "none"));
        for (Tasks.Death death : deaths) {
            panel.row("death_" + death.id(), PAD, INNER, LINE, (g, left, top, w, hovered) -> {
                GuiStyle.inset(g, left, top, w, LINE, hovered, false);
                TaskFeature.head(g, death.name(), left + 4, top + 4, 16);
                String when = when(death.at());
                g.text(panel.font(), panel.font().plainSubstrByWidth(death.name(), w - 32 - panel.font().width(when)), left + 24, top + 3, GuiStyle.WHITE);
                g.text(panel.font(), when, left + w - 4 - panel.font().width(when), top + 3, GuiStyle.MUTED);
                g.text(panel.font(), death.x() + "  " + death.y() + "  " + death.z(), left + 24, top + 13, GuiStyle.MUTED);
            }, at -> {
                if (death.dimension().equals(Points.dimensionOf(panel.screen().layer()))) panel.screen().centerBeside(death.x(), death.z());
                else panel.screen().jumpTo(death.dimension(), death.x(), death.z());
            }, null);
            panel.gap(LINE + GAP);
        }
    }

    private static String when(String iso) {
        try {
            var time = Instant.parse(iso).atZone(ZoneId.systemDefault());
            return time.format(DateTimeFormatter.ofPattern(time.toLocalDate().equals(LocalDate.now()) ? "HH:mm" : "dd.MM. HH:mm"));
        } catch (RuntimeException e) {
            return "";
        }
    }
}
