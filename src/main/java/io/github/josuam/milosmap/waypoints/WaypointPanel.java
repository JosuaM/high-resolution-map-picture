package io.github.josuam.milosmap.waypoints;

import static io.github.josuam.milosmap.SidePanel.INNER;
import static io.github.josuam.milosmap.SidePanel.PAD;
import static io.github.josuam.milosmap.SidePanel.ROW;
import static io.github.josuam.milosmap.SidePanel.GAP;

import com.google.gson.JsonObject;
import io.github.josuam.milosmap.GuiStyle;
import io.github.josuam.milosmap.Icons;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.SidePanel;
import io.github.josuam.milosmap.feature.MapView;
import io.github.josuam.milosmap.feature.PanelTab;
import io.github.josuam.milosmap.share.Members;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Der Reiter „Wegpunkte“: Sets und Punkte ansehen, nach Xaero holen und (Team) bearbeiten. */
public final class WaypointPanel extends PanelTab {
    private static final int ONLINE = 0xFF7FD06A;
    private static final List<String> VISIBILITIES = List.of("oeffentlich", "geschuetzt", "teamintern");

    /** Was gerade bearbeitet wird. */
    private static final class Form {
        Points.Point point;
        String dimension, title = "", x, z, y = "", group, newGroup = "";
        /** Neue Sets sehen zunächst die Mitglieder. */
        int visibility = 1;
    }

    private final Set<String> open = new HashSet<>();
    private Form form;
    /** Für diesen Punkt wird gerade das Xaero-Set gewählt. */
    private String choosing;
    /** Eben eingetragen: die Frage nach dem Live-Aktualisieren. */
    private String asking;
    private String newSet = "";
    private int newVisibility = 1;
    private String seen = "";
    private Component shownError;

    public WaypointPanel() {
        super("waypoints", "milosmap_waypoints.title", "waypoint");
    }

    @Override
    public boolean available() { return Waypoints.connected(); }

    private static String now() {
        return Members.objects().revision() + "|" + Members.role();
    }

    @Override
    public void tick(SidePanel panel) {
        if (Waypoints.pending != null || form == null && choosing == null && !now().equals(seen) || form != null && shownError != Waypoints.error) panel.rebuild();
    }

    @Override
    public void leave(SidePanel panel) {
        form = null;
        choosing = null;
        asking = null;
    }

    @Override
    public void build(SidePanel panel) {
        seen = now();
        if (Waypoints.pending != null) {
            edit(Waypoints.pending);
            Waypoints.pending = null;
        }
        if (form != null) buildForm(panel);
        else if (choosing != null && Waypoints.point(choosing) != null) buildChoice(panel, Waypoints.point(choosing));
        else buildList(panel);
    }

    private void edit(Waypoints.Edit edit) {
        Waypoints.error = null;
        choosing = null;
        asking = null;
        form = new Form();
        form.point = edit.point();
        form.dimension = edit.dimension();
        form.x = String.valueOf(edit.x());
        form.z = String.valueOf(edit.z());
        if (edit.point() != null) {
            form.title = edit.point().title();
            form.group = edit.point().group();
            Points.Pos pos = edit.point().at(edit.dimension());
            if (pos != null && pos.y() != null) form.y = String.valueOf(pos.y());
        } else {
            Minecraft mc = Minecraft.getInstance();
            // Am eigenen Standort kennt man die Höhe.
            if (mc.player != null && edit.x() == mc.player.getBlockX() && edit.z() == mc.player.getBlockZ()) form.y = String.valueOf(mc.player.getBlockY());
            form.group = open.stream().findFirst().orElse(null);
        }
    }

    // ----- Liste -------------------------------------------------------------------------------------------------------------

