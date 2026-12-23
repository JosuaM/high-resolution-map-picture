package io.github.josuam.highresmap.tasks;

import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;

/** Der Reiter „Aufgaben“ (Paket M6). Noch leer und deshalb nicht in der Leiste. */
public final class TaskPanel extends PanelTab {
    public TaskPanel() {
        super("tasks", "hrmp_tasks.title", "tasks");
    }

    @Override
    public boolean available() { return false; }

    @Override
    public void build(SidePanel panel) {}
}
