package io.github.josuam.milosmap.waypoints;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bringt Wegpunkte nach Xaero, ohne eigenes zu überschreiben (wegpunkte.md „Xaero ohne Überschreiben“): Jeder Punkt kommt
 * nur einmal; geändert oder entfernt wird er nur, wenn er noch genau so dasteht, wie die Mod ihn eingetragen hat. Jede
 * Seite (Oberwelt, Nether, Ende) wird eingetragen, sobald man in dieser Dimension ist, in genau die Welt, die Xaero dort
 * selbst nimmt.
 */
public final class XaeroSync {
    /** So heißen die Sets vom Kartenserver in Xaero: Man sieht dort, was online ist und was das eigene. */
    static String online(String group) { return "[Online] " + group; }

    /** Wie viele Wegpunkte eingetragen, geändert und entfernt wurden. */
    public record Result(int added, int changed, int removed) {}

    private final XaeroState state;
    private final Minimap minimap;
    private final Set<String> touched = new HashSet<>();
    private int added, changed, removed;

    public XaeroSync(XaeroState state, Minimap minimap) {
        this.state = state;
        this.minimap = minimap;
    }

    /** Ein ganzes Set holen oder einmal aktualisieren. {@code reset}: auch Entferntes wieder eintragen. */
    public Result fetch(String key, Points.Group group, List<Points.Point> points, String dimension, boolean reset) {
        XaeroState.Scope scope = state.scope(key);
        scope.groups.put(group.id(), true); // Keine Antwort auf die Frage heißt: live.
        for (Points.Point point : points) {
            if (!point.group().equals(group.id())) continue;
            XaeroState.Entry entry = scope.points.get(point.id());
            if (entry == null) {
                entry = new XaeroState.Entry();
                entry.follows = true;
                scope.points.put(point.id(), entry);
            }
            entry.group = group.id();
            if (reset) {
                for (XaeroState.Side side : entry.sides.values()) {
                    if (side.world != null && !minimap.contains(side.world, side.set, side.mark())) side.world = null;
                }
            }
            apply(entry, point, online(group.name()), dimension);
        }
        return done();
    }

    /** Einen einzelnen Punkt in ein Set nach Wahl. War er schon eingetragen, wird er dorthin verschoben, nicht verdoppelt. */
    public Result put(String key, Points.Point point, String set, String dimension) {
        XaeroState.Scope scope = state.scope(key);
        XaeroState.Entry entry = scope.points.computeIfAbsent(point.id(), id -> new XaeroState.Entry());
        entry.group = point.group();
        entry.follows = false;
        for (XaeroState.Side side : entry.sides.values()) {
            if (side.world != null && minimap.contains(side.world, side.set, side.mark()) && minimap.remove(side.world, side.set, side.mark())) {
                touched.add(side.world);
                removed++;
            }
        }
        entry.sides.clear();
        apply(entry, point, set, dimension);
        return done();
    }

    public void liveGroup(String key, String group, boolean live) {
        state.scope(key).groups.computeIfPresent(group, (id, was) -> live);
    }

    public void livePoint(String key, String point, boolean live) {
        XaeroState.Entry entry = state.scope(key).points.get(point);
        if (entry != null) entry.live = live;
    }

