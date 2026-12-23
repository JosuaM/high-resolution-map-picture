package io.github.josuam.highresmap.inbox;

import static io.github.josuam.highresmap.SidePanel.GAP;
import static io.github.josuam.highresmap.SidePanel.INNER;
import static io.github.josuam.highresmap.SidePanel.PAD;
import static io.github.josuam.highresmap.SidePanel.ROW;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;
import io.github.josuam.highresmap.feature.Requests;
import io.github.josuam.highresmap.feature.Text;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Der Reiter „Postfach“: Eingang, Gesendet, Schreiben, fürs Team „Alle“ (jede Abfrage dort vermerkt der Server, deshalb erst
 * auf Knopfdruck). Nachrichten sind nicht privat, das steht beim Schreiben.
 */
public final class InboxPanel extends PanelTab {
    private enum View { INBOX, SENT, WRITE, ALL }

    private static final int PAGE = 5, PEOPLE = 6, LINE = 24;
    private static final String T = "hrmp_inbox.";

    private View view = View.INBOX;
    private int page;
    private String open = "", query = "", draft = "";
    private JsonObject recipient;
    private Component status;
    private List<JsonObject> people, muted, all;
    private boolean loadingPeople, loadingMuted, sending;
    /** Namen aus der Personenliste, für Nachrichten, denen der Server keinen mitgegeben hat. */
    private final Map<String, String> names = new HashMap<>();
    private int seen;

    /** Ein vorbereiteter Text (geteilte Koordinaten): beim nächsten Aufbau steht „Schreiben“ damit offen. */
    private static String prepared;

    public static boolean canSend() {
        String role = Members.role();
        return "besitzer".equals(role) || "team".equals(role) || "mitglied".equals(role);
    }

    public static void compose(String text) {
        prepared = text;
    }

    public InboxPanel() {
        super("inbox", "hrmp_inbox.title", "mail");
    }

    @Override
    public boolean available() {
        String role = Members.role();
        return "besitzer".equals(role) || "team".equals(role) || "mitglied".equals(role);
    }

    private static boolean team() {
        return "besitzer".equals(Members.role()) || "team".equals(Members.role());
    }

    @Override
    public void leave(SidePanel panel) {
        people = null;
        muted = null;
        all = null;
        open = "";
        status = null;
    }

    @Override
    public void tick(SidePanel panel) {
        // Beim Schreiben nie neu aufbauen: das Textfeld verlöre die Eingabe.
        if (view != View.WRITE && seen != Members.objects().revision()) panel.rebuild();
    }

    private void go(SidePanel panel, View to) {
        view = to;
        page = 0;
        open = "";
        status = null;
        panel.rebuild();
    }

    @Override
    public void build(SidePanel panel) {
        seen = Members.objects().revision();
        if (prepared != null) {
            view = View.WRITE;
            draft = prepared;
            recipient = null;
            prepared = null;
        }
        panel.choice("mail_inbox", T + "inbox", view == View.INBOX, () -> go(panel, View.INBOX), false);
        panel.choice("mail_sent", T + "sent", view == View.SENT, () -> go(panel, View.SENT), true);
        panel.gap(ROW + GAP);
        if (team()) {
            panel.choice("mail_write", T + "write", view == View.WRITE, () -> go(panel, View.WRITE), false);
            panel.choice("mail_all", T + "all", view == View.ALL, () -> go(panel, View.ALL), true);
            panel.gap(ROW + GAP);
        } else {
            panel.button("mail_write", "send", T + "write", () -> go(panel, View.WRITE));
        }
        panel.divider();
        if (status != null) panel.note(status.getString(), status.getStyle().getColor() == null ? GuiStyle.WHITE
                : 0xFF000000 | status.getStyle().getColor().getValue());
        if (view == View.WRITE) write(panel);
        else if (view == View.ALL) moderation(panel);
        else list(panel);
    }

    private static List<Mail.Message> messages(boolean sent) {
        List<JsonObject> objects = Members.objects().of("inbox");
        return sent ? Mail.sent(objects, InboxFeature.me()) : Mail.received(objects, InboxFeature.me());
    }

