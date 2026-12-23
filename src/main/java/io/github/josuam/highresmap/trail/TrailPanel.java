package io.github.josuam.highresmap.trail;

import static io.github.josuam.highresmap.SidePanel.GAP;
import static io.github.josuam.highresmap.SidePanel.INNER;
import static io.github.josuam.highresmap.SidePanel.PAD;
import static io.github.josuam.highresmap.SidePanel.ROW;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;
import io.github.josuam.highresmap.feature.Requests;
import io.github.josuam.highresmap.feature.Text;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Der Reiter „Verlauf“: die Spur auf diesem PC und, wenn geteilt wird, die Aufzeichnungen beim Kartenserver. Fremde Verläufe
 * sieht nur das Team, erst auf Knopfdruck, und der Server vermerkt jede Einsicht.
 */
public final class TrailPanel extends PanelTab {
    private static final String T = "hrmp_trail.";
    private static final int PAGE = 5, EVENTS = 6, PEOPLE = 6, LINE = 24, ENTRY = 12;
    /** So viele Einträge eines Stücks werden höchstens geholt. */
    private static final int MOST = 20_000;

    private boolean server, choosing;
    /** Der gewählte andere Spieler (nur Team), {@code null}: man selbst. */
    private JsonObject player;
    private List<JsonObject> people;
    private List<History.Segment> segments;
    private History.Segment open;
    private List<History.Entry> entries;
    private long more;
    private int page, eventPage, peoplePage;
    private boolean loading;
    private Component status;
    /** Antworten auf Fragen von vorher zählen nicht. */
    private int run;

    public TrailPanel() {
        super("trail", "hrmp_trail.title", "age");
    }

    @Override
    public boolean available() {
        return HighResMapClient.worldKey() != null && !HighResMapClient.worldKey().isEmpty();
    }

    @Override
    public void tick(SidePanel panel) {
        // Die eigene Liste holt sich selbst, aber nie während des Aufbaus: Eine Antwort kann sofort da sein.
        if (server && player == null && !choosing && segments == null && !loading && status == null && member()) list(panel, 0);
    }

    @Override
    public void leave(SidePanel panel) {
        forget();
        server = false;
        player = null;
        people = null;
        choosing = false;
    }

    private void forget() {
        run++;
        segments = null;
        open = null;
        entries = null;
        loading = false;
        status = null;
        page = eventPage = 0;
        TrailFeature.show(null);
    }

    private static boolean member() {
        String role = Members.role();
        return "besitzer".equals(role) || "team".equals(role) || "mitglied".equals(role);
    }

    private static boolean team() {
        return "besitzer".equals(Members.role()) || "team".equals(Members.role());
    }

    @Override
    public void build(SidePanel panel) {
        if (server && !member()) {
            server = false;
            forget();
        }
        if (member()) {
            panel.choice("trail_local", T + "local", !server, () -> source(panel, false), false);
            panel.choice("trail_server", T + "server", server, () -> source(panel, true), true);
            panel.gap(ROW + GAP);
        }
        if (server) server(panel);
        else local(panel);
    }

    private void source(SidePanel panel, boolean fromServer) {
        if (server == fromServer) return;
        forget();
        server = fromServer;
        panel.rebuild();
    }

    // ----- Auf diesem PC ----------------------------------------------------------------------------------------------------

    private void local(SidePanel panel) {
        panel.toggle("trail_record", T + "record", TrailFeature::recording, () -> {
            Settings.setOption(TrailFeature.RECORD, TrailFeature.recording() ? "off" : "on");
        });
        panel.toggle("trail_show", T + "show", TrailFeature::showing, () -> {
            Settings.setOption(TrailFeature.SHOW, TrailFeature.showing() ? "off" : "on");
            // Dorthin, wo die Spur zuletzt war: neben dem Fenster, nicht dahinter.
            if (TrailFeature.showing() && TrailFeature.local() != null) jump(panel, TrailFeature.local().entries());
        });
        panel.note(SidePanel.text(T + "local.note"));
        LocalTrail local = TrailFeature.local();
        if (status != null) panel.note(status.getString(), color(status));
        if (local == null) return;
        List<History.Entry> events = TrailFeature.events(local.entries());
        events(panel, events);
        panel.divider();
        panel.button("trail_export", "save", T + "export", () -> export(panel, local), () -> !local.entries().isEmpty());
        panel.confirmed("trail_clear", "delete", T + "clear", () -> {
            TrailFeature.write(local.clear());
            status = Component.translatable(T + "cleared");
            panel.rebuild();
        });
    }