    private void buildList(SidePanel panel) {
        panel.toggle("wp_shown", "milosmap_waypoints.shown", Waypoints::shown, () -> {
            Settings.setOption("waypoints", Waypoints.shown() ? "off" : null);
            panel.rebuild();
        });
        if (asking != null) buildQuestion(panel);
        List<Points.Group> groups = Waypoints.groups();
        List<Points.Point> points = Waypoints.points();
        if (groups.isEmpty()) panel.note(SidePanel.text("milosmap_waypoints.empty"));
        boolean xaero = Waypoints.minimap().world() != null;
        for (Points.Group group : groups) {
            List<Points.Point> own = points.stream().filter(p -> p.group().equals(group.id())).toList();
            boolean expanded = open.contains(group.id());
            int width = xaero ? INNER - 46 : INNER - 23;
            String words = group.name() + " (" + own.size() + ")";
            // Verbunden mit Xaero: Haken „steht drin“, Kreispfeil „läuft live mit“.
            XaeroState.Scope fetched = xaero ? Waypoints.fetched() : null;
            Boolean live = fetched == null ? null : fetched.groups.get(group.id());
            panel.row("wp_set_" + group.name(), PAD, width, ROW, (g, x, y, w, hovered) -> {
                GuiStyle.button(g, x, y, w, ROW, hovered || expanded, true);
                panel.label(g, "oeffentlich".equals(group.visibility()) ? "folder" : "lock", words, x, y, live == null ? w : w - 14,
                        live == null ? GuiStyle.WHITE : ONLINE);
                if (live != null) Icons.draw(g, live ? "refresh" : "check", x + w - Icons.SIZE - 4, y + 4);
            }, at -> {
                if (!open.remove(group.id())) open.add(group.id());
                panel.rebuild();
            }, live == null ? null : live ? "milosmap_waypoints.state.live" : "milosmap_waypoints.state.fetched");
            // Nur dieses Set in der Welt zeigen (ein zweiter Klick: wieder alle).
            boolean active = group.id().equals(Waypoints.activeSet());
            panel.row("wp_active_" + group.name(), PAD + width + 3, 20, ROW, (g, x, y, w, hovered) ->
                    GuiStyle.iconButton(g, x, y, "visible", hovered, active), at -> {
                Waypoints.setActiveSet(active ? null : group.id());
                panel.rebuild();
            }, "milosmap_waypoints.active_tip");
            if (xaero) {
                panel.icon("wp_fetch_" + group.name(), PAD + INNER - 20, "import", "milosmap_waypoints.fetch", () -> {
                    Waypoints.fetch(group, false);
                    open.add(group.id());
                    panel.rebuild();
                });
            }
            panel.gap(ROW + GAP);
            if (expanded) buildGroup(panel, group, own, xaero);
        }
        if (Members.team()) {
            panel.divider();
            panel.textBox("milosmap_waypoints.new_set", newSet, 60, value -> newSet = value);
            panel.button("wp_visibility", "visible", "milosmap_waypoints.visibility." + VISIBILITIES.get(newVisibility), () -> {
                newVisibility = (newVisibility + 1) % VISIBILITIES.size();
                panel.rebuild();
            });
            panel.button("wp_add_set", "add", "milosmap_waypoints.add_set", () -> {
                if (newSet.isBlank()) return;
                Waypoints.send(Points.createGroup(newSet.trim(), VISIBILITIES.get(newVisibility), Members.world()), answer -> {
                    newSet = "";
                    panel.rebuild();
                });
            });
        }
    }