    private void list(SidePanel panel) {
        boolean sent = view == View.SENT;
        List<Mail.Message> list = messages(sent);
        if (list.isEmpty()) panel.note(SidePanel.text(T + "empty"));
        rows(panel, list, sent ? View.SENT : View.INBOX);
        if (!sent) muted(panel);
    }

    private void rows(SidePanel panel, List<Mail.Message> list, View kind) {
        page = Math.max(0, Math.min(page, (list.size() - 1) / PAGE));
        for (Mail.Message m : Mail.all(Members.objects().of("inbox"))) if (!m.from().name().equals("?")) names.put(m.from().id(), m.from().name());
        for (Mail.Message m : list.subList(page * PAGE, Math.min(list.size(), page * PAGE + PAGE))) {
            if (m.from().name().equals("?") || m.to().name().equals("?")) loadPeople();
            boolean unread = kind == View.INBOX && !m.read();
            panel.row("mail_" + m.id(), PAD, INNER, LINE, (g, left, top, w, hovered) -> {
                GuiStyle.inset(g, left, top, w, LINE, hovered, open.equals(m.id()));
                String when = when(m.created()) + (kind == View.SENT && m.read() ? " ✓" : "");
                String who = kind == View.ALL ? name(m.from()) + " → " + name(m.to())
                        : kind == View.SENT ? SidePanel.text(T + "to") + " " + name(m.to()) : name(m.from());
                int room = w - 12 - panel.font().width(when);
                g.text(panel.font(), panel.font().plainSubstrByWidth(who, room), left + 4, top + 3, unread ? GuiStyle.ACCENT : GuiStyle.WHITE);
                g.text(panel.font(), when, left + w - 4 - panel.font().width(when), top + 3, GuiStyle.MUTED);
                g.text(panel.font(), panel.font().plainSubstrByWidth(m.text().replace('\n', ' '), w - 8), left + 4, top + 13,
                        unread ? GuiStyle.WHITE : GuiStyle.MUTED);
            }, at -> toggle(panel, m, unread), null);
            panel.gap(LINE + 2);
            if (open.equals(m.id())) opened(panel, m, kind);
        }
        if (list.size() > PAGE) {
            panel.halfButton("mail_newer", "less", T + "newer", () -> { page--; panel.rebuild(); }, () -> page > 0, false);
            panel.halfButton("mail_older", "more", T + "older", () -> { page++; panel.rebuild(); },
                    () -> (page + 1) * PAGE < list.size(), true);
            panel.gap(ROW + GAP);
        }
    }

    private void toggle(SidePanel panel, Mail.Message m, boolean unread) {
        open = open.equals(m.id()) ? "" : m.id();
        status = null;
        if (unread && !open.isEmpty()) Requests.send(Requests.request("gelesen", "inbox", m.object()), done -> {}, this::failed);
        panel.rebuild();
    }

    private void opened(SidePanel panel, Mail.Message m, View kind) {
        panel.note(m.text(), GuiStyle.WHITE);
        if (kind == View.ALL) {
            panel.confirmed("mail_remove_" + m.id(), "delete", T + "remove", () -> Requests.send(
                    Requests.request("loeschen", "inbox", m.object()), done -> {
                        all = all == null ? null : new ArrayList<>(all.stream().filter(o -> !m.id().equals(o.get("id").getAsString())).toList());
                        panel.rebuild();
                    }, this::failed));
            return;
        }
        if (kind == View.INBOX) {
            panel.halfButton("mail_reply", "send", T + "reply", () -> {
                JsonObject to = new JsonObject();
                to.addProperty("uuid", m.from().id());
                to.addProperty("name", name(m.from()));
                recipient = to;
                go(panel, View.WRITE);
            }, null, false);
        }
        panel.halfButton("mail_hide", "delete", T + "hide", () -> Requests.send(Requests.request("ausblenden", "inbox", m.object()),
                done -> panel.rebuild(), this::failed), null, kind == View.INBOX);
        panel.gap(ROW + GAP);
        if (kind == View.INBOX) panel.button("mail_mute", "hide", T + "mute", () -> mute(panel, m.from().id(), true));
    }