    /**
     * Zieht nach, was live ist, und trägt wartende Seiten ein.
     *
     * @param complete ob alle Objekte geladen sind: nur dann heißt „fehlt“ auch „gelöscht“
     */
    public Result update(String key, List<Points.Group> groups, List<Points.Point> points, String dimension, boolean complete) {
        if (state.empty(key)) return new Result(0, 0, 0);
        XaeroState.Scope scope = state.scope(key);
        Map<String, Points.Group> byId = new HashMap<>();
        for (Points.Group g : groups) byId.put(g.id(), g);
        Set<String> here = new HashSet<>();
        for (Points.Point point : points) {
            here.add(point.id());
            boolean groupLive = scope.groups.getOrDefault(point.group(), false);
            XaeroState.Entry entry = scope.points.get(point.id());
            if (entry == null) {
                if (!groupLive) continue; // Ein neuer Punkt eines Sets, das live ist.
                entry = new XaeroState.Entry();
                entry.follows = true;
                entry.group = point.group();
                scope.points.put(point.id(), entry);
            }
            Points.Group group = byId.get(point.group());
            boolean live = entry.live || entry.follows && groupLive;
            if (live) apply(entry, point, entry.follows && group != null ? online(group.name()) : null, dimension);
            else waiting(entry, dimension);
        }
        if (complete) {
            for (Iterator<Map.Entry<String, XaeroState.Entry>> it = scope.points.entrySet().iterator(); it.hasNext();) {
                Map.Entry<String, XaeroState.Entry> gone = it.next();
                if (here.contains(gone.getKey())) continue;
                XaeroState.Entry entry = gone.getValue();
                if (entry.live || entry.follows && scope.groups.getOrDefault(entry.group, false)) {
                    for (XaeroState.Side side : entry.sides.values()) take(side);
                }
                it.remove();
            }
        }
        return done();
    }

    /** Alle Seiten eines Punkts auf den Stand bringen. {@code set} {@code null}: die Sets bleiben, wie sie sind. */
    private void apply(XaeroState.Entry entry, Points.Point point, String set, String dimension) {
        Map<String, Points.Pos> sides = point.all();
        String own = set;
        if (own == null) own = entry.sides.values().stream().map(s -> s.set).findFirst().orElse(null);
        if (own == null) return;
        for (Map.Entry<String, Points.Pos> wanted : sides.entrySet()) {
            Points.Pos pos = wanted.getValue();
            Minimap.Mark mark = new Minimap.Mark(pos.x(), pos.y(), pos.z(), point.title(), Colors.of(point.color()));
            XaeroState.Side side = entry.sides.get(wanted.getKey());
            if (side == null) {
                side = new XaeroState.Side();
                side.set = own;
                entry.sides.put(wanted.getKey(), side);
                keep(side, mark);
            }
            String target = entry.follows ? own : side.set;
            if (side.world == null) {
                side.set = target;
                keep(side, mark);
            } else if ((!side.mark().equals(mark) || !side.set.equals(target)) && minimap.contains(side.world, side.set, side.mark())) {
                // Nur was noch so dasteht, wie wir es eingetragen haben.
                if (minimap.remove(side.world, side.set, side.mark()) && minimap.add(side.world, target, mark)) {
                    touched.add(side.world);
                    side.set = target;
                    keep(side, mark);
                    changed++;
                }
            }
        }
        for (Iterator<Map.Entry<String, XaeroState.Side>> it = entry.sides.entrySet().iterator(); it.hasNext();) {
            Map.Entry<String, XaeroState.Side> old = it.next();
            if (sides.containsKey(old.getKey())) continue;
            take(old.getValue());
            it.remove();
        }
        waiting(entry, dimension);
    }

    /** Trägt die Seite dieser Dimension ein, falls sie noch wartet. */
    private void waiting(XaeroState.Entry entry, String dimension) {
        XaeroState.Side side = dimension == null ? null : entry.sides.get(dimension);
        if (side == null || side.world != null) return;
        String world = minimap.world();
        if (world == null) return;
        if (!minimap.contains(world, side.set, side.mark())) {
            if (!minimap.add(world, side.set, side.mark())) return;
            touched.add(world);
            added++;
        }
        side.world = world;
    }

    private void take(XaeroState.Side side) {
        if (side.world != null && minimap.contains(side.world, side.set, side.mark()) && minimap.remove(side.world, side.set, side.mark())) {
            touched.add(side.world);
            removed++;
        }
    }

    private static void keep(XaeroState.Side side, Minimap.Mark mark) {
        side.x = mark.x();
        side.y = mark.y();
        side.z = mark.z();
        side.name = mark.name();
        side.color = mark.color();
    }

    private Result done() {
        for (String world : new ArrayList<>(touched)) minimap.save(world);
        touched.clear();
        Result result = new Result(added, changed, removed);
        added = changed = removed = 0;
        return result;
    }
}
