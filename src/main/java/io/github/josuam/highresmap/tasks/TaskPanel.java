package io.github.josuam.highresmap.tasks;

import io.github.josuam.highresmap.waypoints.Waypoints;
import io.github.josuam.highresmap.Settings;
import static io.github.josuam.highresmap.SidePanel.GAP;
import static io.github.josuam.highresmap.SidePanel.INNER;
import static io.github.josuam.highresmap.SidePanel.PAD;
import static io.github.josuam.highresmap.SidePanel.ROW;

import com.google.gson.JsonObject;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.PictureViewScreen;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;
import io.github.josuam.highresmap.feature.Requests;
import io.github.josuam.highresmap.share.Members;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Der Reiter „Aufgaben“: offen, übernommen, erledigt; Klick springt hin. Helfer und Team legen an. */
public final class TaskPanel extends PanelTab {
    private static final String T = "hrmp_tasks.";
    private static final int PAGE = 6, LINE = 24;

    private String filter = Settings.option("tasks.filter", Tasks.OPEN), title = "", description = "";
    private boolean form, open, sending;
    /** Die Aufgabe, die gerade bearbeitet wird, und ihre Materialzeilen. */
    private Tasks.Task editing;
    private final List<Tasks.Draft> drafts = new ArrayList<>();
    private int page, seen;
    private Component status;

    public TaskPanel() {
        super("tasks", "hrmp_tasks.title", "tasks");
    }

    @Override
    public boolean available() {
        return Members.role() != null;
    }

    /** Gerade ist die Bildansicht offen. */
    private boolean looking;

    @Override
    public void leave(SidePanel panel) {
        // Die Karte macht nur der Bildansicht Platz: die Aufgabe bleibt aufgeklappt.
        if (looking) {
            looking = false;
            return;
        }
        form = false;
        // Sonst stünden Titel und Beschreibung der bearbeiteten Aufgabe später im Formular für eine neue.
        if (editing != null) title = description = "";
        editing = null;
        status = null;
        TaskFeature.selected = "";
        TaskFeature.newPlace = null;
    }

    @Override
    public void tick(SidePanel panel) {
        // Beim Anlegen nie neu aufbauen: das Textfeld verlöre die Eingabe.
        if (!form && editing == null && seen != Members.objects().revision()) panel.rebuild();
    }

    @Override
    public void build(SidePanel panel) {
        seen = Members.objects().revision();
        if (TaskFeature.wantsForm) {
            TaskFeature.wantsForm = false;
            form = true;
        }
        // Von der Karte gewählt: den passenden Filter zeigen.
        Tasks.Task chosen = TaskFeature.tasks().stream().filter(t -> t.id().equals(TaskFeature.selected)).findFirst().orElse(null);
        if (chosen != null && !open) {
            filter = chosen.status();
            open = true;
            int index = TaskFeature.tasks().stream().filter(t -> t.status().equals(filter)).toList().indexOf(chosen);
            page = Math.max(0, index) / PAGE;
        }
        if (editing != null && TaskFeature.helper()) {
            edit(panel);
            return;
        }
        if (form && TaskFeature.helper()) {
            form(panel);
            return;
        }
        panel.choice("task_open", T + "open", filter.equals(Tasks.OPEN), () -> show(panel, Tasks.OPEN), false);
        panel.choice("task_taken", T + "taken", filter.equals(Tasks.TAKEN), () -> show(panel, Tasks.TAKEN), true);
        panel.gap(ROW + GAP);
        if (TaskFeature.helper()) {
            panel.choice("task_done", T + "done", filter.equals(Tasks.DONE), () -> show(panel, Tasks.DONE), false);
            panel.halfButton("task_new", "add", T + "new", () -> {
                form = true;
                status = null;
                TaskFeature.newPlace = null;
                panel.rebuild();
            }, null, true);
            panel.gap(ROW + GAP);
        } else {
            panel.button("task_done", "check", T + "done", () -> show(panel, Tasks.DONE));
        }
        panel.divider();
        note(panel);
        List<Tasks.Task> list = TaskFeature.tasks().stream().filter(t -> t.status().equals(filter)).toList();
        if (list.isEmpty()) panel.note(SidePanel.text(T + "empty"));
        page = Math.max(0, Math.min(page, (list.size() - 1) / PAGE));
        for (Tasks.Task t : list.subList(page * PAGE, Math.min(list.size(), page * PAGE + PAGE))) row(panel, t);
        if (list.size() > PAGE) {
            panel.halfButton("task_prev", "less", T + "prev", () -> { page--; panel.rebuild(); }, () -> page > 0, false);
            panel.halfButton("task_next", "more", T + "next", () -> { page++; panel.rebuild(); }, () -> (page + 1) * PAGE < list.size(), true);
            panel.gap(ROW + GAP);
        }
    }

    private void show(SidePanel panel, String which) {
        filter = which;
        Settings.setOption("tasks.filter", which);
        page = 0;
        status = null;
        TaskFeature.selected = "";
        open = false;
        panel.rebuild();
    }