    private void muted(SidePanel panel) {
        if (muted == null) {
            loadMuted(panel, null, false);
            return;
        }
        if (muted.isEmpty()) return;
        panel.heading(T + "muted");
        for (JsonObject person : muted) {
            String id = person.get("uuid").getAsString(), name = Text.plain(person.get("name").getAsString(), 32);
            panel.row("mail_muted_" + id, PAD, INNER - 24, ROW,
                    (g, left, top, w, hovered) -> g.text(panel.font(), name, left + 4, top + 6, GuiStyle.WHITE), at -> {}, null);
            panel.icon("mail_unmute_" + id, PAD + INNER - 20, "clear", T + "unmute", () -> mute(panel, id, false));
            panel.gap(ROW + GAP);
        }
    }

    private void mute(SidePanel panel, String id, boolean on) {
        loadMuted(panel, id, on);
    }

    /** Ohne {@code id} nur die Liste. */
    private void loadMuted(SidePanel panel, String id, boolean on) {
        if (id == null && loadingMuted) return;
        loadingMuted = true;
        JsonObject request = Requests.request("stumm", "inbox");
        if (id != null) {
            JsonObject data = new JsonObject();
            data.addProperty("uuid", id);
            data.addProperty("an", on);
            request.add("daten", data);
        }
        Requests.send(request, answer -> {
            loadingMuted = false;
            List<JsonObject> list = new ArrayList<>();
            if (answer.has("stumm")) for (JsonElement e : answer.getAsJsonArray("stumm")) list.add(e.getAsJsonObject());
            muted = list;
            panel.rebuild();
        }, problem -> {
            loadingMuted = false;
            muted = new ArrayList<>();
            if (id != null) failed(problem);
            panel.rebuild();
        });
    }

    private void write(SidePanel panel) {
        panel.note(SidePanel.text(T + "not_private"));
        if (recipient == null) {
            loadPeople();
            panel.textBox(T + "search", query, 32, t -> query = t);
            for (int i = 0; i < PEOPLE; i++) person(panel, i);
            return;
        }
        String name = Text.plain(recipient.get("name").getAsString(), 32);
        panel.row("mail_to", PAD, INNER - 24, ROW,
                (g, left, top, w, hovered) -> g.text(panel.font(), SidePanel.text(T + "to") + " " + name, left + 4, top + 6, GuiStyle.ACCENT),
                at -> {}, null);
        panel.icon("mail_change", PAD + INNER - 20, "clear", T + "change", () -> {
            recipient = null;
            panel.rebuild();
        });
        panel.gap(ROW + GAP);
        panel.textBox(T + "text", draft, Mail.TEXT, t -> draft = t);
        panel.paragraph(() -> draft.length() + "/" + Mail.TEXT + (Members.helper() ? "" : " · "
                        + Component.translatable(T + "left", Mail.left(Members.objects().of("inbox"), InboxFeature.me(), System.currentTimeMillis())).getString()),
                () -> GuiStyle.MUTED, 1);
        panel.button("mail_send", "send", T + "send", () -> send(panel), () -> !sending && !draft.isBlank());
        // Passt der Text nicht ins Feld, steht er darunter noch einmal ganz.
        panel.paragraph(() -> panel.font().width(draft) > INNER - 8 ? draft : "", () -> GuiStyle.WHITE, 6);
    }

    private void send(SidePanel panel) {
        JsonObject request = Requests.request("anlegen", "inbox");
        JsonObject data = new JsonObject();
        data.addProperty("empfaenger", recipient.get("uuid").getAsString());
        data.addProperty("text", draft.strip());
        request.add("daten", data);
        sending = true;
        Requests.send(request, done -> {
            sending = false;
            draft = "";
            status = Component.translatable(T + "was_sent").withStyle(net.minecraft.ChatFormatting.GREEN);
            panel.rebuild();
        }, problem -> {
            sending = false;
            failed(problem);
            panel.rebuild();
        });
    }

