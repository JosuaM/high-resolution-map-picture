package io.github.josuam.highresmap.panel;

import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;

/** Die Verwaltung für das Team (Paket M4c). Noch leer und deshalb nicht in der Leiste. */
public final class AdminPanel extends PanelTab {
    public AdminPanel() {
        super("admin", "hrmp_admin.title", "admin");
    }

    @Override
    public boolean available() { return false; }

    @Override
    public void build(SidePanel panel) {}
}