    private void note(SidePanel panel) {
        if (status != null) panel.note(status.getString(), 0xFFFF5555);
    }

    private void row(SidePanel panel, Tasks.Task t) {
        boolean selected = t.id().equals(TaskFeature.selected);
        panel.row("task_" + t.id(), PAD, INNER, LINE, (g, left, top, w, hovered) -> {
            GuiStyle.inset(g, left, top, w, LINE, hovered, selected);
            g.text(panel.font(), panel.font().plainSubstrByWidth(t.title(), w - 8), left + 4, top + 3, GuiStyle.WHITE);
            if (t.status().equals(Tasks.TAKEN)) {
                TaskFeature.head(g, t.claimer(), left + 4, top + 13, 8);
                g.text(panel.font(), t.claimer(), left + 15, top + 13, GuiStyle.MUTED);
            } else {
                long got = t.material().stream().filter(Tasks.Item::done).count();
                String words = t.material().isEmpty() ? t.place() == null ? "" : t.place()[0] + " " + t.place()[1]
                        : SidePanel.text(T + "material", got, t.material().size());
                g.text(panel.font(), words, left + 4, top + 13, GuiStyle.MUTED);
            }
        }, at -> {
            TaskFeature.selected = selected ? "" : t.id();
            open = !selected;
            status = null;
            if (!selected && t.place() != null) {
                if (t.dimension() == null) panel.screen().centerBeside(t.place()[0], t.place()[1]);
                else panel.screen().jumpTo(t.dimension(), t.place()[0], t.place()[1]);
            }
            panel.rebuild();
        }, null);
        panel.gap(LINE + 2);
        if (selected) details(panel, t);
    }

    private void details(SidePanel panel, Tasks.Task t) {
        if (!t.description().isBlank()) panel.note(t.description(), GuiStyle.WHITE);
        List<String> pictures = Tasks.pictures(t);
        if (!pictures.isEmpty()) {
            panel.button("task_pictures", "image", SidePanel.text(T + "pictures", pictures.size()), () -> {
                looking = true;
                Minecraft.getInstance().setScreenAndShow(new PictureViewScreen(panel.screen(), pictures));
            });
        }
        for (int i = 0; i < t.material().size(); i++) {
            Tasks.Item item = t.material().get(i);
            int index = i;
            panel.row("task_item" + i, PAD, INNER, 14, (g, left, top, w, hovered) -> {
                g.fill(left + 2, top + 2, left + 11, top + 11, 0xFF000000);
                g.outline(left + 2, top + 2, 9, 9, hovered && TaskFeature.helper() ? GuiStyle.WHITE : 0xFF909090);
                if (item.done()) g.fill(left + 4, top + 4, left + 9, top + 9, 0xFF3FA43F);
                g.text(panel.font(), panel.font().plainSubstrByWidth(item.words(), w - 16), left + 15, top + 3, item.done() ? GuiStyle.MUTED : GuiStyle.WHITE);
            }, at -> {
                if (TaskFeature.helper()) toggle(panel, t, index);
            }, null);
            panel.gap(14);
        }
        if (!Members.member()) return;
        boolean mine = t.claimerId().equals(TaskFeature.me()) && t.status().equals(Tasks.TAKEN);
        boolean claimable = t.status().equals(Tasks.OPEN) || mine || t.status().equals(Tasks.TAKEN) && Members.team();
        boolean release = t.status().equals(Tasks.TAKEN);
        if (claimable) {
            panel.halfButton("task_claim", release ? "clear" : "account", T + (release ? "release" : "claim"), () -> {
                TaskFeature.claim(t, panel::rebuild, p -> failed(panel, p));
            }, null, false);
        }
        panel.halfButton("task_check", "check", T + (t.status().equals(Tasks.DONE) ? "reopen" : "check"),
                () -> TaskFeature.check(t, panel::rebuild, p -> failed(panel, p)), null, claimable);
        panel.gap(ROW + GAP);
        if (TaskFeature.helper()) panel.button("task_edit", "edit", T + "edit", () -> startEdit(t));
        if (Members.team()) {
            panel.confirmed("task_delete_" + t.id(), "delete", T + "delete", () -> Requests.send(Requests.request("loeschen", "task", t.object()),
                    answer -> panel.rebuild(), p -> failed(panel, p)));
        }
    }

    private void toggle(SidePanel panel, Tasks.Task t, int index) {
        JsonObject request = Requests.request("aendern", "task", t.object());
        JsonObject data = new JsonObject();
        data.add("material", Tasks.toggled(t, index));
        request.add("daten", data);
        Requests.send(request, answer -> panel.rebuild(), p -> failed(panel, p));
    }

