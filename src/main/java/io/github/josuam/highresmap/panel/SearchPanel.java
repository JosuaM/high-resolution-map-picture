package io.github.josuam.highresmap.panel;

import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;

/** Die Suche (Paket M4c). Noch leer und deshalb nicht in der Leiste. */
public final class SearchPanel extends PanelTab {
    public SearchPanel() {
        super("search", "hrmp_admin.search.title", "search");
    }

    @Override
    public boolean available() { return false; }

    @Override
    public void build(SidePanel panel) {}
}
