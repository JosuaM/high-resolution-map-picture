package io.github.josuam.highresmap.inbox;

import static io.github.josuam.highresmap.SidePanel.GAP;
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
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.network.chat.Component;

/**
 * Das Postfach wie ein Mailprogramm über fast den ganzen Schirm: links die Liste, rechts die Nachricht. Eingang, Gesendet, Schreiben, fürs Team „Alle“ (jede Abfrage dort vermerkt der Server, deshalb erst
 * auf Knopfdruck). Nachrichten sind nicht privat, das steht beim Schreiben.
 */
public final class InboxPanel extends PanelTab {
    private enum View { INBOX, SENT, WRITE, ALL }

    private static final int PEOPLE = 6, LINE = 30, GUTTER = 8;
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
    /** Wie viele Zeilen die Liste links gerade fasst, und die Aufteilung der Breite. */
    private int perPage = 5, listWidth, detailAt, detailWidth;
    private static final Map<String, ResolvableProfile> PROFILES = new HashMap<>();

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
    public boolean wide() { return true; }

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
        int inner = panel.width() - 2 * PAD;
        listWidth = Math.max(140, Math.min(250, inner * 2 / 5));
        detailAt = PAD + listWidth + GUTTER;
        detailWidth = inner - listWidth - GUTTER;
        toolbar(panel);
        panel.divider();
        int top = panel.y();
        perPage = Math.max(2, (panel.viewHeight() - top - ROW - GAP - 4) / (LINE + 2));
        if (view == View.ALL) moderation(panel);
        else list(panel, view == View.SENT);
        int leftEnd = panel.y();
        panel.moveTo(top);
        detail(panel);
        panel.moveTo(Math.max(leftEnd, panel.y()));
    }

    private void toolbar(SidePanel panel) {
        boolean team = team();
        int count = team ? 4 : 3, w = Math.min(96, (panel.width() - 2 * PAD - (count - 1) * 4) / count);
        int x = PAD;
        panel.buttonAt("mail_write", "edit", T + "write", x, w, () -> go(panel, View.WRITE), null, view == View.WRITE);
        x += w + 4;
        panel.buttonAt("mail_inbox", "mail", T + "inbox", x, w, () -> go(panel, View.INBOX), null, view == View.INBOX);
        x += w + 4;
        panel.buttonAt("mail_sent", "send", T + "sent", x, w, () -> go(panel, View.SENT), null, view == View.SENT);
        x += w + 4;
        if (team) panel.buttonAt("mail_all", "people", T + "all", x, w, () -> go(panel, View.ALL), null, view == View.ALL);
        panel.gap(ROW + GAP);
    }

    /** Rechts: die offene Nachricht oder das Schreiben. */
    private void detail(SidePanel panel) {
        if (status != null) {
            int color = status.getStyle().getColor() == null ? GuiStyle.WHITE : 0xFF000000 | status.getStyle().getColor().getValue();
            line(panel, status.getString(), color);
        }
        if (view == View.WRITE) {
            write(panel);
            return;
        }
        Mail.Message m = chosen();
        if (m == null) {
            line(panel, SidePanel.text(T + "choose"), GuiStyle.MUTED);
            return;
        }
        opened(panel, m, view);
    }

    private Mail.Message chosen() {
        if (open.isEmpty()) return null;
        List<Mail.Message> list = view == View.ALL ? all == null ? List.of() : Mail.all(all) : messages(view == View.SENT);
        return list.stream().filter(m -> m.id().equals(open)).findFirst().orElse(null);
    }

    /** Text über die rechte Spalte, so viele Zeilen wie er braucht. */
    private void line(SidePanel panel, String words, int color) {
        int lines = Math.max(1, panel.wrap(words, detailWidth).size());
        panel.textAt(() -> words, () -> color, detailAt, detailWidth, lines);
        panel.gap(lines * 10 + GAP);
    }

    private static List<Mail.Message> messages(boolean sent) {
        List<JsonObject> objects = Members.objects().of("inbox");
        return sent ? Mail.sent(objects, InboxFeature.me()) : Mail.received(objects, InboxFeature.me());
    }

    private void list(SidePanel panel, boolean sent) {
        List<Mail.Message> list = messages(sent);
        if (list.isEmpty()) empty(panel);
        rows(panel, list, sent ? View.SENT : View.INBOX);
        if (!sent) muted(panel);
    }

    private void empty(SidePanel panel) {
        panel.textAt(() -> SidePanel.text(T + "empty"), () -> GuiStyle.MUTED, PAD, listWidth, 1);
        panel.gap(10 + GAP);
    }

    private void rows(SidePanel panel, List<Mail.Message> list, View kind) {
        page = Math.max(0, Math.min(page, (list.size() - 1) / perPage));
        for (Mail.Message m : Mail.all(Members.objects().of("inbox"))) if (!m.from().name().equals("?")) names.put(m.from().id(), m.from().name());
        for (Mail.Message m : list.subList(page * perPage, Math.min(list.size(), page * perPage + perPage))) {
            if (m.from().name().equals("?") || m.to().name().equals("?")) loadPeople();
            boolean unread = kind == View.INBOX && !m.read();
            panel.row("mail_" + m.id(), PAD, listWidth, LINE, (g, left, top, w, hovered) -> {
                GuiStyle.inset(g, left, top, w, LINE, hovered, open.equals(m.id()));
                if (unread) g.fill(left + 1, top + 1, left + 3, top + LINE - 1, GuiStyle.ACCENT);
                Mail.Person other = kind == View.SENT ? m.to() : m.from();
                face(g, name(other), left + 6, top + 7, 16);
                String when = when(m.created()) + (kind == View.SENT && m.read() ? " ✓" : "");
                String who = kind == View.ALL ? name(m.from()) + " → " + name(m.to()) : name(other);
                int text = left + 28, room = w - 36 - panel.font().width(when);
                g.text(panel.font(), panel.font().plainSubstrByWidth(who, room), text, top + 5, unread ? GuiStyle.ACCENT : GuiStyle.WHITE);
                g.text(panel.font(), when, left + w - 5 - panel.font().width(when), top + 5, GuiStyle.MUTED);
                g.text(panel.font(), panel.font().plainSubstrByWidth(m.text().replace('\n', ' '), w - 33), text, top + 17,
                        unread ? GuiStyle.WHITE : GuiStyle.MUTED);
            }, at -> toggle(panel, m, unread), null);
            panel.gap(LINE + 2);
        }
        if (list.size() > perPage) {
            int half = (listWidth - 4) / 2;
            panel.buttonAt("mail_newer", "less", T + "newer", PAD, half, () -> { page--; panel.rebuild(); }, () -> page > 0, false);
            panel.buttonAt("mail_older", "more", T + "older", PAD + half + 4, half, () -> { page++; panel.rebuild(); },
                    () -> (page + 1) * perPage < list.size(), false);
            panel.gap(ROW + GAP);
        }
    }

    private static void face(GuiGraphicsExtractor g, String name, int x, int y, int size) {
        if (name.equals("?")) return;
        var connection = Minecraft.getInstance().getConnection();
        var info = connection == null ? null : connection.getPlayerInfo(name);
        if (info != null) PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, size);
        else PlayerFaceExtractor.extractRenderState(g, PROFILES.computeIfAbsent(name, ResolvableProfile::createUnresolved), x, y, size);
    }

    private void toggle(SidePanel panel, Mail.Message m, boolean unread) {
        if (view == View.WRITE) {
            view = View.INBOX;
            open = "";
        }
        open = open.equals(m.id()) ? "" : m.id();
        status = null;
        if (unread && !open.isEmpty()) Requests.send(Requests.request("gelesen", "inbox", m.object()), done -> {}, this::failed);
        panel.rebuild();
    }

    private void opened(SidePanel panel, Mail.Message m, View kind) {
        Mail.Person other = kind == View.SENT ? m.to() : m.from();
        panel.row("mail_head", detailAt, detailWidth, 34, (g, left, top, w, hovered) -> {
            face(g, name(other), left, top + 2, 28);
            g.text(panel.font(), panel.font().plainSubstrByWidth(name(other), w - 36), left + 36, top + 6, GuiStyle.WHITE);
            String sub = (kind == View.SENT ? SidePanel.text(T + "to") + " " : "") + (kind == View.ALL ? "→ " + name(m.to()) + " · " : "")
                    + when(m.created());
            g.text(panel.font(), panel.font().plainSubstrByWidth(sub, w - 36), left + 36, top + 19, GuiStyle.MUTED);
            g.fill(left, top + 32, left + w, top + 33, 0xFF404040);
        }, at -> {}, null);
        panel.gap(34 + GAP);
        line(panel, m.text(), GuiStyle.WHITE);
        panel.gap(4);
        int half = Math.min(110, (detailWidth - 4) / 2);
        if (kind == View.ALL) {
            String key = "mail_remove_" + m.id();
            panel.buttonAt(key, "delete", panel.asked(key) ? "high_resolution_map_picture.panel.sure" : T + "remove", detailAt, half * 2 + 4, () -> {
                if (!panel.secondClick(key)) return;
                Requests.send(Requests.request("loeschen", "inbox", m.object()), done -> {
                    all = all == null ? null : new ArrayList<>(all.stream().filter(o -> !m.id().equals(o.get("id").getAsString())).toList());
                    open = "";
                    panel.rebuild();
                }, this::failed);
            }, null, false);
            panel.gap(ROW + GAP);
            return;
        }
        if (kind == View.INBOX) {
            panel.buttonAt("mail_reply", "send", T + "reply", detailAt, half, () -> {
                JsonObject to = new JsonObject();
                to.addProperty("uuid", m.from().id());
                to.addProperty("name", name(m.from()));
                recipient = to;
                go(panel, View.WRITE);
            }, null, false);
        }
        panel.buttonAt("mail_hide", "delete", T + "hide", kind == View.INBOX ? detailAt + half + 4 : detailAt, half, () -> Requests.send(
                Requests.request("ausblenden", "inbox", m.object()), done -> {
                    open = "";
                    panel.rebuild();
                }, this::failed), null, false);
        panel.gap(ROW + GAP);
        if (kind == View.INBOX) {
            panel.buttonAt("mail_mute", "hide", T + "mute", detailAt, half * 2 + 4, () -> mute(panel, m.from().id(), true), null, false);
            panel.gap(ROW + GAP);
        }
    }

    private void muted(SidePanel panel) {
        if (muted == null) {
            loadMuted(panel, null, false);
            return;
        }
        if (muted.isEmpty()) return;
        panel.textAt(() -> SidePanel.text(T + "muted"), () -> GuiStyle.MUTED, PAD, listWidth, 1);
        panel.gap(12);
        for (JsonObject person : muted) {
            String id = person.get("uuid").getAsString(), name = Text.plain(person.get("name").getAsString(), 32);
            panel.row("mail_muted_" + id, PAD, listWidth - 24, ROW,
                    (g, left, top, w, hovered) -> g.text(panel.font(), name, left + 4, top + 6, GuiStyle.WHITE), at -> {}, null);
            panel.icon("mail_unmute_" + id, PAD + listWidth - 20, "clear", T + "unmute", () -> mute(panel, id, false));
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
        line(panel, SidePanel.text(T + "not_private"), GuiStyle.MUTED);
        if (recipient == null) {
            loadPeople();
            panel.field(panel.box(T + "search", query, 32, panel.x(detailAt), detailWidth, t -> query = t));
            panel.gap(ROW + GAP);
            for (int i = 0; i < PEOPLE; i++) person(panel, i);
            return;
        }
        String name = Text.plain(recipient.get("name").getAsString(), 32);
        panel.row("mail_to", detailAt, detailWidth - 24, ROW, (g, left, top, w, hovered) -> {
            face(g, name, left, top + 2, 16);
            g.text(panel.font(), SidePanel.text(T + "to") + " " + name, left + 22, top + 6, GuiStyle.ACCENT);
        }, at -> {}, null);
        panel.icon("mail_change", detailAt + detailWidth - 20, "clear", T + "change", () -> {
            recipient = null;
            panel.rebuild();
        });
        panel.gap(ROW + GAP);
        panel.field(panel.box(T + "text", draft, Mail.TEXT, panel.x(detailAt), detailWidth, t -> draft = t));
        panel.gap(ROW + GAP);
        panel.textAt(() -> draft.length() + "/" + Mail.TEXT + (Members.helper() ? "" : " · "
                        + Component.translatable(T + "left", Mail.left(Members.objects().of("inbox"), InboxFeature.me(), System.currentTimeMillis())).getString()),
                () -> GuiStyle.MUTED, detailAt, detailWidth, 1);
        panel.gap(10 + GAP);
        panel.buttonAt("mail_send", "send", T + "send", detailAt, Math.min(120, detailWidth), () -> send(panel),
                () -> !sending && !draft.isBlank(), false);
        panel.gap(ROW + GAP);
        // Passt der Text nicht ins Feld, steht er darunter noch einmal ganz.
        panel.textAt(() -> panel.font().width(draft) > detailWidth - 8 ? draft : "", () -> GuiStyle.WHITE, detailAt, detailWidth, 8);
        panel.gap(80);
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
        panel.row("mail_person" + index, detailAt, detailWidth, ROW, (g, left, top, w, hovered) -> {
            List<JsonObject> list = matches();
            if (index >= list.size()) return;
            JsonObject person = list.get(index);
            GuiStyle.button(g, left, top, w, ROW, hovered, true);
            boolean online = person.has("online") && person.get("online").getAsBoolean();
            String name = Text.plain(person.get("name").getAsString(), 32);
            face(g, name, left + 4, top + 4, 12);
            if (online) g.fill(left + 13, top + 13, left + 17, top + 17, 0xFF40E060);
            g.text(panel.font(), panel.font().plainSubstrByWidth(name, w - 26), left + 22, top + 6, GuiStyle.WHITE);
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
        int lines = Math.max(1, panel.wrap(SidePanel.text(T + "logged"), listWidth).size());
        panel.textAt(() -> SidePanel.text(T + "logged"), () -> 0xFFFFAA00, PAD, listWidth, lines);
        panel.gap(lines * 10 + GAP);
        panel.buttonAt("mail_load", "refresh", T + "load_all", PAD, listWidth, () -> {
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
        }, null, false);
        panel.gap(ROW + GAP);
        if (all == null) return;
        List<Mail.Message> list = Mail.all(all);
        if (list.isEmpty()) empty(panel);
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
