package io.github.josuam.highresmap.inbox;

import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;

/** Der Reiter „Postfach“ (Paket M5). Noch leer und deshalb nicht in der Leiste. */
public final class InboxPanel extends PanelTab {
    public InboxPanel() {
        super("inbox", "hrmp_inbox.title", "mail");
    }

    @Override
    public boolean available() { return false; }

    @Override
    public void build(SidePanel panel) {}
}