    private void buildGroup(SidePanel panel, Points.Group group, List<Points.Point> points, boolean xaero) {
        XaeroState.Scope fetched = Waypoints.fetched();
        if (xaero && fetched != null && fetched.groups.containsKey(group.id())) {
            panel.toggle("wp_live", "milosmap_waypoints.live.toggle", () -> fetched.groups.getOrDefault(group.id(), false), () -> {
                Waypoints.live("set", group.id(), !fetched.groups.getOrDefault(group.id(), false));
                panel.rebuild();
            });
            panel.button("wp_reset", "reset", "milosmap_waypoints.reset", () -> Waypoints.fetch(group, true));
        }
        String shownIn = shownDimension(panel);
        for (Points.Point point : points) {
            Points.Pos pos = shownIn == null ? null : point.at(shownIn);
            int buttons = (xaero ? 23 : 0) + (Members.team() ? 23 : 0);
            panel.row("wp_point_" + point.title(), PAD + 8, INNER - 8 - buttons, ROW, (g, x, y, w, hovered) -> {
                GuiStyle.button(g, x, y, w, ROW, hovered, pos != null);
                panel.label(g, "waypoint", point.title(), x, y, w, pos != null ? GuiStyle.WHITE : 0xFF909090);
            }, at -> {
                if (pos != null) panel.screen().centerBeside(pos.x() + 0.5, pos.z() + 0.5);
            }, pos == null ? null : Waypoints.words(pos));
            if (xaero) {
                panel.icon("wp_xaero_" + point.title(), PAD + INNER - (Members.team() ? 43 : 20), "import", "milosmap_waypoints.menu.xaero", () -> {
                    choosing = point.id();
                    panel.rebuild();
                });
            }
            if (Members.team()) {
                panel.icon("wp_edit_" + point.title(), PAD + INNER - 20, "edit", "milosmap_waypoints.menu.edit", () -> {
                    if (point.all().isEmpty()) return;
                    String dimension = shownIn != null && pos != null ? shownIn : point.all().keySet().iterator().next();
                    Points.Pos at = point.at(dimension);
                    edit(new Waypoints.Edit(point, dimension, at.x(), at.z()));
                    panel.rebuild();
                });
            }
            panel.gap(ROW + GAP);
        }
        if (Members.team()) {
            panel.button("wp_add_here", "add", "milosmap_waypoints.add_here", () -> {
                Minecraft mc = Minecraft.getInstance();
                String dimension = Waypoints.dimension();
                if (mc.player == null || dimension == null) return;
                edit(new Waypoints.Edit(null, dimension, mc.player.getBlockX(), mc.player.getBlockZ()));
                form.group = group.id();
                panel.rebuild();
            });
            panel.confirmed("wp_delete_set_" + group.id(), "delete", "milosmap_waypoints.delete_set",
                    () -> Waypoints.send(Points.delete("waypoint_set", group.id(), group.rev()), answer -> panel.rebuild()));
        }
    }

    private static String shownDimension(SidePanel panel) {
        return Points.dimensionOf(((MapView) panel.screen()).layer());
    }

    // ----- Xaero -------------------------------------------------------------------------------------------------------------

    private void buildChoice(SidePanel panel, Points.Point point) {
        panel.note(SidePanel.text("milosmap_waypoints.which_set", point.title()));
        int i = 0;
        for (String set : Waypoints.xaeroSets()) {
            panel.button("wp_into_" + i++, "folder", Component.translatable(set).getString(), () -> {
                Waypoints.put(point.id(), set);
                choosing = null;
                asking = point.id();
                panel.rebuild();
            });
        }
        panel.button("wp_cancel", "back", "milosmap_waypoints.cancel", () -> {
            choosing = null;
            panel.rebuild();
        });
    }

    private void buildQuestion(SidePanel panel) {
        String id = asking;
        panel.note(SidePanel.text("milosmap_waypoints.live.point"), GuiStyle.WHITE);
        panel.choice("wp_live_yes", "milosmap_waypoints.yes", false, () -> answer(panel, id, true), false);
        panel.choice("wp_live_no", "milosmap_waypoints.no", false, () -> answer(panel, id, false), true);
        panel.gap(ROW + GAP);
        panel.divider();
    }

    private void answer(SidePanel panel, String id, boolean yes) {
        Waypoints.live("point", id, yes);
        asking = null;
        panel.rebuild();
    }

    // ----- Bearbeiten --------------------------------------------------------------------------------------------------------

