package io.github.josuam.highresmap.panel;

import static io.github.josuam.highresmap.SidePanel.GAP;
import static io.github.josuam.highresmap.SidePanel.INNER;
import static io.github.josuam.highresmap.SidePanel.PAD;
import static io.github.josuam.highresmap.SidePanel.ROW;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;
import io.github.josuam.highresmap.share.Manage;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;

/**
 * Die Suche: ein Feld, Treffer aus den Spielern der Karte und ihren Wegpunkten. Profile werden nur verlinkt (bedienmodell §6):
 * Die Adresse sagt der Kartenserver ({@code spielerquelle}), abgerufen wird dort nichts. Einen unbekannten Namen löst die Mod
 * erst auf Klick bei Mojang auf.
 */
public final class SearchPanel extends PanelTab {
    private static final int PLAYERS = 6, POINTS = 8;
    private static final String T = "hrmp_admin.search.";
    /** Nachgeschlagene Namen (klein geschrieben) dieser Sitzung; leer: bei Mojang unbekannt. */
    private static final Map<String, String> LOOKED_UP = new HashMap<>();
    private static String wanted;

    private SidePanel panel;
    private String query = "";
    private List<JsonObject> people;
    private boolean loading, looking;

    public SearchPanel() {
        super("search", "hrmp_admin.search.title", "search");
    }

    @Override
    public boolean available() { return Members.access() != null; }

    /** {@code /map player <Name>}: die Suche öffnet mit diesem Namen. */
    public static void ask(String name) { wanted = name; }

    @Override
    public void leave(SidePanel panel) {
        people = null;
    }

    @Override
    public void build(SidePanel panel) {
        this.panel = panel;
        if (wanted != null) {
            query = wanted;
            wanted = null;
        }
        load();
        panel.textBox(T + "hint", query, 40, t -> query = t);
        panel.heading(T + "players");
        for (int i = 0; i < PLAYERS; i++) slot("player" + i, i, true);
        lookupRow();
        panel.heading(T + "points");
        for (int i = 0; i < POINTS; i++) slot("point" + i, i, false);
    }

    private void load() {
        if (people != null || loading) return;
        var asking = ShareClient.people();
        if (asking == null) return;
        loading = true;
        asking.whenComplete((answer, error) -> Minecraft.getInstance().execute(() -> {
            loading = false;
            List<JsonObject> list = new ArrayList<>();
            if (answer != null && answer.has("personen")) for (JsonElement e : answer.getAsJsonArray("personen")) list.add(e.getAsJsonObject());
            people = list;
        }));
    }

    /** Die passenden Spieler: erst die, deren Name so beginnt, dann alle, die es enthalten. */
    public List<JsonObject> players() {
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (people == null || q.isEmpty()) return List.of();
        return people.stream().filter(p -> lower(p, "name").contains(q))
                .sorted(Comparator.comparing((JsonObject p) -> !lower(p, "name").startsWith(q)).thenComparing(p -> lower(p, "name"))).toList();
    }

    public List<JsonObject> points() {
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return List.of();
        return Members.objects().of("waypoint").stream()
                .filter(w -> w.has("daten") && lower(w.getAsJsonObject("daten"), "titel").contains(q)).toList();
    }

    private void slot(String id, int index, boolean player) {
        panel.row(id, PAD, INNER, ROW, (g, left, top, w, hovered) -> {
            List<JsonObject> list = player ? players() : points();
            if (index >= list.size()) {
                if (index == 0 && !query.isBlank()) g.text(panel.font(), SidePanel.text(T + "nothing"), left + 4, top + 6, GuiStyle.MUTED);
                return;
            }
            JsonObject entry = list.get(index);
            GuiStyle.button(g, left, top, w, ROW, hovered, true);
            if (player) {
                String words = text(entry, "name") + (flag(entry, "clan") ? " · " + SidePanel.text(T + "clan") : "");
                if (flag(entry, "online")) g.fill(left + 5, top + 8, left + 9, top + 12, 0xFF40E060);
                String profile = source() == null ? "" : SidePanel.text(T + "profile");
                int room = w - 20 - panel.font().width(profile);
                g.text(panel.font(), panel.font().plainSubstrByWidth(words, room), left + 13, top + 6, GuiStyle.WHITE);
                g.text(panel.font(), profile, left + w - 5 - panel.font().width(profile), top + 6, GuiStyle.ACCENT);
            } else {
                panel.label(g, "waypoint", text(entry.getAsJsonObject("daten"), "titel"), left, top, w, GuiStyle.WHITE);
            }
        }, at -> {
            List<JsonObject> list = player ? players() : points();
            if (index >= list.size()) return;
            if (player) open(text(list.get(index), "uuid"));
            else jump(list.get(index));
        }, null);
        panel.gap(ROW + GAP);
    }

