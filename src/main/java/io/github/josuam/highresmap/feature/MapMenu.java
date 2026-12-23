package io.github.josuam.highresmap.feature;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;

/** Die Einträge des kleinen Menüs, das ein Rechtsklick auf die Karte öffnet. */
public final class MapMenu {
    /** {@code danger}: rot und unten abgesetzt. */
    public record Entry(String id, Component label, Runnable action, boolean danger) {}

    private final List<Entry> entries = new ArrayList<>();

    public void add(String id, Component label, Runnable action) {
        if (!has(id)) entries.add(new Entry(id, label, action, false));
    }

    public void danger(String id, Component label, Runnable action) {
        if (!has(id)) entries.add(new Entry(id, label, action, true));
    }

    public boolean has(String id) {
        return entries.stream().anyMatch(e -> e.id().equals(id));
    }

    public List<Entry> entries() {
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort((a, b) -> Boolean.compare(a.danger(), b.danger()));
        return sorted;
    }
}