    private void export(SidePanel panel, LocalTrail local) {
        Path folder = HighResMapClient.exportFolder();
        Path file = folder.resolve("trail_" + HighResMapClient.worldKey() + "_"
                + DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").format(LocalDateTime.now()) + ".csv");
        List<History.Entry> all = new ArrayList<>(local.entries());
        TrailFeature.write(() -> {
            try {
                Files.createDirectories(folder);
                Files.writeString(file, LocalTrail.csv(all), StandardCharsets.UTF_8);
                Minecraft.getInstance().execute(HighResMapClient::openExportFolder);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        status = Component.translatable(T + "exported", file.getFileName().toString());
        panel.rebuild();
    }

    // ----- Beim Kartenserver ------------------------------------------------------------------------------------------------

    private void server(SidePanel panel) {
        if (team()) who(panel);
        if (choosing) {
            people(panel);
            return;
        }
        if (status != null) panel.note(status.getString(), color(status));
        if (segments == null) {
            if (player != null) {
                // Erst der Knopfdruck fragt: Jede Einsicht wird vermerkt.
                panel.note(SidePanel.text(T + "logged"), 0xFFFFD040);
                panel.button("trail_look", "view", T + "look", () -> list(panel, 0), () -> !loading);
            } else if (status == null) {
                panel.note(SidePanel.text(T + "loading"));
            }
        } else {
            if (segments.isEmpty()) panel.note(SidePanel.text(T + "empty"));
            page = Math.max(0, Math.min(page, (segments.size() - 1) / PAGE));
            for (History.Segment s : segments.subList(page * PAGE, Math.min(segments.size(), page * PAGE + PAGE))) row(panel, s);
            if (segments.size() > PAGE || more != 0) {
                panel.halfButton("trail_newer", "less", T + "newer", () -> { page--; panel.rebuild(); }, () -> page > 0, false);
                panel.halfButton("trail_older", "more", T + "older", () -> {
                    if ((page + 1) * PAGE < segments.size()) {
                        page++;
                        panel.rebuild();
                    } else list(panel, more);
                }, () -> !loading && ((page + 1) * PAGE < segments.size() || more != 0), true);
                panel.gap(ROW + GAP);
            }
        }
        panel.divider();
        panel.note(SidePanel.text(T + "server.note"));
    }

    private void who(SidePanel panel) {
        String name = player == null ? SidePanel.text(T + "me") : name(player);
        panel.button("trail_who", "account", SidePanel.text(T + "player", name), () -> {
            choosing = !choosing;
            peoplePage = 0;
            if (choosing) loadPeople(panel);
            panel.rebuild();
        });
    }

    private static String name(JsonObject person) {
        return Text.plain(person.get("name").getAsString(), 32);
    }

    private void loadPeople(SidePanel panel) {
        if (people != null) return;
        var asking = ShareClient.people();
        if (asking == null) return;
        int asked = run;
        asking.whenComplete((answer, error) -> Minecraft.getInstance().execute(() -> {
            if (asked != run) return;
            List<JsonObject> list = new ArrayList<>();
            if (answer != null && answer.has("personen")) for (JsonElement e : answer.getAsJsonArray("personen")) list.add(e.getAsJsonObject());
            String me = plain(Minecraft.getInstance().getUser().getProfileId().toString());
            list.removeIf(p -> plain(p.get("uuid").getAsString()).equals(me) || p.get("name").getAsString().isBlank());
            list.sort(Comparator.comparing(p -> p.get("name").getAsString().toLowerCase(Locale.ROOT)));
            people = list;
            panel.rebuild();
        }));
    }

    private static String plain(String uuid) {
        return uuid.replace("-", "").toLowerCase(Locale.ROOT);
    }

    private void people(SidePanel panel) {
        panel.button("trail_me", "account", T + "me", () -> choose(panel, null));
        if (people == null) return;
        peoplePage = Math.max(0, Math.min(peoplePage, (people.size() - 1) / PEOPLE));
        for (JsonObject p : people.subList(peoplePage * PEOPLE, Math.min(people.size(), peoplePage * PEOPLE + PEOPLE))) {
            panel.button("trail_person_" + p.get("uuid").getAsString(), null, name(p), () -> choose(panel, p));
        }
        if (people.size() > PEOPLE) {
            panel.halfButton("trail_people_prev", "less", T + "back", () -> { peoplePage--; panel.rebuild(); }, () -> peoplePage > 0, false);
            panel.halfButton("trail_people_next", "more", T + "next", () -> { peoplePage++; panel.rebuild(); },
                    () -> (peoplePage + 1) * PEOPLE < people.size(), true);
            panel.gap(ROW + GAP);
        }
    }

    private void choose(SidePanel panel, JsonObject who) {
        forget();
        player = who;
        choosing = false;
        panel.rebuild();
    }

    private JsonObject filter(long after) {
        JsonObject filter = new JsonObject();
        if (after != 0) filter.addProperty("nach", after);
        if (player != null) {
            filter.addProperty("moderation", true);
            filter.addProperty("spieler", player.get("uuid").getAsString());
        }
        return filter;
    }

    private void list(SidePanel panel, long after) {
        loading = true;
        status = null;
        JsonObject request = Requests.request("lesen", "trace");
        request.add("filter", filter(after));
        int asked = run;
        Requests.send(request, answer -> {
            if (asked != run) return;
            loading = false;
            List<History.Segment> list = segments == null || after == 0 ? new ArrayList<>() : new ArrayList<>(segments);
            int before = list.size();
            for (JsonElement e : answer.getAsJsonArray("objekte")) {
                History.Segment s = History.segment(e.getAsJsonObject());
                if (s != null) list.add(s);
            }
            segments = list;
            more = answer.has("weiter") ? answer.get("weiter").getAsLong() : 0;
            if (after != 0 && list.size() > before) page = before / PAGE;
            panel.rebuild();
        }, problem -> {
            if (asked != run) return;
            loading = false;
            status = problem.copy().withStyle(ChatFormatting.RED);
            panel.rebuild();
        });
    }

    private void row(SidePanel panel, History.Segment s) {
        boolean selected = open != null && open.id().equals(s.id());
        String when = TrailFeature.when(s.start()) + " – " + (s.end() == 0 ? SidePanel.text(T + "running") : TrailFeature.when(s.end()));
        String counts = SidePanel.text(T + "counts", s.moves(), s.blocks(), s.actions());
        panel.row("trail_seg_" + s.id(), PAD, INNER, LINE, (g, left, top, w, hovered) -> {
            GuiStyle.inset(g, left, top, w, LINE, hovered, selected);
            g.text(panel.font(), panel.font().plainSubstrByWidth(when, w - 8), left + 4, top + 3, GuiStyle.WHITE);
            g.text(panel.font(), panel.font().plainSubstrByWidth(counts, w - 8), left + 4, top + 13, GuiStyle.MUTED);
        }, at -> {
            if (selected) close(panel);
            else read(panel, s);
        }, null);
        panel.gap(LINE + 2);
        if (!selected) return;
        if (entries == null) {
            panel.note(SidePanel.text(T + "loading"));
            return;
        }
        if (s.gaps() > 0) panel.note(SidePanel.text(T + "gaps", s.gaps()), 0xFFFFD040);
        events(panel, TrailFeature.events(entries));
        if (team()) {
            panel.confirmed("trail_delete_" + s.id(), "delete", T + "delete", () -> {
                int asked = run;
                Requests.send(Requests.request("loeschen", "trace", s.object()), answer -> {
                    if (asked != run) return;
                    forget();
                    list(panel, 0);
                    panel.rebuild();
                }, problem -> {
                    if (asked != run) return;
                    status = problem.copy().withStyle(ChatFormatting.RED);
                    panel.rebuild();
                });
            });
        }
    }

    private void close(SidePanel panel) {
        run++;
        open = null;
        entries = null;
        loading = false;
        TrailFeature.show(null);
        panel.rebuild();
    }

    private void read(SidePanel panel, History.Segment s) {
        run++;
        open = s;
        entries = null;
        eventPage = 0;
        status = null;
        TrailFeature.show(null);
        page(panel, s, 0, new ArrayList<>());
        panel.rebuild();
    }

    /** Holt die Einträge Seite für Seite. */
    private void page(SidePanel panel, History.Segment s, long after, List<History.Entry> all) {
        JsonObject request = Requests.request("lesen", "trace");
        request.addProperty("objektId", s.id());
        request.add("filter", filter(after));
        int asked = run;
        loading = true;
        Requests.send(request, answer -> {
            if (asked != run) return;
            for (JsonElement e : answer.getAsJsonArray("eintraege")) {
                History.Entry entry = History.entry(e.getAsJsonObject());
                if (entry != null) all.add(entry);
            }
            if (answer.has("weiter") && all.size() < MOST) {
                page(panel, s, answer.get("weiter").getAsLong(), all);
                return;
            }
            loading = false;
            entries = all;
            TrailFeature.show(all);
            jump(panel, all);
            panel.rebuild();
        }, problem -> {
            if (asked != run) return;
            loading = false;
            open = null;
            status = problem.copy().withStyle(ChatFormatting.RED);
            panel.rebuild();
        });
    }

    // ----- Beides -----------------------------------------------------------------------------------------------------------

    /** Zum letzten Eintrag, der auf der gezeigten Karte liegt. */
    private static void jump(SidePanel panel, List<History.Entry> entries) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            History.Entry e = entries.get(i);
            if (TrailFeature.here(e, panel.screen())) {
                panel.screen().centerBeside(e.x(), e.z());
                return;
            }
        }
    }

    /** Blöcke, Kisten und Tode, neueste zuerst; Klick springt hin. */
    private void events(SidePanel panel, List<History.Entry> events) {
        eventPage = Math.max(0, Math.min(eventPage, (events.size() - 1) / EVENTS));
        for (int i = eventPage * EVENTS; i < Math.min(events.size(), (eventPage + 1) * EVENTS); i++) {
            History.Entry e = events.get(i);
            String words = TrailFeature.words(e);
            panel.row("trail_entry" + i, PAD, INNER, ENTRY, (g, left, top, w, hovered) -> {
                g.fill(left + 2, top + 3, left + 7, top + 8, TrailFeature.color(e));
                g.text(panel.font(), panel.font().plainSubstrByWidth(words, w - 14), left + 11, top + 2, hovered ? GuiStyle.WHITE : GuiStyle.MUTED);
            }, at -> panel.screen().centerBeside(e.x(), e.z()), words);
            panel.gap(ENTRY);
        }
        if (events.size() > EVENTS) {
            panel.gap(2);
            panel.halfButton("trail_events_newer", "less", T + "newer", () -> { eventPage--; panel.rebuild(); }, () -> eventPage > 0, false);
            panel.halfButton("trail_events_older", "more", T + "older", () -> { eventPage++; panel.rebuild(); },
                    () -> (eventPage + 1) * EVENTS < events.size(), true);
            panel.gap(ROW + GAP);
        }
    }

    private static int color(Component words) {
        var color = words.getStyle().getColor();
        return color == null ? GuiStyle.WHITE : 0xFF000000 | color.getValue();
    }
}
