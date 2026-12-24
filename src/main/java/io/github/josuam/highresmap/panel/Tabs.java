package io.github.josuam.highresmap.panel;

import io.github.josuam.highresmap.feature.PanelTab;
import io.github.josuam.highresmap.inbox.InboxPanel;
import io.github.josuam.highresmap.tasks.DeathsPanel;
import io.github.josuam.highresmap.tasks.TaskPanel;
import io.github.josuam.highresmap.trail.TrailPanel;
import io.github.josuam.highresmap.waypoints.WaypointPanel;
import java.util.List;

/** Die Reiter des Kartenschirms in der Reihenfolge der Symbolleiste. */
public final class Tabs {
    private Tabs() {}

    public static List<PanelTab> create() {
        return List.of(new WaypointPanel(), new TaskPanel(), new InboxPanel(), new TrailPanel(), new DeathsPanel(), new SharePanel(), new AdminPanel(),
                new PicturePanel(), new SettingsPanel(), new HelpPanel());
    }
}