    private String name(Mail.Person person) {
        if (!person.name().equals("?")) return person.name();
        if (person.id().equals(InboxFeature.me())) return Minecraft.getInstance().getUser().getName();
        return names.getOrDefault(person.id(), "?");
    }

    private void loadPeople() {
        if (people != null || loadingPeople) return;
        var asking = ShareClient.people();
        if (asking == null) return;
        loadingPeople = true;
        asking.whenComplete((answer, error) -> Minecraft.getInstance().execute(() -> {
            loadingPeople = false;
            List<JsonObject> list = new ArrayList<>();
            if (answer != null && answer.has("personen")) for (JsonElement e : answer.getAsJsonArray("personen")) list.add(e.getAsJsonObject());
            for (JsonObject p : list) {
                String name = Text.plain(p.get("name").getAsString(), 32);
                if (!name.isBlank()) names.put(Mail.key(p.get("uuid").getAsString()), name);
            }
            list.removeIf(p -> Mail.key(p.get("uuid").getAsString()).equals(InboxFeature.me()) || p.get("name").getAsString().isBlank());
            list.sort(Comparator.comparing((JsonObject p) -> !p.has("online") || !p.get("online").getAsBoolean())
                    .thenComparing(p -> p.get("name").getAsString().toLowerCase(Locale.ROOT)));
            people = list;
        }));
    }

    /** Die passenden Empfänger zum Getippten. */
    private List<JsonObject> matches() {
        if (people == null) return List.of();
        String q = query.strip().toLowerCase(Locale.ROOT);
        return people.stream().filter(p -> p.get("name").getAsString().toLowerCase(Locale.ROOT).contains(q)).toList();
    }

    private void person(SidePanel panel, int index) {
        panel.row("mail_person" + index, PAD, INNER, ROW, (g, left, top, w, hovered) -> {
            List<JsonObject> list = matches();
            if (index >= list.size()) return;
            JsonObject person = list.get(index);
            GuiStyle.button(g, left, top, w, ROW, hovered, true);
            boolean online = person.has("online") && person.get("online").getAsBoolean();
            g.fill(left + 5, top + 8, left + 9, top + 12, online ? 0xFF3FA43F : 0xFF606060);
            g.text(panel.font(), panel.font().plainSubstrByWidth(Text.plain(person.get("name").getAsString(), 32), w - 20), left + 14, top + 6, GuiStyle.WHITE);
        }, at -> {
            List<JsonObject> list = matches();
            if (index >= list.size()) return;
            recipient = list.get(index);
            status = null;
            panel.rebuild();
        }, null);
        panel.gap(ROW + 1);
    }

    private void moderation(SidePanel panel) {
        panel.note(SidePanel.text(T + "logged"), 0xFFFFAA00);
        panel.button("mail_load", "refresh", T + "load_all", () -> {
            JsonObject request = Requests.request("lesen", "inbox");
            JsonObject filter = new JsonObject();
            filter.addProperty("moderation", true);
            request.add("filter", filter);
            Requests.send(request, answer -> {
                List<JsonObject> list = new ArrayList<>();
                if (answer.has("objekte")) for (JsonElement e : answer.getAsJsonArray("objekte")) list.add(e.getAsJsonObject());
                all = list;
                if (answer.has("weiter")) status = Component.translatable(T + "partial");
                panel.rebuild();
            }, problem -> {
                failed(problem);
                panel.rebuild();
            });
        });
        if (all == null) return;
        List<Mail.Message> list = Mail.all(all);
        if (list.isEmpty()) panel.note(SidePanel.text(T + "empty"));
        rows(panel, list, View.ALL);
    }

    private void failed(Component problem) {
        status = problem.copy().withStyle(net.minecraft.ChatFormatting.RED);
    }

    private static String when(long at) {
        var time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault());
        return time.format(DateTimeFormatter.ofPattern(time.toLocalDate().equals(LocalDate.now()) ? "HH:mm" : "dd.MM. HH:mm"));
    }
}