    private void form(SidePanel panel) {
        note(panel);
        panel.heading(T + "new");
        panel.textBox(T + "form.title", title, Tasks.TITLE, v -> title = v);
        panel.textBox(T + "form.description", description, Tasks.DESCRIPTION, v -> description = v);
        TaskFeature.Place place = place();
        panel.note(SidePanel.text(T + "form.place", place.x(), place.z()));
        panel.halfButton("task_save", "check", T + "form.save", () -> save(panel), () -> !sending && !title.isBlank(), false);
        panel.halfButton("task_cancel", "clear", T + "form.cancel", () -> {
            form = false;
            status = null;
            TaskFeature.newPlace = null;
            panel.rebuild();
        }, null, true);
        panel.gap(ROW + GAP);
    }

    private void startEdit(Tasks.Task t) {
        editing = t;
        title = t.title();
        description = t.description().length() > Tasks.DESCRIPTION ? t.description().substring(0, Tasks.DESCRIPTION) : t.description();
        drafts.clear();
        for (Tasks.Item item : t.material()) drafts.add(new Tasks.Draft(item.amount(), item.text(), item.done()));
        drafts.add(new Tasks.Draft("", "", false));
        status = null;
    }

    private void edit(SidePanel panel) {
        note(panel);
        panel.heading(T + "edit");
        panel.textBox(T + "form.title", title, Tasks.TITLE, v -> title = v);
        panel.textBox(T + "form.description", description, Tasks.DESCRIPTION, v -> description = v);
        panel.heading(T + "form.material");
        int amount = 46;
        for (Tasks.Draft d : drafts) {
            panel.field(panel.box(T + "form.amount", d.amount, Tasks.AMOUNT, panel.x(PAD), amount, v -> d.amount = v));
            panel.field(panel.box(T + "form.item", d.text, Tasks.ITEM, panel.x(PAD + amount + 2), INNER - amount - 2, v -> d.text = v));
            panel.gap(ROW + GAP);
        }
        if (drafts.size() < Tasks.MATERIALS) {
            panel.button("task_more_material", "add", T + "form.more_material", () -> drafts.add(new Tasks.Draft("", "", false)));
        }
        panel.halfButton("task_save", "check", T + "form.apply", () -> apply(panel), () -> !sending && !title.isBlank(), false);
        panel.halfButton("task_cancel", "clear", T + "form.cancel", () -> {
            editing = null;
            title = description = "";
            status = null;
        }, null, true);
        panel.gap(ROW + GAP);
    }

    private void apply(SidePanel panel) {
        JsonObject request = Requests.request("aendern", "task", editing.object());
        JsonObject data = new JsonObject();
        data.addProperty("titel", title.strip());
        data.addProperty("beschreibung", description.strip());
        data.add("material", Tasks.material(drafts));
        request.add("daten", data);
        sending = true;
        Requests.send(request, answer -> {
            sending = false;
            editing = null;
            title = description = "";
            status = null;
            panel.rebuild();
        }, p -> {
            sending = false;
            // Jemand anderes war schneller: mit dem neuen Stand weiter, das Geschriebene bleibt.
            if (editing != null) {
                String id = editing.id();
                editing = TaskFeature.tasks().stream().filter(t -> t.id().equals(id)).findFirst().orElse(null);
            }
            failed(panel, p);
        });
    }

    /** Vom Rechtsklick auf der Karte, sonst wo der Spieler steht (nicht, was die Karte gerade zeigt). */
    private static TaskFeature.Place place() {
        if (TaskFeature.newPlace != null) return TaskFeature.newPlace;
        var player = Minecraft.getInstance().player;
        return player == null ? new TaskFeature.Place(null, 0, 64, 0)
                : new TaskFeature.Place(Waypoints.dimension(), player.getBlockX(), player.getBlockY(), player.getBlockZ());
    }

    private void save(SidePanel panel) {
        TaskFeature.Place place = place();
        Integer world = Members.world();
        if (place.dimension() == null || world == null) {
            failed(panel, Component.translatable(T + "event.no_world").withStyle(ChatFormatting.RED));
            return;
        }
        JsonObject request = Requests.request("anlegen", "task");
        JsonObject data = new JsonObject(), at = new JsonObject();
        data.addProperty("titel", title.strip());
        data.addProperty("beschreibung", description.strip());
        data.addProperty("welt", world);
        data.addProperty("dimension", place.dimension());
        at.addProperty("x", place.x());
        at.addProperty("y", place.y());
        at.addProperty("z", place.z());
        data.add("ort", at);
        Tasks.Event event = TaskFeature.running();
        if (event != null) {
            data.addProperty("bereich", "event");
            data.addProperty("event", event.id());
        }
        request.add("daten", data);
        sending = true;
        Requests.send(request, answer -> {
            sending = false;
            form = false;
            title = description = "";
            status = null;
            filter = Tasks.OPEN;
            TaskFeature.newPlace = null;
            panel.rebuild();
        }, p -> {
            sending = false;
            failed(panel, p);
        });
    }

    private void failed(SidePanel panel, Component problem) {
        status = problem;
        panel.rebuild();
    }
}
