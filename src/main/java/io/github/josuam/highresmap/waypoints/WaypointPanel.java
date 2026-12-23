package io.github.josuam.highresmap.waypoints;

import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;

/** Der Reiter „Wegpunkte“ (Paket M4b). Noch leer und deshalb nicht in der Leiste. */
public final class WaypointPanel extends PanelTab {
    public WaypointPanel() {
        super("waypoints", "hrmp_waypoints.title", "waypoint");
    }

    @Override
    public boolean available() { return false; }

    @Override
    public void build(SidePanel panel) {}
}
