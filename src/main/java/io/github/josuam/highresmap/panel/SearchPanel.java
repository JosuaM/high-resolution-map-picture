package io.github.josuam.highresmap.panel;

import static io.github.josuam.highresmap.SidePanel.GAP;
import static io.github.josuam.highresmap.SidePanel.INNER;
import static io.github.josuam.highresmap.SidePanel.PAD;
import static io.github.josuam.highresmap.SidePanel.ROW;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.PanelTab;
import io.github.josuam.highresmap.share.Manage;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.PlayerSearch;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.core.PlayerHits;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.world.item.component.ResolvableProfile;

/**
 * Die Suche: ein Feld, Treffer aus den Spielern der Karte, den Spielern des Servers ({@link PlayerSearch}, mit Clan-Tag) und
 * den Wegpunkten. Ein Klick auf einen Spieler öffnet sein Profil; die Adresse sagt der Kartenserver ({@code spielerquelle}).
 * Antwortet die Spielersuche nicht, löst die Mod einen unbekannten Namen erst auf Klick bei Mojang auf.
 */
public final class SearchPanel extends PanelTab {
    private static final int PLAYERS = 6, POINTS = 8;
    private static final String T = "hrmp_admin.search.";
    /** Nachgeschlagene Namen (klein geschrieben) dieser Sitzung; leer: bei Mojang unbekannt. */
    private static final Map<String, String> LOOKED_UP = new HashMap<>();
    private static String wanted;
    private static final Map<String, ResolvableProfile> PROFILES = new HashMap<>();
    /** So lange muss das Suchwort stehen, bis der Server gefragt wird: nicht bei jedem Buchstaben. */
    private static final long SETTLE_MS = 400;

    private SidePanel panel;
    private String query = "";
    private List<JsonObject> people;
    private boolean loading, looking;
    private String typed = "";
    private long typedAt;
    private PlayerHits server;

    /** Ein Spieler in der Liste: aus der Karte, vom Server oder beides. */
    public record Row(String name, String uuid, String tag, int color, boolean online, boolean ours, boolean map, String link) {}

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

    @Override
    public void tick(SidePanel panel) {
        String q = query.strip().toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        if (!q.equals(typed)) {
            typed = q;
            typedAt = now;
            server = null;
        }
        if (now - typedAt >= SETTLE_MS) server = PlayerSearch.find(q);
    }

    /** Die passenden Spieler: erst die, deren Name so beginnt, davon zuerst die der Karte, dann alle, die es enthalten. */
    public List<Row> players() {
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return List.of();
        Map<String, PlayerHits.Hit> hits = new LinkedHashMap<>();
        if (q.equals(typed)) for (PlayerHits.Hit hit : PlayerSearch.hits(server)) hits.put(hit.name().toLowerCase(Locale.ROOT), hit);
        List<Row> rows = new ArrayList<>();
        if (people != null) {
            for (JsonObject p : people) {
                if (!lower(p, "name").contains(q)) continue;
                PlayerHits.Hit hit = hits.remove(lower(p, "name"));
                rows.add(new Row(text(p, "name"), text(p, "uuid"), hit == null ? "" : hit.tag(), hit == null ? 0xFFFFFFFF : hit.color(),
                        flag(p, "online"), flag(p, "clan"), true, hit == null ? "" : hit.link()));
            }
        }
        for (PlayerHits.Hit hit : hits.values()) {
            rows.add(new Row(hit.name(), hit.uuid(), hit.tag(), hit.color(), false, false, false, hit.link()));
        }
        rows.sort(Comparator.comparing((Row r) -> !r.name().toLowerCase(Locale.ROOT).startsWith(q)).thenComparing(r -> !r.map())
                .thenComparing(r -> r.name().toLowerCase(Locale.ROOT)));
        return rows;
    }

    public List<JsonObject> points() {
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return List.of();
        return Members.objects().of("waypoint").stream()
                .filter(w -> w.has("daten") && lower(w.getAsJsonObject("daten"), "titel").contains(q)).toList();
    }