    /** Ein Name, den die Karte nicht kennt: erst auf Klick bei Mojang nachschlagen. */
    private void lookupRow() {
        panel.row("lookup", PAD, INNER, ROW, (g, left, top, w, hovered) -> {
            if (!unknownName()) return;
            String found = LOOKED_UP.get(query.strip().toLowerCase(Locale.ROOT));
            JsonObject source = source();
            String words = looking ? SidePanel.text(T + "looking")
                    : found == null ? SidePanel.text(T + "lookup", query.strip())
                    : found.isEmpty() ? SidePanel.text(T + "no_account", query.strip())
                    : SidePanel.text(T + "profile_at", query.strip(), text(source, "name"));
            GuiStyle.button(g, left, top, w, ROW, hovered, true);
            panel.label(g, "account", words, left, top, w, GuiStyle.WHITE);
        }, at -> lookup(), null);
        panel.gap(ROW + GAP);
    }

    /** Ob angeboten wird, den Namen bei Mojang nachzuschlagen: nur mit Profilquelle und wenn die Karte ihn nicht kennt. */
    public boolean unknownName() {
        String q = query.strip();
        return source() != null && people != null && q.matches("[A-Za-z0-9_]{3,16}")
                && people.stream().noneMatch(p -> text(p, "name").equalsIgnoreCase(q));
    }

    private void lookup() {
        if (!unknownName() || looking) return;
        String name = query.strip(), key = name.toLowerCase(Locale.ROOT);
        String found = LOOKED_UP.get(key);
        if (found != null) {
            if (!found.isEmpty()) open(found);
            return;
        }
        looking = true;
        Manage.uuidOf(name).whenComplete((uuid, error) -> Minecraft.getInstance().execute(() -> {
            looking = false;
            if (error == null) LOOKED_UP.put(key, uuid == null ? "" : uuid);
        }));
    }

    private static JsonObject source() {
        JsonObject source = ShareClient.playerSource();
        return source != null && text(source, "profil").startsWith("https://") ? source : null;
    }

    /** Die Profilseite, mit der Rückfrage des Spiels (sie zeigt die ganze Adresse). */
    private void open(String uuid) {
        URI link = profile(source(), uuid);
        if (link != null) ConfirmLinkScreen.confirmLinkNow(panel.screen(), link);
    }

    public static URI profile(JsonObject source, String uuid) {
        if (source == null || !uuid.matches("[0-9a-f]{32}")) return null;
        String dashed = uuid.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5");
        try {
            URI link = URI.create(text(source, "profil").replace("{uuid}", dashed));
            return "https".equals(link.getScheme()) ? link : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void jump(JsonObject waypoint) {
        JsonObject positions = waypoint.getAsJsonObject("daten").getAsJsonObject("positionen");
        if (positions == null || positions.isEmpty()) return;
        String shown = panel.screen().serverDimension();
        JsonObject at = shown != null && positions.has(shown) ? positions.getAsJsonObject(shown)
                : positions.entrySet().iterator().next().getValue().getAsJsonObject();
        panel.screen().centerOn(at.get("x").getAsInt(), at.get("z").getAsInt());
    }

    private static String text(JsonObject of, String field) {
        JsonElement value = of.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static String lower(JsonObject of, String field) {
        return text(of, field).toLowerCase(Locale.ROOT);
    }

    private static boolean flag(JsonObject of, String field) {
        JsonElement value = of.get(field);
        return value != null && value.isJsonPrimitive() && value.getAsBoolean();
    }
}