    private void buildForm(SidePanel panel) {
        Form form = this.form;
        List<Points.Group> groups = Waypoints.groups();
        Points.Point point = form.point == null ? null : Waypoints.point(form.point.id());
        if (form.point != null && point == null || !Members.team()) {
            this.form = null;
            buildList(panel);
            return;
        }
        if (point != null) form.point = point;
        panel.heading("milosmap_waypoints.dim." + form.dimension);
        panel.textBox("milosmap_waypoints.name", form.title, 80, value -> form.title = value);
        int third = (INNER - 2 * GAP) / 3;
        panel.field(panel.box("milosmap_waypoints.x", form.x, 9, panel.x(PAD), third, value -> form.x = value));
        panel.field(panel.box("milosmap_waypoints.y", form.y, 5, panel.x(PAD + third + GAP), third, value -> form.y = value));
        panel.field(panel.box("milosmap_waypoints.z", form.z, 9, panel.x(PAD + 2 * (third + GAP)), third, value -> form.z = value));
        panel.gap(ROW + GAP);
        Points.Group chosen = groups.stream().filter(g -> g.id().equals(form.group)).findFirst().orElse(groups.isEmpty() ? null : groups.getFirst());
        if (chosen != null) {
            form.group = chosen.id();
            panel.button("wp_form_set", "folder", chosen.name(), () -> {
                form.group = groups.get((groups.indexOf(chosen) + 1) % groups.size()).id();
                panel.rebuild();
            });
        } else {
            panel.textBox("milosmap_waypoints.new_set", form.newGroup, 60, value -> form.newGroup = value);
            panel.button("wp_form_visibility", "visible", "milosmap_waypoints.visibility." + VISIBILITIES.get(form.visibility), () -> {
                form.visibility = (form.visibility + 1) % VISIBILITIES.size();
                panel.rebuild();
            });
        }
        shownError = Waypoints.error;
        if (shownError != null) panel.note(shownError.getString(), 0xFFFF8080);
        panel.button("wp_save", "check", "milosmap_waypoints.save", () -> save(panel));
        panel.button("wp_cancel", "back", "milosmap_waypoints.cancel", () -> close(panel));
        if (point != null) {
            panel.divider();
            panel.confirmed("wp_delete", "delete", "milosmap_waypoints.menu.delete",
                    () -> Waypoints.send(Points.delete("waypoint", point.id(), point.rev()), answer -> close(panel)));
        }
    }

    private void close(SidePanel panel) {
        form = null;
        panel.rebuild();
    }

    private static Integer number(String words) {
        try {
            return Integer.valueOf(words.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void save(SidePanel panel) {
        Form form = this.form;
        Integer x = number(form.x), z = number(form.z), y = number(form.y);
        // Ohne Namen heißt der Punkt „Wegpunkt“: Speichern tut immer etwas.
        String title = form.title.isBlank() ? SidePanel.text("milosmap_waypoints.default_name") : form.title.trim();
        if (x == null || z == null || y == null && !form.y.isBlank()) {
            Waypoints.error = Component.translatable("milosmap_waypoints.error.numbers");
            return;
        }
        Points.Pos pos = new Points.Pos(x, y, z);
        if (form.point == null) {
            if (form.group != null) create(panel, form.group, title, form.dimension, pos);
            else {
                String set = form.newGroup.isBlank() ? SidePanel.text("milosmap_waypoints.default_set") : form.newGroup.trim();
                Waypoints.send(Points.createGroup(set, VISIBILITIES.get(form.visibility), Members.world()),
                        answer -> create(panel, answer.getAsJsonObject("objekt").get("id").getAsString(), title, form.dimension, pos));
            }
            return;
        }
        Points.Point point = form.point;
        var data = pos.equals(point.at(form.dimension)) ? new JsonObject() : Points.moved(point, form.dimension, pos);
        if (!title.equals(point.title())) data.addProperty("titel", title);
        if (!form.group.equals(point.group())) data.addProperty("set", form.group);
        if (data.size() == 0) close(panel);
        else Waypoints.send(Points.change("waypoint", point.id(), point.rev(), data), answer -> close(panel));
    }

    private void create(SidePanel panel, String group, String title, String dimension, Points.Pos pos) {
        Waypoints.send(Points.createPoint(group, title, dimension, pos), answer -> {
            open.add(group);
            close(panel);
        });
    }
}