    private void slot(String id, int index, boolean player) {
        panel.row(id, PAD, INNER, ROW, (g, left, top, w, hovered) -> {
            List<?> list = player ? players() : points();
            if (index >= list.size()) {
                if (index == 0 && !query.isBlank()) g.text(panel.font(), SidePanel.text(T + "nothing"), left + 4, top + 6, GuiStyle.MUTED);
                return;
            }
            GuiStyle.button(g, left, top, w, ROW, hovered, true);
            if (player) drawPlayer(g, (Row) list.get(index), left, top, w);
            else panel.label(g, "waypoint", text(((JsonObject) list.get(index)).getAsJsonObject("daten"), "titel"), left, top, w, GuiStyle.WHITE);
        }, at -> {
            if (player) {
                List<Row> list = players();
                if (index < list.size()) open(list.get(index));
            } else {
                List<JsonObject> list = points();
                if (index < list.size()) jump(list.get(index));
            }
        }, null);
        panel.gap(ROW + GAP);
    }

    /** Kopf links vom Namen, Clan-Tag in Clan-Farbe rechts. */
    private void drawPlayer(GuiGraphicsExtractor g, Row row, int left, int top, int w) {
        var connection = Minecraft.getInstance().getConnection();
        var info = connection == null ? null : connection.getPlayerInfo(row.name());
        if (info != null) PlayerFaceExtractor.extractRenderState(g, info.getSkin(), left + 4, top + 4, 12);
        else PlayerFaceExtractor.extractRenderState(g, PROFILES.computeIfAbsent(row.name(), ResolvableProfile::createUnresolved), left + 4, top + 4, 12);
        if (row.online()) g.fill(left + 13, top + 13, left + 17, top + 17, 0xFF40E060);
        String tag = !row.tag().isEmpty() ? row.tag() : row.ours() ? SidePanel.text(T + "clan") : "";
        int tagWidth = tag.isEmpty() ? 0 : panel.font().width(tag) + 6;
        g.text(panel.font(), panel.font().plainSubstrByWidth(row.name(), w - 28 - tagWidth), left + 21, top + 6, GuiStyle.WHITE);
        if (tag.isEmpty()) return;
        int x = left + w - 5 - tagWidth;
        g.fill(x, top + 4, x + tagWidth, top + 16, 0xC0101418);
        g.text(panel.font(), tag, x + 3, top + 6, row.tag().isEmpty() ? GuiStyle.ACCENT : row.color());
    }

    /** Ein Name, den die Karte nicht kennt: erst auf Klick bei Mojang nachschlagen. */
    private void lookupRow() {
        panel.row("lookup", PAD, INNER, ROW, (g, left, top, w, hovered) -> {
            if (!unknownName()) return;
            String found = LOOKED_UP.get(query.strip().toLowerCase(Locale.ROOT));
            JsonObject source = source();
            String words = !furtherSearch().isEmpty() ? SidePanel.text(T + "further", query.strip())
                    : looking ? SidePanel.text(T + "looking")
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
                && players().stream().noneMatch(p -> p.name().equalsIgnoreCase(q));
    }

    /** Die Suchseite des Servers für diesen Namen, oder {@code ""}. */
    private String furtherSearch() {
        return server != null && query.strip().toLowerCase(Locale.ROOT).equals(typed) ? server.more() : "";
    }

    private void lookup() {
        if (!unknownName() || looking) return;
        String further = furtherSearch();
        if (!further.isEmpty()) {
            try {
                ConfirmLinkScreen.confirmLinkNow(panel.screen(), URI.create(further));
            } catch (IllegalArgumentException e) {
                HighResMapClient.LOG.warn("Unreadable search link");
            }
            return;
        }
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

    /** Das Profil eines Treffers; ohne bekannte UUID der Link des Servers, sonst wird bei Mojang nachgeschlagen. */
    private void open(Row row) {
        if (profile(source(), row.uuid()) != null) open(row.uuid());
        else if (!row.link().isEmpty()) {
            try {
                ConfirmLinkScreen.confirmLinkNow(panel.screen(), URI.create(row.link()));
            } catch (IllegalArgumentException e) {
                HighResMapClient.LOG.warn("Unreadable profile link");
            }
        } else if (source() != null) {
            Manage.uuidOf(row.name()).thenAccept(uuid -> Minecraft.getInstance().execute(() -> {
                if (uuid != null) open(uuid);
            }));
        }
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
